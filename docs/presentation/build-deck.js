// Carefull 발표 자료 생성기. node build.js [out.pptx] [onlySlideNo]
const pptxgen = require("pptxgenjs");
const { applyTheme } = require("/Users/user/Library/Application Support/Claude/local-agent-mode-sessions/skills-plugin/71835d28-e583-4183-ab53-cc0d8342e8fd/ef42d976-8674-4afe-a4f7-6eeab99c5b6c/skills/pptx/scripts/apply_theme.js");

const REPO = "/Users/user/Desktop/harness/carefull/";
const IMG = {
  medFlow: REPO + "docs/diagrams/medication-alarm-structure.png", // 2480x1160
  qaFlow: REPO + "docs/diagrams/health-question-flow.png", // 2560x1160
  ragModel: REPO + "docs/diagrams/rag-data-model.png", // 2672x800
  ragPipe: REPO + "docs/diagrams/rag-data-pipeline.png", // 2576x1152
  checkin: REPO + "docs/qa-evidence/checkin/shots/ci-popup-01-open.png", // 1206x2622
};

const OUT = process.argv[2] || "carefull.pptx";
const ONLY = process.argv[3] ? Number(process.argv[3]) : null;

const HEX = {
  dk1: "1F2937", lt1: "FFFFFF", dk2: "1E2B3C", lt2: "F2F4F7",
  accent1: "C2410C", accent2: "0F5FA8", accent3: "5B6472", accent4: "2F7D4F",
  accent5: "FBEAE2", accent6: "E5EEF8",
};
const THEME = {
  name: "Carefull",
  headFontFace: "Apple SD Gothic Neo",
  bodyFontFace: "Apple SD Gothic Neo",
  colors: { ...HEX, hlink: "0F5FA8", folHlink: "5B6472" },
};

const pres = new pptxgen();
pres.layout = "LAYOUT_WIDE"; // 13.333 x 7.5
pres.title = "Carefull 발표";
pres.theme = { headFontFace: THEME.headFontFace, bodyFontFace: THEME.bodyFontFace };
const C = pres.SchemeColor;
const INK = C.text1, NAVY = C.text2, WHITE = C.background1, PAPER = C.background2;
const RUST = C.accent1, BLUE = C.accent2, GRAY = C.accent3, GREEN = C.accent4, RUST_T = C.accent5, BLUE_T = C.accent6;

pres.defineSlideMaster({
  title: "CONTENT",
  background: { color: WHITE },
  objects: [
    { text: { text: "Carefull", options: { x: 0.6, y: 7.05, w: 3, h: 0.3, fontSize: 10, color: GRAY, margin: 0 } } },
    { placeholder: { options: { name: "kicker", type: "body", x: 0.6, y: 0.32, w: 8, h: 0.34, fontSize: 13, bold: true, color: RUST, margin: 0 }, text: "" } },
    { placeholder: { options: { name: "title", type: "title", x: 0.6, y: 0.66, w: 12.1, h: 0.7, fontSize: 30, bold: true, color: INK, margin: 0, valign: "top", align: "left" }, text: "" } },
  ],
  slideNumber: { x: 12.3, y: 7.05, w: 0.5, h: 0.3, fontSize: 10, color: GRAY, align: "right" },
});
pres.defineSlideMaster({
  title: "DARK",
  background: { color: NAVY },
  objects: [
    { placeholder: { options: { name: "title", type: "title", x: 0.9, y: 2.2, w: 11.5, h: 1.3, fontSize: 54, bold: true, color: WHITE, margin: 0 }, text: "" } },
  ],
});

const slides = [];
const S = (section, fn) => slides.push({ section, fn });
let sectionNow = null;

// ---------- helpers ----------
const shadow = () => ({ type: "outer", color: "1F2937", opacity: 0.12, blur: 6, offset: 2, angle: 90 });
function text(slide, t, o) { slide.addText(t, { isTextBox: true, margin: 0, color: INK, fontSize: 14, valign: "top", ...o }); }
function card(slide, x, y, w, h, fill = PAPER, name) {
  slide.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y, w, h, rectRadius: 0.12, fill: { color: fill }, line: { color: fill, width: 0 }, objectName: name });
}
function badge(slide, x, y, label, fill = RUST, d = 0.46, fs = 15) {
  slide.addShape(pres.shapes.OVAL, { x, y, w: d, h: d, fill: { color: fill }, line: { color: fill, width: 0 } });
  text(slide, label, { x, y, w: d, h: d, align: "center", valign: "middle", bold: true, color: WHITE, fontSize: fs });
}
function bullets(slide, items, o) {
  slide.addText(items.map((t, i) => {
    const parts = typeof t === "string" ? { text: t } : t;
    return { text: parts.text, options: { bullet: { indent: 14 }, breakLine: i < items.length - 1, bold: !!parts.bold, color: parts.color } };
  }), { isTextBox: true, margin: 0, fontSize: 15, color: INK, valign: "top", paraSpaceAfter: 7, ...o });
}
function content(kicker, title) {
  const s = pres.addSlide({ masterName: "CONTENT", sectionTitle: sectionNow });
  s.addText(kicker, { placeholder: "kicker" });
  s.addText(title, { placeholder: "title" });
  return s;
}
function term(slide, x, y, w, h, pairs, fs = 12.5) {
  card(slide, x, y, w, h, BLUE_T);
  const runs = [];
  pairs.forEach(([k, v], i) => {
    runs.push({ text: k + "  ", options: { bold: true, color: BLUE } });
    runs.push({ text: v, options: { color: INK, breakLine: i < pairs.length - 1 } });
  });
  slide.addText(runs, { isTextBox: true, x: x + 0.22, y: y + 0.14, w: w - 0.44, h: h - 0.28, margin: 0, fontSize: fs, valign: "middle", paraSpaceAfter: 4 });
}
function guide(slide, x, y, w, steps, fs = 13.5, gap = 0.12) {
  // numbered guide list; each step {h, t}
  let yy = y;
  steps.forEach((st, i) => {
    badge(slide, x, yy + 0.02, String(i + 1), RUST, 0.34, 12);
    text(slide, st.t, { x: x + 0.48, y: yy, w: w - 0.48, h: st.h, fontSize: fs });
    yy += st.h + gap;
  });
}
function arrow(slide, x, y, w, color = GRAY) {
  slide.addShape(pres.shapes.LINE, { x, y, w, h: 0, line: { color, width: 2, endArrowType: "triangle" } });
}

// ======================= 1. 표지 =======================
S("표지", () => {
  const s = pres.addSlide({ masterName: "DARK", sectionTitle: sectionNow });
  s.addText("Carefull", { placeholder: "title" });
  text(s, "혼자서도 약과 건강을 챙기는 시니어 음성 도우미", { x: 0.9, y: 3.55, w: 11, h: 0.6, fontSize: 26, color: WHITE });
  const items = ["복약 알람", "몸 상태 체크인", "건강 질문 음성 챗봇", "가족 소식"];
  let x = 0.9;
  items.forEach((t) => {
    const w = 0.4 + t.length * 0.24;
    s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y: 4.6, w, h: 0.5, rectRadius: 0.25, fill: { color: WHITE, transparency: 88 }, line: { color: WHITE, width: 1 } });
    text(s, t, { x, y: 4.6, w, h: 0.5, align: "center", valign: "middle", fontSize: 15, color: WHITE });
    x += w + 0.2;
  });
  text(s, "2026. 12", { x: 0.9, y: 6.4, w: 4, h: 0.4, fontSize: 14, color: WHITE });
  s.addNotes("Carefull은 복약 중인 어르신이 약을 제때 챙기고, 궁금한 건강 정보를 말로 물어 공공 자료에 근거한 답을 듣고, 그날의 상태를 가족과 나누도록 돕는 앱입니다.");
});

