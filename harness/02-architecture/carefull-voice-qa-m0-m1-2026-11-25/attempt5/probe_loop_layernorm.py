import json,time
from pathlib import Path
import numpy as np,onnx,coremltools as ct
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types,get_new_symbol
O=Path(__file__).resolve().parent
@mb.program(input_specs=[mb.TensorSpec(shape=(1,get_new_symbol(),384)),mb.TensorSpec(shape=(384,)),mb.TensorSpec(shape=(384,))],opset_version=ct.target.iOS16)
def p(x,gamma,beta):
 first=mb.gather(x=x,indices=np.int32(0),axis=-1)
 def cond(i,total,squares):return mb.less(x=i,y=np.int32(384))
 def body(i,total,squares):
  q=mb.gather(x=x,indices=i,axis=-1)
  return mb.add(x=i,y=np.int32(1)),mb.add(x=total,y=q),mb.add(x=squares,y=mb.mul(x=q,y=q))
 _,total,squares=mb.while_loop(_cond=cond,_body=body,loop_vars=(mb.const(val=np.int32(1)),first,mb.mul(x=first,y=first)))
 total=mb.expand_dims(x=total,axes=[-1]);squares=mb.expand_dims(x=squares,axes=[-1])
 mu=mb.real_div(x=total,y=np.float32(384));sq=mb.real_div(x=squares,y=np.float32(384));variance=mb.sub(x=sq,y=mb.mul(x=mu,y=mu));std=mb.sqrt(x=mb.add(x=variance,y=np.float32(1e-12)))
 z=mb.real_div(x=mb.sub(x=x,y=mu),y=std)
 return mb.add(x=mb.mul(x=z,y=gamma),y=beta,name='y')
pipeline=ct.PassPipeline.DEFAULT;pipeline.remove_passes(['common::divide_to_multiply'])
begin=time.monotonic();model=ct.convert(p,source='milinternal',minimum_deployment_target=ct.target.iOS16,compute_precision=ct.precision.FLOAT32,compute_units=ct.ComputeUnit.CPU_ONLY,inputs=[ct.TensorType(name='x',shape=(1,ct.RangeDim(1,512,default=12),384)),ct.TensorType(name='gamma',shape=(384,)),ct.TensorType(name='beta',shape=(384,))],pass_pipeline=pipeline,skip_model_load=True);model.save(str(O/'loop-layernorm.mlpackage'))
print('SAVED loop-layernorm')
