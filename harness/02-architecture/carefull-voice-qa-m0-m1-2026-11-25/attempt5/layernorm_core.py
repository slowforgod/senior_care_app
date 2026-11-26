import numpy as np
from coremltools.converters.mil import Builder as mb

def sequential_layernorm(x,gamma,beta,epsilon,name=None):
 first=mb.gather(x=x,indices=np.int32(0),axis=-1)
 def cond(i,total,squares):return mb.less(x=i,y=np.int32(384))
 def body(i,total,squares):
  q=mb.gather(x=x,indices=i,axis=-1)
  return mb.add(x=i,y=np.int32(1)),mb.add(x=total,y=q),mb.add(x=squares,y=mb.mul(x=q,y=q))
 _,total,squares=mb.while_loop(_cond=cond,_body=body,loop_vars=(mb.const(val=np.int32(1)),first,mb.mul(x=first,y=first)))
 total=mb.expand_dims(x=total,axes=[-1]);squares=mb.expand_dims(x=squares,axes=[-1]);mu=mb.real_div(x=total,y=np.float32(384));sq=mb.real_div(x=squares,y=np.float32(384));variance=mb.sub(x=sq,y=mb.mul(x=mu,y=mu));std=mb.sqrt(x=mb.add(x=variance,y=np.float32(epsilon)));normalized=mb.real_div(x=mb.sub(x=x,y=mu),y=std)
 return mb.add(x=mb.mul(x=normalized,y=gamma),y=beta,name=name)
