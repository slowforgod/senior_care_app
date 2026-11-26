import json,hashlib
from pathlib import Path
import numpy as np
O=Path(__file__).resolve().parent;A=O.parents[1]
p=A/'attempt3/baseline-vectors.json';base=json.loads(p.read_text());actual={x['key']:x for x in json.loads((O/'simulator-results.json').read_text())['items']};rows=[]
for key,b in base.items():
 if key not in actual or 'vector' not in actual[key]:rows.append({'key':key,'status':'NOT_INFERRED'});continue
 v=np.array(actual[key]['vector'],dtype=np.float32);e=np.array(b['vector'],dtype=np.float32);c=float(v@e/(np.linalg.norm(v)*np.linalg.norm(e)));rows.append({'key':key,'cosine':c,'vector_max_abs':float(np.max(np.abs(v-e))),'cosine_pass':c>=.999})
s={'kind':'direct comparison to unchanged attempt3 ONNX CPU baseline vectors; not regeneration','source_sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'count':len(rows),'inferred':sum('cosine'in x for x in rows),'cosine_passed':sum(x.get('cosine_pass',False) for x in rows),'min_cosine':min(x['cosine'] for x in rows if 'cosine'in x),'max_vector_abs':max(x['vector_max_abs'] for x in rows if 'cosine'in x),'unchanged_golden_criteria':'canonical numerical/ranking acceptance is coreml-comparison.json; direct baseline does not replace golden'}
(O/'frozen-baseline-comparison.json').write_text(json.dumps({'summary':s,'items':rows},indent=2));print(json.dumps(s));raise SystemExit(0 if s['inferred']==138 else 1)
