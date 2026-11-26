"""Architecture probe: lower the frozen ONNX graph, never replace its weights.

Integer quantization values are represented as fp32 MIL values; the MatMulInteger
lowering is a numerical candidate, not an assertion of integer equivalence.
138-vector/ranking checks are mandatory before this candidate can be accepted.
"""
import json
import traceback
from pathlib import Path
import numpy as np
import onnx
from onnx import numpy_helper, helper
import coremltools as ct
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types, get_new_symbol

ROOT = Path(__file__).resolve().parents[4]
OUT = Path(__file__).resolve().parent
MODEL = ROOT / 'build/app-assets/rag/model_int8_pc.onnx'


def array(x):
    x = np.asarray(x)
    if x.dtype == np.int64:
        x = x.astype(np.int32)
    if x.dtype in (np.dtype('int8'), np.dtype('uint8')):
        x = x.astype(np.float32)
    return x


def lower():
    model = onnx.load(str(MODEL))
    constants = {x.name: array(numpy_helper.to_array(x)) for x in model.graph.initializer}
    for n in model.graph.node:
        if n.op_type == 'Constant':
            constants[n.output[0]] = array(numpy_helper.to_array(helper.get_attribute_value(n.attribute[0])))
    seq = get_new_symbol()
    converted = []

    @mb.program(input_specs=[mb.TensorSpec(shape=(1, seq), dtype=types.int32) for _ in range(3)],
                opset_version=ct.target.iOS16)
    def program(input_ids, attention_mask, token_type_ids):
        values = dict(zip(['input_ids', 'attention_mask', 'token_type_ids'],
                          [input_ids, attention_mask, token_type_ids]))

        def val(name):
            if name not in values:
                values[name] = mb.const(val=constants[name])
            return values[name]

        def fp(x):
            if x.dtype != types.fp32:
                return mb.cast(x=x, dtype='fp32')
            return x

        for index, node in enumerate(model.graph.node):
            if node.op_type == 'Constant':
                continue
            op = node.op_type
            attrs = {a.name: helper.get_attribute_value(a) for a in node.attribute}
            x = [val(k) for k in node.input if k]
            name = 'n' + str(index)
            kw = {'name': name}
            try:
                if op == 'Unsqueeze':
                    y = mb.expand_dims(x=x[0], axes=attrs['axes'], **kw)
                elif op == 'Shape':
                    y = mb.shape(x=x[0], **kw)
                elif op == 'Gather':
                    y = mb.gather(x=x[0], indices=x[1], axis=attrs.get('axis', 0), **kw)
                elif op == 'Cast':
                    dtype = {1: 'fp32', 7: 'int32', 6: 'int32'}[attrs['to']]
                    y = mb.cast(x=x[0], dtype=dtype, **kw)
                elif op in ['Add', 'Sub', 'Mul', 'Div', 'Pow']:
                    # ONNX requires matching numeric types. MIL fp32 is retained.
                    left, right = x
                    if left.dtype != right.dtype:
                        left, right = fp(left), fp(right)
                    fun = {'Add': mb.add, 'Sub': mb.sub, 'Mul': mb.mul,
                           'Div': mb.real_div, 'Pow': mb.pow}[op]
                    y = fun(x=left, y=right, **kw)
                elif op == 'Slice':
                    # This frozen graph has one 1-D position-id slice: [0:sequence].
                    if len(x) != 5 or x[0].rank != 2:
                        raise ValueError('unexpected frozen Slice signature')
                    starts = np.zeros(2, np.int32)
                    ends = [mb.gather(x=mb.shape(x=x[0]), indices=np.int32(0), axis=0), x[2]]
                    end = mb.concat(values=[mb.expand_dims(x=ends[0], axes=[0]), ends[1]], axis=0)
                    y = mb.slice_by_index(x=x[0], begin=starts, end=end, **kw)
                elif op == 'ReduceMean':
                    y = mb.reduce_mean(x=x[0], axes=attrs['axes'], keep_dims=bool(attrs.get('keepdims', 1)), **kw)
                elif op in ['Sqrt', 'Erf']:
                    y = {'Sqrt': mb.sqrt, 'Erf': mb.erf}[op](x=x[0], **kw)
                elif op == 'Concat':
                    y = mb.concat(values=x, axis=attrs['axis'], **kw)
                elif op == 'Reshape':
                    y = mb.reshape(x=x[0], shape=x[1], **kw)
                elif op == 'Transpose':
                    y = mb.transpose(x=x[0], perm=attrs['perm'], **kw)
                elif op == 'Softmax':
                    y = mb.softmax(x=x[0], axis=attrs.get('axis', 1), **kw)
                elif op == 'MatMul':
                    y = mb.matmul(x=x[0], y=x[1], **kw)
                elif op == 'DequantizeLinear':
                    # Embedding quantizers in this graph have scalar scale/zero.
                    y = mb.mul(x=mb.sub(x=fp(x[0]), y=fp(x[2])), y=x[1], **kw)
                elif op == 'DynamicQuantizeLinear':
                    lo = mb.minimum(x=mb.reduce_min(x=x[0], keep_dims=False), y=np.float32(0))
                    hi = mb.maximum(x=mb.reduce_max(x=x[0], keep_dims=False), y=np.float32(0))
                    span = mb.sub(x=hi, y=lo)
                    scale = mb.select(cond=mb.equal(x=span, y=np.float32(0)),
                                      a=np.float32(1), b=mb.real_div(x=span, y=np.float32(255)))
                    zero = mb.round(x=mb.clip(x=mb.real_div(x=mb.mul(x=lo, y=np.float32(-1)), y=scale),
                                              alpha=np.float32(0), beta=np.float32(255)))
                    q = mb.clip(x=mb.add(x=mb.round(x=mb.real_div(x=x[0], y=scale)), y=zero),
                                alpha=np.float32(0), beta=np.float32(255))
                    y = [q, scale, zero]
                elif op == 'MatMulInteger':
                    # Emulate the observed Intel U8S8 kernel: saturate raw
                    # unsigned/signed adjacent pairs before zero-point correction.
                    weights = constants[node.input[1]].astype(np.int32)
                    zero_w = constants[node.input[3]].astype(np.int32)
                    if np.any(zero_w != 0) or weights.shape[0] % 2:
                        raise ValueError('frozen U8S8 contract changed')
                    k, width = weights.shape
                    partials = []
                    for begin in range(0, k, 128):
                        end = min(k, begin + 128)
                        even = mb.slice_by_index(x=fp(x[0]), begin=[0,0,begin], end=[0,0,end],
                                                 end_mask=[True,True,False], stride=[1,1,2])
                        odd = mb.slice_by_index(x=fp(x[0]), begin=[0,0,begin+1], end=[0,0,end],
                                                end_mask=[True,True,False], stride=[1,1,2])
                        even = mb.expand_dims(x=even, axes=[-1])
                        odd = mb.expand_dims(x=odd, axes=[-1])
                        we = weights[begin:end:2].astype(np.float32)[None,None,:,:]
                        wo = weights[begin+1:end:2].astype(np.float32)[None,None,:,:]
                        pair = mb.add(x=mb.mul(x=even,y=we), y=mb.mul(x=odd,y=wo))
                        saturated = mb.clip(x=pair, alpha=np.float32(-32768), beta=np.float32(32767))
                        integer = mb.cast(x=saturated,dtype='int32')
                        partials.append(mb.reduce_sum(x=integer, axes=[2], keep_dims=False))
                    total = partials[0]
                    for partial in partials[1:]:
                        total = mb.add(x=total,y=partial)
                    correction = mb.mul(x=mb.cast(x=x[2],dtype='int32'),
                                        y=weights.sum(axis=0).astype(np.int32))
                    y = mb.sub(x=total,y=correction,**kw)
                else:
                    raise NotImplementedError(op)
                if not isinstance(y, list):
                    y = [y]
                values.update(zip(node.output, y))
                converted.append({'index': index, 'op': op, 'name': node.name})
            except Exception:
                (OUT / 'lowering-failure.json').write_text(json.dumps({
                    'index': index, 'op': op, 'name': node.name, 'converted': len(converted),
                    'error': traceback.format_exc()}, indent=2))
                raise
        return mb.identity(x=val(model.graph.output[0].name), name='last_hidden_state')

    (OUT / 'lowering-summary.json').write_text(json.dumps({'nodes': len(converted),
        'constant_nodes': sum(n.op_type == 'Constant' for n in model.graph.node),
        'representation': 'pair saturation fp32 exact products + int32 reduce/correction',
        'input_dtype': 'int32', 'input_shape': [1, '1..512'], 'output': [1, 'sequence', 384],
        'precision': 'FLOAT32', 'pooling': 'external attention-mask mean + L2'}, indent=2))
    core = ct.convert(program, source='milinternal', convert_to='mlprogram',
                      minimum_deployment_target=ct.target.iOS16,
                      compute_precision=ct.precision.FLOAT32, compute_units=ct.ComputeUnit.CPU_ONLY,
                      inputs=[ct.TensorType(name=n, shape=(1, ct.RangeDim(1, 512, default=16)), dtype=np.int32)
                              for n in ['input_ids', 'attention_mask', 'token_type_ids']],
                      skip_model_load=True)
    core.save(str(OUT / 'e5-saturated-graph.mlpackage'))
    print('SAVED', OUT / 'e5-saturated-graph.mlpackage', flush=True)


if __name__ == '__main__':
    lower()
