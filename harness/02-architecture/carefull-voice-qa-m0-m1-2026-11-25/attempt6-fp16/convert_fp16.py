"""attempt6: lower the fp32 e5 ONNX (build/models/multilingual-e5-small/model.onnx) to Core ML, fp16 compute/weights."""
import sys,json
from pathlib import Path
import numpy as np,onnx,coremltools as ct
from onnx import numpy_helper,helper
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types,get_new_symbol
O=Path(__file__).resolve().parent;R=O.parents[3];SRC=R/'build/models/multilingual-e5-small/model.onnx'
PREC=sys.argv[1] if len(sys.argv)>1 else 'fp16'
def arr(x):
 x=np.asarray(x)
 if x.dtype==np.int64:x=x.astype(np.int32)
 if x.dtype==np.float32 and PREC=='fp16':x=np.clip(x,-65504,65504).astype(np.float32)  # float-min mask constant would become -inf -> 0*-inf=NaN
 return x
m=onnx.load(str(SRC));C={x.name:arr(numpy_helper.to_array(x)) for x in m.graph.initializer}
for n in m.graph.node:
 if n.op_type=='Constant':C[n.output[0]]=arr(numpy_helper.to_array(helper.get_attribute_value(n.attribute[0])))
EMB='embeddings.word_embeddings.weight';assert EMB in C
seq=get_new_symbol()
@mb.program(input_specs=[mb.TensorSpec(shape=(1,seq),dtype=types.int32) for _ in range(3)],opset_version=ct.target.iOS16)
def prog(input_ids,attention_mask,token_type_ids):
 V=dict(input_ids=input_ids,attention_mask=attention_mask,token_type_ids=token_type_ids)
 def val(k):
  if k not in V:
   if k==EMB and PREC=='emb16':V[k]=mb.const(val=C[k].astype(np.float16),name='word_emb_fp16')
   elif k==EMB and PREC=='emb8':
    w=C[k];sc=(np.abs(w).max(1,keepdims=True)/127).astype(np.float32);sc[sc==0]=1;q=np.clip(np.round(w/sc),-127,127).astype(np.int8)
    V[k]=mb.constexpr_affine_dequantize(quantized_data=q,zero_point=np.int8(0),scale=sc[:,0],axis=0,name='word_emb_int8')
   else:V[k]=mb.const(val=C[k])
  return V[k]
 def fp(x):return mb.cast(x=x,dtype='fp32') if x.dtype!=types.fp32 else x
 for i,n in enumerate(m.graph.node):
  op=n.op_type
  if op=='Constant':continue
  a={t.name:helper.get_attribute_value(t) for t in n.attribute};x=[val(k) for k in n.input if k];kw={'name':'n%d'%i}
  if op=='Unsqueeze':y=mb.expand_dims(x=x[0],axes=a['axes'],**kw)
  elif op=='Shape':y=mb.shape(x=x[0],**kw)
  elif op=='Gather':
   y=mb.gather(x=x[0],indices=x[1],axis=a.get('axis',0),**({} if n.input[0]==EMB and PREC=='emb16' else kw))
   if n.input[0]==EMB and PREC=='emb16':y=mb.cast(x=y,dtype='fp32',**kw)
  elif op=='Cast':y=mb.cast(x=x[0],dtype={1:'fp32',7:'int32',6:'int32'}[a['to']],**kw)
  elif op in('Add','Sub','Mul','Div','Pow'):
   l,r=x
   if l.dtype!=r.dtype:l,r=fp(l),fp(r)
   y={'Add':mb.add,'Sub':mb.sub,'Mul':mb.mul,'Div':mb.real_div,'Pow':mb.pow}[op](x=l,y=r,**kw)
  elif op=='Slice':
   end=mb.concat(values=[mb.expand_dims(x=mb.gather(x=mb.shape(x=x[0]),indices=np.int32(0),axis=0),axes=[0]),x[2]],axis=0)
   y=mb.slice_by_index(x=x[0],begin=np.zeros(2,np.int32),end=end,**kw)
  elif op=='ReduceMean':y=mb.reduce_mean(x=x[0],axes=a['axes'],keep_dims=bool(a.get('keepdims',1)),**kw)
  elif op=='Sqrt':y=mb.sqrt(x=x[0],**kw)
  elif op=='Erf':y=mb.erf(x=x[0],**kw)
  elif op=='Concat':y=mb.concat(values=x,axis=a['axis'],**kw)
  elif op=='Reshape':y=mb.reshape(x=x[0],shape=x[1],**kw)
  elif op=='Transpose':y=mb.transpose(x=x[0],perm=a['perm'],**kw)
  elif op=='Softmax':y=mb.softmax(x=x[0],axis=a.get('axis',-1),**kw)
  elif op=='MatMul':y=mb.matmul(x=x[0],y=x[1],**kw)
  else:raise NotImplementedError(op)
  V[n.output[0]]=y
 return mb.identity(x=val(m.graph.output[0].name),name='last_hidden_state')
model=ct.convert(prog,source='milinternal',convert_to='mlprogram',minimum_deployment_target=ct.target.iOS16,
 compute_precision=ct.precision.FLOAT16 if PREC=='fp16' else ct.precision.FLOAT32,
 inputs=[ct.TensorType(name=k,shape=(1,ct.RangeDim(1,512,default=16)),dtype=np.int32) for k in['input_ids','attention_mask','token_type_ids']],
 outputs=[ct.TensorType(name='last_hidden_state',dtype=np.float32)],skip_model_load=True)
out=O/f'e5-{PREC}.mlpackage';model.save(str(out));print('SAVED',out)