// ======================= 2. 목차 =======================
S("표지", () => {
  const s = content("목차", "오늘 이야기할 순서");
  const items = [
    ["문제 정의", "무엇이 불편한가"], ["목표와 사용자", "누구를 위해, 무엇을"], ["주요 기능과 시연", "하루를 함께하는 네 기능"],
    ["시니어 UI", "어르신 눈과 손에 맞추기"], ["아키텍처", "휴대폰 · 우리 서버 · 외부 AI"], ["RAG", "자료를 찾아 근거로 답하기"],
    ["의료 안전 · 개인정보", "답보다 안전이 먼저"], ["개발 파이프라인", "단계를 나눠 AI와 만들기"], ["시행착오", "시도했다가 되돌린 것"],
    ["한계와 향후 계획", "남은 일"],
  ];
  items.forEach(([t, d], i) => {
    const col = i < 5 ? 0 : 1;
    const row = i % 5;
    const x = 0.6 + col * 6.2, y = 1.75 + row * 1.0;
    badge(s, x, y + 0.04, String(i + 1).padStart(2, "0"), i % 2 ? BLUE : RUST, 0.62, 16);
    text(s, t, { x: x + 0.85, y: y, w: 5, h: 0.4, fontSize: 20, bold: true });
    text(s, d, { x: x + 0.85, y: y + 0.42, w: 5, h: 0.32, fontSize: 14, color: GRAY });
  });
});

// ======================= 3. 문제 정의 =======================
S("1. 문제 정의", () => {
  const s = content("01  문제 정의", "약은 늘고, 챙겨 줄 사람은 멀리 있습니다");
  const cards = [
    ["약 챙기기", "고혈압·당뇨처럼 오래 먹는 약은 하루에도 여러 번, 여러 일정으로 나뉩니다. 먹었는지 기억이 흐려지기 쉽습니다."],
    ["믿을 만한 건강 정보", "궁금한 것이 생겨도 검색 결과에는 작은 글씨, 광고, 출처가 불분명한 정보가 섞여 있습니다. 타자 입력도 부담입니다."],
    ["가족의 걱정", "따로 사는 자녀는 부모님의 그날 몸 상태를 알기 어렵고, 위급한 말씀이 있었는지도 늦게 압니다."],
  ];
  cards.forEach(([t, b], i) => {
    const x = 0.6 + i * 4.1;
    card(s, x, 1.7, 3.8, 3.3, PAPER);
    badge(s, x + 0.3, 1.98, String(i + 1));
    text(s, t, { x: x + 0.3, y: 2.65, w: 3.2, h: 0.45, fontSize: 20, bold: true });
    text(s, b, { x: x + 0.3, y: 3.2, w: 3.2, h: 1.7, fontSize: 15, color: INK });
  });
  card(s, 0.6, 5.35, 12.1, 1.25, NAVY);
  text(s, [
    { text: "필요한 것  ", options: { bold: true, color: "F4B8A0" } },
    { text: "큰 글자와 목소리로 쓰기 쉽고, 공공 자료에 근거해 답하며, 가족과 하루 소식을 나누는 도구", options: { color: WHITE } },
  ], { x: 0.95, y: 5.35, w: 11.4, h: 1.25, fontSize: 19, valign: "middle" });
  s.addNotes("세 가지 불편에서 출발했습니다. (발표 전 보강 권장: 노인 복약 미준수율·만성질환 유병률·독거노인 비율 등 출처가 분명한 통계를 1~2개 추가하세요. 저장소에는 아직 통계 근거가 없습니다.)");
});

// ======================= 4. 목표와 사용자 =======================
S("2. 목표와 사용자", () => {
  const s = content("02  목표와 사용자", "누구를 위해, 무엇을 하는 앱인가");
  card(s, 0.6, 1.6, 4.6, 5.05, RUST_T);
  text(s, "가상 사용자 예시", { x: 0.9, y: 1.82, w: 4, h: 0.3, fontSize: 13, bold: true, color: RUST });
  text(s, "70대, 혼자 사는 어르신", { x: 0.9, y: 2.15, w: 4.1, h: 0.5, fontSize: 21, bold: true });
  bullets(s, [
    "고혈압약을 하루 두 번 먹는다",
    "작은 글씨는 읽기 힘들고 타자보다 말이 편하다",
    "증상이 궁금해도 누구에게 묻기 애매하다",
  ], { x: 0.9, y: 2.8, w: 4.0, h: 1.9, fontSize: 15 });
  text(s, "다른 도시에 사는 자녀", { x: 0.9, y: 4.75, w: 4.1, h: 0.45, fontSize: 19, bold: true });
  bullets(s, ["매일 안부가 궁금하지만 매번 전화하기는 어렵다", "위급한 일은 바로 알고 싶다"], { x: 0.9, y: 5.3, w: 4.0, h: 1.2, fontSize: 15 });

  text(s, "앱의 목표", { x: 5.65, y: 1.6, w: 6, h: 0.4, fontSize: 19, bold: true });
  const goals = [
    ["정한 시간에 약 알람", "울리면 잠금화면에서 바로 '먹음'을 기록"],
    ["아침·저녁 몸 상태 묻기", "대답을 짧은 요약으로 남김"],
    ["말로 묻고 근거 있는 답 듣기", "질병관리청 자료를 찾아 출처와 함께 답함"],
    ["가족에게 하루 소식", "그날 요약과 위급할 때 즉시 알림"],
  ];
  goals.forEach(([t, d], i) => {
    const y = 2.15 + i * 0.86;
    badge(s, 5.65, y + 0.06, String(i + 1), BLUE, 0.44, 14);
    text(s, t, { x: 6.3, y, w: 6.4, h: 0.38, fontSize: 17, bold: true });
    text(s, d, { x: 6.3, y: y + 0.38, w: 6.4, h: 0.34, fontSize: 14, color: GRAY });
  });
  card(s, 5.65, 5.7, 7.05, 0.95, PAPER);
  text(s, [
    { text: "하지 않는 것  ", options: { bold: true, color: RUST } },
    { text: "진단, 약 용량·처방 변경 판단, 위험 수치 판정. 의료진을 대신하지 않는 정보 도구입니다.", options: {} },
  ], { x: 5.9, y: 5.7, w: 6.6, h: 0.95, fontSize: 14.5, valign: "middle" });
});

// ======================= 5. 주요 기능 개요 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  주요 기능", "네 가지 기능이 어르신의 하루를 함께합니다");
  // timeline
  const pts = [["08:00", "아침 몸 상태 묻기"], ["08:30", "아침 약 알람"], ["낮", "궁금할 때 말로 질문"], ["21:00", "저녁 몸 상태 묻기"], ["저녁", "가족에게 하루 소식"]];
  s.addShape(pres.shapes.LINE, { x: 0.85, y: 1.95, w: 10.0, h: 0, line: { color: GRAY, width: 1.5 } });
  pts.forEach(([t, d], i) => {
    const x = 0.6 + i * 2.5;
    s.addShape(pres.shapes.OVAL, { x: x + 0.15, y: 1.83, w: 0.24, h: 0.24, fill: { color: RUST }, line: { color: WHITE, width: 2 } });
    text(s, t, { x, y: 2.2, w: 2.3, h: 0.35, fontSize: 15, bold: true, color: RUST });
    text(s, d, { x, y: 2.55, w: 2.3, h: 0.35, fontSize: 14 });
  });
  const feats = [
    ["복약 관리", "일정 여러 개를 등록하고, 알람이 울리면 잠금화면 버튼으로 바로 기록", BLUE],
    ["몸 상태 체크인", "매일 아침·저녁 앱이 먼저 안부를 묻고, 대답을 요약해 남김", BLUE],
    ["건강 질문 음성 챗봇", "말로 물으면 공공 자료를 찾아 출처와 함께 답하고 읽어 줌", BLUE],
    ["가족 소식", "연결한 가족에게 하루 요약을, 위급한 말씀엔 즉시 알림 (개발 중)", GRAY],
  ];
  feats.forEach(([t, d, c], i) => {
    const x = 0.6 + i * 3.08;
    card(s, x, 3.3, 2.86, 3.25, PAPER);
    badge(s, x + 0.25, 3.55, String(i + 1), c);
    text(s, t, { x: x + 0.25, y: 4.2, w: 2.4, h: 0.75, fontSize: 18, bold: true });
    text(s, d, { x: x + 0.25, y: 4.95, w: 2.4, h: 1.5, fontSize: 14.5 });
  });
  s.addNotes("시간은 기본값 예시입니다. 체크인 시각과 약 알람 시각은 사용자가 바꿀 수 있습니다.");
});

