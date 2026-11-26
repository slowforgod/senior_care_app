import subprocess,json
from pathlib import Path
O=Path(__file__).resolve().parent;device=(O/'device-id.txt').read_text().strip();base=['xcrun','simctl','--set',str(O/'simulator-devices')];rows=[]
for args in [['terminate',device,'org.carefull.architecture.coreml.attempt4.resume1'],['shutdown',device],['delete',device]]:
 p=subprocess.run(base+args,capture_output=True,text=True,timeout=120);rows.append({'command':base+args,'exit':p.returncode,'stdout':p.stdout,'stderr':p.stderr})
p=subprocess.run(['pgrep','-fl',device+'.*CoreMLProbe'],capture_output=True,text=True)
r={'device':device,'set':str(O/'simulator-devices'),'commands':rows,'process_exit':p.returncode,'process_stdout':p.stdout,'process_stderr':p.stderr,'released':rows[1]['exit']==0 and rows[2]['exit']==0 and p.returncode==1,'existing_devices_modified':False}
(O/'resource-release.json').write_text(json.dumps(r,indent=2));print(json.dumps({k:v for k,v in r.items() if k!='commands'}));raise SystemExit(0 if r['released'] else 1)
