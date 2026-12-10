"""BM25 keyword index over KDCA chunks (phase 1 retrieval, no model).

Korean attaches particles to words ("혈압을", "혈압이"), so Hangul runs are cut
into overlapping 2-character pieces; Latin words and numbers stay whole.
The same tokenizer must run in the app on the user's question.
"""
import math
import re
import unicodedata
from collections import Counter

K1 = 1.2
B = 0.75
_RUN = re.compile(r'[가-힣]+|[a-z0-9]+(?:\.[0-9]+)?')


def tokenize(text):
    text = unicodedata.normalize('NFC', text or '').lower()
    tokens = []
    for run in _RUN.findall(text):
        if '가' <= run[0] <= '힣':
            if len(run) == 1:
                tokens.append(run)
            else:
                tokens.extend(run[i:i + 2] for i in range(len(run) - 1))
        else:
            tokens.append(run)
    return tokens


def indexed_text(chunk):
    """What gets indexed: title + section heading + body."""
    return f"{chunk['source']['title']} {chunk.get('field') or ''} {chunk['text']}"


def build(chunks, k1=K1, b=B):
    docs, postings = [], {}
    for number, chunk in enumerate(chunks):
        counts = Counter(tokenize(indexed_text(chunk)))
        docs.append({'chunk_id': chunk['chunk_id'], 'doc_id': chunk['doc_id'],
                     'length': sum(counts.values())})
        for term, tf in counts.items():
            postings.setdefault(term, []).append([number, tf])
    total = len(docs)
    avgdl = sum(d['length'] for d in docs) / total if total else 0.0
    return {
        'format': 'carefull-bm25/1',
        'tokenizer': 'hangul-bigram+latin-word',
        'k1': k1, 'b': b, 'doc_count': total, 'avgdl': avgdl,
        'docs': docs,
        'postings': dict(sorted(postings.items())),
    }


def _idf(index, df):
    n = index['doc_count']
    return math.log(1 + (n - df + 0.5) / (df + 0.5))


def search(index, query, k=5, doc_filter=None):
    """Return ``[(chunk_id, score), ...]`` best first.

    ``doc_filter(doc_id) -> bool`` limits which chunks may be returned
    (see ``scope.in_scope``); IDF still comes from the whole index.
    """
    k1, b, avgdl = index['k1'], index['b'], index['avgdl'] or 1.0
    scores = {}
    for term, qtf in Counter(tokenize(query)).items():
        posting = index['postings'].get(term)
        if not posting:
            continue
        idf = _idf(index, len(posting))
        for number, tf in posting:
            if doc_filter is not None and not doc_filter(index['docs'][number]['doc_id']):
                continue
            length = index['docs'][number]['length']
            part = idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * length / avgdl))
            scores[number] = scores.get(number, 0.0) + part * qtf
    ranked = sorted(scores.items(), key=lambda item: (-item[1], item[0]))[:k]
    return [(index['docs'][n]['chunk_id'], round(s, 4)) for n, s in ranked]
