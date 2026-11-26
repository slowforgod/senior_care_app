# Scratch probe: does the §4.4 gate hold between two ORT configs of the SAME model on the SAME CPU?
import json,sys,time
from pathlib import Path
import numpy as np,onnxruntime as ort
R=Path.home()/'Desktop/harness/carefull';sys.path.insert(0,str(R/'scripts'))
from content_ingest import dense,scope
from tokenizers import Tokenizer
B=R/'build/app-assets/rag';g=json.loads((R/'build/app-assets/rag-golden.json').read_text())
chunks=[json.loads(s) for s in (B/'kdca_chunks.jsonl').read_text().splitlines()];ids=[c['chunk_id'] for c in chunks];docs=[c['doc_id'] for c in chunks]
topics=scope.load(B/'kdca-topics.json');bm=json.loads((B/'kdca_bm25.json').read_text())
tok=Tokenizer.from_file(str(B/'tokenizer.json'));tok.enable_truncation(512);tok.enable_padding()
def sess(path,level):
 o=ort.SessionOptions();o.graph_optimization_level=level;return ort.InferenceSession(str(path),o,providers=['CPUExecutionProvider'])
def run(s,idl,mask):
 idl=np.array(idl,dtype=np.int64);mask=np.array(mask,dtype=np.int64)
 h=s.run(None,{'input_ids':idl,'attention_mask':mask,'token_type_ids':np.zeros_like(idl)})[0];w=mask[...,None].astype(np.float32)
 p=(h*w).sum(1)/np.clip(w.sum(1),1e-9,None);return (p/np.linalg.norm(p,axis=1,keepdims=True)).astype(np.float32)
def texts():
 out=[]
 for c in chunks:
  from content_ingest import bm25 as _b;t=_b.indexed_text(c)
  out.append('passage: '+t)
 return out
def config(path,level,docs_too):
 s=sess(path,level);M=None
 if docs_too:
  T=texts();rows=[]
  for i in range(0,len(T),16):
   e=tok.encode_batch(T[i:i+16]);rows.append(run(s,[x.ids for x in e],[x.attention_mask for x in e]))
  M=np.vstack(rows)
 Q=np.vstack([run(s,[it['token_ids']],[[1]*len(it['token_ids'])]) for it in g['items']]);return M,Q
def gate(Mref,Qref,M,Q,label):
 res=dict(cos=0,e5=0,top=0,all=0,n=len(g['items']));mins=1
 for k,it in enumerate(g['items']):
  f=scope.doc_filter(topics,it['user_conditions'],it['question'])
  ra=dense.search(Mref,ids,docs,Qref[k],k=50,doc_filter=f);rb=dense.search(M,ids,docs,Q[k],k=50,doc_filter=f)
  ta=dense.fuse([it['bm25'],ra],k=3,c=60);tb=dense.fuse([it['bm25'],rb],k=3,c=60)
  c=float(Qref[k]@Q[k]);mins=min(mins,c)
  def ok(a,b):d=dict(a);return [x[0] for x in a]==[x[0] for x in b] and max(abs(s-d[i]) for i,s in b)<=.001
  e=ok(ra,rb);t=ok(ta,tb);res['cos']+=c>=.999;res['e5']+=e;res['top']+=t;res['all']+=(c>=.999 and e and t)
 res['min_cos']=mins;print(label,res,flush=True);return res
out={}
I8=B/'model_int8_pc.onnx';F32=R/'build/models/multilingual-e5-small/model.onnx'
gold_Q=np.array([it['query_vector'] for it in g['items']],dtype=np.float32);gold_M=np.fromfile(B/'kdca_e5.f32',dtype='<f4').reshape(324,384)
L=ort.GraphOptimizationLevel
for lvl in ['ORT_DISABLE_ALL','ORT_ENABLE_BASIC']:
 _,Q=config(I8,getattr(L,lvl),False);out['int8_'+lvl+'_vs_golden']=gate(gold_M,gold_Q,gold_M,Q,'int8 '+lvl+' vs golden (same doc matrix)')
Ma,Qa=config(F32,L.ORT_ENABLE_ALL,True);Mb,Qb=config(F32,L.ORT_DISABLE_ALL,True)
out['fp32_disable_vs_fp32_all']=gate(Ma,Qa,Mb,Qb,'fp32 DISABLE vs fp32 ALL (own doc matrices)')
out['fp32_all_vs_int8_golden']=gate(gold_M,gold_Q,Ma,Qa,'fp32 ALL vs int8 golden')
Path(sys.argv[1]).write_text(json.dumps(out,indent=2))
