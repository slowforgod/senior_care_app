import subprocess,json
from pathlib import Path
O=Path(__file__).resolve().parent;device=(O/'device-id.txt').read_text().strip();base=['xcrun','simctl','--set',str(O/'simulator-devices')];rows=[]
initial={'status':'TIMEOUT','command':base+['terminate',device,'org.carefull.architecture.coreml.attempt4.resume1'],'timeout_seconds':120,'driver_exit':1,'error':'subprocess.TimeoutExpired','source':'original release_resources.py tool output; app was already absent from pgrep'}
(O/'resource-release.initial.json').write_text(json.dumps(initial,indent=2))
def run(args):
 cmd=base+args
 try:
  p=subprocess.run(cmd,capture_output=True,text=True,timeout=60);row={'command':cmd,'exit':p.returncode,'stdout':p.stdout,'stderr':p.stderr}
 except subprocess.TimeoutExpired as e:row={'command':cmd,'exit':124,'error':'TIMEOUT','timeout_seconds':60}
 rows.append(row);(O/'resource-release.partial.json').write_text(json.dumps(rows,indent=2));print(args[0],row['exit'],flush=True);return row
shutdown=run(['shutdown',device]);deleted=run(['delete',device]) if shutdown['exit']==0 else {'exit':'NOT_RUN'}
p=subprocess.run(['pgrep','-fl',device+'.*CoreMLProbe'],capture_output=True,text=True)
r={'device':device,'set':str(O/'simulator-devices'),'commands':rows,'process_exit':p.returncode,'process_stdout':p.stdout,'process_stderr':p.stderr,'released':shutdown['exit']==0 and deleted['exit']==0 and p.returncode==1,'existing_devices_modified':False,'initial_terminate':'timeout120s; owned app already exited signal9/jetsam; initial failure preserved'}
(O/'resource-release.json').write_text(json.dumps(r,indent=2));print(json.dumps({k:v for k,v in r.items() if k!='commands'}));raise SystemExit(0 if r['released'] else 1)
