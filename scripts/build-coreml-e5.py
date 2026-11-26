#!/usr/bin/env python3
"""Convert the fp32 e5 ONNX in the RAG bundle to the iOS Core ML model (spec §4.5, §10.3).

  harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt3/conversion-venv/bin/python -I scripts/build-coreml-e5.py

Variant "emb16" (chosen 2026-11-26): the 250k×384 word-embedding table is stored as fp16 and cast to
fp32 after the lookup; every other weight and all arithmetic stay fp32. The canonical RAG manifest is
left untouched; this writes build/app-assets/coreml/e5-emb16.mlpackage plus coreml-manifest.json that
links the derived files to the source hashes, tool versions and options.
Development tool only: coremltools is never an app dependency.
"""
import hashlib
import json
import pathlib
import shutil
import sys

import numpy as np
import onnx
import coremltools as ct
from onnx import helper, numpy_helper
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import get_new_symbol, types

REPO = pathlib.Path(__file__).resolve().parent.parent
BUNDLE = REPO / 'build' / 'app-assets' / 'rag'
OUT = REPO / 'build' / 'app-assets' / 'coreml'
NAME = 'e5-emb16'
EMB = 'embeddings.word_embeddings.weight'
MAX_TOKENS = 512
FP16_MAX = 65504.0


