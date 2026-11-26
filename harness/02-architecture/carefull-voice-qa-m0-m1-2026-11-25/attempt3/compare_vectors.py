"""Read-only, per-question frozen-reference comparison; no fixture regeneration."""
import argparse
import json
import sys
import time
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[4]
OUT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / 'scripts'))
from content_ingest import dense, scope


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--baseline', action='store_true')
    parser.add_argument('--vectors')
    parser.add_argument('--output', required=True)
    args = parser.parse_args()
    golden = json.loads((ROOT / 'build/app-assets/rag-golden.json').read_text())
    bundle = ROOT / 'build/app-assets/rag'
    chunks = [json.loads(s) for s in (bundle / 'kdca_chunks.jsonl').read_text().splitlines()]
    matrix = np.fromfile(bundle / 'kdca_e5.f32', dtype='<f4').reshape(324, 384)
    chunk_ids = [c['chunk_id'] for c in chunks]
    doc_ids = [c['doc_id'] for c in chunks]
    topics = scope.load(bundle / 'kdca-topics.json')
    rows = []
    if args.baseline:
        import onnxruntime as ort
        opt = ort.SessionOptions()
        opt.intra_op_num_threads = 2
        opt.inter_op_num_threads = 1
        session = ort.InferenceSession(str(bundle / 'model_int8_pc.onnx'), opt,
                                       providers=['CPUExecutionProvider'])
        vectors = {}
        for item in golden['items']:
            ids = np.array([item['token_ids']], dtype=np.int64)
            mask = np.ones_like(ids)
            start = time.monotonic()
            hidden = session.run(None, {'input_ids': ids, 'attention_mask': mask,
                                       'token_type_ids': np.zeros_like(ids)})[0]
            pooled = (hidden * mask[..., None].astype(np.float32)).sum(1) / mask.sum(1)[:, None]
            # Reference dense.Encoder divides float32 by float32 mask sum.
            pooled = (hidden * mask[..., None].astype(np.float32)).sum(1) / mask[..., None].astype(np.float32).sum(1)
            vector = (pooled / np.linalg.norm(pooled, axis=1, keepdims=True))[0].astype(np.float32)
            vectors[item['set'] + '/' + item['id']] = {'vector': vector.tolist(), 'seconds': time.monotonic()-start}
        (OUT / 'baseline-vectors.json').write_text(json.dumps(vectors))
    else:
        report = json.loads(Path(args.vectors).read_text())
        vectors = {i['key']: i for i in report['items']}
    for item in golden['items']:
        key = item['set'] + '/' + item['id']
        actual = vectors.get(key, {})
        if 'vector' not in actual:
            rows.append({'key': key, 'status': 'NOT_INFERRED', 'error': actual.get('error')})
            continue
        vec = np.array(actual['vector'], dtype=np.float32)
        expected = np.array(item['query_vector'], dtype=np.float32)
        cosine = float(np.dot(vec, expected) / (np.linalg.norm(vec) * np.linalg.norm(expected)))
        filter_fn = scope.doc_filter(topics, item['user_conditions'], item['question'])
        hits = dense.search(matrix, chunk_ids, doc_ids, vec, k=50, doc_filter=filter_fn)
        top = dense.fuse([item['bm25'], hits], k=3, c=60)
        def compare(a, b):
            same_ids = [x[0] for x in a] == [x[0] for x in b]
            bs = dict(b)
            max_abs = max((abs(float(score)-bs[cid]) for cid, score in a if cid in bs), default=0)
            return same_ids, max_abs
        eids, escores = compare(hits, item['e5'])
        tids, tscores = compare(top, item['top'])
        ok = cosine >= .999 and eids and tids and escores <= .001 and tscores <= .001
        rows.append({'key': key, 'cosine': cosine, 'vector_max_abs': float(np.max(np.abs(vec-expected))),
                     'e5_ids_equal': eids, 'e5_score_max_abs': escores, 'rrf_ids_equal': tids,
                     'rrf_score_max_abs': tscores, 'status': 'PASS' if ok else 'FAIL',
                     'seconds': actual.get('seconds'),
                     'e5_actual': hits if not eids else None, 'rrf_actual': top if not tids else None})
    inferred = [r for r in rows if 'cosine' in r]
    summary = {'kind': 'architecture numerical probe, not product verification',
               'backend': 'ONNXRuntime CPU baseline' if args.baseline else 'Core ML Intel iOS Simulator CPU',
               'expected': 138, 'inferred': len(inferred), 'not_run': 138-len(inferred), 'skipped': 0,
               'passed': sum(r['status']=='PASS' for r in rows), 'failed': sum(r['status']=='FAIL' for r in rows),
               'cosine_passed': sum(r['cosine']>=.999 for r in inferred),
               'e5_order_passed': sum(r['e5_ids_equal'] for r in inferred),
               'rrf_order_passed': sum(r['rrf_ids_equal'] for r in inferred),
               'e5_score_passed': sum(r['e5_score_max_abs']<=.001 for r in inferred),
               'min_cosine': min((r['cosine'] for r in inferred), default=None),
               'max_e5_score_abs': max((r['e5_score_max_abs'] for r in inferred), default=None),
               'max_rrf_score_abs': max((r['rrf_score_max_abs'] for r in inferred), default=None),
               'failed_keys': [r['key'] for r in rows if r['status']!='PASS']}
    result = {'summary': summary, 'items': rows}
    Path(args.output).write_text(json.dumps(result, indent=2))
    print(json.dumps(summary, indent=2))
    return 0 if summary['passed']==138 else 1


if __name__ == '__main__':
    raise SystemExit(main())
