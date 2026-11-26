"""Reference retrieval the app must reproduce (decided 2026-11-25).

1. Scope: user's conditions + conditions named in the question (scope.py).
2. BM25 top 50 and e5-small top 50 inside that scope.
3. Reciprocal rank fusion (c = 60), keep the top 3 chunks for the LLM.

Reads only files from the app bundle, so the Kotlin port can be checked
against this function question by question.
"""
import json
import pathlib

from . import bm25, dense, scope

POOL = 50
TOP = 3
RRF_C = 60


class Bundle:
    def __init__(self, root):
        import numpy as np

        root = pathlib.Path(root)
        self.manifest = json.loads((root / 'manifest.json').read_text(encoding='utf-8'))
        files = self.manifest['files']
        self.index = json.loads((root / files['bm25']).read_text(encoding='utf-8'))
        self.topics = scope.load(root / files['topics'])
        self.chunks = [json.loads(line) for line in
                       (root / files['chunks']).read_text(encoding='utf-8').splitlines() if line.strip()]
        dim = self.manifest['vectors']['dim']
        self.vectors = np.fromfile(root / files['vectors'], dtype='<f4').reshape(-1, dim)
        if len(self.vectors) != len(self.chunks):
            raise ValueError('벡터 수와 청크 수가 다릅니다')
        self.chunk_ids = [c['chunk_id'] for c in self.chunks]
        self.doc_ids = [c['doc_id'] for c in self.chunks]
        self.encoder = dense.Encoder(root, model_file=files['model'])

    def search(self, question, user_conditions=(), top=TOP):
        doc_filter = scope.doc_filter(self.topics, list(user_conditions), question)
        keyword = bm25.search(self.index, question, k=POOL, doc_filter=doc_filter)
        query = self.encoder.embed([question], self.manifest['vectors']['query_prefix'])[0]
        vector = dense.search(self.vectors, self.chunk_ids, self.doc_ids, query, k=POOL,
                              doc_filter=doc_filter)
        return dense.fuse([keyword, vector], k=top, c=RRF_C)

    def trace(self, question, user_conditions=(), top=TOP):
        """Every intermediate step of ``search``, for the app's golden tests."""
        allowed = scope.allowed_docs(self.topics, list(user_conditions), question)
        doc_filter = scope.doc_filter(self.topics, list(user_conditions), question)
        keyword = bm25.search(self.index, question, k=POOL, doc_filter=doc_filter)
        prefix = self.manifest['vectors']['query_prefix']
        ids = self.encoder.tokenizer.encode(prefix + question).ids
        query = self.encoder.embed([question], prefix)[0]
        vector = dense.search(self.vectors, self.chunk_ids, self.doc_ids, query, k=POOL,
                              doc_filter=doc_filter)
        return {
            'question': question,
            'user_conditions': list(user_conditions),
            'mentioned': sorted(scope.mentioned(self.topics, question)),
            'allowed_docs': None if allowed is None else sorted(allowed),
            'bm25_terms': bm25.tokenize(question),
            'bm25': [[cid, score] for cid, score in keyword],
            'token_ids': list(ids),
            'query_vector': [round(float(x), 6) for x in query],
            'e5': [[cid, score] for cid, score in vector],
            'top': [[cid, score] for cid, score in dense.fuse([keyword, vector], k=top, c=RRF_C)],
        }
