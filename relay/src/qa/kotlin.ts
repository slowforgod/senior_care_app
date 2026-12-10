// Kotlin/Java semantics the ported rules depend on. The qa-rules patterns are written in Kotlin Regex syntax
// (java.util.regex on Android; the Kotlin/Native engine is a port of it), so they are translated here instead of being
// handed to RegExp as-is. Differences that would change a match:
//  - `\s` is ASCII whitespace only ([ \t\n\x0B\f\r]); in JS it also matches NBSP, U+3000 and other Unicode spaces
//  - `.` excludes \n \r \u0085 \u2028 \u2029; JS does not exclude \u0085
//  - `$` (no MULTILINE) also matches before a final line terminator; JS `$` only at the very end
//  - quantifiers and classes count code points: the `u` flag gives the same in JS
// Anything else the translator does not know (\b, \p, \Q, \A, \z, nested classes, back references) is refused, so a
// rule-file change that needs it fails loudly at parse time instead of matching differently.

const JAVA_SPACE = "\\t\\n\\x0B\\f\\r ";
const JAVA_DOT = "[^\\n\\r\\u0085\\u2028\\u2029]";
const JAVA_END = "(?=(?:\\r\\n|[\\n\\r\\u0085\\u2028\\u2029])?(?![\\s\\S]))";
/** Characters that may (and in `u` mode must, when meant literally) be escaped in a JS pattern. */
const JS_SYNTAX = "^$\\.*+?()[]{}|/";

export class UnsupportedPatternError extends Error {}

const translated = new Map<string, RegExp>();

/** Every distinct pattern translated so far, Kotlin source → JS (for scripts/kotlin-regex-diff.ts). */
export function translatedPatterns(): ReadonlyMap<string, RegExp> {
  return translated;
}

/** Translates a Kotlin (Java) regular expression into an equivalent JS RegExp with the `u` flag. */
export function javaRegex(source: string, global = false): RegExp {
  let out = "";
  let inClass = false;
  for (let i = 0; i < source.length; i++) {
    const c = source[i];
    if (c === "\\") {
      const n = source[i + 1];
      if (n === undefined) throw new UnsupportedPatternError("trailing backslash");
      i++;
      if (n === "s") out += inClass ? JAVA_SPACE : `[${JAVA_SPACE}]`;
      else if (n === "S") {
        if (inClass) throw new UnsupportedPatternError("\\S inside a class");
        out += `[^${JAVA_SPACE}]`;
      } else if ("dDwWtnrf".includes(n)) out += "\\" + n;
      else if (n === "u" && /^[0-9A-Fa-f]{4}$/.test(source.slice(i + 1, i + 5))) {
        out += "\\u" + source.slice(i + 1, i + 5);
        i += 4;
      } else if (n === "x" && /^[0-9A-Fa-f]{2}$/.test(source.slice(i + 1, i + 3))) {
        out += "\\x" + source.slice(i + 1, i + 3);
        i += 2;
      } else if (/[A-Za-z0-9]/.test(n)) throw new UnsupportedPatternError(`escape \\${n}`);
      else if (JS_SYNTAX.includes(n) || (inClass && n === "-")) out += "\\" + n;
      else out += n; // escaped punctuation that is not special in JS: the literal character
      continue;
    }
    if (inClass) {
      if (c === "[") throw new UnsupportedPatternError("nested class");
      if (c === "&" && source[i + 1] === "&") throw new UnsupportedPatternError("class intersection");
      if (c === "]") inClass = false;
      out += c;
      continue;
    }
    if (c === "[") {
      inClass = true;
      out += c;
      if (source[i + 1] === "^") {
        out += "^";
        i++;
      }
      if (source[i + 1] === "]") throw new UnsupportedPatternError("class starting with ]");
      continue;
    }
    if (c === "(" && source[i + 1] === "?") {
      const rest = source.slice(i + 2);
      if (!/^(?::|=|!|<=|<!)/.test(rest)) throw new UnsupportedPatternError("group construct");
    }
    if (c === ".") out += JAVA_DOT;
    else if (c === "$") out += JAVA_END;
    else out += c;
  }
  if (inClass) throw new UnsupportedPatternError("unclosed class");
  const re = new RegExp(out, global ? "gu" : "u");
  if (!translated.has(source)) translated.set(source, new RegExp(out, "gu"));
  return re;
}

/** Kotlin `Char.isWhitespace()`: Java isWhitespace ∪ isSpaceChar. */
export function isKotlinWhitespace(ch: string): boolean {
  const c = ch.charCodeAt(0);
  return (
    (c >= 0x09 && c <= 0x0d) ||
    (c >= 0x1c && c <= 0x20) ||
    c === 0xa0 ||
    c === 0x1680 ||
    (c >= 0x2000 && c <= 0x200a) ||
    c === 0x2028 ||
    c === 0x2029 ||
    c === 0x202f ||
    c === 0x205f ||
    c === 0x3000
  );
}

/** Kotlin `String.trim()` (JS trim also strips U+FEFF and not U+001C..U+001F). */
export function kotlinTrim(s: string): string {
  let start = 0;
  let end = s.length;
  while (start < end && isKotlinWhitespace(s[start])) start++;
  while (end > start && isKotlinWhitespace(s[end - 1])) end--;
  return s.slice(start, end);
}

export function kotlinIsBlank(s: string): boolean {
  return kotlinTrim(s).length === 0;
}

/** Unicode NFC, as Foundation / java.text and Python `unicodedata.normalize('NFC')`. */
export function nfc(text: string): string {
  return text.normalize("NFC");
}

/** Kotlin `Regex.containsMatchIn`. */
export function containsMatchIn(re: RegExp, text: string): boolean {
  re.lastIndex = 0;
  return re.test(text);
}

/** Kotlin `Regex.replace(input, transform)`: every non-overlapping match, left to right. `re` must be global. */
export function replaceAll(re: RegExp, text: string, transform: (m: RegExpExecArray) => string): string {
  if (!re.global) throw new Error("replaceAll needs a global regex");
  let out = "";
  let last = 0;
  re.lastIndex = 0;
  for (let m = re.exec(text); m !== null; m = re.exec(text)) {
    out += text.slice(last, m.index) + transform(m);
    last = m.index + m[0].length;
    if (m[0].length === 0) re.lastIndex = m.index + (text.codePointAt(m.index)! > 0xffff ? 2 : 1);
  }
  re.lastIndex = 0;
  return out + text.slice(last);
}

/** Kotlin `MatchResult.groupValues[i]`: an unmatched group is "". */
export function group(m: RegExpExecArray, i: number): string {
  return m[i] ?? "";
}

/** All matches (Kotlin `findAll`). `re` must be global. */
export function findAll(re: RegExp, text: string): RegExpExecArray[] {
  if (!re.global) throw new Error("findAll needs a global regex");
  const out: RegExpExecArray[] = [];
  re.lastIndex = 0;
  for (let m = re.exec(text); m !== null; m = re.exec(text)) {
    out.push(m);
    if (m[0].length === 0) re.lastIndex = m.index + (text.codePointAt(m.index)! > 0xffff ? 2 : 1);
  }
  re.lastIndex = 0;
  return out;
}
