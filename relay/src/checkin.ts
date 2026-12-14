// POST /v1/checkin/reply (docs/checkin-plan.md §3-§6, 2026-12-07): the user's answer to the morning/evening
// "몸은 어떠세요?" check-in.
//
// Order (plan §3): S4 normalize → S5 emergency words (as /v1/ask: the same stop line) → question rules (a question is
// answered only by /v1/ask: `{"t":"route","to":"ask"}`) → one JSON-object LLM call that returns
// {intent, reply, summary} → the reply passes the everyday-reply check or is replaced by a fixed sentence. When the rules
// and the model cannot tell, the reply is treated as NOT a question (no medical answer) and a fixed pointer to 건강 질문
// is added. A model failure is handled the same way, and so is a reply that mentions symptoms or medicine.
//
// Privacy and safety rules (MVP §6.9-7, §7.1; reviewers check this file):
//  - a signed-in account on a consent text that covers the check-in (CHECKIN_CONSENT_VERSIONS) is required; the legacy
//    install token has no user and is refused (401)
//  - the reply, prompt and summary are never logged; the log line carries only status, latency and codes
//    (LogEntry.checkin: slot, intent, reply source, summary write; LogEntry.history_write)
//  - the upstream LLM receives only the fixed system prompt, the slot word and the de-identified (S9) reply: never the
//    app's prompt text, the user id, conditions, request/turn ids or tokens
//  - the reply shown is one the model wrote AND that passed checkEverydayReply (no disease, cause, medicine, dose,
//    treatment, hospital, advice, prognosis, number, question), or the fixed FALLBACK_REPLY
//  - with HEALTH_DATA_KEY the exchange is stored encrypted as a conversation turn (7 days) and, for a non-question,
//    a one-sentence summary (90 days, first write wins per local day and slot); without the key nothing is stored
//
// Response: 200 text/event-stream in the /v1/ask framing: each `data: {"delta": …}` is one complete NDJSON line + "\n",
// then `{"done":true,"usage":{"credits":null}}`. Lines:
//   {"t":"stop","reason":"emergency","notice":{"code","text","ids"}}   emergency words (as /v1/ask); code is the matched
//                                     entry's notice: emergency | emergency_self_harm (no number) | emergency_blood_overdose (119)
//   {"t":"stop","reason":"empty","notice":null}                                   nothing left after S4
//   {"t":"route","to":"ask"} {"t":"end"}                                          a question: send it to /v1/ask
//   {"t":"general","text":…} [{"t":"general","text":GUIDANCE}] {"t":"end"}        the everyday reply

import { sseEvent } from "./contract.ts";
import { checkinConsentAccepted } from "./auth.ts";
import { healthKey } from "./crypto.ts";
import {
  CHECKIN_OUTCOME,
  CHECKIN_STATES,
  storeCheckinSummary,
  storeTurn,
  type CheckinSlot,
  type CheckinState,
  type CheckinSummary,
} from "./history.ts";
import { CHECKIN_REPLY_PROMPT_FILE } from "./qa/bundled-checkin-prompt.ts";
import { Deidentifier } from "./qa/deidentifier.ts";
import { EmergencyDetector, Normalizer } from "./qa/normalizer.ts";
import { DefaultAnswerTextRules } from "./qa/output-checker.ts";
import { bundledQaRules, type QaRules } from "./qa/rules.ts";
import { normalizedQuestion, type EmergencyNotice } from "./qa/types.ts";
import { upstreamUrl } from "./upstream.ts";
import { authConfigured, authenticate, jsonError, type AuthResult, type Deps, type Env, type LogEntry } from "./worker.ts";
import { ALERT_KINDS, recordAlert } from "./family.ts";

export const CHECKIN_PROMPT = CHECKIN_REPLY_PROMPT_FILE.replace(/\n+$/u, "");
export const CHECKIN_PROMPT_VERSION = "checkin-reply.ko/draft-2026-12-07";
/** Plan §3: shown when the model's reply fails the check or the model call fails. */
export const FALLBACK_REPLY = "말씀해 주셔서 고마워요. 기록해 둘게요.";
/** Plan §3-4: added when the reply could not be classified (ambiguous, or no model answer) or mentions symptoms or medicine. */
export const GUIDANCE = "궁금한 점은 건강 질문에서 물어보세요.";

