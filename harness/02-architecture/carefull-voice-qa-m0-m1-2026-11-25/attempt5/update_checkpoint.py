import json,hashlib,time
from pathlib import Path
O=Path(__file__).resolve().parent
active=json.loads((O/'active-resource.json').read_text()) if (O/'active-resource.json').exists() else {'status':'NONE'}
rows=[]
for p in sorted(O.rglob('*')):
 if not p.is_file() or '__pycache__' in p.parts or p.name in ['checkpoint-manifest.json','active-resource.json','full-conversion.log','full-conversion.exit.json']:continue
 if active.get('status')=='RUNNING' and 'e5-fused-faithful.mlpackage'in p.parts:continue
 rows.append({'path':str(p),'bytes':p.stat().st_size,'sha256':hashlib.sha256(p.read_bytes()).hexdigest()})
d={'status':'IN_PROGRESS durable checkpoint; not final acceptance candidate','time_unix':time.time(),'active_resource_snapshot':active,'excluded_active':['active-resource.json','full-conversion.log','full-conversion.exit.json','unfinished e5-fused-faithful.mlpackage'],'files':rows};(O/'checkpoint-manifest.json').write_text(json.dumps(d,indent=2));print('checkpoint',len(rows),'resource',active.get('status'))