// ======================= 6. 복약 관리 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  주요 기능 ① 복약 관리", "약 알람은 울리고, 기록은 버튼 한 번으로");
  text(s, "설정할 때", { x: 0.6, y: 1.6, w: 5.5, h: 0.4, fontSize: 19, bold: true });
  bullets(s, [
    "복약 기간과 시간을 정하면 그 기간 동안 매일 울림",
    "아침약·저녁약처럼 일정을 여러 개 등록 (최대 5개)",
    "같은 시각의 알람은 하나로 묶어 한 번만 울림",
    "약 이름·용량은 받지 않음 (처방 정보 수집 안 함)",
  ], { x: 0.6, y: 2.1, w: 5.6, h: 2.4, fontSize: 15.5 });
  term(s, 0.6, 4.3, 5.6, 1.85, [
    ["로컬 알림", "서버가 보내는 알림이 아니라 휴대폰이 스스로 정해진 시각에 울리는 알림. 인터넷이 끊겨도 울립니다."],
    ["동기화", "로그인하면 일정과 기록을 서버에 백업해, 휴대폰을 바꿔도 다시 받아 옵니다."],
  ]);
  text(s, "알람이 울린 뒤", { x: 6.8, y: 1.6, w: 5.5, h: 0.4, fontSize: 19, bold: true });
  const steps = [
    ["알람", "잠금화면에 병명 없이 일반 문구로 표시"],
    ["바로 기록", "알림의 버튼을 누르면 앱을 열지 않아도 기록"],
    ["다시 알림", "답이 없으면 10분 간격으로 최대 5번 더"],
    ["미응답 처리", "3시간이 지나도 답이 없으면 '미응답'"],
  ];
  steps.forEach(([t, d], i) => {
    const y = 2.1 + i * 1.12;
    card(s, 6.8, y, 5.9, 0.92, i === 1 ? RUST_T : PAPER);
    badge(s, 7.0, y + 0.23, String(i + 1), i === 1 ? RUST : BLUE);
    text(s, t, { x: 7.65, y: y + 0.12, w: 4.9, h: 0.36, fontSize: 16, bold: true });
    text(s, d, { x: 7.65, y: y + 0.48, w: 4.9, h: 0.34, fontSize: 14 });
  });
});

// ======================= 7. 체크인 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  주요 기능 ② 몸 상태 체크인", "앱이 먼저 \"오늘 몸은 어떠세요?\"라고 묻습니다");
  const ih = 5.2, iw = ih * 1206 / 2622;
  s.addImage({ path: IMG.checkin, x: 0.8, y: 1.55, w: iw, h: ih, rounding: false, altText: "아침 체크인 팝업 화면" });
  text(s, "실제 앱 화면 (시뮬레이터)", { x: 0.8, y: 6.8, w: iw, h: 0.25, fontSize: 10, color: GRAY, align: "center" });
  text(s, "매일 아침 8시·저녁 9시(기본값, 바꿀 수 있음)에 알림과 팝업으로 묻습니다. 사용자의 대답에 따라 다르게 처리합니다.", { x: 3.6, y: 1.6, w: 9.1, h: 0.75, fontSize: 15.5 });
  const rows = [
    ["일상 이야기", "\"좀 피곤해요\"", "의학 조언 없이 짧게 공감하고, 한두 문장으로 요약해 저장", BLUE],
    ["질문이 섞임", "\"머리가 아픈데 약 먹어도 되나요?\"", "건강 질문 챗봇으로 넘겨 같은 안전 규칙으로 답함", BLUE],
    ["위급한 표현", "\"가슴이 쥐어짜요\"", "다른 처리보다 먼저 의료기관·119 안내를 보여 주고 요약은 남기지 않음", RUST],
  ];
  rows.forEach(([t, ex, d, c], i) => {
    const y = 2.6 + i * 1.3;
    card(s, 3.6, y, 9.1, 1.1, c === RUST ? RUST_T : PAPER);
    text(s, t, { x: 3.85, y: y + 0.14, w: 2.2, h: 0.4, fontSize: 16, bold: true, color: c });
    text(s, ex, { x: 3.85, y: y + 0.56, w: 2.4, h: 0.45, fontSize: 12.5, color: GRAY, italic: true });
    text(s, d, { x: 6.35, y: y + 0.12, w: 6.15, h: 0.86, fontSize: 15, valign: "middle" });
  });
  text(s, "대답은 글로 쓰거나 말로 할 수 있고(음성 답하기는 시험 중), 요약은 가족 소식의 재료가 됩니다.", { x: 3.6, y: 6.5, w: 9.1, h: 0.4, fontSize: 13.5, color: GRAY });
  s.addNotes("질문인지 아닌지 애매하면 의학 답변을 하지 않는 쪽으로 처리합니다. 묻지 않은 의학 조언이 나가는 것보다 안전하기 때문입니다.");
});

// ======================= 8. 음성 챗봇 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  주요 기능 ③ 건강 질문 음성 챗봇", "말로 묻고, 출처가 붙은 답을 귀로 듣습니다");
  const steps = [["말하기", "마이크 버튼을 누르고 질문"], ["글자로 바꾸기", "음성 인식. 녹음은 저장하지 않음"], ["자료 찾고 답 만들기", "질병관리청 자료에서 근거를 찾아 답 생성"], ["보여 주고 읽어 주기", "큰 글자 + 자연스러운 목소리"]];
  steps.forEach(([t, d], i) => {
    const x = 0.6 + i * 3.1;
    card(s, x, 1.65, 2.7, 1.7, i === 2 ? RUST_T : PAPER);
    badge(s, x + 0.22, 1.85, String(i + 1), i === 2 ? RUST : BLUE);
    text(s, t, { x: x + 0.22, y: 2.42, w: 2.3, h: 0.4, fontSize: 16.5, bold: true });
    text(s, d, { x: x + 0.22, y: 2.82, w: 2.3, h: 0.5, fontSize: 13 });
    if (i < 3) arrow(s, x + 2.74, 2.5, 0.32);
  });
  text(s, "답은 문장마다 어디서 왔는지 구분해 보여 줍니다", { x: 0.6, y: 3.75, w: 7, h: 0.4, fontSize: 18, bold: true });
  card(s, 0.6, 4.3, 6.3, 1.95, PAPER);
  text(s, [
    { text: "고혈압이 있으면 소금 섭취를 줄이는 것이 좋습니다.", options: { breakLine: true } },
    { text: "출처: 질병관리청 · 고혈압", options: { fontSize: 13, color: GREEN, bold: true, breakLine: true } },
    { text: " ", options: { fontSize: 6, breakLine: true } },
    { text: "국물 요리는 건더기 위주로 드시면 도움이 될 수 있어요.", options: { breakLine: true } },
    { text: "출처 없음 · AI가 만든 설명", options: { fontSize: 13, color: RUST, bold: true } },
  ], { x: 0.9, y: 4.45, w: 5.8, h: 1.7, fontSize: 15.5 });
  text(s, "화면 예시 (설명용 문장)", { x: 0.6, y: 6.35, w: 6.3, h: 0.25, fontSize: 10, color: GRAY });
  bullets(s, [
    "공공 자료에 근거가 있으면 먼저 쓰고, 부족한 부분만 AI 일반 지식으로 보충",
    "음성에서도 \"질병관리청 자료를 보면…\", \"이건 AI의 일반적인 설명인데요…\"로 구분",
    "2~4문장, 약 200자 안으로 짧게",
    "자료 범위: 고혈압·당뇨병·이상지질혈증·뇌졸중·골다공증·편도염 (질병관리청)",
  ], { x: 7.3, y: 4.3, w: 5.4, h: 2.6, fontSize: 14.5 });
});