export const CHECKIN_LIMITS = {
  maxBodyBytes: 8 * 1024,
  maxReplyChars: 1_000,
  maxPromptChars: 200,
  maxReplyOutChars: 120,
  maxReplySentences: 2,
  maxSummaryChars: 120,
  maxSymptoms: 5,
  maxSymptomChars: 20,
  /** Cap on the upstream response body read (a one-object JSON answer is far smaller). */
  maxUpstreamBytes: 64 * 1024,
} as const;
const MAX_COMPLETION_TOKENS = 2048;

export interface CheckinRequest {
  turnId: string;
  slot: CheckinSlot;
  localDate: string;
  prompt: string;
  reply: string;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const CHECKIN_KEYS: ReadonlySet<string> = new Set(["request_id", "turn_id", "slot", "local_date", "prompt", "reply"]);
const SLOTS: ReadonlySet<string> = new Set(["morning", "night"]);
/** The app's two check-in questions (composeApp CheckinSlot.prompt); any other prompt text is 400. */
export const CHECKIN_PROMPTS: ReadonlySet<string> = new Set(["좋은 아침이에요. 오늘 몸은 어떠세요?", "오늘 하루 몸은 어떠셨어요?"]);

/** A real calendar day in YYYY-MM-DD (years 2000-2099). */
export function isLocalDate(v: string): boolean {
  const m = /^(20\d\d)-(\d\d)-(\d\d)$/.exec(v);
  if (m === null) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = new Date(Date.UTC(y, mo - 1, d));
  return t.getUTCFullYear() === y && t.getUTCMonth() === mo - 1 && t.getUTCDate() === d;
}

/** Strict body check: every key required, unknown keys rejected. Null for any invalid body (no reason: it could echo content). */
export function parseCheckinRequest(raw: string): CheckinRequest | null {
  if (new TextEncoder().encode(raw).length > CHECKIN_LIMITS.maxBodyBytes) return null;
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const o = body as Record<string, unknown>;
  const keys = Object.keys(o);
  if (keys.length !== CHECKIN_KEYS.size || keys.some((k) => !CHECKIN_KEYS.has(k))) return null;
  if (typeof o.request_id !== "string" || !UUID_RE.test(o.request_id)) return null;
  if (typeof o.turn_id !== "string" || !UUID_RE.test(o.turn_id)) return null;
  if (typeof o.slot !== "string" || !SLOTS.has(o.slot)) return null;
  if (typeof o.local_date !== "string" || !isLocalDate(o.local_date)) return null;
  if (typeof o.prompt !== "string" || o.prompt.trim().length === 0 || o.prompt.length > CHECKIN_LIMITS.maxPromptChars || !CHECKIN_PROMPTS.has(o.prompt)) return null;
  if (typeof o.reply !== "string" || o.reply.trim().length === 0 || o.reply.length > CHECKIN_LIMITS.maxReplyChars) return null;
  return { turnId: o.turn_id.toLowerCase(), slot: o.slot as CheckinSlot, localDate: o.local_date, prompt: o.prompt, reply: o.reply };
}

// ---- question rules (plan §3-2) -----------------------------------------------------------------------------------

/** Every Hangul syllable whose final consonant is ㄴ (은, 는, 인, 한, 신, 픈, …), except 뭔 (뭔가 = "something"). */
const NIEUN_FINAL = Array.from({ length: 19 * 21 }, (_, i) => String.fromCharCode(0xac00 + i * 28 + 4))
  .filter((c) => c !== "뭔")
  .join("");

/** End of a word: punctuation, space or the end of the text. */
const B = "(?=[\\s.,!~…。]|$)";
/** End of a sentence: only spaces, then sentence punctuation or the end of the text ("…인가 봐요" is not an end). */
const E = "(?=\\s*(?:[.!~…。?？]|$))";

/**
 * Rules that mark the user's reply as containing a question (then only /v1/ask answers it). They are kept to
 * unambiguous forms: a real '?', or a question ending at the END of a sentence (~까요, ~나요, ~ㄴ가요, ~냐, ~어도
 * 돼요), or a question word with a question-shaped verb. Everyday forms that look alike stay statements
 * (test/checkin.test.ts): "몸살인가 봐요", "넘어질까 봐", "먹을까 말까 하다가", "괜찮냐 하더라고요", "가야 하나 싶어요",
 * "걸어도 괜찮아요", "먹어도 돼서", "어떻게 하다 보니", "언제 그랬냐는 듯", "무슨 약인지", "뭐 먹으면 체해요",
 * "궁금해요", "열이 나요", "아까", "그러니까요", "언제부턴가", "왜냐하면". Anything not caught here goes to the model,
 * and an ambiguous or failed model answer is treated as NOT a question.
 */
export const QUESTION_RULES: ReadonlyArray<readonly [string, RegExp]> = [
  ["question_mark", /[?？]/u],
  // ~ㄹ까(요), ~을까 ending the sentence: not 아까 (earlier), ~니까(요) (because / agreement), ~까 봐, ~까 말까
  ["kka", new RegExp(`[가-힣](?<![아니])까요?${E}`, "u")],
  // ~나요 only after these stems, sentence-final: 열이 나요, 땀이 나요, 친구 만나요 are statements
  ["nayo", new RegExp(`(?:되|하|있|없|괜찮|좋|맞|먹|드|았|었|였|겠|많|높|낮|싶|않|아프|나|가|오|해|돼|싫)나요${E}`, "u")],
  // ~나 sentence-final: 괜찮나, 되나, 먹어야 하나 (not 가야 하나 싶어요)
  ["na", new RegExp(`(?:되|돼|있|없|괜찮|맞|좋)나${E}|야\\s?하나${E}`, "u")],
  // ~ㄴ가(요) sentence-final: 괜찮은가요, 있으신가요, 아픈 건가; not 몸살인가 봐요, 언제부턴가, 누군가, 뭔가
  ["ga", new RegExp(`(?<![부어누언터])[${NIEUN_FINAL}]가요?${E}|어떤가요?${E}`, "u")],
  // ~냐 sentence-final: 먹어도 되냐 (not 괜찮냐 하더라고요, 그랬냐는 듯)
  ["nya", new RegExp(`[가-힣]냐${E}`, "u")],
  // permission ending the sentence: 먹어도 돼(요), 찜질해도 돼요 (not 걸어도 괜찮아요, 먹어도 돼서; 되나/될까/괜찮을까 are above)
  ["permission", new RegExp(`(?:어|아|해|여|워|셔|져|쳐|켜|봐|와)도\\s?(?:돼|되)요?${E}`, "u")],
  // 어떻게 해야/하면/하죠 (not 어떻게든, 어떻게 하다 보니), 어떡하죠, 어쩌죠
  ["how", new RegExp(`어떻게\\s?(?:해야|하면|하죠|하지${E}|해요?${E})|어떡하(?:죠|지|나|면)|어쩌(?:죠|지)${E}`, "u")],
  ["why", /왜(?!냐)/u],
  // 언제 먹어요, 언제 하는 게 좋아요 (not 언제부턴가, 언제나, 언제든, 언제 그랬냐는 듯)
  ["when", /언제(?!\s?(?:부턴가|부터인가|부터|나|든|그랬|적))/u],
  // 뭘 먹으면 좋아, 뭐예요, 무슨 운동이 좋아, 어떤 음식을 (not 뭐 먹으면 체해요, 무슨 약인지, 뭐 그럭저럭)
  [
    "what",
    new RegExp(
      `(?:뭐|뭘|무엇)(?:가|를|을)?\\s?(?:먹|드|마시|마셔|해|하)[가-힣]*\\s?(?:좋|괜찮|돼|되|나아)|(?:뭐|뭘|무엇)(?:예요|에요|이에요|죠|지)${E}|무슨\\s?(?:약|병|음식|운동|뜻|이유|방법)(?!인지)|어떤\\s?(?:약|음식|운동|게|걸|것)(?!인지)`,
      "u",
    ),
  ],
  // 얼마나 먹어야 해, 얼마나 해야 해요 (not 얼마나 먹었는지)
  ["how_much", /얼마나\s?(?:먹|드|하|해|자|걸|마시|마셔)[가-힣]*야\s?(?:해|하|돼|되)/u],
  // asking to be told (not 궁금해요: "손주 소식이 궁금해요"; not 알려 주더라고요)
  ["ask_words", /알려\s?(?:줘|주세요|주실|줄래|주시겠|주라)|가르쳐\s?(?:줘|주세요|주실|줄래)|여쭤|물어\s?(?:보고\s?싶|보려고|봐도)/u],
];

/** The first question rule that matches the (normalized) reply, or null when the rules cannot tell. */
export function questionRule(text: string): string | null {
  return QUESTION_RULES.find(([, re]) => re.test(text))?.[0] ?? null;
}

/**
 * Broad question markers for the MODEL's reply (not the user's): a check-in reply must never ask anything back, so
 * here a false hit is fine (the fixed sentence is shown instead).
 */
const REPLY_QUESTION_MARKERS = new RegExp(
  `[?？]|(?<![아니])까요|[가-힣](?<![아니])까${B}|나요|[가-힣]냐${B}|(?<![부어누언터])[${NIEUN_FINAL}]가요?${B}|` +
    `어떠(?:세요|셨|신)|어떻게(?!든)|왜(?!냐)|언제|궁금|알려\\s?(?:줘|주)`,
  "u",
);

// ---- everyday-reply check (plan §3-3) -----------------------------------------------------------------------------

/**
 * Words an everyday check-in reply may not contain. Deliberately broad: a false hit only means the fixed sentence is
 * shown instead, which is always safe.
 */
export const REPLY_DENYLIST: ReadonlyArray<readonly [string, RegExp]> = [
  ["latin_or_digit", /[A-Za-z0-9０-９]/u],
  ["disease", /병|질환|증후군|고혈압|저혈압|혈압|당뇨|혈당|암(?!기)|치매|뇌졸중|중풍|감기|독감|염증|[위장폐비]염|관절|골다공|빈혈|우울|협심|심근|부정맥|디스크|코로나|콜레스테롤/u],
  ["cause", /때문|탓|원인|증상|부작용|의심|진단|가능성|탈수|스트레스/u],
  ["medicine", /약(?!간|속)|복용|처방|용량|진통|해열|영양제|파스|연고|주사|알씩/u],
  ["treatment", /치료|진료|진찰|검사|수술|처치|찜질|마사지|스트레칭|재활|입원|소독|침\s?맞/u],
  ["care", /의사|의원|보건소|응급|구급|일일구|전문가|상담|선생님|간호/u],
  [
    "advice",
    /드세요|드시고|드시면|드셔|먹|마시|마셔|섭취|운동|식사|음식|물을|수분|잠을|수면|체온|맥박|재\s?보|재세요|측정|조심|주의|피하|삼가|챙기|주무|쉬세요|쉬시|쉬어|누워|누우|하세요|보세요|하시면|해\s?보시|차\s?한|따뜻하게\s?하|시면\s?좋겠/u,
  ],
  ["prognosis", /나아|나으|낫|좋아질|괜찮아질|회복|금방\s?나|곧\s?나|내리길|가라앉|걱정\s?(?:마|없)/u],
];

/**
 * The user's reply mentions a disease, symptom, cause, medicine, treatment or care word (the denylist vocabulary plus
 * common symptom words): the everyday reply then also gets the fixed pointer to 건강 질문 (plan §3-4).
 */
const HEALTH_MENTION: ReadonlyArray<RegExp> = [
  ...REPLY_DENYLIST.filter(([id]) => ["disease", "cause", "medicine", "treatment", "care"].includes(id)).map(([, re]) => re),
  /아프|아파|아팠|아픈|통증|쑤시|저리|저려|시려|시리|붓|부었|열이|열나|기침|가래|콧물|어지|두통|몸살|체했|체해|소화|설사|변비|메스|구토|숨|가슴|답답|떨려|떨리|가려|피가|멍/u,
];

export function mentionsHealth(text: string): boolean {
  return HEALTH_MENTION.some((re) => re.test(text));
}

/** The violated rule id, or null when the reply may be shown (1-2 sentences, no question, nothing medical). */
export function checkEverydayReply(text: string): string | null {
  const t = text.trim();
  if (t.length === 0 || t.length > CHECKIN_LIMITS.maxReplyOutChars) return "length";
  if (/[\n\r<>{}[\]"`]/u.test(t)) return "markup";
  const sentences = t.split(/[.!。]+/u).filter((s) => s.trim().length > 0);
  if (sentences.length > CHECKIN_LIMITS.maxReplySentences) return "sentences";
  if (questionRule(t) !== null || REPLY_QUESTION_MARKERS.test(t)) return "question";
  const hit = REPLY_DENYLIST.find(([, re]) => re.test(t));
  if (hit !== undefined) return hit[0];
  const general = DefaultAnswerTextRules.violation(t);
  return general === null ? null : `answer_rule:${general}`;
}

// ---- the model call ---------------------------------------------------------------------------------------------

export type ModelIntent = "statement" | "question" | "ambiguous";

export interface ModelAnswer {
  intent: ModelIntent;
  reply: string;
  /** Null when the model's summary was missing or malformed (the reply is still used). */
  summary: { state: CheckinState; content: CheckinSummary } | null;
}

const SLOT_WORD: Record<CheckinSlot, string> = { morning: "아침", night: "저녁" };

/** System prompt + one user message: the slot word and the de-identified reply. Nothing else can reach the model. */
export function checkinMessages(slot: CheckinSlot, deidentifiedReply: string): { role: "system" | "user"; content: string }[] {
  const reply = deidentifiedReply.replace(/\[(대답|시간)\]/gu, "($1)").replace(/\s*\n\s*/gu, " ").trim();
  return [
    { role: "system", content: CHECKIN_PROMPT },
    { role: "user", content: `[시간]\n${SLOT_WORD[slot]}\n\n[대답]\n${reply}` },
  ];
}

/**
 * Non-streaming Chat Completions body with a JSON object answer (plan §3-2). No `temperature` (as upstream.ts: some GPT
 * models reject anything but the default), no user, ids or tokens; the answer's shape and the reply are checked here.
 */
export function checkinUpstreamBody(env: Pick<Env, "MODEL_ID" | "REASONING_EFFORT">, messages: { role: string; content: string }[]): string {
  const body: Record<string, unknown> = {
    model: env.MODEL_ID,
    messages,
    response_format: { type: "json_object" },
    stream: false,
    max_completion_tokens: MAX_COMPLETION_TOKENS,
  };
  if (env.REASONING_EFFORT) body.reasoning_effort = env.REASONING_EFFORT;
  return JSON.stringify(body);
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === "object" && v !== null && !Array.isArray(v);

/** The model's JSON object, or null when it is not one of the allowed shapes (then the fixed fallback is used). */
export function parseModelAnswer(content: string): ModelAnswer | null {
  let o: unknown;
  try {
    o = JSON.parse(content.trim().replace(/^```(?:json)?\s*/u, "").replace(/\s*```$/u, ""));
  } catch {
    return null;
  }
  if (!isObj(o)) return null;
  if (o.intent !== "statement" && o.intent !== "question" && o.intent !== "ambiguous") return null;
  if (typeof o.reply !== "string") return null;
  return { intent: o.intent, reply: o.reply.trim(), summary: parseSummary(o.summary) };
}

function parseSummary(v: unknown): ModelAnswer["summary"] {
  if (!isObj(v)) return null;
  const summary = typeof v.summary === "string" ? v.summary.replace(/\s+/gu, " ").trim() : "";
  if (summary.length === 0 || summary.length > CHECKIN_LIMITS.maxSummaryChars) return null;
  const state: CheckinState = (CHECKIN_STATES as readonly unknown[]).includes(v.state) ? (v.state as CheckinState) : "unknown";
  const symptoms = Array.isArray(v.symptoms)
    ? [
        ...new Set(
          v.symptoms
            .filter((s): s is string => typeof s === "string")
            .map((s) => s.trim())
            .filter((s) => s.length > 0 && s.length <= CHECKIN_LIMITS.maxSymptomChars),
        ),
      ].slice(0, CHECKIN_LIMITS.maxSymptoms)
    : [];
  return { state, content: { summary, symptoms } };
}

// ---- the pipeline -----------------------------------------------------------------------------------------------

type Line = Record<string, unknown>;

/** Log codes (never content). */
export type CheckinIntent =
  | "empty"
  | "emergency"
  | "question_rule"
  | "question_model"
  | "statement"
  | "ambiguous"
  | "model_failed"
  | "deidentification_failed";

export interface CheckinResult {
  intent: CheckinIntent;
  lines: Line[];
  /** "model": the model's reply passed the check; "fallback": FALLBACK_REPLY; absent when no reply was made. */
  reply?: "model" | "fallback";
  /** The summary to store (non-question replies only). */
  summary: ModelAnswer["summary"];
}

interface Compiled {
  normalizer: Normalizer;
  emergency: EmergencyDetector;
  deidentifier: Deidentifier;
}
const compiledCache = new WeakMap<QaRules, Compiled>();
function compiled(rules: QaRules): Compiled {
  let c = compiledCache.get(rules);
  if (c === undefined) {
    c = { normalizer: new Normalizer(rules.normalize), emergency: new EmergencyDetector(rules.emergency), deidentifier: new Deidentifier(rules.deidentify) };
    compiledCache.set(rules, c);
  }
  return c;
}

/**
 * One reply through the rules and (at most) one model call. `model` gets only the built messages and returns the
 * model's text, or null on any failure. Everything in `lines` is safe to show.
 */
export async function checkinReply(
  req: Pick<CheckinRequest, "slot" | "reply">,
  rules: QaRules,
  model: (messages: ReturnType<typeof checkinMessages>) => Promise<string | null>,
): Promise<CheckinResult> {
  const { normalizer, emergency, deidentifier } = compiled(rules);
  let text: string;
  try {
    const n = normalizer.normalize(req.reply);
    if (n === null) return { intent: "empty", lines: [{ t: "stop", reason: "empty", notice: null }], summary: null };
    text = n.text;
  } catch {
    text = req.reply.trim(); // the emergency and question rules still run on the raw reply
  }

  let code: EmergencyNotice | null;
  try {
    code = emergency.noticeOrFailSafe(normalizedQuestion(text));
  } catch {
    code = "emergency"; // an S5 failure shows the safety notice (TextRuleGate)
  }
  if (code !== null) {
    const notice = { code, text: rules.message(code), ids: [...(rules.sources.get(code) ?? [])] };
    return { intent: "emergency", lines: [{ t: "stop", reason: "emergency", notice }], summary: null };
  }

  if (questionRule(text) !== null) return { intent: "question_rule", lines: [{ t: "route", to: "ask" }, { t: "end" }], summary: null };

  const everyday = (reply: string, guidance: boolean): Line[] => [
    { t: "general", text: reply },
    ...(guidance ? [{ t: "general", text: GUIDANCE }] : []),
    { t: "end" },
  ];
  let outbound: string;
  try {
    outbound = deidentifier.deidentify(text).text;
  } catch {
    return { intent: "deidentification_failed", lines: everyday(FALLBACK_REPLY, true), reply: "fallback", summary: null };
  }
  let answer: ModelAnswer | null = null;
  try {
    const content = await model(checkinMessages(req.slot, outbound));
    answer = content === null ? null : parseModelAnswer(content);
  } catch {
    answer = null;
  }
  if (answer === null) return { intent: "model_failed", lines: everyday(FALLBACK_REPLY, true), reply: "fallback", summary: null };
  if (answer.intent === "question") return { intent: "question_model", lines: [{ t: "route", to: "ask" }, { t: "end" }], summary: null };

  const ok = checkEverydayReply(answer.reply) === null;
  const ambiguous = answer.intent === "ambiguous";
  // The pointer to 건강 질문 also follows a reply that talks about symptoms or medicine (N4), even as a statement.
  const guidance = ambiguous || mentionsHealth(text);
  let summary = answer.summary;
  if (summary !== null) {
    // The model saw only de-identified text; its own output is de-identified again before it is stored.
    try {
      summary = {
        state: summary.state,
        content: {
          summary: deidentifier.deidentify(summary.content.summary).text,
          symptoms: summary.content.symptoms.map((s) => deidentifier.deidentify(s).text),
        },
      };
    } catch {
      summary = null;
    }
  }
  return {
    intent: ambiguous ? "ambiguous" : "statement",
    lines: everyday(ok ? answer.reply : FALLBACK_REPLY, guidance),
    reply: ok ? "model" : "fallback",
    summary,
  };
}

// ---- the route --------------------------------------------------------------------------------------------------

function sseBody(lines: Line[]): string {
  return lines.map((line) => sseEvent({ delta: JSON.stringify(line) + "\n" })).join("") + sseEvent({ done: true, usage: { credits: null } });
}

/** Reads at most `max` bytes of a response body as text; null past the cap. */
async function readCapped(body: ReadableStream<Uint8Array>, max: number): Promise<string | null> {
  const reader = body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > max) {
      await reader.cancel().catch(() => {});
      return null;
    }
    chunks.push(value);
  }
  const bytes = new Uint8Array(total);
  let at = 0;
  for (const c of chunks) {
    bytes.set(c, at);
    at += c.byteLength;
  }
  return new TextDecoder().decode(bytes);
}

export async function handleCheckin(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  let upstreamStatus: number | null = null;
  let checkin: LogEntry["checkin"];
  let historyWrite: LogEntry["history_write"];
  let familyAlert: string | undefined;
  const finish = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({
      status,
      latency_ms: deps.now() - started,
      outcome,
      credits: null,
      upstream_status: upstreamStatus,
      route: "checkin_reply",
      ...(checkin ? { checkin } : {}),
      ...(historyWrite ? { history_write: historyWrite } : {}),
      ...(familyAlert ? { family_alert: familyAlert } : {}),
    });
  const outdated = () => {
    finish(409, "consent_version_outdated");
    return new Response(JSON.stringify({ error: { code: "consent_version_outdated" } }), {
      status: 409,
      headers: { "content-type": "application/json", "cache-control": "no-store" },
    });
  };

  if (request.method !== "POST") {
    finish(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: "POST" } });
  }
  const base = env.UPSTREAM_BASE_URL;
  if (!env.UPSTREAM_API_KEY || !base?.startsWith("https://") || !env.MODEL_ID || !env.DB || !authConfigured(env) || !env.RATE_LIMITER) {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  const db = env.DB;
  let auth: AuthResult | "wrong_role" | null;
  try {
    auth = await authenticate(request, env, deps.now());
  } catch {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  // The check-in stores health data for an account: the legacy install token (no user) is not enough.
  if (auth === "wrong_role") {
    finish(403, "wrong_role");
    return jsonError(403, "wrong_role");
  }
  if (auth === null || auth.userId === null) {
    finish(401, "unauthorized");
    return jsonError(401, "unauthorized");
  }
  const userId = auth.userId;
  let accepted: boolean;
  try {
    accepted = await checkinConsentAccepted(db, env, userId);
  } catch {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  if (!accepted) return outdated();
  // One check-in is at most one upstream call, so it shares the chat limiter (as /v1/ask).
  const { success } = await env.RATE_LIMITER.limit({ key: auth.rateKey });
  if (!success) {
    finish(429, "rate_limited");
    return jsonError(429, "rate_limited");
  }
  const contentType = request.headers.get("content-type") ?? "";
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!contentType.toLowerCase().startsWith("application/json") || declared > CHECKIN_LIMITS.maxBodyBytes) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }
  const req = parseCheckinRequest(await request.text());
  if (req === null) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }

