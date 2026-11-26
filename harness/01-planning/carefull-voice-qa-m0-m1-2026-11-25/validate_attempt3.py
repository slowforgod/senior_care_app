"""Planning integrity/approval validation only; no conversion or product acceptance."""
from pathlib import Path
import hashlib,json,sys,re,datetime
p=Path(__file__).resolve().parent.relative_to(Path.cwd()); a=Path('harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25')
sha=lambda f:hashlib.sha256(Path(f).read_bytes()).hexdigest()
checks=[]
def ck(name,ok,detail=None):checks.append({'name':name,'passed':bool(ok),'detail':detail})
def matches(path,entry):return path.is_file() and sha(path)==entry['sha256'] and path.stat().st_size==entry['bytes']
prior=p/'attempt3-prior';pre=json.loads((p/'attempt3-precheck.json').read_text()); old=json.loads((prior/'planning/candidate-manifest.json').read_text()); arch=json.loads((prior/'architecture/candidate-manifest.json').read_text())
pins={'planning':'e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78','architecture':'9fb654e06a9f92ed74571beca90c6ff2369ee69d4eaba3ced87e6c5ceddc95e8'}
ck('prior manifest pins preserved',all(sha(prior/k/'candidate-manifest.json')==v for k,v in pins.items()))
ck('before edit prior checks 26+324 drift0', [c['checked'] for c in pre['checks']]==[26,324] and all(c['passed'] and not c['drift'] for c in pre['checks']))
ck('frozen before artifacts unchanged',all(matches(Path(f['path']),f) for f in pre['snapshots']),{'snapshots':len(pre['snapshots'])})
remap={'product/MVP-요구사항.md':prior/'MVP.before.md','docs/voice-qa-pipeline-spec.md':prior/'spec.before.md',str(p/'scope.md'):prior/'planning/scope.md'}
drift=[f['path'] for f in old['files'] if not matches(remap.get(f['path'],Path(f['path'])),f)]
ck('prior Planning candidate preserved via before mapping',not drift,{'checked':len(old['files']),'drift':drift})
drift=[f['path'] for f in arch['files'] if not matches(a/f['path'],f)]
ck('Architecture candidate not rewritten',not drift and sha(a/'candidate-manifest.json')==pins['architecture'],{'checked':len(arch['files']),'drift':drift})
ck('Architecture historical 8 of8 not product acceptance',pre['architecture_prior_validation']['passed']==pre['architecture_prior_validation']['total']==8 and pre['architecture_prior_validation']['exit']==0)
baseline=json.loads((p/'baseline-manifest.json').read_text()); fixed=[f for f in baseline['files'] if f['path'] not in ['docs/voice-qa-pipeline-spec.md','product/MVP-요구사항.md']];drift=[f['path'] for f in fixed if not matches(Path(f['path']),f)]
ck('canonical model golden vectors tokenizer reference config unchanged',not drift,{'checked':len(fixed),'drift':drift})
ck('MVP unchanged no runtime mandate',sha('product/MVP-요구사항.md')==sha(prior/'MVP.before.md'))
approval=json.loads((p/'approved-changes.attempt3.json').read_text()); change=approval['changes'][0]; expected=Path(change['snapshot']).read_text()
for replacement in change['replacements']:
 assert expected.count(replacement['before'])==1
 expected=expected.replace(replacement['before'],replacement['after'])
