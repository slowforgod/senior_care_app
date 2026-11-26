"""attempt6: fp32 ORT reference (new, kept here; bundle/golden untouched) vs Core ML fp16 query vectors, §4.4 gate."""
import json,sys,time
from pathlib import Path
import numpy as np
O=Path(__file__).resolve().parent;R=O.parents[3];sys.path.insert(0,str(R/'scripts'))
from content_ingest import dense,scope,bm25 as B25
B=R/'build/app-assets/rag';g=json.loads((R/'build/app-assets/rag-golden.json').read_text());items=g['items']
chunks=[json.loads(s) for s in (B/'kdca_chunks.jsonl').read_text().splitlines()];ids=[c['chunk_id'] for c in chunks];docs=[c['doc_id'] for c in chunks];topics=scope.load(B/'kdca-topics.json')
mode=sys.argv[1]
if mode=='ref':  # run with product .venv (onnxruntime)
 import onnxruntime as ort;from tokenizers import Tokenizer
 s=ort.InferenceSession(str(R/'build/models/multilingual-e5-small/model.onnx'),providers=['CPUExecutionProvider']);tok=Tokenizer.from_file(str(B/'tokenizer.json'));tok.enable_truncation(512);tok.enable_padding()
 def run(i,mk):
  i=np.array(i,dtype=np.int64);mk=np.array(mk,dtype=np.int64);h=s.run(None,{'input_ids':i,'attention_mask':mk,'token_type_ids':np.zeros_like(i)})[0];w=mk[...,None].astype(np.float32);p=(h*w).sum(1)/np.clip(w.sum(1),1e-9,None);return (p/np.linalg.norm(p,axis=1,keepdims=True)).astype(np.float32)
 T=['passage: '+B25.indexed_text(c) for c in chunks];rows=[]
 for k in range(0,len(T),16):e=tok.encode_batch(T[k:k+16]);rows.append(run([x.ids for x in e],[x.attention_mask for x in e]))
 np.save(O/'fp32-ref-docs.npy',np.vstack(rows));np.save(O/'fp32-ref-queries.npy',np.vstack([run([it['token_ids']],[[1]*len(it['token_ids'])]) for it in items]))
 L=max(len(e.ids) for e in tok.encode_batch(T));print('ref saved; longest passage tokens',L);raise SystemExit
import coremltools as ct
M=np.load(O/'fp32-ref-docs.npy');Qr=np.load(O/'fp32-ref-queries.npy')
units={'cpu':ct.ComputeUnit.CPU_ONLY,'all':ct.ComputeUnit.ALL}[sys.argv[2]];name=sys.argv[3] if len(sys.argv)>3 else 'e5-fp16.mlpackage'
t=time.monotonic();model=ct.models.MLModel(str(O/name),compute_units=units);load=time.monotonic()-t
def emb(i,mk):
 i=np.array([i],dtype=np.int32);mk=np.array([mk],dtype=np.int32);h=model.predict({'input_ids':i,'attention_mask':mk,'token_type_ids':np.zeros_like(i)})['last_hidden_state'].astype(np.float32)
 assert h.shape==(1,i.shape[1],384) and np.isfinite(h).all(),('boundary',h.shape)
 w=mk[...,None].astype(np.float32);p=(h*w).sum(1)/w.sum(1);return (p/np.linalg.norm(p))[0]
rows=[];times=[];emb(items[0]['token_ids'],[1]*len(items[0]['token_ids']))
def strict(a,b):d=dict(a);return [x[0] for x in a]==[x[0] for x in b] and all(i in d and abs(s-d[i])<=.001 for i,s in b)
def tie(a,b):  # same order except swaps among entries whose reference scores differ <=1e-3
 d=dict(a)
 if [x[0] for x in a]==[x[0] for x in b]:return strict(a,b)
 return all(abs(d.get(bi,-9)-sa)<=.001 and abs(s-d.get(bi,-9))<=.001 for (ai,sa),(bi,s) in zip(a,b))
for k,it in enumerate(items):
 t=time.monotonic();v=emb(it['token_ids'],[1]*len(it['token_ids']));times.append(time.monotonic()-t)
 f=scope.doc_filter(topics,it['user_conditions'],it['question']);ra=dense.search(M,ids,docs,Qr[k],k=50,doc_filter=f);rb=dense.search(M,ids,docs,v,k=50,doc_filter=f)
 ta=dense.fuse([it['bm25'],ra],k=3,c=60);tb=dense.fuse([it['bm25'],rb],k=3,c=60);c=float(v@Qr[k])
 rows.append(dict(key=it['set']+'/'+it['id'],cos=c,e5=strict(ra,rb),e5_tie=tie(ra,rb),top=strict(ta,tb),top_tie=tie(ta,tb)))
for r in rows:r['pass']=r['cos']>=.999 and r['e5'] and r['top'];r['pass_tie']=r['cos']>=.999 and r['e5_tie'] and r['top_tie']
shape={}
for L in(1,512):
 t=time.monotonic();v=emb([0]+[6]*(L-2)+[2] if L>1 else [0],[1]*L);shape[L]=dict(seconds=time.monotonic()-t,finite=True)
pad=items[0]['token_ids'];v1=emb(pad,[1]*len(pad));v2=emb(pad+[1]*20,[1]*len(pad)+[0]*20);shape['padded_cos_vs_unpadded']=float(v1@v2)
S={k:sum(r[k] for r in rows) for k in['pass','pass_tie','e5','e5_tie','top','top_tie']};S['cos']=sum(r['cos']>=.999 for r in rows);S['min_cos']=min(r['cos'] for r in rows)
rep=dict(model=name,units=sys.argv[2],load_s=load,median_query_s=float(np.median(times)),max_query_s=max(times),n=len(rows),summary=S,shape=shape,failed=[r for r in rows if not r['pass']])
(O/f'eval-{name.split(".")[0]}-{sys.argv[2]}.json').write_text(json.dumps(rep,indent=2));print(json.dumps({k:v for k,v in rep.items() if k!='failed'},indent=1));print('failed',[(r['key'],round(r['cos'],5),r['e5'],r['e5_tie'],r['top']) for r in rep['failed']])