// ======================= 9. 가족 소식 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  주요 기능 ④ 가족 소식 (개발 중)", "가족은 매일 하루 소식을, 위급할 땐 즉시 알림을");
  // flow: 어르신 -> 서버 -> 가족
  const nodes = [["어르신", "체크인 대답, 건강 질문"], ["우리 서버", "하루 단위로 요약, 위급 표현 감지"], ["가족 (최대 2명)", "푸시 알림으로 받고 앱에서 열람"]];
  nodes.forEach(([t, d], i) => {
    const x = 0.6 + i * 4.2;
    card(s, x, 1.7, 3.6, 1.45, i === 1 ? NAVY : PAPER);
    text(s, t, { x: x + 0.25, y: 1.85, w: 3.1, h: 0.45, fontSize: 18, bold: true, color: i === 1 ? WHITE : INK });
    text(s, d, { x: x + 0.25, y: 2.35, w: 3.1, h: 0.7, fontSize: 14, color: i === 1 ? WHITE : INK });
    if (i < 2) arrow(s, x + 3.65, 2.42, 0.5);
  });
  const cols = [
    ["매일 하루 소식", ["체크인 요약과 그날 물어본 질문 주제", "대화 전체를 보내지 않음", "상태를 판정하지 않고 어르신이 한 말만 옮김"]],
    ["위급할 때 즉시 알림", ["응급·자해 표현이 감지되면 몇 분 안에 별도 알림", "어르신 화면에도 '가족에게 알렸어요'를 보여 줌"]],
    ["연결과 끊기", ["가족도 앱을 설치하고 카카오로 로그인", "어르신이 동의한 뒤 초대 코드로 연결", "끊거나 탈퇴하면 그 즉시 볼 수 없음"]],
  ];
  cols.forEach(([t, items], i) => {
    const x = 0.6 + i * 4.2;
    text(s, t, { x, y: 3.5, w: 3.8, h: 0.4, fontSize: 17, bold: true, color: i === 1 ? RUST : INK });
    bullets(s, items, { x, y: 4.0, w: 3.75, h: 2.0, fontSize: 14.5 });
  });
  card(s, 0.6, 6.05, 12.1, 0.65, PAPER);
  text(s, "진행 상태  설계 완료 → 서버 구현(코드 리뷰 대기) → 남은 일: 가족 기기로 보내는 푸시(APNs) 연결", { x: 0.85, y: 6.05, w: 11.6, h: 0.65, fontSize: 14, valign: "middle" });
  s.addNotes("카카오톡 메시지 자동 발송도 검토했지만, 가족도 결국 앱 로그인이 필요하고 비즈 앱 심사와 보낸 메시지 회수 불가 문제가 있어 앱 안 열람 + 푸시 방식을 택했습니다.");
});

// ======================= 10. 시연 =======================
S("3. 주요 기능과 시연", () => {
  const s = content("03  시연", "실제 흐름으로 보기");
  const demos = [
    ["시연 1", "복약 알람", "알람 울림 → 잠금화면 버튼으로 '먹음' → 오늘 목록에 표시"],
    ["시연 2", "음성 건강 질문", "\"혈압 낮추려면 뭘 먹어야 해요?\" → 출처 붙은 답 + 읽어 주기"],
    ["시연 3", "아침 체크인", "\"좀 어지러워요\" → 공감 응답 + 요약 저장"],
  ];
  demos.forEach(([k, t, d], i) => {
    const x = 0.6 + i * 4.1;
    s.addShape(pres.shapes.ROUNDED_RECTANGLE, { x, y: 1.65, w: 3.8, h: 3.4, rectRadius: 0.12, fill: { color: PAPER }, line: { color: GRAY, width: 1.25, dashType: "dash" } });
    text(s, "시연 영상 넣을 자리", { x, y: 3.1, w: 3.8, h: 0.4, fontSize: 14, color: GRAY, align: "center" });
    text(s, k, { x, y: 5.3, w: 3.8, h: 0.3, fontSize: 13, bold: true, color: RUST });
    text(s, t, { x, y: 5.6, w: 3.8, h: 0.42, fontSize: 18, bold: true });
    text(s, d, { x, y: 6.05, w: 3.8, h: 0.75, fontSize: 13.5 });
  });
  s.addNotes("현장 네트워크·음성 인식 실패에 대비해 영상을 미리 녹화해 넣으세요. 점선 상자를 지우고 영상을 삽입하면 됩니다.");
});

// ======================= 11. 시니어 UI =======================
S("4. 시니어 UI", () => {
  const s = content("04  시니어 UI", "작은 화면을 어르신의 눈과 손에 맞췄습니다");
  const stats = [["22sp", "본문 글자 최소 크기"], ["56dp", "누르는 버튼의 최소 높이"], ["7 : 1", "글자와 배경의 밝기 대비"]];
  stats.forEach(([n, l], i) => {
    const y = 1.6 + i * 1.62;
    card(s, 0.6, y, 3.3, 1.42, i === 0 ? NAVY : PAPER);
    text(s, n, { x: 0.85, y: y + 0.12, w: 2.9, h: 0.8, fontSize: 40, bold: true, color: i === 0 ? WHITE : RUST });
    text(s, l, { x: 0.85, y: y + 0.92, w: 2.9, h: 0.35, fontSize: 13.5, color: i === 0 ? WHITE : INK });
  });
  text(s, "화면을 만들 때 지킨 원칙", { x: 4.3, y: 1.6, w: 5.2, h: 0.4, fontSize: 18, bold: true });
  bullets(s, [
    { text: "누를 수 있는 것은 버튼처럼, 아닌 것은 글처럼" },
    { text: "지금 할 일을 움직임이 아니라 한 문장으로 고정" },
    { text: "버튼에는 하는 일을 쓰고 질문을 쓰지 않음" },
    { text: "쉬운 말: '미응답' → '아직 기록 안 함'" },
    { text: "한 화면에 한 가지 일, 긴 설정은 단계로 나눔" },
    { text: "아래 탭 3개 고정: 복약 · 건강 질문 · 내 정보" },
    { text: "지우기·탈퇴처럼 되돌릴 수 없는 일은 한 번 더 확인" },
  ], { x: 4.3, y: 2.1, w: 5.3, h: 4.2, fontSize: 15 });
  text(s, "근거: 토스 시니어 사용성 리서치 5원칙 + WCAG 2.2 · Apple HIG · Material 접근성 기준", { x: 4.3, y: 6.35, w: 5.3, h: 0.5, fontSize: 11, color: GRAY });
  const ih = 5.25, iw = ih * 1206 / 2622;
  s.addImage({ path: IMG.checkin, x: 12.7 - iw, y: 1.55, w: iw, h: ih, altText: "큰 글자와 큰 버튼을 쓴 체크인 화면" });
});

