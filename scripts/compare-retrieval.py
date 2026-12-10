#!/usr/bin/env python3
"""Compare BM25, multilingual-e5-small and their fusion on every eval set.

  pip install onnxruntime tokenizers numpy onnx   # once (onnx only for --int8)
  python3 scripts/compare-retrieval.py          # downloads the model once (~490 MB)

Model files go to build/models/multilingual-e5-small/ (git-ignored), chunk
vectors are cached in build/content/, the report is build/content/compare_report.json.
"""
import argparse
import hashlib
import json
import pathlib
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

from content_ingest import bm25, dense, scope  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
CONTENT = REPO / 'build' / 'content'
POOL = 50


def squash(text):
    return ''.join(text.split())


def gold_for(item, chunks):
    return {c['chunk_id'] for c in chunks
            if any(c['doc_id'] == e['doc'] and squash(e['contains']) in squash(c['text'])
                   for e in item['expected'])}


def rank_of(hits, gold):
    return next((n for n, (cid, _) in enumerate(hits, 1) if cid in gold), None)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--chunks', default=str(CONTENT / 'kdca_chunks.jsonl'))
    parser.add_argument('--eval-dir', default=str(REPO / 'research' / 'eval'))
    parser.add_argument('--topics', default=str(REPO / 'data' / 'kdca-topics.json'))
    parser.add_argument('--model-dir', default=str(REPO / 'build' / 'models' / 'multilingual-e5-small'))
    parser.add_argument('--report', default=str(CONTENT / 'compare_report.json'))
    parser.add_argument('-k', type=int, default=3)
    parser.add_argument('--int8', action='store_true', help='int8로 압축한 모델로 측정')
    parser.add_argument('--per-channel', action='store_true', help='--int8을 채널별 스케일로 압축')
    args = parser.parse_args(argv)

    chunks = [json.loads(line) for line in open(args.chunks, encoding='utf-8') if line.strip()]
    chunk_ids = [c['chunk_id'] for c in chunks]
    doc_ids = [c['doc_id'] for c in chunks]
    index = bm25.build(chunks)
    topics = scope.load(args.topics)

    model_hashes = dense.download(args.model_dir)
    model_file, model_mb = 'model.onnx', round((pathlib.Path(args.model_dir) / 'model.onnx').stat().st_size / 1e6, 1)
    if args.int8:
        model_mb, digest, model_file = dense.quantize(args.model_dir, per_channel=args.per_channel)
        model_hashes[model_file] = digest
        if args.report == parser.get_default('report'):
            args.report = str(CONTENT / f'compare_report_{model_file[6:-5]}.json')
    encoder = dense.Encoder(args.model_dir, model_file=model_file)
    np = encoder.np

    texts = [bm25.indexed_text(c) for c in chunks]
    key = hashlib.sha256(json.dumps([model_hashes, texts], ensure_ascii=False).encode()).hexdigest()[:16]
    cache = pathlib.Path(args.chunks).parent / f'e5_chunks_{key}.npy'
    started = time.time()
    if cache.exists():
        matrix = np.load(cache)
    else:
        matrix = encoder.embed(texts, 'passage: ')
        np.save(cache, matrix)
    passage_seconds = round(time.time() - started, 1)
    truncated = encoder.truncated

    sets = sorted(pathlib.Path(args.eval_dir).glob('kdca-*-v1.json'))
    rows, per_item = [], []
    query_times = []
    for path in sets:
        spec = json.loads(path.read_text(encoding='utf-8'))
        user = spec.get('user_conditions', [])
        stats = {}
        for item in spec['items']:
            if item['type'] != 'answerable':
                continue
            gold = gold_for(item, chunks)
            t0 = time.time()
            qvec = encoder.embed([item['question']], 'query: ')[0]
            query_times.append(time.time() - t0)
            record = {'set': spec['name'], 'id': item['id'], 'question': item['question']}
            for scope_name in ('scoped', 'all_docs'):
                doc_filter = (scope.doc_filter(topics, item.get('user_conditions', user), item['question'])
                              if scope_name == 'scoped' else None)
                keyword = bm25.search(index, item['question'], k=POOL, doc_filter=doc_filter)
                vector = dense.search(matrix, chunk_ids, doc_ids, qvec, k=POOL, doc_filter=doc_filter)
                for method, hits in (('bm25', keyword), ('e5', vector),
                                     ('hybrid', dense.fuse([keyword, vector], k=POOL))):
                    rank = rank_of(hits, gold)
                    record[f'{method}/{scope_name}'] = rank
                    s = stats.setdefault(f'{method}/{scope_name}', {'n': 0, 'hit1': 0, 'hitk': 0, 'rr': 0.0})
                    s['n'] += 1
                    s['hit1'] += bool(rank and rank <= 1)
                    s['hitk'] += bool(rank and rank <= args.k)
                    s['rr'] += 1 / rank if rank else 0.0
            per_item.append(record)
        rows.append((spec['name'], stats))

    methods = [f'{m}/{s}' for s in ('scoped', 'all_docs') for m in ('bm25', 'e5', 'hybrid')]
    total = {m: {'n': 0, 'hit1': 0, 'hitk': 0, 'rr': 0.0} for m in methods}
    print(f'{"평가 세트":<26}' + ''.join(f'{m:>18}' for m in methods))
    for name, stats in rows:
        cells = []
        for m in methods:
            s = stats[m]
            for field in total[m]:
                total[m][field] += s[field]
            cells.append(f'{s["hitk"]:>3}/{s["n"]:<3} ({s["hit1"]:>2})')
        print(f'{name:<26}' + ''.join(f'{c:>18}' for c in cells))
    print(f'{"합계":<26}' + ''.join(f'{str(total[m]["hitk"]) + "/" + str(total[m]["n"]):>18}' for m in methods))
    print(f'(칸 = 3위 안 정답 수/문항 수 (1위 정답 수)), 청크 {len(chunks)}개 벡터화 {passage_seconds}초, '
          f'모델 {model_file} {model_mb} MB, 512토큰 넘어 잘린 청크 {truncated}개, 질문 1개 평균 {1000 * sum(query_times) / len(query_times):.0f} ms')

    fixed = [r for r in per_item
             if (r['bm25/scoped'] is None or r['bm25/scoped'] > args.k)
             and r['hybrid/scoped'] and r['hybrid/scoped'] <= args.k]
    broken = [r for r in per_item
              if r['bm25/scoped'] and r['bm25/scoped'] <= args.k
              and (r['hybrid/scoped'] is None or r['hybrid/scoped'] > args.k)]
    summary = {
        'k': args.k, 'model': dense.REPO, 'model_file': model_file, 'model_mb': model_mb,
        'model_sha256': model_hashes,
        'chunks': len(chunks), 'truncated_chunks': truncated, 'passage_seconds': passage_seconds,
        'query_ms_avg': round(1000 * sum(query_times) / len(query_times)),
        'per_set': {name: {m: {**s, 'mrr': round(s['rr'] / s['n'], 3)} for m, s in stats.items()}
                    for name, stats in rows},
        'total': {m: {**s, 'mrr': round(s['rr'] / s['n'], 3)} for m, s in total.items()},
        'hybrid_fixed_vs_bm25': [f"{r['id']} {r['question']}" for r in fixed],
        'hybrid_broke_vs_bm25': [f"{r['id']} {r['question']}" for r in broken],
    }
    report = pathlib.Path(args.report)
    report.write_text(json.dumps({'summary': summary, 'items': per_item}, ensure_ascii=False, indent=1) + '\n',
                      encoding='utf-8')
    print(f'하이브리드가 새로 맞힌 문항 {len(fixed)}개, 새로 틀린 문항 {len(broken)}개 → {report.name}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
