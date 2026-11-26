"""Read-only input consistency evidence, never runs tokenizer/ONNX/network/build."""
from pathlib import Path
import hashlib, json, struct, math, collections, sys
root=Path.cwd(); out=Path(__file__).parent
r=root/'build/app-assets/rag'; m=json.loads((r/'manifest.json').read_text()); g=json.loads((root/'build/app-assets/rag-golden.json').read_text())
checks=[]
def check(name, ok, detail):
 checks.append({'name':name,'status':'PASS' if ok else 'FAIL','detail':detail})
for key,name in m['files'].items():
 p=r/name; data=p.read_bytes(); digest=hashlib.sha256(data).hexdigest()
 check('bundle:'+key, digest==m['sha256'][key] and len(data)==m['bytes'][key],{'bytes':len(data),'sha256':digest})
check('golden:bundle_sha256',g['bundle_sha256']==m['sha256'],'all 6 files bind to current bundle')
items=g['items']; cases=g['tokenizer_cases']
check('golden:counts', len(items)==138 and len(cases)==8,{'items':len(items),'tokenizer_cases':len(cases),'sets':dict(collections.Counter(i['set'] for i in items))})
required={'question','user_conditions','mentioned','allowed_docs','bm25_terms','bm25','token_ids','query_vector','e5','top'}
check('golden:schema',all(required <= i.keys() and len(i['query_vector'])==384 and len(i['top'])==3 for i in items),'138 items required fields, 384-d vectors and 3 top hits')
check('golden:tolerances',g['tolerances']['query_vector_cosine_min']==.999 and g['tolerances']['score_abs']==.001,g['tolerances'])
t=json.loads((r/'tokenizer.json').read_text()); normalizer=t['normalizer']; model=t['model']; normalizers=normalizer.get('normalizers',[normalizer]); precompiled=next((n for n in normalizers if n['type']=='Precompiled'),{})
check('tokenizer:structure', model['type']=='Unigram' and len(model['vocab'])==250002 and [n['type'] for n in normalizers]==['Precompiled','Replace'], {'model':model['type'],'vocab':len(model['vocab']),'normalizer':normalizer['type'],'normalizer_steps':[{k:v for k,v in n.items() if k!='precompiled_charsmap'} for n in normalizers],'charsmap_encoded_length':len(precompiled.get('precompiled_charsmap','')),'pre_tokenizer':t['pre_tokenizer'],'post_processor':t['post_processor'],'truncation':t['truncation']})
chunks=[json.loads(x) for x in (r/m['files']['chunks']).read_text().splitlines() if x.strip()]; topics=json.loads((r/m['files']['topics']).read_text()); b=json.loads((r/m['files']['bm25']).read_text())
check('bundle:shape',len(chunks)==324 and b['doc_count']==324 and (r/m['files']['vectors']).stat().st_size==324*384*4,{'chunks':len(chunks),'bm25_format':b['format'],'topic_codes':list(topics['topics']),'hypertension_docs':[k for k,v in topics['documents'].items() if 'hypertension' in v],'source_fields':list(chunks[0]['source'])})
# Existing pure Python reference only, no encoder/tokenizer invocation.
sys.dont_write_bytecode=True; sys.path.insert(0,str(root/'scripts')); from content_ingest import bm25,scope,dense
counts=collections.Counter()
for i in items:
 allowed=scope.allowed_docs(topics,i['user_conditions'],i['question']); allowed=None if allowed is None else sorted(allowed)
 counts['scope']+= sorted(scope.mentioned(topics,i['question']))==i['mentioned'] and allowed==i['allowed_docs']
 counts['bm25_terms']+=bm25.tokenize(i['question'])==i['bm25_terms']
 got=bm25.search(b,i['question'],k=50,doc_filter=scope.doc_filter(topics,i['user_conditions'],i['question']))
 counts['bm25']+= len(got)==len(i['bm25']) and all(a[0]==z[0] and abs(a[1]-z[1])<=.001 for a,z in zip(got,i['bm25']))
 top=dense.fuse([i['bm25'],i['e5']],k=3,c=60)
 counts['rrf']+=all(a[0]==z[0] and abs(a[1]-z[1])<=.001 for a,z in zip(top,i['top']))
for key,n in counts.items():check('python-reference:'+key,n==138,{'matched':n,'total':138})
report={'kind':'Planning input consistency, not Kotlin T-RAG pass','checks':checks,'passed':sum(c['status']=='PASS' for c in checks),'failed':sum(c['status']=='FAIL' for c in checks),'unrun':['Kotlin token IDs (8+138)','ONNX inference/embedding','app commonTest/iosX64Test','native builds/device/network/participant checks']}
(out/'input-inspection.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
print(json.dumps({'passed':report['passed'],'failed':report['failed'],'reference_matches':dict(counts),'questions':len(items),'tokenizer_cases':len(cases)},ensure_ascii=False))
sys.exit(bool(report['failed']))
