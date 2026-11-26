#!/usr/bin/env python3
"""Build the on-device RAG bundle the app ships, then re-check it on the eval sets.

  .venv/bin/python -I scripts/build-rag-bundle.py

Needs build/content/kdca_chunks.jsonl (kdca fetch) and the fp32 e5 model
(build/models/multilingual-e5-small/model.onnx; 2026-11-26 fp32 switch, int8 runtimes disagree). Output: build/app-assets/rag/
(git-ignored). Every file is listed in manifest.json with its sha256.
Also writes build/app-assets/rag-golden.json: per eval question the scope,
BM25 terms and top 50, query token ids and vector, e5 top 50 and the fused
top 3, so the Kotlin port can be tested step by step. Not shipped in the app.
"""
import argparse
import datetime as dt
import hashlib
import json
import pathlib
import shutil
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

from content_ingest import bm25, dense, retrieve  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
MODEL_FILE = 'model.onnx'


def sha256(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as handle:
        for block in iter(lambda: handle.read(1 << 20), b''):
            digest.update(block)
    return digest.hexdigest()


def squash(text):
    return ''.join(text.split())


# Extra strings that stress the tokenizer port (digits, Latin, punctuation, spaces, emoji).
TOKENIZER_CASES = ['혈압 140/90mmHg 이상이면?', 'LDL-콜레스테롤 수치', '  공백   여러 칸  ', 'HbA1c 6.5% 이상',
                   '아스피린(aspirin) 먹어도 돼?', '뇌졸중🙏 증상', 'ㅎㅎ 혈당 ㄱㄱ', '']


def self_check(root, eval_dir, k):
    """Re-run the eval from bundle files only; also return golden traces for the app."""
    bundle = retrieve.Bundle(root)
    hit, total, misses, items = 0, 0, [], []
    for path in sorted(pathlib.Path(eval_dir).glob('kdca-*-v1.json')):
        spec = json.loads(path.read_text(encoding='utf-8'))
        for item in spec['items']:
            trace = bundle.trace(item['question'], item.get('user_conditions', spec.get('user_conditions', [])),
                                 top=k)
            items.append({'set': spec['name'], 'id': item['id'], 'type': item['type'], **trace})
            if item['type'] != 'answerable':
                continue
            gold = {c['chunk_id'] for c in bundle.chunks
                    if any(c['doc_id'] == e['doc'] and squash(e['contains']) in squash(c['text'])
                           for e in item['expected'])}
            total += 1
            if any(cid in gold for cid, _ in trace['top']):
                hit += 1
            else:
                misses.append(item['id'])
    prefix = bundle.manifest['vectors']['query_prefix']
    tokenizer = [{'text': prefix + t, 'token_ids': bundle.encoder.tokenizer.encode(prefix + t).ids}
                 for t in TOKENIZER_CASES]
    golden = {
        'format': 'carefull-rag-golden/1',
        'bundle_sha256': bundle.manifest['sha256'],
        'tolerances': {'query_vector_cosine_min': 0.999, 'score_abs': 1e-3,
                       'note': 'top chunk ids must match exactly; scores and vectors within tolerance'},
        'tie_break': {'bm25': 'score desc, then index order', 'e5': 'rounded score desc, then chunk_id asc',
                      'rrf': 'score desc, then chunk_id asc'},
        'tokenizer_cases': tokenizer,
        'items': items,
    }
    return hit, total, misses, golden


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    content = REPO / 'build' / 'content'
    parser.add_argument('--chunks', default=str(content / 'kdca_chunks.jsonl'))
    parser.add_argument('--topics', default=str(REPO / 'data' / 'kdca-topics.json'))
    parser.add_argument('--model-dir', default=str(REPO / 'build' / 'models' / 'multilingual-e5-small'))
    parser.add_argument('--out', default=str(REPO / 'build' / 'app-assets' / 'rag'))
    parser.add_argument('--eval-dir', default=str(REPO / 'research' / 'eval'))
    parser.add_argument('--golden', default=str(REPO / 'build' / 'app-assets' / 'rag-golden.json'),
                        help='앱 테스트용 기준 답안 (앱에는 넣지 않음)')
    args = parser.parse_args(argv)

    model_dir = pathlib.Path(args.model_dir)
    if not (model_dir / MODEL_FILE).exists():
        print(f'{MODEL_FILE}이 없습니다. dense.download 로 원본 모델을 받으세요.')
        return 1
    out = pathlib.Path(args.out)
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)

    chunks = [json.loads(line) for line in open(args.chunks, encoding='utf-8') if line.strip()]
    mapped = set(json.loads(pathlib.Path(args.topics).read_text(encoding='utf-8'))['documents'])
    unmapped = sorted({c['doc_id'] for c in chunks} - mapped)
    if unmapped:
        print(f'경고: 질환 매핑에 없는 문서 {", ".join(unmapped)} (모든 사용자에게 검색됨)')

    files = {'model': MODEL_FILE, 'tokenizer': 'tokenizer.json', 'chunks': 'kdca_chunks.jsonl',
             'bm25': 'kdca_bm25.json', 'vectors': 'kdca_e5.f32', 'topics': 'kdca-topics.json'}
    shutil.copyfile(model_dir / MODEL_FILE, out / files['model'])
    shutil.copyfile(model_dir / 'tokenizer.json', out / files['tokenizer'])
    shutil.copyfile(args.chunks, out / files['chunks'])
    shutil.copyfile(args.topics, out / files['topics'])
    index = bm25.build(chunks)
    (out / files['bm25']).write_text(json.dumps(index, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')

    encoder = dense.Encoder(out, model_file=files['model'])
    vectors = encoder.embed([bm25.indexed_text(c) for c in chunks], 'passage: ')
    vectors.astype('<f4').tofile(out / files['vectors'])

    manifest = {
        'format': 'carefull-rag/1',
        'built': dt.datetime.now(dt.timezone.utc).isoformat(timespec='seconds'),
        'files': files,
        'sha256': {key: sha256(out / name) for key, name in files.items()},
        'bytes': {key: (out / name).stat().st_size for key, name in files.items()},
        'chunks': len(chunks),
        'vectors': {'dim': int(vectors.shape[1]), 'dtype': 'float32 little-endian, row-major, chunk order',
                    'normalized': True, 'passage_prefix': 'passage: ', 'query_prefix': 'query: ',
                    'pooling': 'mean over attention mask', 'max_tokens': dense.MAX_TOKENS,
                    'passage_text': 'title + " " + section + " " + text (bm25.indexed_text)'},
        'retrieval': {'pool': retrieve.POOL, 'fusion': 'reciprocal rank fusion', 'rrf_c': retrieve.RRF_C,
                      'top': retrieve.TOP, 'scope': 'user conditions + conditions named in the question'},
        'bm25': {'tokenizer': index['tokenizer'], 'k1': index['k1'], 'b': index['b']},
        'licenses': {
            'model': 'intfloat/multilingual-e5-small, MIT (original fp32 ONNX; iOS ships a Core ML fp16 conversion)',
            'content': 'KDCA 국가건강정보포털, 공공누리 제4유형(출처표시·상업적 이용금지·변경금지). '
                       'Text is split only, never rewritten; show source with every answer.',
        },
    }
    (out / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
    total_mb = sum(manifest['bytes'].values()) / 1e6
    print(f'{out}: 파일 {len(files) + 1}개, {total_mb:.1f} MB (모델 {manifest["bytes"]["model"] / 1e6:.1f} MB)')

    hit, total, misses, golden = self_check(out, args.eval_dir, retrieve.TOP)
    pathlib.Path(args.golden).write_text(json.dumps(golden, ensure_ascii=False, separators=(',', ':')) + '\n',
                                         encoding='utf-8')
    print(f'묶음만으로 다시 평가: 3위 안 정답 {hit}/{total}' + (f' (놓친 문항: {", ".join(misses)})' if misses else ''))
    print(f'앱 테스트용 기준 답안: {args.golden} (질문 {len(golden["items"])}개)')
    return 0


if __name__ == '__main__':
    sys.exit(main())
