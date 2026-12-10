// Port of composeApp commonMain carefull/qa/llm/PromptBuilder.kt and SystemPrompt.kt (S10, spec §7.2, §7.3).

import { SYSTEM_PROMPT_FILE } from "./bundled-rules.ts";
import type { ChatMessage } from "../contract.ts";
import { kotlinTrim } from "./kotlin.ts";
import type { HistoryTurn } from "./types.ts";

/** SystemPrompt.KO: the reviewed qa-rules/system-prompt.ko.txt without its final newline. */
export const SYSTEM_PROMPT_KO = SYSTEM_PROMPT_FILE.replace(/\n+$/u, "");
export const SYSTEM_PROMPT_VERSION = "system-prompt.ko/draft-2026-12-08";

/** Spec §7.3 / MVP §11-13 (2026-11-25). */
export const HISTORY_TURNS = 2;
export const SYMPTOM_DETAIL_SITUATION = "앱이 증상을 자세히 물었고, [질문]은 그에 대한 사용자의 대답이다.";

/** The chunk fields the prompt shows the model. */
export interface PromptChunk {
  readonly chunkId: string;
  readonly text: string;
  readonly source: { readonly publisher: string; readonly title: string; readonly field: string | null; readonly updated: string | null };
}

export class DeidentificationFailed extends Error {}

/**
 * S10. Builds [system, user] where the user message carries [자료], [이전 대화], [질문]. Every piece of user text goes
 * through `deidentify` here, so a caller cannot pass un-de-identified text by mistake. The registered conditions and
 * any user id are not parameters, so they cannot reach the request.
 */
export class PromptBuilder {
  private readonly deidentify: (text: string) => string;
  private readonly systemPrompt: string;
  private readonly historyTurns: number;

  constructor(deidentify: (text: string) => string, systemPrompt = SYSTEM_PROMPT_KO, historyTurns = HISTORY_TURNS) {
    this.deidentify = deidentify;
    this.systemPrompt = systemPrompt;
    this.historyTurns = historyTurns;
  }

  build(question: string, history: readonly HistoryTurn[], chunks: readonly PromptChunk[], symptomDetail = false): ChatMessage[] {
    let user = "[자료]\n";
    if (chunks.length === 0) user += "(없음)\n";
    for (const chunk of chunks) user += doc(chunk);
    const recent = this.historyTurns > 0 ? history.slice(-this.historyTurns) : [];
    if (recent.length > 0) {
      user += "\n[이전 대화]\n";
      for (const turn of recent) {
        user += "사용자: " + this.clean(turn.question) + "\n";
        user += "도우미: " + this.clean(turn.answerSentences.join(" ")) + "\n";
      }
    }
    if (symptomDetail) user += "\n[상황]\n" + SYMPTOM_DETAIL_SITUATION + "\n";
    user += "\n[질문]\n" + this.clean(question);
    return [
      { role: "system", content: this.systemPrompt },
      { role: "user", content: user },
    ];
  }

  private clean(text: string): string {
    let deidentified: string;
    try {
      deidentified = this.deidentify(text);
    } catch (e) {
      throw new DeidentificationFailed("de-identification failed", { cause: e });
    }
    return kotlinTrim(neutralizeMarkup(deidentified).replace(/[\t\n\x0B\f\r ]*\n[\t\n\x0B\f\r ]*/gu, " "));
  }
}

function doc(chunk: PromptChunk): string {
  const s = chunk.source;
  return (
    `<doc id="${attr(chunk.chunkId)}" publisher="${attr(s.publisher)}" title="${attr(s.title)}"` +
    ` section="${attr(s.field ?? "미상")}" updated="${attr(s.updated ?? "미상")}">\n` +
    kotlinTrim(neutralizeMarkup(chunk.text)) +
    "\n</doc>\n"
  );
}

const attr = (value: string) => value.replace(/["<>\n\r]/gu, " ");

/** Keeps document tags and section headers unforgeable from inside a chunk or the user's own words. */
function neutralizeMarkup(text: string): string {
  return text
    .replace(/<\/?[\t\n\x0B\f\r ]*doc\b/giu, "‹doc")
    .replace(/\[(자료|이전 대화|상황|질문)\]/gu, "($1)");
}
