"""Extra tokenizer cases beyond rag-golden.json (spec §4.3 risk): every chunk as a passage plus edge strings,
encoded by the reference Hugging Face tokenizer. Output: build/test-fixtures/rag/tokenizer-extra.json (git-ignored).
Run with the content-ingest venv: .venv/bin/python scripts/make-tokenizer-extra-fixture.py"""
import json, pathlib, sys
from tokenizers import Tokenizer
root = pathlib.Path(__file__).resolve().parent.parent
rag = root / 'build/app-assets/rag'
tok = Tokenizer.from_file(str(rag / 'tokenizer.json'))
tok.enable_truncation(512)
sys.path.insert(0, str(root / 'scripts'))
from content_ingest import bm25
chunks = [json.loads(l) for l in (rag / 'kdca_chunks.jsonl').read_text(encoding='utf-8').splitlines() if l.strip()]
texts = ['passage: ' + bm25.indexed_text(c) for c in chunks]
texts += ['query: ' + s for s in [
    'ＡＢＣ１２３ 전각', '①②③ ㎎ ㎏ ㎖ ℃ ™', '탭\t줄바꿈\n\r\n끝', '가́ 조합 문자 é', '각 자모 조합',
    '👨‍👩‍👧 가족 🇰🇷 국기 👍🏽', 'ﬁ ligature', '​폭 없는 공백‍', '혈압약은   아침에　먹나요？', 'ｶﾀｶﾅ ﾊﾟ',
    'Ⅷ ⅸ', '…', '"인용" ‘따옴표’ – — ~', '٣ ١ arabic', 'İstanbul ß', '<s> </s> <unk>', '   ', 'a' * 3000,
    '혈압' * 600, '\x00널', '﻿BOM', '𝐁𝐨𝐥𝐝 𝟏𝟐', '한글English123혼합.5mg', 'ㄱ ㅏ ㅎㅎ ㅋㅋㅋ']]
out = [{'text': t, 'token_ids': tok.encode(t).ids} for t in texts]
dest = root / 'build/test-fixtures/rag'; dest.mkdir(parents=True, exist_ok=True)
(dest / 'tokenizer-extra.json').write_text(json.dumps(out, ensure_ascii=False), encoding='utf-8')
print(len(out), dest / 'tokenizer-extra.json')