// ======================= 12. 아키텍처 전체 =======================
S("5. 아키텍처", () => {
  const s = content("05  아키텍처", "전체 구조: 휴대폰 · 우리 서버 · 외부 AI");
  const cols = [
    { t: "휴대폰 앱", sub: "Kotlin Multiplatform · iOS / Android", fill: PAPER, items: ["화면 (Compose)", "복약 기록 엔진", "기기 저장소 (암호화)", "로컬 알림 예약"] },
    { t: "우리 서버 (relay)", sub: "Cloudflare Workers", fill: NAVY, items: ["카카오 로그인 · 세션 확인", "질문 처리: 안전 검사 + RAG 검색", "음성 인식 · 읽어 주기 중계", "일정·기록 동기화", "D1 DB (건강 데이터 암호화)"] },
    { t: "외부 서비스", sub: "우리가 만들지 않은 부분", fill: PAPER, items: ["OpenAI: 음성→글자, 답 문장 생성", "ElevenLabs: 답 읽어 주기 목소리", "Workers AI: bge-m3 임베딩", "카카오: 로그인"] },
  ];
  cols.forEach((c, i) => {
    const x = 0.6 + i * 4.2, dark = c.fill === NAVY;
    card(s, x, 1.6, 3.7, 3.65, c.fill);
    text(s, c.t, { x: x + 0.25, y: 1.78, w: 3.2, h: 0.42, fontSize: 19, bold: true, color: dark ? WHITE : INK });
    text(s, c.sub, { x: x + 0.25, y: 2.2, w: 3.2, h: 0.32, fontSize: 12, color: dark ? "C9D3E0" : GRAY });
    bullets(s, c.items, { x: x + 0.25, y: 2.7, w: 3.25, h: 2.45, fontSize: 14, color: dark ? WHITE : INK, paraSpaceAfter: 6 });
    if (i < 2) arrow(s, x + 3.74, 3.4, 0.42, RUST);
  });
  term(s, 0.6, 5.5, 12.1, 1.3, [
    ["relay (중계 서버)", "앱이 외부 AI를 직접 부르지 않고 우리 서버를 거치게 합니다. API 키를 앱에 넣지 않고, 안전 검사와 개인정보 제거를 한곳에서 처리하기 위해서입니다."],
    ["Kotlin Multiplatform", "한 벌의 코드로 iOS와 Android 앱을 함께 만드는 방식. 연구는 iPhone으로 진행합니다."],
  ], 13);
  s.addNotes("처음에는 개인정보를 기기에만 두려 했지만, 2026-12-04 카카오 로그인과 서버 저장 구조로 바꿨습니다. 그 이유는 시행착오 장에서 다룹니다.");
});

// ======================= 13. 복약 알람 구조 =======================
S("5. 아키텍처", () => {
  const s = content("05  아키텍처 ① 복약 알람", "복약 알람은 휴대폰 안에서 완결됩니다");
  const w = 9.0, h = w * 1160 / 2480;
  s.addImage({ path: IMG.medFlow, x: 0.5, y: 1.6, w, h, altText: "복약 알람 구조 다이어그램" });
  text(s, "그림 읽는 법", { x: 9.75, y: 1.6, w: 3, h: 0.38, fontSize: 16, bold: true });
  guide(s, 9.75, 2.1, 3.0, [
    { h: 1.0, t: "화면에서 일정을 저장하면 복약 기록 엔진이 오늘·내일 먹을 분량을 만듭니다." },
    { h: 1.0, t: "상태가 바뀔 때마다 알림 계획을 새로 세워 iOS·Android에 예약합니다." },
    { h: 0.8, t: "잠금화면 버튼으로 답하면 바로 기록됩니다." },
    { h: 0.8, t: "로그인했다면 서버에 백업합니다(점선)." },
  ], 13.5);
  text(s, "빨간 테두리 = 핵심 규칙. 알림 계획은 iOS의 대기 알림 한도(64개) 안에서 세웁니다.", { x: 0.5, y: 1.6 + h + 0.2, w: 9.0, h: 0.4, fontSize: 12.5, color: GRAY });
  s.addNotes("인터넷이 없어도 알람과 기록이 동작하도록, 서버는 백업 역할만 하고 알람 자체는 기기의 로컬 알림으로 울립니다.");
});

// ======================= 14. 건강 질문 흐름 =======================
S("5. 아키텍처", () => {
  const s = content("05  아키텍처 ② 건강 질문", "질문 하나가 답이 되기까지");
  const w = 9.0, h = w * 1160 / 2560;
  s.addImage({ path: IMG.qaFlow, x: 0.5, y: 1.6, w, h, altText: "건강 질문 처리 흐름 다이어그램" });
  text(s, "그림 읽는 법", { x: 9.75, y: 1.6, w: 3, h: 0.38, fontSize: 16, bold: true });
  guide(s, 9.75, 2.05, 3.0, [
    { h: 0.78, t: "녹음은 서버를 거쳐 글자로 바뀌고, 저장하지 않습니다." },
    { h: 0.78, t: "응급 표현이면 서버도 거치지 않고 바로 안내합니다." },
    { h: 0.78, t: "서버가 거절 규칙을 보고 이름·전화번호를 지웁니다." },
    { h: 0.78, t: "찾은 자료 3개와 질문만 OpenAI로 보냅니다." },
    { h: 0.78, t: "답을 검사해 통과한 문장만 보여 주고 읽습니다." },
  ], 13);
  term(s, 0.5, 1.6 + h + 0.25, 9.0, 0.95, [
    ["비식별화", "질문 속 이름·전화번호·주소·날짜 같은 개인 식별 표현을 외부로 보내기 직전에 지우거나 바꾸는 처리"],
  ], 13);
  s.addNotes("대화 기록은 서버 DB에 암호화해 7일만 보관하고, 서버 로그에는 질문·답 본문을 남기지 않습니다. 외부 AI에는 사용자 ID나 토큰을 보내지 않습니다.");
});

// ======================= 15. RAG 개념 =======================
S("6. RAG", () => {
  const s = content("06  RAG", "RAG: 답하기 전에 믿을 만한 자료부터 찾습니다");
  text(s, "RAG (Retrieval-Augmented Generation, 검색 증강 생성) = 먼저 자료를 검색하고, 찾은 자료를 붙여서 답을 생성하게 하는 방식", { x: 0.6, y: 1.6, w: 12.1, h: 0.75, fontSize: 16 });
  const two = [
    ["AI만 쓰면", RUST, RUST_T, ["그럴듯하지만 근거 없는 답이 나올 수 있음", "어디서 온 정보인지 말할 수 없음", "건강 정보에선 틀린 답이 곧 위험"]],
    ["RAG를 쓰면", GREEN, "E3F1E8", ["질병관리청 자료에서 관련 문단을 먼저 찾음", "그 문단을 근거로 답하게 함", "문장마다 출처를 붙여 확인할 수 있음"]],
  ];
  two.forEach(([t, c, f, items], i) => {
    const x = 0.6 + i * 6.2;
    card(s, x, 2.5, 5.9, 2.25, f);
    text(s, t, { x: x + 0.3, y: 2.65, w: 5.3, h: 0.45, fontSize: 19, bold: true, color: c });
    bullets(s, items, { x: x + 0.3, y: 3.15, w: 5.3, h: 1.5, fontSize: 15 });
  });
  const terms = [
    ["조각 (chunk)", "긴 문서를 검색하기 좋은 길이(약 600자)로 자른 단위"],
    ["임베딩", "문장의 의미를 숫자 1,024개로 바꾼 것. 의미가 비슷하면 숫자도 비슷"],
    ["의미 검색 (dense)", "질문과 의미가 가장 가까운 조각을 숫자로 비교해 찾기"],
    ["키워드 검색 (BM25)", "질문과 같은 단어가 많이 겹치는 조각을 찾기"],
  ];
  terms.forEach(([k, v], i) => {
    const x = 0.6 + i * 3.08;
    card(s, x, 5.0, 2.86, 1.7, BLUE_T);
    text(s, k, { x: x + 0.2, y: 5.15, w: 2.5, h: 0.4, fontSize: 15, bold: true, color: BLUE });
    text(s, v, { x: x + 0.2, y: 5.58, w: 2.5, h: 1.05, fontSize: 13 });
  });
});

