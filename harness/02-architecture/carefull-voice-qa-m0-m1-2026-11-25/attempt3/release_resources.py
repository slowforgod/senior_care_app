import subprocess
import json
from pathlib import Path
OUT=Path(__file__).resolve().parent
device='9E85D8D4-D3D5-4144-A866-968906E9B3EC'
base=['xcrun','simctl','--set',str(OUT/'simulator-devices')]
rows=[]
for command in [base+['terminate',device,'org.carefull.architecture.coreml.attempt3'],
                base+['shutdown',device],base+['delete',device]]:
    result=subprocess.run(command,capture_output=True,text=True,timeout=90)
    rows.append({'command':command,'exit':result.returncode,'stdout':result.stdout,'stderr':result.stderr})
processes=subprocess.run(['pgrep','-fl','/CoreMLProbe.app/CoreMLProbe'],capture_output=True,text=True)
report={'owned_device':device,'owned_set':str(OUT/'simulator-devices'),
        'owned_app_terminated':rows[0]['exit']==0,'shutdown_exit':rows[1]['exit'],
        'delete_exit':rows[2]['exit'],'no_owned_processes':processes.returncode==1,
        'process_check_exit':processes.returncode,'processes':processes.stdout,'commands':rows,
        'existing_user_devices_modified':False}
(OUT/'resource-release.json').write_text(json.dumps(report,indent=2))
print(json.dumps({k:v for k,v in report.items() if k!='commands'},indent=2))
raise SystemExit(0 if report['owned_app_terminated'] and report['shutdown_exit']==0 and report['delete_exit']==0 and report['no_owned_processes'] else 1)
