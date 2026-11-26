import subprocess,json,time,shutil
from pathlib import Path
O=Path(__file__).resolve().parent; D=O/'simulator-devices';D.mkdir(exist_ok=True)
base=['xcrun','simctl','--set',str(D)];rows=[]
def run(label,args,timeout=120):
 p=subprocess.run(base+args,capture_output=True,text=True,timeout=timeout);(O/(label+'.log')).write_text(p.stdout+p.stderr);rows.append({'label':label,'command':base+args,'exit':p.returncode});(O/'simulator-commands.json').write_text(json.dumps(rows,indent=2));print(label,p.returncode,flush=True)
 if p.returncode:raise SystemExit(p.returncode)
 return p.stdout.strip()
device=run('create',['create','Carefull-CoreML-attempt4-resume1','com.apple.CoreSimulator.SimDeviceType.iPhone-16e','com.apple.CoreSimulator.SimRuntime.iOS-18-5']);(O/'device-id.txt').write_text(device)
run('boot',['boot',device]);run('bootstatus',['bootstatus',device,'-b'],timeout=240)
shutil.copy(O.parents[1]/'attempt3/arch-probe',O/'arch-probe');run('runtime-arch',['spawn',device,str(O/'arch-probe')])
run('install',['install',device,str(O/'CoreMLProbe.app')]);run('launch',['launch',device,'org.carefull.architecture.coreml.attempt4.resume1'])
container=Path(run('container',['get_app_container',device,'org.carefull.architecture.coreml.attempt4.resume1','data']));(O/'container-path.txt').write_text(str(container))
start=time.monotonic();last=-1
while time.monotonic()-start<3600:
 source=container/'Documents/probe-results.json'
 if source.exists():
  shutil.copy(source,O/'simulator-results.partial.json');d=json.loads(source.read_text());n=len(d.get('items',[]))
  if n!=last:print('inferred',n,'status',d.get('status'),flush=True);last=n
 if (container/'Documents/probe-complete').exists():
  shutil.copy(source,O/'simulator-results.json');(O/'inference-exit.json').write_text(json.dumps({'exit':0,'seconds':time.monotonic()-start,'items':last,'status':d.get('status')}));print('COMPLETE',last,flush=True);break
 time.sleep(10)
else:
 (O/'inference-exit.json').write_text(json.dumps({'exit':124,'seconds':time.monotonic()-start,'items':last,'status':'TIMEOUT'}));raise SystemExit(124)
