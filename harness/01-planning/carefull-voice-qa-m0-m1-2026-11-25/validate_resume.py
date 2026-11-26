"""Planning attempt2 document/manifest checks; no asset/reference/model rerun."""
from pathlib import Path
import json,hashlib,datetime
out=Path(__file__).resolve().parent.relative_to(Path.cwd())
sha=lambda p:hashlib.sha256(Path(p).read_bytes()).hexdigest()
old=json.loads((out/'candidate-manifest.attempt1.json').read_text());baseline=json.loads((out/'baseline-manifest.json').read_text());approval=json.loads((out/'approved-changes.attempt2.json').read_text());scope=(out/'scope.md').read_text();spec=Path('docs/voice-qa-pipeline-spec.md').read_text();product=Path('product/MVP-요구사항.md').read_text();checks=[]
def ck(name,ok,detail=''):checks.append({'name':name,'status':'PASS' if ok else 'FAIL','detail':detail})
pre=json.loads((out/'attempt2-precheck.json').read_text())
ck('initial manifest check recorded',pre['checked']==13 and not pre['drift'] and pre['manifest_sha256']==sha(out/'candidate-manifest.attempt1.json'))
ck('historical manifest preserved',sha(out/'candidate-manifest.attempt1.json')=='dfdf3fad0aa91f71932028902869b64400aedceee4fc977a80f136c72d07197a')
allowed={'product/MVP-요구사항.md',str(out/'scope.md'),str(out/'validate_planning.py'),str(out/'planning-validation.json')};bad=[];count=0
for f in old['files']:
 if f['path'] in allowed:continue
 count+=1
 if not Path(f['path']).is_file() or sha(f['path'])!=f['sha256']:bad.append(f['path'])
ck('unaffected prior candidate files unchanged',not bad,{'checked':count,'drift':bad})
ck('approved change paths restricted',set(c['path'] for c in approval['changes'])=={'product/MVP-요구사항.md','docs/voice-qa-pipeline-spec.md'})
for c in approval['changes']:
 original=Path(c['snapshot']).read_text();expected=original
 for r in c['replacements']:
  assert expected.count(r['before'])==1;expected=expected.replace(r['before'],r['after'])
 before_ref=next(f for f in (baseline['files'] if c['path'].startswith('docs/') else old['files']) if f['path']==c['path'])
 ck(c['path']+':before hash',sha(c['snapshot'])==c['before_sha256']==before_ref['sha256'])
 ck(c['path']+':exact approved changes',Path(c['path']).read_text()==expected and sha(c['path'])==c['after_sha256'],{'replacements':len(c['replacements'])})
ck('iosArm64 approval fixed', '| 8 | iosArm64 | **결정' in spec and 'iosArm64 추가 + 기존 G1 유지' in spec and '기본안: 추가하고 G1' not in spec)
ck('disease boundary aligned',all(x in spec for x in ['질문과 직전 대화에 포함된 질병명은 지우지 않되','질문과 직전 대화 속 질병명은 유지하되','이름·전화번호·주소 등 개인 식별 표현','등록된 질환 선택값·사용자 ID 없음']) and all(x in product for x in ['질문과 직전 대화 속 질병명은 유지한다','질환 선택값은 LLM 요청의 별도 필드나 프롬프트에 넣지 않는다','이름·전화번호·주소 등 개인 식별 표현']))
ck('T-RULE-3 boundary retained','| T-RULE-3 | 비식별 치환 표 전 항목, 질병 선택값이 요청 본문에 없음 |' in spec)
ck('privacy and participant gates preserved',all(x in product for x in ['원음은 저장·외부 전송하지 않는다','요청·응답 본문을 저장하지 않는다','질문 내용이 외부 AI 제공자에게 전송된다','실제 참여자에게 켜기 전 KDCA에 바꿔 말하기 허용 여부를 확인']) and '개발은 대화체로 진행, 실제 참여자에게 켜기 전에 KDCA' in spec)
ck('scope READY and approvals recorded',all(x in scope for x in [' / Planning / 2','Result: **READY','Q-01 — 해소','Q-02 — 해소','질문을 변형할 필요가 없음. 그대로 외부 ai로 보내기','질병명만 유지하고 이름·전화번호 등은 제거','새 부모 세션의 M0 Architecture','배포 승인이 아니다']))
ck('Ponytail choice is no QA waiver','Ponytail 없이 진행' in scope and 'QA 기준의 면제가 아니다' in scope)
ck('history and baseline exception explicit','Result: **NEEDS_CONTEXT**' in (out/'scope.attempt1.md').read_text() and 'approved-changes.attempt2.json' in (out/'validate_planning.py').read_text())
compile((out/'validate_planning.py').read_text(),str(out/'validate_planning.py'),'exec');ck('baseline validator syntax',True,'Full 27-input/reference comparison not rerun; approved spec reconstruction exception only')
report={'attempt':2,'time':datetime.datetime.now(datetime.timezone.utc).isoformat(),'checks':checks,'passed':sum(c['status']=='PASS' for c in checks),'failed':sum(c['status']=='FAIL' for c in checks),'skipped':0,'unrun':['Repeat 552 Python reference comparisons (no input drift)','Kotlin T-RAG-1..5','ONNX/tokenizer execution','native build/device/network/participant checks']}
(out/'planning-validation.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n');print(json.dumps({k:report[k] for k in ['attempt','passed','failed','skipped']}))
for c in checks:
 if c['status']=='FAIL':print(json.dumps(c,ensure_ascii=False))
raise SystemExit(bool(report['failed']))
