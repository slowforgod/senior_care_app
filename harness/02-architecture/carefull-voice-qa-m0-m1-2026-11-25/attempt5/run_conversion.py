import subprocess,os,json,time
from pathlib import Path
O=Path(__file__).resolve().parent;python=O.parent/'attempt3/conversion-venv/bin/python';cmd=[str(python),'-u',str(O/'convert_fused_faithful.py')];start=time.time()
with (O/'full-conversion.log').open('w') as log:
 p=subprocess.Popen(cmd,stdout=log,stderr=subprocess.STDOUT);record={'status':'RUNNING','driver_pid':os.getpid(),'child_pid':p.pid,'command':cmd,'log':str(O/'full-conversion.log'),'resources':'host conversion only; no simulator','start_unix':start};(O/'active-resource.json').write_text(json.dumps(record,indent=2));code=p.wait()
record.update({'status':'FINISHED','exit':code,'seconds':time.time()-start});(O/'active-resource.json').write_text(json.dumps(record,indent=2));(O/'full-conversion.exit.json').write_text(json.dumps({'exit':code,'seconds':time.time()-start}));print('full conversion',code,flush=True);raise SystemExit(code)