// ======================= 16. 인덱싱·매핑 =======================
S("6. RAG", () => {
  const s = content("06  RAG ① 인덱싱과 매핑", "자료를 어떻게 쪼개고, 질환과 어떻게 연결했나");
  const w = 11.4, h = w * 800 / 2672;
  s.addImage({ path: IMG.ragModel, x: (13.333 - w) / 2, y: 1.45, w, h, altText: "RAG 데이터 모델 다이어그램" });
  const cards = [
    ["질환 ↔ 문서 매핑", "질환 6개 ↔ 문서 13개를 사람이 연결한 표. 질문에 질환 키워드(혈압 등)가 있으면 그 문서에서만 찾음"],
    ["원문 그대로 조각내기", "변경 금지(공공누리 4유형) 자료라 문장은 그대로 두고 문단 단위로만 나눔. 총 324조각"],
    ["두 가지 색인", "조각마다 의미 벡터를 미리 계산. 키워드 색인도 있지만 평가 결과(뒤 장)에 따라 꺼 둠"],
  ];
  cards.forEach(([t, d], i) => {
    const x = 0.6 + i * 4.1, y = 1.45 + h + 0.25;
    card(s, x, y, 3.8, 6.85 - y, PAPER);
    badge(s, x + 0.22, y + 0.2, String(i + 1), RUST, 0.38, 13);
    text(s, t, { x: x + 0.72, y: y + 0.2, w: 2.9, h: 0.4, fontSize: 16, bold: true });
    text(s, d, { x: x + 0.22, y: y + 0.7, w: 3.36, h: 6.85 - y - 0.8, fontSize: 14 });
  });
  s.addNotes("인덱싱 = 검색할 수 있게 미리 정리해 두는 것. 매핑 = 질환과 문서를 연결해 둔 표. 매핑이 없는 문서는 항상 검색 대상이 되지만, 지금은 13개 문서가 모두 매핑되어 있습니다.");
});

// ======================= 17. 데이터 파이프라인 =======================
S("6. RAG", () => {
  const s = content("06  RAG ② 만들 때와 질문할 때", "미리 한 번 준비하고, 질문마다 빠르게 찾습니다");
  const w = 9.0, h = w * 1152 / 2576;
  s.addImage({ path: IMG.ragPipe, x: 0.5, y: 1.6, w, h, altText: "RAG 데이터 파이프라인 다이어그램" });
  text(s, "만들 때 (한 번)", { x: 9.75, y: 1.6, w: 3, h: 0.36, fontSize: 15, bold: true, color: BLUE });
  text(s, "질병관리청 OpenAPI에서 문서를 받아 섹션별로 나누고, 약 600자로 자릅니다. 30자 미만은 버리고 Q&A는 한 조각으로 둡니다. 그다음 bge-m3로 벡터를 계산합니다.", { x: 9.75, y: 1.98, w: 3.0, h: 2.0, fontSize: 13 });
  text(s, "질문할 때 (매번)", { x: 9.75, y: 4.05, w: 3, h: 0.36, fontSize: 15, bold: true, color: RUST });
  text(s, "질문에 질환 키워드가 있으면 범위를 좁히고, 질문 벡터와 가장 비슷한 후보 50개 중 상위 3개를 답 만들기 프롬프트에 넣습니다. 앱에는 출처 라벨도 함께 보냅니다.", { x: 9.75, y: 4.43, w: 3.0, h: 2.1, fontSize: 13 });
  term(s, 0.5, 1.6 + h + 0.25, 9.0, 0.85, [
    ["코사인 유사도", "두 벡터가 가리키는 방향이 얼마나 비슷한지를 나타내는 값. 의미가 비슷할수록 1에 가깝습니다."],
  ], 13);
});

// ======================= 18. 검색 방식 결정 =======================
S("6. RAG", () => {
  const s = content("06  RAG ③ 검색 방식을 정한 방법", "직접 만든 평가 문항으로 비교해 정했습니다");
  s.addChart(pres.charts.BAR, [{ name: "3위 안 적중 (107문항 중)", labels: ["키워드만 (BM25)", "e5 하이브리드 (기존)", "bge-m3 하이브리드", "bge-m3 의미 검색만"], values: [74, 93, 96, 103] }], {
    x: 0.5, y: 1.55, w: 7.2, h: 5.0, barDir: "bar",
    chartColors: [HEX.accent3, HEX.accent3, HEX.accent2, HEX.accent1],
    showValue: true, dataLabelPosition: "outEnd", dataLabelFontSize: 14, dataLabelColor: HEX.dk1, dataLabelFontFace: "+mn-lt",
    catAxisLabelFontSize: 13, catAxisLabelColor: HEX.dk1, catAxisLabelFontFace: "+mn-lt", catAxisOrientation: "maxMin",
    valAxisHidden: true, valAxisMinVal: 0, valAxisMaxVal: 115, valGridLine: { style: "none" }, catGridLine: { style: "none" },
    showLegend: false, showTitle: true, title: "정답 조각이 검색 상위 3개 안에 든 질문 수 (107문항)", titleFontSize: 14, titleColor: HEX.dk1, titleFontFace: "+mn-lt",
    barGapWidthPct: 55,
  });
  text(s, "어떻게 평가했나", { x: 8.1, y: 1.6, w: 4.6, h: 0.4, fontSize: 17, bold: true });
  bullets(s, [
    "공공 자료로 답할 수 있는 질문 107개를 미리 만들고, 질문마다 정답 문서와 문구를 지정",
    "검색 결과 상위 3개 안에 정답 조각이 들어오면 '적중'",
  ], { x: 8.1, y: 2.05, w: 4.6, h: 1.7, fontSize: 14 });
  text(s, "무엇을 골랐나", { x: 8.1, y: 3.85, w: 4.6, h: 0.4, fontSize: 17, bold: true });
  bullets(s, [
    "두 방식을 섞으면 더 좋을 거라 예상했지만, 의미 검색만 쓸 때 가장 높았음 (103개)",
    "키워드 점수가 오히려 순위를 흐렸음",
    { text: "결정: bge-m3 의미 검색만 사용. 하이브리드는 서버 설정 스위치로 남김", bold: true },
  ], { x: 8.1, y: 4.3, w: 4.6, h: 2.5, fontSize: 14 });
  s.addNotes("2026-12-04 평가 기준입니다. e5는 처음 기기 안에서 쓰던 임베딩 모델이고, 서버로 옮기면서 Cloudflare Workers AI에서 바로 쓸 수 있는 다국어 모델 bge-m3로 바꿨습니다.");
});

