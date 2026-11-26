import json,time
from pathlib import Path
import numpy as np,onnx,coremltools as ct
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types,get_new_symbol
O=Path(__file__).resolve().parent
@mb.program(input_specs=[mb.TensorSpec(shape=(1,get_new_symbol(),384)),mb.TensorSpec(shape=(384,)),mb.TensorSpec(shape=(384,))],opset_version=ct.target.iOS16)
def p(x,gamma,beta):
 parts=mb.split(x=x,num_splits=384,axis=-1);total=parts[0];squares=mb.mul(x=parts[0],y=parts[0])
 for q in parts[1:]:
  total=mb.add(x=total,y=q);squares=mb.add(x=squares,y=mb.mul(x=q,y=q))
 mu=mb.real_div(x=total,y=np.float32(384));sq=mb.real_div(x=squares,y=np.float32(384));variance=mb.sub(x=sq,y=mb.mul(x=mu,y=mu));std=mb.sqrt(x=mb.add(x=variance,y=np.float32(1e-12)))
 z=mb.real_div(x=mb.sub(x=x,y=mu),y=std)
 return mb.add(x=mb.mul(x=z,y=gamma),y=beta,name='y')
pipeline=ct.PassPipeline.DEFAULT;pipeline.remove_passes(['common::divide_to_multiply'])
begin=time.monotonic();model=ct.convert(p,source='milinternal',minimum_deployment_target=ct.target.iOS16,compute_precision=ct.precision.FLOAT32,compute_units=ct.ComputeUnit.CPU_ONLY,inputs=[ct.TensorType(name='x',shape=(1,ct.RangeDim(1,512,default=12),384)),ct.TensorType(name='gamma',shape=(384,)),ct.TensorType(name='beta',shape=(384,))],pass_pipeline=pipeline);model.save(str(O/'sequential-layernorm.mlpackage'))
m=onnx.load(str(O.parent/'attempt4/resume1/diagnostic-optimized-extended.onnx'));norms=[n for n in m.graph.node if n.op_type=='LayerNormalization'];w={a.name:onnx.numpy_helper.to_array(a) for a in m.graph.initializer};data=np.load(O/'B01-fused-intermediates.npz');rows=[]
for j,n in enumerate(norms):
 x=data[f'x{j}'];y=data[f'y{j}'];a=model.predict({'x':x,'gamma':w[n.input[1]],'beta':w[n.input[2]]})['y'];rows.append({'layer':j,'max_abs':float(np.max(np.abs(a-y))),'different':int(np.count_nonzero(a!=y))})
report={'kind':'host CoreML cheap operator differential, not Simulator acceptance','rows':rows,'seconds':time.monotonic()-begin};(O/'coreml-layernorm-diagnostic.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
