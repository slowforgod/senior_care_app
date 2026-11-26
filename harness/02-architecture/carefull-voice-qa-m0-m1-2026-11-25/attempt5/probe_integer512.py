import json,time
from pathlib import Path
import numpy as np,onnx,onnxruntime as ort,coremltools as ct
from onnx import helper,numpy_helper,TensorProto
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types,get_new_symbol
from integer_core import saturated_matmul
O=Path(__file__).resolve().parent;R=O.parents[3];m=onnx.load(str(R/'build/app-assets/rag/model_int8_pc.onnx'));init={x.name:numpy_helper.to_array(x) for x in m.graph.initializer};node=next(n for n in m.graph.node if n.op_type=='MatMulInteger' and init[n.input[1]].shape==(384,1536));w=init[node.input[1]]
@mb.program(input_specs=[mb.TensorSpec(shape=(1,get_new_symbol(),384)),mb.TensorSpec(shape=(1,),dtype=types.int32)],opset_version=ct.target.iOS16)
def p(a,az):return saturated_matmul(a,w,az,name='y')
model=ct.convert(p,source='milinternal',minimum_deployment_target=ct.target.iOS16,compute_precision=ct.precision.FLOAT32,compute_units=ct.ComputeUnit.CPU_ONLY,inputs=[ct.TensorType(name='a',shape=(1,ct.RangeDim(1,512,default=12),384)),ct.TensorType(name='az',shape=(1,),dtype=np.int32)],skip_model_load=True);model.save(str(O/'integer512.mlpackage'))
g=helper.make_graph([helper.make_node('MatMulInteger',['a','w','az','wz'],['y'])],'bounded-integer512',[helper.make_tensor_value_info('a',TensorProto.UINT8,[1,None,384])],[helper.make_tensor_value_info('y',TensorProto.INT32,[1,None,1536])],[numpy_helper.from_array(w,'w'),numpy_helper.from_array(np.array(123,dtype=np.uint8),'az'),numpy_helper.from_array(np.array(0,dtype=np.int8),'wz')]);tiny=helper.make_model(g,opset_imports=[helper.make_opsetid('',11)]);tiny.ir_version=m.ir_version;onnx.save(tiny,str(O/'integer512.onnx'))
print('SAVED integer512')
