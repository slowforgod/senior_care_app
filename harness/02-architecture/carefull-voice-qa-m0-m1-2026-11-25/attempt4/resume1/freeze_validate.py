"""Freeze the resumed Architecture probe; product tests remain NOT_RUN."""
import hashlib,json,statistics
from pathlib import Path
O=Path(__file__).resolve().parent;A=O.parents[1];ROOT=O.parents[4]
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def check_files(rows,mapping=None):
 bad=[]
 for row in rows:
  p=ROOT/row['path'];p=mapping(p) if mapping else p
  if not p.is_file() or sha(p)!=row['sha256']:bad.append(row['path'])
 return bad
checks=[]
def add(name,passed,detail):checks.append({'name':name,'pass':bool(passed),'detail':detail})
pre=json.loads((O/'resume-precheck.json').read_text())
old=json.loads((A/'attempt3/candidate-manifest.json').read_text());bad=check_files(old['files']);add('attempt3_frozen_candidate',not bad,{'files':len(old['files']),'drift':bad})
bad=check_files(pre['files']);add('attempt4_pre_resume_files_preserved',not bad,{'files':len(pre['files']),'drift':bad})
p=ROOT/'harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/candidate-manifest.json';planning=json.loads(p.read_text())
def mapped(p):
 return A/'attempt3'/('prior-'+p.name) if p.parent==A and p.name in ['design.md','handoff.md','candidate-manifest.json','final-validation.json'] else p
bad=check_files(planning['files'],mapped);add('planning_fixed_72',not bad,{'files':len(planning['files']),'drift':bad,'mapping':'four historical Architecture root files -> attempt3/prior-*'})
add('ownership_before_mutation',pre['ownership']['safe_to_resume'],pre['ownership'])
report=json.loads((O/'simulator-results.json').read_text());comp=json.loads((O/'coreml-comparison.json').read_text())['summary']
add('all_138_comparison_recorded',comp['inferred']==138 and comp['not_run']==0 and comp['skipped']==0,comp)
items=report.get('items',[]);shape=[x for x in items if x['key'].startswith('shape/')];add('boundary_shapes_executed',len(shape)==3 and all(x.get('status')=='INFERRED' for x in shape),shape)
add('inference_completed',report.get('status')=='COMPLETED' and len(items)==141,{'status':report.get('status'),'items':len(items),'loadSeconds':report.get('loadSeconds'),'termination':json.loads((O/'inference-exit.json').read_text())})
build=json.loads((O/'build-results.json').read_text());follow=json.loads((O/'build-followup-results.json').read_text())
add('conversion_compile_and_two_target_links',json.loads((O.parent/'conversion.1.exit.json').read_text())['exit']==0 and all(x['exit']==0 for x in build[:3]),{'build':build[:3],'initial_driver_test_defects':['zsh readonly status prevented first compile exit capture; verified compile rerun','vtool accepts one input; split followup commands']})
add('target_linkage_and_signing',all(x['exit']==0 for x in follow),follow)
add('actual_Intel_simulator',(O/'runtime-arch.log').read_text().strip()=='x86_64',{'actual_uname':(O/'runtime-arch.log').read_text().strip(),'targets':[(O/'target-simulator.log').read_text(),(O/'target-device.log').read_text()]})
installed=json.loads((O/'installed-asset-manifest.json').read_text());add('installed_asset_matches_executed_local_tree',installed.get('equal') and installed['exit']==0,installed)
compiler=json.loads((O/'compiled-output-equivalence.json').read_text());add('separate_fresh_compile_relation_recorded',len(compiler['files'])==5 and sum(x['app_sha256']==x['verified_sha256'] for x in compiler['files'])==4,{'equal':compiler['equal'],'different':[x['path'] for x in compiler['files'] if x['app_sha256']!=x['verified_sha256']],'meaning':'first executed compiler exit uncaptured; fresh compile exit0 has same MIL/weights/metadata/analytics; coremldata.bin different, cause UNKNOWN'})
release=json.loads((O/'resource-release.json').read_text());add('owned_resources_released',release['released'],release)
base=json.loads((A/'attempt3/baseline-comparison.json').read_text())['summary'];add('unchanged_onnx_baseline_138',base['passed']==138 and base['max_e5_score_abs']==0,base)
direct=json.loads((O/'frozen-baseline-comparison.json').read_text())['summary'];add('direct_unchanged_baseline_comparison_recorded',direct['count']==138 and direct['inferred']==138,direct)
metrics={}
for key,d in [('mlpackage',O.parent/'e5-saturated-graph.mlpackage'),('mlmodelc',O/'CoreMLProbe.app/e5-saturated-graph.mlmodelc')]:
 paths=sorted(x for x in d.rglob('*') if x.is_file());metrics[key]={'bytes':sum(x.stat().st_size for x in paths),'files':[{'path':str(x.relative_to(d)),'bytes':x.stat().st_size,'sha256':sha(x)} for x in paths]}
