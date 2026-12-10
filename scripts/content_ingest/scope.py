"""Narrow retrieval to the user's own conditions (decided on-device).

Scope = conditions the user picked in the app + conditions named in the
question. The condition list never leaves the device; it only decides which
chunks are searched. No conditions at all ("잘 모르겠다"/skipped) → search
everything. Documents without a topic mapping are always searchable.
"""
import json
import pathlib
import unicodedata


def load(path):
    return json.loads(pathlib.Path(path).read_text(encoding='utf-8'))


def mentioned(config, question):
    text = unicodedata.normalize('NFC', question or '')
    return {code for code, topic in config['topics'].items()
            if any(word in text for word in topic['keywords'])}


def allowed_docs(config, user_topics, question):
    """Set of doc ids to search, or ``None`` for no restriction."""
    unknown = set(user_topics or ()) - set(config['topics'])
    if unknown:
        raise ValueError(f'알 수 없는 질환 코드: {", ".join(sorted(unknown))}')
    wanted = set(user_topics or ()) | mentioned(config, question)
    if not wanted:
        return None
    mapped = config['documents']
    return {doc for doc, topics in mapped.items() if wanted & set(topics)}


def doc_filter(config, user_topics, question):
    """``bm25.search`` filter, or ``None`` when nothing narrows the search."""
    allowed = allowed_docs(config, user_topics, question)
    if allowed is None:
        return None
    mapped = config['documents']
    return lambda doc_id: doc_id in allowed or doc_id not in mapped