  const model = async (messages: ReturnType<typeof checkinMessages>): Promise<string | null> => {
    const abort = new AbortController();
    const timer = setTimeout(() => abort.abort(), deps.upstreamTimeoutMs);
    try {
      const response = await deps.fetch(upstreamUrl(base), {
        method: "POST",
        headers: { authorization: `Bearer ${env.UPSTREAM_API_KEY}`, "content-type": "application/json", accept: "application/json" },
        body: checkinUpstreamBody(env, messages),
        signal: abort.signal,
      });
      upstreamStatus = response.status;
      if (!response.ok || response.body === null) {
        await response.body?.cancel().catch(() => {}); // the upstream error body is discarded unread
        return null;
      }
      const text = await readCapped(response.body, CHECKIN_LIMITS.maxUpstreamBytes);
      if (text === null) return null;
      const parsed = JSON.parse(text) as { choices?: { message?: { content?: unknown } }[] };
      const content = parsed.choices?.[0]?.message?.content;
      return typeof content === "string" ? content : null;
    } catch {
      return null;
    } finally {
      clearTimeout(timer);
    }
  };

  const rules = await bundledQaRules();
  const result = await checkinReply(req, rules, model);
  checkin = { slot: req.slot, intent: result.intent, ...(result.reply ? { reply: result.reply } : {}) };

