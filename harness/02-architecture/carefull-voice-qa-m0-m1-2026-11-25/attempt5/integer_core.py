import numpy as np
from coremltools.converters.mil import Builder as mb

def saturated_matmul(a,weights,zero_a,name=None,kblock=128,wblock=128):
 weights=weights.astype(np.int32);k,width=weights.shape;outputs=[]
 if k%2:raise ValueError('odd frozen K')
 for col in range(0,width,wblock):
  stop=min(width,col+wblock);total=None
  for begin in range(0,k,kblock):
   end=min(k,begin+kblock)
   even=mb.slice_by_index(x=a,begin=[0,0,begin],end=[0,0,end],end_mask=[True,True,False],stride=[1,1,2]);odd=mb.slice_by_index(x=a,begin=[0,0,begin+1],end=[0,0,end],end_mask=[True,True,False],stride=[1,1,2])
   even=mb.expand_dims(x=even,axes=[-1]);odd=mb.expand_dims(x=odd,axes=[-1]);we=weights[begin:end:2,col:stop].astype(np.float32)[None,None,:,:];wo=weights[begin+1:end:2,col:stop].astype(np.float32)[None,None,:,:]
   pair=mb.add(x=mb.mul(x=even,y=we),y=mb.mul(x=odd,y=wo));sat=mb.clip(x=pair,alpha=np.float32(-32768),beta=np.float32(32767));part=mb.reduce_sum(x=mb.cast(x=sat,dtype='int32'),axes=[2],keep_dims=False);total=part if total is None else mb.add(x=total,y=part)
  correction=mb.mul(x=mb.cast(x=zero_a,dtype='int32'),y=weights[:,col:stop].sum(0).astype(np.int32));outputs.append(mb.sub(x=total,y=correction))
 return mb.concat(values=outputs,axis=-1,name=name) if len(outputs)>1 else mb.identity(x=outputs[0],name=name)
