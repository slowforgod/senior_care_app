from pathlib import Path
import json,hashlib,re,datetime
out=Path(__file__).parent;baseline=json.loads((out/'baseline-manifest.json').read_text());before=(out/'MVP-요구사항.before.md').read_text();after=Path('product/MVP-요구사항.md').read_text();checks=[]
def ck(name,ok,detail=''):checks.append({'name':name,'status':'PASS' if ok else 'FAIL','detail':detail})
ck('MVP headings preserved',re.findall(r'^#{1,4} .*$',before,re.M)==re.findall(r'^#{1,4} .*$',after,re.M))
ck('obsolete provider/STT clauses removed',all(x not in after for x in ['GPT-4o mini','SFSpeechRecognizer','SpeechRecognizer.createOnDeviceSpeechRecognizer','제공자 조건이 확정되지 않으면','기본값은 미결정','- 출처별 가공 허용 범위를 준수한다. 변경금지 출처는 **원문 그대로만** 사용한다.']),'Check old whole clause; periodic delivery original-text requirement intentionally remains')
ck('all seven section0 decisions represented',all(x in after for x in ['Whisper 온디바이스','ChatKHU(마인드로직 Gateway)','gpt-5.6-luna','v1의 질병 정보 제공·질의응답 범위는 고혈압만','multilingual-e5-small int8','RRF','음성 우선 대화체','원문 카드·전체 보기','상류 LLM 데이터 정책은 별도 확인 없이 진행','허용 목록 방식','Ktor 1개']))
ck('consent and participant gates retained',all(x in after for x in ['질문 내용이 외부 AI 제공자에게 전송된다','KDCA에 바꿔 말하기 허용 여부를 확인','전문가 검토','기관 판단과 적용 동의','원음은 저장·외부 전송하지 않는다']))
ck('unaffected requirements preserved',all(x in after for x in ['**복수 선택을 허용한다.**','기기와 서버 양쪽','revision','tombstone','Android 48dp / iOS 44pt']))
ck('approved disease name boundary',all(x in after for x in ['질문과 직전 대화 속 질병명은 유지한다','이름·전화번호·주소 등 개인 식별 표현','등록한 질환 선택값은 LLM 요청의 별도 필드나 프롬프트에 넣지 않는다']))
changed=[];count=0
for f in baseline['files']:
 if f['path']=='product/MVP-요구사항.md' or not f['exists']:continue
 count+=1;p=Path(f['path'])
 if str(p)=='docs/voice-qa-pipeline-spec.md':
  approval=next(c for c in json.loads((out/'approved-changes.attempt2.json').read_text())['changes'] if c['path']==str(p));original=Path(approval['snapshot']).read_text();expected=original
  for replacement in approval['replacements']:expected=expected.replace(replacement['before'],replacement['after'])
  if hashlib.sha256(original.encode()).hexdigest()!=f['sha256'] or not p.is_file() or p.read_text()!=expected:changed.append(str(p))
 elif not p.is_file() or hashlib.sha256(p.read_bytes()).hexdigest()!=f['sha256']:changed.append(str(p))
ck('all recorded read-only inputs unchanged',not changed,{'checked':count,'changed':changed})
ck('Planning scope questions and ACs complete',all(x in (out/'scope.md').read_text() for x in ['READY','Q-01','Q-02','AC-14','새 부모 세션','138','8건']))
report={'time':datetime.datetime.now(datetime.timezone.utc).isoformat(),'checks':checks,'passed':sum(c['status']=='PASS' for c in checks),'failed':sum(c['status']=='FAIL' for c in checks),'skipped':0,'unrun':['M0 native builds/G1','M1 Kotlin T-RAG-1..5','ONNX/tokenizer execution','network/device/participant checks']}
(out/'planning-validation.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n');print(json.dumps({k:report[k] for k in ['passed','failed','skipped']}));raise SystemExit(bool(report['failed']))
