"""Replay the bounded kernel diagnostic from stored source weights (not a gate)."""
from pathlib import Path
import json
import numpy as np
import onnx
import onnxruntime as ort
from onnx import helper, numpy_helper, TensorProto

OUT=Path(__file__).resolve().parent
ROOT=OUT.parents[3]
original=onnx.load(str(ROOT/'build/app-assets/rag/model_int8_pc.onnx'))
node=next(n for n in original.graph.node if n.op_type=='MatMulInteger')
initializers={x.name:x for x in original.graph.initializer}
w=numpy_helper.to_array(initializers[node.input[1]])
wz=numpy_helper.to_array(initializers[node.input[3]])
a=np.random.default_rng(314159).integers(0,256,(1,4,w.shape[0]),dtype=np.uint8)
graph=helper.make_graph([helper.make_node('MatMulInteger',['a','w','az','wz'],['y'])],
    'integer-kernel-diagnostic',
    [helper.make_tensor_value_info('a',TensorProto.UINT8,list(a.shape))],
    [helper.make_tensor_value_info('y',TensorProto.INT32,[1,4,w.shape[1]])],
    [numpy_helper.from_array(w,'w'),numpy_helper.from_array(np.array(0,dtype=np.uint8),'az'),
     numpy_helper.from_array(wz,'wz')])
model=helper.make_model(graph,opset_imports=[helper.make_opsetid('',11)])
model.ir_version=original.ir_version
path=OUT/'diagnostic-matmul-kernel.onnx'
onnx.save(model,str(path))
options=ort.SessionOptions();options.intra_op_num_threads=2
session=ort.InferenceSession(str(path),options,providers=['CPUExecutionProvider'])
actual=session.run(None,{'a':a})[0]
aa=a.astype(np.int32);ww=w.astype(np.int32)
exact=aa@ww
saturated=np.zeros_like(exact)
for k in range(0,w.shape[0],2):
    saturated+=np.clip(aa[:,:,k,None]*ww[None,None,k,:]+
                       aa[:,:,k+1,None]*ww[None,None,k+1,:],-32768,32767)
report={'kind':'bounded one-matrix kernel replay, not product verification',
        'elements':actual.size,'seed':314159,
        'ort_vs_int32_math_different':int(np.count_nonzero(actual!=exact)),
        'ort_vs_int32_math_max_abs':int(np.max(np.abs(actual-exact))),
        'ort_vs_pair_saturating_math_different':int(np.count_nonzero(actual!=saturated))}
(OUT/'integer-kernel-replay.json').write_text(json.dumps(report,indent=2)+'\n')
print(json.dumps(report,indent=2))
