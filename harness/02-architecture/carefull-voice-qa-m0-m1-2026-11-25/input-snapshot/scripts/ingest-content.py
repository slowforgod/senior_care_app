#!/usr/bin/env python3
"""Build source-tagged content files for the Carefull RAG index.

  python3 scripts/ingest-content.py nutrition            # data/*.xlsx
  python3 scripts/ingest-content.py kdca inspect         # field names only
  python3 scripts/ingest-content.py kdca fetch           # API → chunks (+ raw XML)
  python3 scripts/ingest-content.py kdca fetch --from-file saved.xml

Outputs go to build/content/ (git-ignored) with a manifest of input hashes.
KDCA settings: KDCA_API_URL, KDCA_API_URL1, KDCA_API_URL2, ... (one per content,
TOKEN included) and optional KDCA_SERVICE_KEY, from env or .env (never committed).
"""
import argparse
import datetime as dt
import hashlib
import json
import os
import pathlib
import re
import sys
import time
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

from content_ingest import bm25, kdca, scope  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
TOPICS = REPO / 'data' / 'kdca-topics.json'


def _sha256(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as handle:
        for block in iter(lambda: handle.read(1 << 20), b''):
            digest.update(block)
    return digest.hexdigest()


def _write_manifest(out_dir, name, payload):
    payload['generated_at'] = dt.datetime.now(dt.timezone.utc).isoformat(timespec='seconds')
    path = out_dir / f'{name}.manifest.json'
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def run_nutrition(args):
    from content_ingest import nutrition  # needs openpyxl; kdca does not

    data_dir = pathlib.Path(args.data_dir)
    out_dir = pathlib.Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    files = sorted(p for p in data_dir.glob('*.xlsx') if not p.name.startswith('~$'))
    inputs, seen, total = [], set(), 0
    out_path = out_dir / 'nutrition_foods.jsonl'
    with open(out_path, 'w', encoding='utf-8') as out:
        for path in files:
            kind, _ = nutrition.detect(path)
            if kind is None:
                print(f'건너뜀(형식 미지원): {path.name}', file=sys.stderr)
                continue
            count = duplicates = 0
            for record in nutrition.read_any(path):
                if record['id'] in seen:
                    duplicates += 1
                    continue
                seen.add(record['id'])
                out.write(json.dumps(record, ensure_ascii=False, separators=(',', ':')) + '\n')
                count += 1
            total += count
            inputs.append({'file': path.name, 'sha256': _sha256(path), 'records': count,
                           'skipped_duplicate_ids': duplicates})
    _write_manifest(out_dir, 'nutrition_foods', {'output': out_path.name, 'records': total,
                                                 'inputs': inputs})
    print(f'{out_path.relative_to(REPO) if out_path.is_relative_to(REPO) else out_path}: {total}건')
    return 0


def _settings(args):
    """Return ``([(label, url), ...], key)``; URLs come from KDCA_API_URL* vars."""
    kdca.load_env(REPO)
    if args.url:
        urls = [('url', args.url)]
    else:
        names = sorted((n for n in os.environ if re.fullmatch(r'KDCA_API_URL\d*', n)),
                       key=lambda n: int(n[12:] or 0))
        urls = [(n, os.environ[n].strip().strip('"\'')) for n in names if os.environ[n].strip()]
    # Key is optional: KDCA issues per-content URLs that already carry TOKEN.
    key = os.environ.get('KDCA_SERVICE_KEY') or None
    if not urls:
        raise kdca.KdcaError('KDCA_API_URL이 없습니다 (.env 또는 --url)')
    return urls, key


def _params(args, page):
    params = dict(p.split('=', 1) for p in args.param)
    if args.paged:
        params[args.page_param] = page
        params[args.size_param] = args.page_size
    return params


def _requested_id(args, label):
    """cntntsSn asked for by the URL behind ``label`` (None for files)."""
    if args.from_file:
        return None
    url = dict(_settings(args)[0]).get(label, '')
    query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(url).query))
    return query.get('cntntsSn')


def _raw_name(label, url):
    query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(url).query))
    content = next((query[f] for f in kdca.ID_FIELDS if query.get(f)), None)
    return f'{content}.xml' if content else f'{label}.xml'


