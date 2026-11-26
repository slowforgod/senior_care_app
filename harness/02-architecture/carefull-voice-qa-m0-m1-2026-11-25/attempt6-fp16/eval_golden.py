"""§4.4 gate: Core ML query vectors (host, or vectors file from Simulator) vs the regenerated fp32 golden."""
import json,sys,time
from pathlib import Path
import numpy as np
O=Path(__file__).resolve().parent;R=O.parents[3];sys.path.insert(0,str(R/'scripts'))
from content_ingest import dense,scope
B=R/'build/app-assets/rag';g=json.loads((R/'build/app-assets/rag-golden.json').read_text());items=g['items']
chunks=[json.loads(s) for s in (B/'kdca_chunks.jsonl').read_text().splitlines()];ids=[c['chunk_id'] for c in chunks];docs=[c['doc_id'] for c in chunks];topics=scope.load(B/'kdca-topics.json')
M=np.fromfile(B/'kdca_e5.f32',dtype='<f4').reshape(len(chunks),384)
src=sys.argv[1];label=sys.argv[2]
import resource;lat=[];load=None
if src.endswith('.mlpackage'):
 import coremltools as ct;t0=time.monotonic();m=ct.models.MLModel(src,compute_units=ct.ComputeUnit.CPU_ONLY);vec={};load=time.monotonic()-t0
 for it in items:
  t0=time.monotonic()
  x=np.array([it['token_ids']],dtype=np.int32);h=m.predict({'input_ids':x,'attention_mask':np.ones_like(x),'token_type_ids':np.zeros_like(x)})['last_hidden_state'].astype(np.float32)
  assert h.shape==(1,x.shape[1],384) and np.isfinite(h).all();v=h[0].mean(0);vec[it['set']+'/'+it['id']]=(v/np.linalg.norm(v)).tolist();lat.append(time.monotonic()-t0)
else:vec={r['key']:r['vector'] for r in json.loads(Path(src).read_text())['items'] if 'vector' in r}
def near(a,b,eps=2e-4):  # criterion 1: swaps only among hits whose scores differ <= eps
 if len(a)!=len(b):return False
 d=dict((x[0],x[1]) for x in a)
 for (ai,sa),(bi,sb) in zip(a,b):
  ref=d.get(bi,sb)  # a hit entering at the boundary is judged by its own score
  if abs(ref-sa)>eps or (bi in d and abs(sb-d[bi])>1e-3):return False
 return True
spec={};
for f in sorted((R/'research/eval').glob('kdca-*-v1.json')):
 sp=json.loads(f.read_text());[spec.__setitem__(sp['name']+'/'+x['id'],x) for x in sp['items']]
sq=lambda t:''.join(t.split())
def hit(k,top):
 x=spec[k]
 if x['type']!='answerable':return None
 gold={c['chunk_id'] for c in chunks if any(c['doc_id']==e['doc'] and sq(e['contains']) in sq(c['text']) for e in x['expected'])}
 return any(cid in gold for cid,_ in top)
def same(a,b):d=dict((x[0],x[1]) for x in a);return [x[0] for x in a]==[x[0] for x in b] and all(abs(s-d[i])<=1e-3 for i,s in b)
rows=[]
for it in items:
 k=it['set']+'/'+it['id']
 if k not in vec:rows.append(dict(key=k,status='NOT_RUN',pass_=False));continue
 v=np.array(vec[k],dtype=np.float32);e=np.array(it['query_vector'],dtype=np.float32);c=float(v@e/np.linalg.norm(v)/np.linalg.norm(e))
 hits=dense.search(M,ids,docs,v,k=50,doc_filter=scope.doc_filter(topics,it['user_conditions'],it['question']));top=dense.fuse([it['bm25'],hits],k=3,c=60)
 r=dict(key=k,cos=c,e5=same(it['e5'],hits),top=same(it['top'],top),e5_near=near(it['e5'],hits),top3_set=sorted(x[0] for x in top)==sorted(x[0] for x in it['top']),hit=hit(k,top),gold_hit=hit(k,it['top']));r['pass_']=c>=.999 and r['e5'] and r['top'];r['pass_near']=c>=.999 and r['e5_near'];rows.append(r)
S=dict(n=len(rows),passed=sum(r['pass_'] for r in rows),cos=sum(r.get('cos',0)>=.999 for r in rows),e5=sum(r.get('e5',False) for r in rows),top=sum(r.get('top',False) for r in rows),min_cos=min(r.get('cos',0) for r in rows),e5_near=sum(r.get('e5_near',False) for r in rows),pass_near=sum(r.get('pass_near',False) for r in rows),top3_set=sum(r.get('top3_set',False) for r in rows),hit=sum(bool(r.get('hit')) for r in rows),gold_hit=sum(bool(r.get('gold_hit')) for r in rows),answerable=sum(r.get('hit') is not None for r in rows),load_s=load,median_ms=float(np.median(lat))*1000 if lat else None,maxrss_mb=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss/2**20)
(O/f'golden-gate-{label}.json').write_text(json.dumps(dict(source=src,summary=S,rows=rows),indent=2));print(label,S,[r['key'] for r in rows if not r['pass_']])