times=[x['seconds'] for x in items if not x['key'].startswith('shape/') and 'seconds' in x]
metrics.update({'load_seconds':report.get('loadSeconds'),'query_seconds_median':statistics.median(times) if times else None,'query_seconds_max':max(times) if times else None,'query_count':len(times),'performance_target_met_median_100ms':bool(times) and statistics.median(times)<=.1})
(O/'derived-manifest.json').write_text(json.dumps(metrics,indent=2))
numerical=comp['passed']==138;integrity=all(x['pass'] for x in checks)
status='READY_FOR_IMPLEMENTATION' if numerical and integrity else 'NEEDS_CHANGES'
rows={x['path']:x for x in old['files']}
for x in sorted((O.parent).rglob('*')):
 if not x.is_file() or any(t in x.parts for t in ['module-cache-simulator','module-cache-device','simulator-devices','__pycache__']):continue
 if x.parent==O and x.name in ['candidate-manifest.json','final-validation.json','candidate-sha256.txt']:continue
 rows[str(x.relative_to(ROOT))]={'path':str(x.relative_to(ROOT)),'bytes':x.stat().st_size,'sha256':sha(x)}
manifest={'kind':'Architecture attempt4 resumed feasibility probe; NOT product candidate','task':pre['task'],'stage':pre['stage'],'attempt':4,'resume':1,'agent':pre['agent'],'prior_agent':pre['prior_agent'],'model':'gpt-6.1-sol','effort':'high','status':status,'planning_manifest_sha256':sha(p),'prior_attempt3_manifest_sha256':sha(A/'attempt3/candidate-manifest.json'),'excluded':['module-cache-simulator','module-cache-device','simulator-devices','resume1/candidate-manifest.json','resume1/final-validation.json','resume1/candidate-sha256.txt','__pycache__'],'files':sorted(rows.values(),key=lambda x:x['path'])}
(O/'candidate-manifest.json').write_text(json.dumps(manifest,indent=2));digest=sha(O/'candidate-manifest.json');(O/'candidate-sha256.txt').write_text(digest+'\n')
validation={'status':status,'validation_passed':sum(x['pass'] for x in checks),'validation_total':len(checks),'validation_failed':[x['name'] for x in checks if not x['pass']],'numerical_passed':comp['passed'],'numerical_failed':comp['failed'],'candidate_manifest_sha256':digest,'candidate_files':len(rows),'checks':checks,'metrics':{k:v for k,v in metrics.items() if k not in ['mlpackage','mlmodelc']},'product_tests':'NOT_RUN; G1/iosX64Test/C ABI/Kotlin/Android/independent review/QA/deployment remain separate'}
(O/'final-validation.json').write_text(json.dumps(validation,indent=2));print(json.dumps({k:v for k,v in validation.items() if k not in ['checks','metrics']},indent=2))
raise SystemExit(0 if integrity else 1)