def sha256(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as handle:
        for block in iter(lambda: handle.read(1 << 20), b''):
            digest.update(block)
    return digest.hexdigest()


def constants(model):
    def array(x):
        x = np.asarray(x)
        if x.dtype == np.int64:
            x = x.astype(np.int32)
        # The additive attention-mask constant is float32 min; keep it finite in fp16 too.
        if x.dtype == np.float32:
            x = np.clip(x, -FP16_MAX, FP16_MAX).astype(np.float32)
        return x
    table = {x.name: array(numpy_helper.to_array(x)) for x in model.graph.initializer}
    for node in model.graph.node:
        if node.op_type == 'Constant':
            table[node.output[0]] = array(numpy_helper.to_array(helper.get_attribute_value(node.attribute[0])))
    return table


def lower(model, table):
    seq = get_new_symbol()

    @mb.program(input_specs=[mb.TensorSpec(shape=(1, seq), dtype=types.int32) for _ in range(3)],
                opset_version=ct.target.iOS16)
    def program(input_ids, attention_mask, token_type_ids):
        values = {'input_ids': input_ids, 'attention_mask': attention_mask, 'token_type_ids': token_type_ids}

        def val(name):
            if name not in values:
                data = table[name].astype(np.float16) if name == EMB else table[name]
                values[name] = mb.const(val=data)
            return values[name]

        def fp(x):
            return mb.cast(x=x, dtype='fp32') if x.dtype != types.fp32 else x

        for index, node in enumerate(model.graph.node):
            op = node.op_type
            if op == 'Constant':
                continue
            attrs = {a.name: helper.get_attribute_value(a) for a in node.attribute}
            x = [val(k) for k in node.input if k]
            kw = {'name': f'n{index}'}
            if op == 'Unsqueeze':
                y = mb.expand_dims(x=x[0], axes=attrs['axes'], **kw)
            elif op == 'Shape':
                y = mb.shape(x=x[0], **kw)
            elif op == 'Gather' and node.input[0] == EMB:
                y = mb.cast(x=mb.gather(x=x[0], indices=x[1], axis=attrs.get('axis', 0)), dtype='fp32', **kw)
            elif op == 'Gather':
                y = mb.gather(x=x[0], indices=x[1], axis=attrs.get('axis', 0), **kw)
            elif op == 'Cast':
                y = mb.cast(x=x[0], dtype={1: 'fp32', 6: 'int32', 7: 'int32'}[attrs['to']], **kw)
            elif op in ('Add', 'Sub', 'Mul', 'Div', 'Pow'):
                left, right = x
                if left.dtype != right.dtype:
                    left, right = fp(left), fp(right)
                y = {'Add': mb.add, 'Sub': mb.sub, 'Mul': mb.mul, 'Div': mb.real_div, 'Pow': mb.pow}[op](
                    x=left, y=right, **kw)
            elif op == 'Slice':
                if len(x) != 5 or x[0].rank != 2:
                    raise ValueError('unexpected position-id Slice signature')
                length = mb.expand_dims(x=mb.gather(x=mb.shape(x=x[0]), indices=np.int32(0), axis=0), axes=[0])
                y = mb.slice_by_index(x=x[0], begin=np.zeros(2, np.int32), end=mb.concat(values=[length, x[2]], axis=0),
                                      **kw)
            elif op == 'ReduceMean':
                y = mb.reduce_mean(x=x[0], axes=attrs['axes'], keep_dims=bool(attrs.get('keepdims', 1)), **kw)
            elif op == 'Sqrt':
                y = mb.sqrt(x=x[0], **kw)
            elif op == 'Erf':
                y = mb.erf(x=x[0], **kw)
            elif op == 'Concat':
                y = mb.concat(values=x, axis=attrs['axis'], **kw)
            elif op == 'Reshape':
                y = mb.reshape(x=x[0], shape=x[1], **kw)
            elif op == 'Transpose':
                y = mb.transpose(x=x[0], perm=attrs['perm'], **kw)
            elif op == 'Softmax':
                y = mb.softmax(x=x[0], axis=attrs.get('axis', -1), **kw)
            elif op == 'MatMul':
                y = mb.matmul(x=x[0], y=x[1], **kw)
            else:
                raise NotImplementedError(op)
            values[node.output[0]] = y
        return mb.identity(x=val(model.graph.output[0].name), name='last_hidden_state')

    return program


def main():
    manifest = json.loads((BUNDLE / 'manifest.json').read_text(encoding='utf-8'))
    source = BUNDLE / manifest['files']['model']
    if sha256(source) != manifest['sha256']['model']:
        print('원본 모델 해시가 manifest와 다릅니다.')
        return 1
    model = onnx.load(str(source))
    table = constants(model)
    if EMB not in table:
        print(f'{EMB} 가 원본 그래프에 없습니다.')
        return 1
    core = ct.convert(lower(model, table), source='milinternal', convert_to='mlprogram',
                      minimum_deployment_target=ct.target.iOS16, compute_precision=ct.precision.FLOAT32,
                      inputs=[ct.TensorType(name=n, shape=(1, ct.RangeDim(1, MAX_TOKENS, default=16)), dtype=np.int32)
                              for n in ('input_ids', 'attention_mask', 'token_type_ids')],
                      outputs=[ct.TensorType(name='last_hidden_state', dtype=np.float32)], skip_model_load=True)
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)
    package = OUT / f'{NAME}.mlpackage'
    core.save(str(package))
    files = sorted(p for p in package.rglob('*') if p.is_file())
    derived = {
        'format': 'carefull-coreml/1',
        'name': NAME,
        'source': {'file': manifest['files']['model'], 'sha256': manifest['sha256']['model'],
                   'rag_manifest_sha256': sha256(BUNDLE / 'manifest.json')},
        'tools': {'coremltools': ct.__version__, 'onnx': onnx.__version__, 'numpy': np.__version__,
                  'python': sys.version.split()[0]},
        'options': {'format': 'mlprogram', 'minimum_deployment_target': 'iOS16', 'compute_precision': 'FLOAT32',
                    'word_embedding_storage': 'float16', 'mask_constant_clip': FP16_MAX, 'max_tokens': MAX_TOKENS},
        'io': {'inputs': {'input_ids': 'int32 [1, 1..512]', 'attention_mask': 'int32 [1, 1..512]',
                          'token_type_ids': 'int32 [1, 1..512], all 0'},
               'output': 'last_hidden_state float32 [1, n, 384]',
               'pooling': 'attention-mask mean then L2, done by the caller'},
        'files': [{'path': str(p.relative_to(OUT)), 'bytes': p.stat().st_size, 'sha256': sha256(p)} for p in files],
    }
    (OUT / 'coreml-manifest.json').write_text(json.dumps(derived, indent=1) + '\n', encoding='utf-8')
    print(f'{package}: {sum(f["bytes"] for f in derived["files"]) / 1e6:.1f} MB')
    return 0


if __name__ == '__main__':
    sys.exit(main())
