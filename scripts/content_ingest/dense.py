"""multilingual-e5-small embeddings (phase 2 experiment, ONNX on CPU).

Model card rules: every input starts with "query: " or "passage: ",
mean pooling over the attention mask, then L2 normalisation, 512 tokens max.
onnxruntime, tokenizers and numpy are imported lazily so phase 1 needs none.
"""
import hashlib
import pathlib
import shutil
import urllib.request

REPO = 'intfloat/multilingual-e5-small'
FILES = ('onnx/model.onnx', 'onnx/tokenizer.json')
MAX_TOKENS = 512


def download(model_dir, revision='main'):
    """Fetch the ONNX model + tokenizer once; return {file: sha256}."""
    model_dir = pathlib.Path(model_dir)
    model_dir.mkdir(parents=True, exist_ok=True)
    hashes = {}
    for name in FILES:
        target = model_dir / pathlib.Path(name).name
        if not target.exists():
            url = f'https://huggingface.co/{REPO}/resolve/{revision}/{name}'
            print(f'내려받는 중: {name}')
            partial = target.with_suffix(target.suffix + '.part')
            with urllib.request.urlopen(url, timeout=60) as response, open(partial, 'wb') as out:
                shutil.copyfileobj(response, out, length=1 << 20)
            partial.rename(target)
        digest = hashlib.sha256()
        with open(target, 'rb') as handle:
            for block in iter(lambda: handle.read(1 << 20), b''):
                digest.update(block)
        hashes[name] = digest.hexdigest()
    return hashes


def quantize(model_dir, per_channel=False):
    """Dynamic int8 weights (what a phone would ship); returns (MB, sha256, file name).

    ``per_channel`` keeps one scale per output channel instead of one per
    tensor: slightly larger, usually closer to the fp32 model.
    """
    from onnxruntime.quantization import QuantType, quantize_dynamic

    model_dir = pathlib.Path(model_dir)
    target = model_dir / ('model_int8_pc.onnx' if per_channel else 'model_int8.onnx')
    if not target.exists():
        print('int8로 압축하는 중' + (' (채널별)' if per_channel else ''))
        quantize_dynamic(str(model_dir / 'model.onnx'), str(target), weight_type=QuantType.QInt8,
                         per_channel=per_channel)
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    return round(target.stat().st_size / 1e6, 1), digest, target.name


class Encoder:
    def __init__(self, model_dir, threads=None, model_file='model.onnx'):
        import numpy as np
        import onnxruntime as ort
        from tokenizers import Tokenizer

        self.np = np
        model_dir = pathlib.Path(model_dir)
        options = ort.SessionOptions()
        if threads:
            options.intra_op_num_threads = threads
        self.session = ort.InferenceSession(str(model_dir / model_file), options,
                                            providers=['CPUExecutionProvider'])
        self.inputs = {i.name for i in self.session.get_inputs()}
        self.tokenizer = Tokenizer.from_file(str(model_dir / 'tokenizer.json'))
        self.tokenizer.enable_truncation(MAX_TOKENS)
        self.tokenizer.enable_padding()
        self.truncated = 0

    def embed(self, texts, prefix, batch=16):
        np = self.np
        rows = []
        for start in range(0, len(texts), batch):
            encoded = self.tokenizer.encode_batch([prefix + t for t in texts[start:start + batch]])
            self.truncated += sum(1 for e in encoded if e.overflowing)
            ids = np.array([e.ids for e in encoded], dtype=np.int64)
            mask = np.array([e.attention_mask for e in encoded], dtype=np.int64)
            feed = {'input_ids': ids, 'attention_mask': mask}
            if 'token_type_ids' in self.inputs:
                feed['token_type_ids'] = np.zeros_like(ids)
            hidden = self.session.run(None, feed)[0]
            weights = mask[..., None].astype(np.float32)
            pooled = (hidden * weights).sum(axis=1) / np.clip(weights.sum(axis=1), 1e-9, None)
            rows.append(pooled / np.linalg.norm(pooled, axis=1, keepdims=True))
        return np.vstack(rows).astype(np.float32)


def search(matrix, chunk_ids, doc_ids, query_vector, k=5, doc_filter=None):
    """Cosine search over normalised vectors → ``[(chunk_id, score)]``."""
    scores = matrix @ query_vector
    # Ties on the rounded score go to chunk_id order, so tiny float differences
    # between runtimes (ONNX, Core ML) cannot reorder equal-looking hits.
    hits = [(chunk_ids[n], round(float(scores[n]), 4)) for n in range(len(chunk_ids))
            if doc_filter is None or doc_filter(doc_ids[n])]
    hits.sort(key=lambda hit: (-hit[1], hit[0]))
    return hits[:k]


def fuse(rankings, k=5, c=60):
    """Reciprocal rank fusion of several ``[(chunk_id, score)]`` lists."""
    total = {}
    for ranking in rankings:
        for rank, (chunk_id, _) in enumerate(ranking, 1):
            total[chunk_id] = total.get(chunk_id, 0.0) + 1.0 / (c + rank)
    ranked = sorted(total.items(), key=lambda item: (-item[1], item[0]))[:k]
    return [(chunk_id, round(score, 5)) for chunk_id, score in ranked]