// ======================= 19. 의료 안전 =======================
S("7. 의료 안전·개인정보", () => {
  const s = content("07  의료 안전", "답보다 안전이 먼저: 세 겹의 관문");
  const gates = [
    ["응급 확인", "가장 먼저", ["가슴 통증·의식 저하·마비·자해 같은 표현", "→ 다른 처리 없이 '의료기관 또는 119에 연락' 안내"]],
    ["질문 규칙", "답을 만들기 전", ["진단: \"무슨 병이에요?\"", "약 용량·처방 변경: \"반 알만 먹어도 돼요?\"", "영양 결핍 판정, 의사 진단 평가", "→ AI를 부르지 않고 정해진 안내문"]],
    ["답 검사", "보여 주기 전", ["인용한 출처가 실제 검색 결과에 있는지 확인", "'예방' 같은 금지 표현 검사", "→ 위반이나 오류가 있으면 그 답은 보여 주지 않음"]],
  ];
  gates.forEach(([t, when, items], i) => {
    const x = 0.6 + i * 4.2;
    card(s, x, 1.6, 3.75, 3.55, i === 0 ? RUST_T : PAPER);
    badge(s, x + 0.25, 1.82, String(i + 1), RUST);
    text(s, t, { x: x + 0.85, y: 1.8, w: 2.7, h: 0.45, fontSize: 19, bold: true });
    text(s, when, { x: x + 0.85, y: 2.25, w: 2.7, h: 0.3, fontSize: 12.5, color: GRAY });
    bullets(s, items, { x: x + 0.25, y: 2.8, w: 3.3, h: 2.65, fontSize: 14 });
    if (i < 2) arrow(s, x + 3.79, 3.5, 0.38, RUST);
  });
  term(s, 0.6, 5.45, 12.1, 1.0, [
    ["fail-closed", "확실하지 않거나 검사 중 오류가 나면 '막는 쪽'으로 처리하는 원칙. 질문 규칙은 패턴 규칙과 분류기 중 하나라도 거절이면 거절합니다."],
  ], 13.5);
  s.addNotes("앱은 응급 여부를 판정하지 않습니다. 응급으로 보이는 표현에 고정 안내를 보여 줄 뿐입니다. 안전 고지는 '내 정보 > 앱 사용시 유의사항'에 항상 펼쳐 둡니다.");
});

// ======================= 20. 개인정보 =======================
S("7. 의료 안전·개인정보", () => {
  const s = content("07  개인정보", "무엇을 어디에, 얼마나 두는지 정해 두었습니다");
  const hdr = { bold: true, color: WHITE, fill: { color: NAVY }, fontSize: 13.5, valign: "middle" };
  const cell = (t, o = {}) => ({ text: t, options: { fontSize: 14, valign: "middle", ...o } });
  const rows = [
    [{ text: "데이터", options: hdr }, { text: "어디에", options: hdr }, { text: "얼마나", options: hdr }, { text: "외부로 가는 곳", options: hdr }],
    [cell("목소리 녹음", { bold: true }), cell("저장하지 않음"), cell("글자로 바꾼 즉시 폐기"), cell("OpenAI 음성 인식")],
    [cell("질문 글자", { bold: true }), cell("저장 전 개인 식별 표현 제거"), cell("—"), cell("OpenAI 답 생성")],
    [cell("대화 기록", { bold: true }), cell("서버 DB (암호화)"), cell("7일, 직접 삭제 가능"), cell("없음")],
    [cell("체크인 요약", { bold: true }), cell("서버 DB (요약 암호화)"), cell("90일"), cell("연결한 가족 (개발 중)")],
    [cell("내 질환 선택", { bold: true }), cell("서버 DB"), cell("탈퇴할 때까지"), cell("AI에 보내지 않음")],
    [cell("답 문장", { bold: true }), cell("—"), cell("—"), cell("ElevenLabs 읽어 주기")],
  ];
  s.addTable(rows, { x: 0.6, y: 1.6, w: 8.0, colW: [1.7, 2.45, 1.95, 1.9], rowH: 0.7, border: { type: "solid", color: "D5DAE1", pt: 1 }, fill: { color: WHITE }, color: INK, fontFace: THEME.bodyFontFace });
  text(s, "지키는 원칙", { x: 9.0, y: 1.6, w: 3.7, h: 0.4, fontSize: 17, bold: true });
  bullets(s, [
    "카카오에서는 회원번호·닉네임만 받음",
    "외부 AI에 사용자 ID·토큰을 보내지 않음",
    "서버 로그엔 질문·답 본문을 남기지 않음",
    "탈퇴하면 모든 데이터를 즉시 지우고 카카오 연결도 끊음",
    "건강정보 처리, 국외 이전 동의를 항목별로 따로 받음",
  ], { x: 9.0, y: 2.1, w: 3.7, h: 3.5, fontSize: 14 });
  text(s, "Cloudflare·OpenAI·ElevenLabs는 국외에 있어 '국외 이전'에 해당하며, 동의서에 회사·국가·목적·보유 기간을 적습니다.", { x: 9.0, y: 5.75, w: 3.7, h: 1.0, fontSize: 11.5, color: GRAY });
});

// ======================= 21. 개발 파이프라인 =======================
S("8. 개발 파이프라인", () => {
  const s = content("08  개발 파이프라인", "AI 에이전트와 함께, 단계를 나눠 만들었습니다");
  const st = [["Planning", "범위·완료 기준(AC)"], ["Architecture", "설계·작업 순서"], ["Implementation", "코드·단위 테스트"], ["Code Review", "다른 에이전트가 검토"], ["Basic QA", "시뮬레이터·기기 실행"]];
  st.forEach(([t, d], i) => {
    const x = 0.6 + i * 2.48;
    s.addShape(pres.shapes.CHEVRON, { x, y: 1.7, w: 2.4, h: 1.0, fill: { color: i === 3 ? RUST : NAVY }, line: { color: WHITE, width: 0 } });
    text(s, t, { x: x + 0.35, y: 1.7, w: 1.75, h: 1.0, fontSize: 13.5, bold: true, color: WHITE, align: "center", valign: "middle" });
    text(s, d, { x: x + 0.05, y: 2.85, w: 2.3, h: 0.45, fontSize: 13.5, align: "center" });
  });
  const rules = [
    ["만든 쪽과 검토하는 쪽을 나눔", "리뷰와 QA는 코드를 쓰지 않은 별도 에이전트가 새 맥락에서 합니다. 자기 점검을 독립 리뷰로 치지 않습니다."],
    ["결함은 되돌려 보냄", "리뷰·QA는 코드를 고치지 않고, 수정은 구현 단계로 돌려보낸 뒤 리뷰부터 다시 통과시킵니다."],
    ["위험도에 따라 모델 배정", "개인정보·의료 안전이 걸린 설계와 리뷰는 상위 모델, 화면 수정·문서 작업은 가벼운 모델이 맡습니다."],
  ];
  rules.forEach(([t, d], i) => {
    const x = 0.6 + i * 4.1;
    card(s, x, 3.85, 3.8, 2.1, PAPER);
    text(s, t, { x: x + 0.25, y: 4.0, w: 3.3, h: 0.45, fontSize: 16, bold: true });
    text(s, d, { x: x + 0.25, y: 4.5, w: 3.3, h: 1.4, fontSize: 13.5 });
  });
  term(s, 0.6, 6.15, 12.1, 0.7, [["AC (수용 기준)", "\"이것이 되면 완료\"라고 미리 정해 두는 확인 항목. 리뷰와 QA는 AC를 기준으로 통과 여부를 판단합니다."]], 13);
  s.addNotes("예: '복약 일정 여러 개' 기능은 다섯 단계를 거쳐 코드 리뷰 3회차에 통과했고, iOS UI 테스트 22개를 모두 통과했습니다. 제품 결정은 단계마다 개발자가 직접 내렸습니다.");
});

