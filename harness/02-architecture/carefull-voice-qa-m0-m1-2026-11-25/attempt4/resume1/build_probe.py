import subprocess,json,shutil
from pathlib import Path
O=Path(__file__).resolve().parent
rows=[]
def run(label,cmd):
 with (O/(label+'.log')).open('w') as f:r=subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT)
 row={'label':label,'command':cmd,'exit':r.returncode};rows.append(row);(O/'build-results.json').write_text(json.dumps(rows,indent=2));print(label,r.returncode,flush=True)
 if r.returncode:raise SystemExit(r.returncode)
compileout=O/'compiled-verified';compileout.mkdir(exist_ok=True)
run('coreml-compile-verified',['xcrun','coremlcompiler','compile',str(O.parent/'e5-saturated-graph.mlpackage'),str(compileout),'--platform','iOS','--deployment-target','16.0'])
for sdk,target,name,out in [('iphonesimulator','x86_64-apple-ios16.0-simulator','simulator',O/'CoreMLProbe.app/CoreMLProbe'),('iphoneos','arm64-apple-ios16.0','device',O/'CoreMLProbe-arm64')]:
 sdkpath=subprocess.check_output(['xcrun','--sdk',sdk,'--show-sdk-path'],text=True).strip()
 run('swift-'+name,['xcrun','swiftc','-parse-as-library','-sdk',sdkpath,'-target',target,'-module-cache-path',str(O/('module-cache-'+name)),'-framework','UIKit','-framework','CoreML',str(O/'Probe.swift'),'-o',str(out)])
run('binary-targets',['xcrun','vtool','-show-build',str(O/'CoreMLProbe.app/CoreMLProbe'),str(O/'CoreMLProbe-arm64')])
run('linkage',['otool','-L',str(O/'CoreMLProbe.app/CoreMLProbe')])
run('codesign',['codesign','--force','--sign','-',str(O/'CoreMLProbe.app')])