expected+=change['append'];spec=Path('docs/voice-qa-pipeline-spec.md').read_text();scope=(p/'scope.md').read_text();prior_scope=(prior/'planning/scope.md').read_text()
ck('spec only exact authorized replacements',len(approval['changes'])==1 and change['path']=='docs/voice-qa-pipeline-spec.md' and expected==spec and sha(change['snapshot'])==change['before_sha256'] and sha(change['path'])==change['after_sha256'],{'replacements':len(change['replacements'])})
ck('AC01..14 unique and preserved unchanged contracts',re.findall(r'^\| (AC-\d+) \|',scope,re.M)==[f'AC-{i:02}' for i in range(1,15)] and all(next(l for l in prior_scope.splitlines() if l.startswith('| '+i+' |')) in scope for i in ['AC-01','AC-03','AC-06','AC-07','AC-08','AC-11','AC-12','AC-14']))
ck('approved Q01 Q02 and other decisions retained',prior_scope[prior_scope.index('## 승인된 결정과 문서 변경'):prior_scope.index('## 검증 계획·증거(시도별 구분)')] in scope and '**결정 (2026-11-25 현 승인)**' in spec and '질병명만 유지하고 이름·전화번호 등은 제거' in spec)
ck('actual validation assigned before product implementation',all(x in scope for x in ['선행 Architecture(Core ML 실제 검증)','실제 변환 후 Core ML 컴파일·로드·Intel iosX64 Simulator 실행','새 부모 Implementation','138개 query_vector 각각','iosArm64 컴파일/링크 가능성','제품 **NOT_RUN**']) and 'Core ML 변환은 하지 않는다.' not in spec and '### 10.3 ONNX Runtime' not in spec)
ck('conversion risk and no automatic reference changes',all(x in spec for x in ['DynamicQuantizeLinear','MatMulInteger','미검증','reference 재생성','cosine ≥0.999','순위·점수 오차 ≤1e-3','BLOCKED','기술 검증 FAIL','M0/M1 제품 구현을 시작하지 않는다']))
ck('M0 packaging and Android deferred separately',all(x in scope for x in ['AC-02~06','AC-07~14','Core ML 파생/컴파일 자산','원본 RAG 7파일','Android ONNX 별도 후속','Whisper M4','core-only/no engine','B-01을 해결·제품 PASS로 표시하지 않으며']))
ck('no new collection transmission deployment authorization',all(x in scope for x in ['새 사용자 데이터 수집·외부 전송','참여자 활성화·배포·새 모델이 없다','READY는 배포 승인이나 Core ML 변환 성공 판정이 아니다','Q-02 — 해소']))
# Freeze documents/evidence plus unchanged canonical inputs; report and own manifest excluded to avoid self-reference.
excluded={p/'candidate-manifest.json',p/'planning-validation.attempt3.json',p/'candidate-sha256.attempt3.txt'}
paths={x for x in p.rglob('*') if x.is_file() and x not in excluded and '__pycache__' not in x.parts}
paths.update(Path(f['path']) for f in baseline['files']);paths.add(Path('scripts/build-rag-bundle.py'))
paths.update(a/f for f in ['candidate-manifest.json','design.md','handoff.md','final-validation.json'])
def entries():return [{'path':str(f),'bytes':f.stat().st_size,'sha256':sha(f)} for f in sorted(paths)]
if '--freeze' in sys.argv:
 manifest={'kind':'Planning attempt3 scope/runtime/order amendment plus frozen prior evidence; NOT product candidate','task':'carefull-voice-qa-m0-m1-2026-11-25','stage':'Planning','attempt':3,'agent':'/root/coreml_replanning','role':'carefull_planning','model':'gpt-6.1-sol','effort':'high','status':'READY','head':baseline['head'],'prior_candidates':pins,'excluded_self_or_derived':[str(x) for x in sorted(excluded)],'files':entries()}
 (p/'candidate-manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n')
manifest=json.loads((p/'candidate-manifest.json').read_text());expected_entries=entries();ck('new manifest exact set hashes bytes',manifest['files']==expected_entries,{'files':len(expected_entries)})
report={'classification':'PLANNING_DOCUMENT_INTEGRITY_ONLY_NOT_PRODUCT_ACCEPTANCE','attempt':3,'checks':checks,'passed':sum(c['passed'] for c in checks),'total':len(checks),'failed':sum(not c['passed'] for c in checks),'skipped':0,'exit':int(any(not c['passed'] for c in checks)),'candidate_manifest_sha256':sha(p/'candidate-manifest.json'),'product_NOT_RUN':['Core ML conversion/compile/load/138 inference/ranking','Intel G1 and iosArm64 product builds','Kotlin T-RAG-1..5','Android regression','network/participant/distribution']}
(p/'planning-validation.attempt3.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n');(p/'candidate-sha256.attempt3.txt').write_text(report['candidate_manifest_sha256']+'  candidate-manifest.json\n')
print(json.dumps({k:report[k] for k in ['classification','passed','total','failed','skipped','exit','candidate_manifest_sha256']}))
for c in checks:
 if not c['passed']:print(json.dumps(c,ensure_ascii=False))
raise SystemExit(report['exit'])