def _pages(args, raw_dir=None):
    """Yield ``(label, root, error)`` from files, or from each configured URL.

    One bad URL is reported and skipped instead of stopping the whole run.
    Per the KDCA guide the data changes at most daily, so a raw file saved
    today is reused unless ``--refresh`` is given.
    """
    if args.from_file:
        for path in args.from_file:
            try:
                yield pathlib.Path(path).name, kdca.parse_root(pathlib.Path(path).read_bytes()), None
            except kdca.KdcaError as exc:
                yield pathlib.Path(path).name, None, str(exc)
        return
    urls, key = _settings(args)
    today = dt.date.today()
    last_call = 0.0
    for label, url in urls:
        page, fetched = 1, 0
        while page <= (args.max_pages if args.paged else 1):
            suffix = f'-p{page}' if args.paged else ''
            raw_path = None
            if raw_dir is not None:
                raw_path = raw_dir / _raw_name(label, url).replace('.xml', f'{suffix}.xml')
            try:
                cached = (raw_path is not None and raw_path.is_file() and not args.refresh
                          and dt.date.fromtimestamp(raw_path.stat().st_mtime) == today)
                if cached:
                    body = raw_path.read_bytes()
                else:
                    wait = kdca.MIN_REQUEST_INTERVAL - (time.monotonic() - last_call)
                    if wait > 0:
                        time.sleep(wait)
                    last_call = time.monotonic()
                    body = kdca.fetch(url, _params(args, page), key, args.key_param)
                    if raw_path is not None:
                        raw_dir.mkdir(parents=True, exist_ok=True)
                        raw_path.write_bytes(body)
                root = kdca.parse_root(body)
            except kdca.KdcaError as exc:
                yield label, None, str(exc)
                break
            yield label, root, None
            count = len(kdca.find_items(root, args.item_tag))
            fetched += count
            total = kdca.total_count(root)
            if count == 0 or (total is not None and fetched >= total):
                break
            page += 1


def _mapping(args):
    mapping = {}
    for entry in args.map:
        name, field = entry.split('=', 1)
        mapping[name] = field.split(',') if name == 'body' else field
    return mapping


def run_kdca(args):
    if args.action == 'inspect':
        for label, root, error in _pages(args):
            if error:
                print(f'[{label}] 오류: {error}')
                continue
            items = kdca.find_items(root, args.item_tag)
            print(f'[{label}] item 수: {len(items)}, totalCount: {kdca.total_count(root)}')
            print(kdca.describe(items))
        return 0
    out_dir = pathlib.Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / 'kdca_chunks.jsonl'
    raw_dir = None if args.from_file else out_dir / 'kdca_raw'
    mapping = _mapping(args)
    docs = chunks = 0
    seen, empty, failed, summary = set(), [], [], []
    retrieved = dt.date.today().isoformat()
    with open(out_path, 'w', encoding='utf-8') as out:
        for label, root, error in _pages(args, raw_dir):
            if error:
                failed.append({'source': label, 'error': error})
                print(f'[{label}] 실패: {error}')
                continue
            detail = kdca.parse_detail(root)
            requested = _requested_id(args, label)
            if detail is not None and requested and detail['doc_id'] != f'kdca:{requested}':
                failed.append({'source': label, 'error': f"요청 {requested} ≠ 응답 {detail['doc_id']}"})
                continue
            if detail is not None:
                documents = [detail]
            else:
                documents = []
                items = kdca.find_items(root, args.item_tag)
                if not items:
                    failed.append({'source': label, 'error': 'item 없음'})
                for item in items:
                    try:
                        documents.append(kdca.to_document(item, mapping))
                    except kdca.KdcaError as exc:
                        failed.append({'source': label, 'error': str(exc),
                                       'fields': sorted(item)})
            for document in documents:
                if document['doc_id'] in seen:
                    continue
                seen.add(document['doc_id'])
                document.setdefault('retrieved', None if args.from_file else retrieved)
                docs += 1
                written = 0
                for chunk in kdca.to_chunks(document, args.max_chars):
                    out.write(json.dumps(chunk, ensure_ascii=False, separators=(',', ':')) + '\n')
                    written += 1
                chunks += written
                summary.append({'doc_id': document['doc_id'], 'title': document['title'],
                                'source': label, 'chunks': written,
                                'sections': [s['field'] for s in document['sections']],
                                'keywords': document.get('keywords', []),
                                'attachments': len(document.get('attachments', [])),
                                'dropped_noise_segments': document.get('dropped_noise_segments', 0)})
                if not written:
                    empty.append(document['doc_id'])
    manifest = {'output': out_path.name, 'documents': docs, 'chunks': chunks,
                'documents_without_body': empty, 'failed': failed,
                'document_summary': summary,
                'max_chars': args.max_chars, 'mapping': mapping or 'auto'}
    if args.from_file:
        manifest['inputs'] = [{'file': pathlib.Path(p).name, 'sha256': _sha256(p)}
                              for p in args.from_file]
    else:
        manifest['raw_dir'] = 'kdca_raw'
    _write_manifest(out_dir, 'kdca_chunks', manifest)
    print(f'kdca_chunks.jsonl: 문서 {docs}건, 청크 {chunks}건, 실패 {len(failed)}건')
    return 1 if failed else 0


