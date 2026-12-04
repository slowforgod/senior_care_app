// Port of composeApp commonMain carefull/qa/rules/Deidentifier.kt (spec §5.5, MVP §7.1).

import { group, javaRegex, nfc, replaceAll } from "./kotlin.ts";
import type { DeidentifyRules } from "./rules.ts";
import type { DeidentifiedHistory, DeidentifiedText, HistoryTurn } from "./types.ts";

export const EMAIL = "[이메일]";
export const RESIDENT = "[주민번호]";
export const PHONE = "[전화번호]";
export const DATE = "[날짜]";
export const HOSPITAL = "[병원]";
export const PLACE = "[장소]";
export const NAME = "[이름]";

const byLengthDesc = (xs: readonly string[]) => [...xs].sort((a, b) => b.length - a.length).join("|");

/**
 * S9: rule-based replacement of identifiers in the text sent to the LLM. Not full anonymisation. Disease names are
 * never touched, and the user's registered conditions are not an input here at all.
 *
 * Order matters: e-mail → resident number → phone → dates → hospitals → places → names, so a longer identifier is
 * replaced before a shorter rule can cut into it.
 */
export class Deidentifier {
  private readonly notNames: ReadonlySet<string>;
  private readonly genericHospitals: ReadonlySet<string>;
  private readonly notPlaces: readonly string[];

  private readonly email = javaRegex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", true);
  private readonly residentNumber = javaRegex("(?<!\\d)\\d{6}\\s?-?\\s?[1-8]\\d{6}(?!\\d)", true);
  private readonly phone = javaRegex("(?<!\\d)0\\d{1,2}[-.\\s]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)", true);
  private readonly dates = [
    javaRegex("(?<!\\d)(?:19|20)\\d{2}\\s?[./-]\\s?\\d{1,2}\\s?[./-]\\s?\\d{1,2}(?!\\d)\\.?", true),
    javaRegex("(?:(?:19|20)?\\d{2}년\\s?)?\\d{1,2}월\\s?\\d{1,2}일", true),
    javaRegex("(?:19|20)\\d{2}년\\s?\\d{1,2}월", true),
  ];
  private readonly hospital = javaRegex("([가-힣A-Za-z0-9]{1,15})(병원|의원|의료원|보건소|약국|클리닉)", true);
  private readonly cityDistrict = javaRegex(
    "[가-힣]{1,6}(?:특별자치시|특별자치도|특별시|광역시|시|도)\\s[가-힣]{1,6}(?:구|군|시)(?=[\\s,.?!]|$|에|의)",
    true,
  );
  private readonly road = javaRegex("[가-힣0-9]{1,10}(?:로|길)\\s?\\d{1,4}(?:-\\d{1,4})?(?=[\\s,.?!]|$|번지|에|의)", true);
  private readonly apartmentUnit = javaRegex("\\d{1,4}동\\s?\\d{1,4}호", true);
  private readonly apartment = javaRegex("[가-힣A-Za-z0-9]{2,12}아파트", true);
  private readonly neighbourhood = javaRegex("(^|[^가-힣])([가-힣]{1,5}(?:동|읍))(?=에|\\s?(?:쪽|근처|사는|살아|주민))", true);
  private readonly nameWithTitle: RegExp;
  private readonly nameWithHonorific: RegExp;
  // "김 씨가", "박씨네" but not "이 씨앗": 씨 must end the word or take a particle.
  private readonly surnameWithSi: RegExp;

  constructor(rules: DeidentifyRules) {
    const surnames = byLengthDesc(rules.surnames);
    const titles = byLengthDesc(rules.titles);
    this.notNames = rules.notNames;
    this.genericHospitals = rules.genericHospitals;
    this.notPlaces = rules.notPlaces;
    this.nameWithTitle = javaRegex(`(^|[^가-힣])(${surnames})([가-힣]{0,2})\\s?(${titles})`, true);
    this.nameWithHonorific = javaRegex(`(^|[^가-힣])(${surnames})([가-힣]{1,2})\\s?(씨|님)`, true);
    this.surnameWithSi = javaRegex(`(^|[^가-힣])(${surnames})\\s?씨(?=$|[^가-힣]|[가는이을를도의께네한와랑])`, true);
  }

  deidentify(text: string): DeidentifiedText {
    let s = nfc(text);
    s = replaceAll(this.email, s, () => EMAIL);
    s = replaceAll(this.residentNumber, s, () => RESIDENT);
    s = replaceAll(this.phone, s, () => PHONE);
    for (const d of this.dates) s = replaceAll(d, s, () => DATE);
    s = replaceAll(this.hospital, s, (m) => {
      const prefix = group(m, 1);
      return prefix.length < 2 || this.genericHospitals.has(prefix) ? m[0] : HOSPITAL;
    });
    s = replaceAll(this.cityDistrict, s, () => PLACE);
    s = replaceAll(this.road, s, () => PLACE);
    s = replaceAll(this.apartmentUnit, s, () => PLACE);
    s = replaceAll(this.apartment, s, () => PLACE);
    s = replaceAll(this.neighbourhood, s, (m) => {
      const word = group(m, 2);
      return this.notPlaces.some((p) => word.endsWith(p)) ? m[0] : group(m, 1) + PLACE;
    });
    s = replaceAll(this.nameWithTitle, s, (m) => {
      const name = group(m, 2) + group(m, 3);
      return this.notNames.has(name) ? m[0] : `${group(m, 1)}${NAME} ${group(m, 4)}`;
    });
    s = replaceAll(this.nameWithHonorific, s, (m) => {
      const name = group(m, 2) + group(m, 3);
      return this.notNames.has(name) ? m[0] : group(m, 1) + NAME;
    });
    s = replaceAll(this.surnameWithSi, s, (m) => group(m, 1) + NAME);
    return { text: s };
  }

  deidentifyHistory(history: readonly HistoryTurn[]): DeidentifiedHistory {
    return {
      turns: history.map((turn) => ({
        question: this.deidentify(turn.question).text,
        answerSentences: turn.answerSentences.map((a) => this.deidentify(a).text),
      })),
    };
  }
}
