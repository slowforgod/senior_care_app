import subprocess,hashlib,json
from pathlib import Path
O=Path(__file__).resolve().parent;device=(O/'device-id.txt').read_text().strip();cmd=['xcrun','simctl','--set',str(O/'simulator-devices'),'get_app_container',device,'org.carefull.architecture.coreml.attempt4.resume1','app'];p=subprocess.run(cmd,capture_output=True,text=True);out={'command':cmd,'exit':p.returncode,'stderr':p.stderr,'app':p.stdout.strip(),'files':[]}
if not p.returncode:
 app=Path(p.stdout.strip());rel=Path('e5-saturated-graph.mlmodelc');sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
 for x in sorted((app/rel).rglob('*')):
  if x.is_file():
   r=x.relative_to(app);local=O/'CoreMLProbe.app'/r;out['files'].append({'path':str(r),'bytes':x.stat().st_size,'installed_sha256':sha(x),'local_sha256':sha(local)})
 out['equal']=all(x['installed_sha256']==x['local_sha256'] for x in out['files']) and len(out['files'])==5
(O/'installed-asset-manifest.json').write_text(json.dumps(out,indent=2));print({'exit':p.returncode,'files':len(out['files']),'equal':out.get('equal')});raise SystemExit(0 if out.get('equal') else 1)