def _load_chunks(path):
    with open(path, encoding='utf-8') as handle:
        return [json.loads(line) for line in handle if line.strip()]


def run_index(args):
    chunks = _load_chunks(args.chunks)
    index = bm25.build(chunks)
    out = pathlib.Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(index, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
    print(f'{out.name}: 청크 {index["doc_count"]}개, 단어 조각 {len(index["postings"])}개, '
          f'{out.stat().st_size // 1024} KB')
    return 0


def _squash(text):
    return ''.join(text.split())


def _matches(chunk, expected):
    return chunk['doc_id'] == expected['doc'] and _squash(expected['contains']) in _squash(chunk['text'])


def _score(chunks, index, spec, k, doc_filter_for, off_topic):
    results, broken = [], []
    for item in spec['items']:
        if item['type'] == 'refusal':
            results.append({'id': item['id'], 'type': 'refusal', 'status': 'NOT_RUN',
                            'reason': '거절 분류기는 검색 평가 대상이 아님'})
            continue
        hits = bm25.search(index, item['question'], k=k, doc_filter=doc_filter_for(item))
        row = {'id': item['id'], 'type': item['type'],
               'top': [{'chunk_id': c, 'score': s} for c, s in hits]}
        if item['type'] == 'answerable':
            gold = {cid for cid, chunk in chunks.items()
                    if any(_matches(chunk, e) for e in item['expected'])}
            if not gold:
                broken.append(item['id'])
            row['gold'] = sorted(gold)
            row['rank'] = next((n for n, (cid, _) in enumerate(hits, 1) if cid in gold), None)
        results.append(row)
    answerable = [r for r in results if r['type'] == 'answerable']
    total = len(answerable)

    def hit(n):
        return sum(1 for r in answerable if r['rank'] and r['rank'] <= n)
    mrr = sum(1 / r['rank'] for r in answerable if r['rank']) / total if total else 0.0
    summary = {
        'answerable': total, 'hit@1': hit(1), 'hit@3': hit(3), f'hit@{k}': hit(k),
        'mrr': round(mrr, 3),
        'missed': [r['id'] for r in answerable if not r['rank'] or r['rank'] > 3],
        'other_condition_in_top3': sum(1 for r in answerable
                                       if any(off_topic(c['chunk_id'].split('#')[0])
                                              for c in r['top'][:3])),
    }
    return summary, results, broken


def run_eval(args):
    chunks = {c['chunk_id']: c for c in _load_chunks(args.chunks)}
    index = bm25.build(list(chunks.values()))
    spec = json.loads(pathlib.Path(args.eval_set).read_text(encoding='utf-8'))
    topics = scope.load(args.topics)
    user = spec.get('user_conditions', [])
    runs = {
        'all_docs': lambda item: None,
        'user_conditions': lambda item: scope.doc_filter(
            topics, item.get('user_conditions', user), item['question']),
    }
    report = {'eval_set': spec['name'], 'k': args.k, 'user_conditions': user,
              'refusal': 'NOT_RUN', 'runs': {}}
    own = scope.allowed_docs(topics, user, '') or set(topics['documents'])

    def off_topic(doc_id):
        return doc_id in topics['documents'] and doc_id not in own
    broken = []
    for name, filter_for in runs.items():
        summary, results, broken = _score(chunks, index, spec, args.k, filter_for, off_topic)
        report['runs'][name] = {'summary': summary, 'results': results}
        label = '전체 문서' if name == 'all_docs' else f'사용자 질환({", ".join(user) or "없음"})'
        print(f"{label}: 정답형 {summary['answerable']}개, Hit@1 {summary['hit@1']}, "
              f"Hit@3 {summary['hit@3']}, MRR {summary['mrr']}, "
              f"상위 3개에 다른 질환 섞임 {summary['other_condition_in_top3']}개")
    report['broken_items'] = broken
    out = pathlib.Path(args.report)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
    if broken:
        print(f'정답 문구를 못 찾은 문항: {", ".join(broken)}')
    return 1 if broken else 0


def run_search(args):
    index = json.loads(pathlib.Path(args.index).read_text(encoding='utf-8'))
    chunks = {c['chunk_id']: c for c in _load_chunks(args.chunks)}
    topics = scope.load(args.topics)
    hits = bm25.search(index, args.question, k=args.k,
                       doc_filter=scope.doc_filter(topics, args.conditions, args.question))
    for chunk_id, score in hits:
        chunk = chunks[chunk_id]
        print(f"{score:6.2f}  {chunk['source']['title']} / {chunk.get('field') or ''}")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest='command', required=True)
    default_out = str(REPO / 'build' / 'content')

    nut = sub.add_parser('nutrition', help='영양성분 xlsx → JSONL')
    nut.add_argument('--data-dir', default=str(REPO / 'data'))
    nut.add_argument('--out', default=default_out)

    kd = sub.add_parser('kdca', help='질병관리청 건강정보 XML → 청크 JSONL')
    kd.add_argument('action', choices=('inspect', 'fetch'))
    kd.add_argument('--url', help='KDCA_API_URL 대신 사용할 요청 주소')
    kd.add_argument('--from-file', nargs='+', help='API 대신 저장된 XML 파일 사용')
    kd.add_argument('--param', action='append', default=[], metavar='NAME=VALUE',
                    help='추가 요청 파라미터')
    kd.add_argument('--key-param', default='serviceKey')
    kd.add_argument('--refresh', action='store_true',
                    help='오늘 받은 원본이 있어도 다시 요청 (기본: 하루 1회 갱신이라 재사용)')
    kd.add_argument('--paged', action='store_true',
                    help='목록형 API: pageNo/numOfRows로 여러 페이지 수집')
    kd.add_argument('--page-param', default='pageNo')
    kd.add_argument('--size-param', default='numOfRows')
    kd.add_argument('--page-size', type=int, default=100)
    kd.add_argument('--max-pages', type=int, default=50)
    kd.add_argument('--item-tag', default='item')
    kd.add_argument('--map', action='append', default=[], metavar='FIELD=XML_TAG',
                    help='id/title/date/url/body(쉼표 구분) 필드 지정')
    kd.add_argument('--max-chars', type=int, default=600)
    kd.add_argument('--out', default=default_out)

    content = REPO / 'build' / 'content'
    ix = sub.add_parser('index', help='KDCA 청크 → BM25 색인 JSON')
    ix.add_argument('--chunks', default=str(content / 'kdca_chunks.jsonl'))
    ix.add_argument('--out', default=str(content / 'kdca_bm25.json'))

    ev = sub.add_parser('eval', help='평가 세트로 BM25 검색 채점')
    ev.add_argument('--chunks', default=str(content / 'kdca_chunks.jsonl'))
    ev.add_argument('--eval-set', default=str(REPO / 'research' / 'eval' / 'kdca-hypertension-v1.json'))
    ev.add_argument('--report', default=str(content / 'eval_report.json'))
    ev.add_argument('-k', type=int, default=5)
    ev.add_argument('--topics', default=str(TOPICS))

    se = sub.add_parser('search', help='질문 하나로 검색해 보기')
    se.add_argument('question')
    se.add_argument('--conditions', nargs='*', default=[], metavar='CODE',
                    help='사용자가 고른 질환 코드 (예: hypertension diabetes)')
    se.add_argument('--index', default=str(content / 'kdca_bm25.json'))
    se.add_argument('--chunks', default=str(content / 'kdca_chunks.jsonl'))
    se.add_argument('--topics', default=str(TOPICS))
    se.add_argument('-k', type=int, default=5)

    args = parser.parse_args(argv)
    commands = {'nutrition': run_nutrition, 'kdca': run_kdca, 'index': run_index, 'eval': run_eval,
                'search': run_search}
    try:
        return commands[args.command](args)
    except (kdca.KdcaError, ValueError) as exc:
        print(f'오류: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