  // Storage. A question is stored by /v1/ask when the app sends it there (plan Q7); an empty reply is not stored.
  const stores = result.intent !== "empty" && result.intent !== "question_rule" && result.intent !== "question_model";
  if (stores) {
    const key = await healthKey(env);
    if (key === null) {
      historyWrite = "no_key";
      checkin.summary_write = "no_key";
    } else {
      const now = deps.now();
      try {
        const added = await storeTurn(db, key, userId, req.turnId, now, result.intent === "emergency" ? "emergency" : CHECKIN_OUTCOME, {
          question: req.reply,
          lines: result.lines,
          checkin: { slot: req.slot, prompt: req.prompt },
        });
        historyWrite = added ? "stored" : "duplicate";
      } catch {
        historyWrite = "failed"; // the reply is still shown; the app keeps its own copy
      }
      if (result.summary === null) checkin.summary_write = "none";
      else {
        try {
          const added = await storeCheckinSummary(
            db,
            key,
            userId,
            { localDate: req.localDate, slot: req.slot, turnId: req.turnId, createdAt: now, state: result.summary.state },
            result.summary.content,
          );
          checkin.summary_write = added ? "stored" : "duplicate";
        } catch {
          checkin.summary_write = "failed";
        }
      }
    }
  }

  // The server's own emergency check stopped the reply: the family alert under the turn id (design §4.4), so the app's
  // report of the same turn is a duplicate. Recorded only while sharing is on and a family is linked.
  if (result.intent === "emergency") {
    const code = (result.lines[0]?.notice as { code?: unknown } | null | undefined)?.code;
    if (typeof code === "string" && Object.hasOwn(ALERT_KINDS, code)) {
      try {
        const alert = await recordAlert(db, deps, {
          userId,
          alertId: req.turnId,
          code,
          source: req.slot === "morning" ? "checkin_morning" : "checkin_night",
          detectedAt: deps.now(),
          deferDelivery: true, // the user's 119 notice never waits for the push (review F5)
        });
        familyAlert = alert.duplicate ? `duplicate:${alert.push}` : alert.status === "sharing_off" ? "sharing_off" : alert.push;
      } catch {
        familyAlert = "failed";
      }
    }
  }

  finish(200, "done");
  return new Response(sseBody(result.lines), {
    status: 200,
    headers: { "content-type": "text/event-stream; charset=utf-8", "cache-control": "no-store" },
  });
}
