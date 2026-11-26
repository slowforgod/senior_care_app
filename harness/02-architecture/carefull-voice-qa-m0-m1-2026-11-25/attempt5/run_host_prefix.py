import json,time,os,sys
from pathlib import Path
import numpy as np,coremltools as ct
O=Path(__file__).resolve().parent;R=O.parents[3];sys.path.insert(0,str(R/'scripts'));from content_ingest import dense,scope
active={'status':'HOST_PREFIX_RUNNING','pid':os.getpid(),'resources':'host CoreML CPU only; no Simulator','command':sys.argv};(O/'host-active-resource.json').write_text(json.dumps(active,indent=2))
g=json.loads((R/'build/app-assets/rag-golden.json').read_text());raw=json.loads((O.parent/'attempt3/CoreMLProbe.app/probe-inputs.json').read_text());query={i['set']+'/'+i['id']:i for i in g['items']};bundle=R/'build/app-assets/rag';chunks=[json.loads(s) for s in (bundle/'kdca_chunks.jsonl').read_text().splitlines()];matrix=np.fromfile(bundle/'kdca_e5.f32',dtype='<f4').reshape(324,384);topics=scope.load(bundle/'kdca-topics.json');idslist=[c['chunk_id'] for c in chunks];docs=[c['doc_id'] for c in chunks]
start=time.monotonic();model=ct.models.MLModel(str(O/'e5-fused-faithful.mlpackage'),compute_units=ct.ComputeUnit.CPU_ONLY);report={'kind':'cheap host CoreML prefix/boundary probe; not Simulator acceptance','load_seconds':time.monotonic()-start,'items':[],'status':'RUNNING'}
selected=raw[:12]+[i for i in raw if i['key'].startswith('shape/')];failed=[]
for index,item in enumerate(selected):
 if index==12 and failed:
  report['status']='PREFIX_FAILED';break
 begin=time.monotonic();ids=np.array([item['ids']],dtype=np.int32);mask=np.array([item['mask']],dtype=np.int32)
 try:
  h=model.predict({'input_ids':ids,'attention_mask':mask,'token_type_ids':np.zeros_like(ids)})['last_hidden_state'];v=(h*mask[...,None].astype(np.float32)).sum(1)/mask[...,None].astype(np.float32).sum(1);v=(v/np.linalg.norm(v,axis=1,keepdims=True))[0].astype(np.float32);row={'key':item['key'],'tokens':len(item['ids']),'vector':v.tolist(),'seconds':time.monotonic()-begin,'status':'INFERRED','finite':bool(np.isfinite(v).all()),'hidden_shape':list(h.shape),'hidden_dtype':str(h.dtype)}
  if tuple(h.shape)!=(1,len(item['ids']),384) or h.dtype!=np.float32 or not np.isfinite(h).all() or not row['finite']:
   row['status']='BOUNDARY_FAIL';row['pass']=False;failed.append(item['key'])
  if item['key'] in query:
   expected=query[item['key']];e=np.array(expected['query_vector'],dtype=np.float32);cosine=float(v@e/(np.linalg.norm(v)*np.linalg.norm(e)));hits=dense.search(matrix,idslist,docs,v,k=50,doc_filter=scope.doc_filter(topics,expected['user_conditions'],expected['question']));top=dense.fuse([expected['bm25'],hits],k=3,c=60)
   def comp(a,b):
    bs=dict(b);return [i[0] for i in a]==[i[0] for i in b],max((abs(score-bs[cid]) for cid,score in a if cid in bs),default=0)
   ei,es=comp(hits,expected['e5']);ti,ts=comp(top,expected['top']);ok=cosine>=.999 and ei and ti and es<=.001 and ts<=.001;row.update({'cosine':cosine,'e5_equal':ei,'e5_score_error':es,'rrf_equal':ti,'rrf_score_error':ts,'pass':ok})
   if not ok:failed.append(item['key'])
 except Exception as e:row={'key':item['key'],'status':'ERROR','error':str(e)};failed.append(item['key'])
 report['items'].append(row);(O/'host-prefix-results.json').write_text(json.dumps(report,indent=2));print(item['key'],{k:v for k,v in row.items() if k not in ['vector','key']},flush=True)
else:report['status']='COMPLETED'
report['failed_keys']=failed;report['prefix_passed']=sum(i.get('pass',False) for i in report['items']);(O/'host-prefix-results.json').write_text(json.dumps(report,indent=2));active.update({'status':'FINISHED','exit':0 if not failed else 1,'published':len(report['items'])});(O/'host-active-resource.json').write_text(json.dumps(active,indent=2));raise SystemExit(active['exit'])