// ======================= 22. 시행착오 ① OCR =======================
S("9. 시행착오", () => {
  const s = content("09  시행착오 ① 시도했다가 되돌린 것", "약봉투 사진으로 알람 만들기 → 직접 입력으로 되돌림");
  const boxes = [
    ["시도", "약봉투를 촬영하면 글자를 읽어(OCR) 복약 시간과 횟수로 알람을 자동으로 만드는 기능", PAPER, INK],
    ["문제", "실제 약봉투 사진에서 자주 틀림. 표시하지 않은 '취침전'을 답으로 읽고, '4정씩2회1일분' 같은 붙여 쓴 표기와 손글씨 숫자를 놓침", RUST_T, RUST],
    ["원인", "약국 봉투는 인쇄된 선택지 중 하나에 동그라미·체크를 하는 방식. OCR은 표시와 상관없이 인쇄된 글자를 모두 읽음", PAPER, INK],
    ["판단", "더 좋은 OCR 엔진으로 바꿔도 풀리지 않는 문제라고 보고 기능 전체를 되돌림. 알람은 3단계 직접 입력으로", NAVY, WHITE],
  ];
  boxes.forEach(([t, d, f, c], i) => {
    const x = 0.6 + (i % 2) * 6.2, y = 1.6 + Math.floor(i / 2) * 2.25;
    card(s, x, y, 5.9, 2.0, f);
    text(s, t, { x: x + 0.3, y: y + 0.2, w: 5.3, h: 0.42, fontSize: 18, bold: true, color: f === NAVY ? WHITE : c });
    text(s, d, { x: x + 0.3, y: y + 0.7, w: 5.3, h: 1.2, fontSize: 14.5, color: f === NAVY ? WHITE : INK });
  });
  text(s, [
    { text: "배운 점  ", options: { bold: true, color: RUST } },
    { text: "다시 한다면 '글자 읽기'가 아니라 '어디에 표시했는지 찾기', 또는 읽은 선택지 중 사용자가 고르게 하는 방식이 필요합니다.", options: {} },
  ], { x: 0.6, y: 6.15, w: 12.1, h: 0.65, fontSize: 15 });
});

// ======================= 23. 시행착오 ② ③ =======================
S("9. 시행착오", () => {
  const s = content("09  시행착오 ② ③ 시도했다가 바꾼 것", "구조와 연결 방식도 부딪히며 바꿨습니다");
  const cases = [
    ["기기 안 AI → 서버로", [
      ["시도", "개인정보를 기기 밖으로 내보내지 않으려고 음성 인식(Whisper)과 검색 모델(e5)을 앱 안에 넣음"],
      ["문제", "앱이 약 530MB로 커지고, 압축한 모델은 기기마다 검색 결과가 미세하게 달라져 검증이 어려움"],
      ["선택", "카카오 로그인 + 서버 구조로 전환. 모델은 앱에서 빼고 서버에서 처리. 검색 모델을 앱 업데이트 없이 바꿀 수 있게 됨"],
    ]],
    ["LLM 연결이 막힘 → 공급자 변경", [
      ["시도", "학교에서 제공하는 LLM API(ChatKHU)를 중계 서버에서 호출"],
      ["문제", "Mac에서는 되는데 서버에서는 '이 IP는 허용되지 않음' 오류"],
      ["선택", "Cloudflare 서버는 요청마다 나가는 IP가 바뀌어 허용 목록에 넣을 수 없음 → OpenAI를 직접 호출하고, 모델 이름은 서버 설정값으로 분리"],
    ]],
  ];
  cases.forEach(([t, rows], i) => {
    const x = 0.6 + i * 6.2;
    text(s, t, { x, y: 1.6, w: 5.9, h: 0.45, fontSize: 19, bold: true, color: i ? BLUE : RUST });
    rows.forEach(([k, v], j) => {
      const y = 2.2 + j * 1.5;
      card(s, x, y, 5.9, 1.35, j === 2 ? NAVY : PAPER);
      text(s, k, { x: x + 0.25, y: y + 0.15, w: 0.9, h: 0.4, fontSize: 15, bold: true, color: j === 2 ? WHITE : (j === 1 ? RUST : GRAY) });
      text(s, v, { x: x + 1.15, y: y + 0.12, w: 4.55, h: 1.12, fontSize: 13.5, valign: "middle", color: j === 2 ? WHITE : INK });
    });
  });
  s.addNotes("서버 구조로 바꾸면서 개인정보 원칙도 다시 세웠습니다(7장): 녹음 미저장, 비식별화, 대화 암호화 7일 보관, 탈퇴 시 즉시 삭제.");
});

// ======================= 24. 한계와 향후 =======================
S("10. 한계와 향후 계획", () => {
  const s = content("10  한계와 향후 계획", "남은 한계와 다음 단계");
  card(s, 0.6, 1.6, 5.9, 5.2, PAPER);
  text(s, "지금의 한계", { x: 0.9, y: 1.8, w: 5.3, h: 0.45, fontSize: 19, bold: true, color: RUST });
  bullets(s, [
    "실제 사용자 검증 전: 개발자 iPhone 1대와 Android 에뮬레이터에서만 확인",
    "정보 범위가 질병관리청 자료 6개 질환으로 한정",
    "참여자에게 켜기 전 확인 필요: 기관 연구윤리(IRB), 질병관리청의 대화체 변환 허용, 전문가 검토",
    "거절 분류기 기준값은 아직 잠정값",
    "외부 AI 사용에 따른 국외 이전",
  ], { x: 0.9, y: 2.4, w: 5.35, h: 4.3, fontSize: 14.5 });
  text(s, "다음 단계", { x: 7.0, y: 1.8, w: 5.6, h: 0.45, fontSize: 19, bold: true, color: BLUE });
  const next = [
    ["가족 소식 완성", "가족 기기로 보내는 푸시 연결과 앱 화면"],
    ["복용 기록 단순화", "'복용함 / 미복용' 두 가지로 줄이고 알림 버튼도 하나로"],
    ["실기기 검증", "잠금화면 알림 버튼, 앱 업데이트 후 데이터 유지, 동기화"],
    ["14일 사용자 연구", "iPhone 참여자 대상, 동의 절차와 기관 회신 후 진행"],
  ];
  next.forEach(([t, d], i) => {
    const y = 2.4 + i * 1.08;
    badge(s, 7.0, y + 0.04, String(i + 1), BLUE, 0.42, 14);
    text(s, t, { x: 7.6, y, w: 5.1, h: 0.4, fontSize: 16.5, bold: true });
    text(s, d, { x: 7.6, y: y + 0.4, w: 5.1, h: 0.5, fontSize: 13.5, color: GRAY });
  });
});

// ======================= 25. 마무리 =======================
S("10. 한계와 향후 계획", () => {
  const s = pres.addSlide({ masterName: "DARK", sectionTitle: sectionNow });
  s.addText("감사합니다", { placeholder: "title" });
  const pts = [["쉽게", "큰 글자 · 큰 버튼 · 목소리"], ["근거 있게", "공공 자료 RAG + 문장별 출처"], ["안전하게", "세 겹의 관문, 최소한의 개인정보"]];
  pts.forEach(([t, d], i) => {
    const x = 0.9 + i * 3.9;
    text(s, t, { x, y: 3.85, w: 3.6, h: 0.5, fontSize: 22, bold: true, color: "F4B8A0" });
    text(s, d, { x, y: 4.4, w: 3.6, h: 0.45, fontSize: 15, color: WHITE });
  });
  text(s, "질문 받겠습니다", { x: 0.9, y: 6.2, w: 6, h: 0.45, fontSize: 16, color: WHITE });
});

// ---------- build ----------
(async () => {
  let n = 0;
  let lastSection = null;
  for (const sl of slides) {
    n++;
    if (ONLY && n !== ONLY) continue;
    if (sl.section !== lastSection) { pres.addSection({ title: sl.section }); lastSection = sl.section; }
    sectionNow = sl.section;
    sl.fn();
  }
  await pres.writeFile({ fileName: OUT });
  await applyTheme(OUT, THEME);
  console.log("wrote", OUT, ONLY ? `(slide ${ONLY})` : `(${slides.length} slides)`);
})();
