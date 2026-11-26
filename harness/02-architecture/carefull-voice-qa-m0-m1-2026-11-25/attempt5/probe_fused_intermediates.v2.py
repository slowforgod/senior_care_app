import json
from pathlib import Path
import numpy as np,onnx,onnxruntime as ort
from onnx import helper,TensorProto,numpy_helper
O=Path(__file__).resolve().parent;R=O.parents[3];P=O.parent/'attempt4/resume1'
m=onnx.load(str(P/'diagnostic-optimized-extended.onnx'));weights={x.name:numpy_helper.to_array(x) for x in m.graph.initializer};norms=[n for n in m.graph.node if n.op_type=='LayerNormalization'];fmm=[n for n in m.graph.node if n.op_type=='FusedMatMul'];names=list(dict.fromkeys(x for n in norms for x in [n.input[0],n.output[0]]))+[fmm[0].input[0],fmm[0].input[1],fmm[0].output[0]]
for name in names:m.graph.output.append(helper.make_tensor_value_info(name,TensorProto.FLOAT,None))
op=ort.SessionOptions();op.intra_op_num_threads=2;op.inter_op_num_threads=1;op.graph_optimization_level=ort.GraphOptimizationLevel.ORT_DISABLE_ALL;s=ort.InferenceSession(m.SerializeToString(),op,providers=['CPUExecutionProvider']);g=json.loads((R/'build/app-assets/rag-golden.json').read_text());rows=[]
for item in g['items'][:12]:
 ids=np.array([item['token_ids']],dtype=np.int64);outs=dict(zip(names,s.run(names,{'input_ids':ids,'attention_mask':np.ones_like(ids),'token_type_ids':np.zeros_like(ids)})))
 for j,n in enumerate(norms):
  x=outs[n.input[0]];y=outs[n.output[0]];gamma=weights[n.input[1]];beta=weights[n.input[2]];attrs={a.name:helper.get_attribute_value(a) for a in n.attribute};eps=attrs.get('epsilon',1e-5);tests={}
  for precision in [np.float32,np.float64]:
   a=x.astype(precision);mu=a.mean(-1,keepdims=True);vcenter=((a-mu)**2).mean(-1,keepdims=True);vmoment=(a*a).mean(-1,keepdims=True)-mu*mu
   for vn,v in [('center',vcenter),('moment',vmoment)]:
    z=((a-mu)/np.sqrt(v+precision(eps))).astype(np.float32)*gamma+beta;tests[precision.__name__+'_'+vn]={'max_abs':float(np.max(np.abs(z-y))),'different':int(np.count_nonzero(z!=y))}
  mu=np.zeros(x.shape[:-1]+(1,),dtype=np.float32);sq=np.zeros_like(mu)
  for k in range(384):mu+=x[...,k:k+1];sq+=x[...,k:k+1]*x[...,k:k+1]
  mu/=np.float32(384);sq/=np.float32(384);z=(x-mu)/np.sqrt(sq-mu*mu+np.float32(eps))*gamma+beta
  tests['sequential_fp32_moment']={'max_abs':float(np.max(np.abs(z-y))),'different':int(np.count_nonzero(z!=y))}
  rows.append({'key':item['set']+'/'+item['id'],'layer':j,'epsilon':eps,'tests':tests})
 if item is g['items'][0]:
  np.savez(O/'B01-fused-intermediates.npz',**{f'x{j}':outs[n.input[0]] for j,n in enumerate(norms)},**{f'y{j}':outs[n.output[0]] for j,n in enumerate(norms)},fmm_a=outs[fmm[0].input[0]],fmm_b=outs[fmm[0].input[1]],fmm_y=outs[fmm[0].output[0]])
report={'kind':'bounded exact frozen optimized-op intermediate differential; not baseline regeneration','queries':12,'layers':len(norms),'rows':rows};(O/'fused-intermediate-diagnostic.v2.json').write_text(json.dumps(report,indent=2));print('rows',len(rows))
for name in rows[0]['tests']:
 r=[x['tests'][name] for x in rows];print(name,'max',max(x['max_abs'] for x in r),'different',sum(x['different'] for x in r))
print('first',rows[0])
