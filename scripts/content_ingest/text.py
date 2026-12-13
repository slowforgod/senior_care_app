"""HTML stripping and paragraph chunking that never rewrites source wording.

KDCA content is KOGL type 4 (no modification), so these helpers only remove
markup and split on paragraph/sentence boundaries. Joining a document's chunks
gives back the stripped text with whitespace normalised.
"""
import html
import re
from html.parser import HTMLParser

_BLOCK_TAGS = {
    'address', 'article', 'aside', 'blockquote', 'br', 'dd', 'div', 'dl', 'dt',
    'figcaption', 'figure', 'footer', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
    'header', 'hr', 'li', 'ol', 'p', 'pre', 'section', 'table', 'tbody', 'td',
    'th', 'thead', 'tr', 'ul',
}
_SKIP_TAGS = {'script', 'style', 'noscript', 'iframe'}
_SENTENCE_END = re.compile(r'(?<=[.!?。])\s+|(?<=다\.)\s*|(?<=요\.)\s*')


class _Extractor(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []
        self._skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in _SKIP_TAGS:
            self._skip += 1
        elif tag in _BLOCK_TAGS:
            self.parts.append('\n')

    def handle_startendtag(self, tag, attrs):
        if tag in _BLOCK_TAGS:
            self.parts.append('\n')

    def handle_endtag(self, tag):
        if tag in _SKIP_TAGS:
            self._skip = max(0, self._skip - 1)
        elif tag in _BLOCK_TAGS:
            self.parts.append('\n')

    def handle_data(self, data):
        if not self._skip:
            self.parts.append(data)


def strip_html(value):
    """Return plain text with one blank line between paragraphs."""
    if value is None:
        return ''
    text = str(value)
    # Some APIs escape the HTML body a second time inside the XML element.
    if '<' not in text and re.search(r'&lt;\s*/?\s*[a-zA-Z]', text):
        text = html.unescape(text)
    parser = _Extractor()
    parser.feed(text)
    parser.close()
    raw = ''.join(parser.parts).replace('\xa0', ' ')
    paragraphs = []
    for block in re.split(r'\n\s*\n|\n', raw):
        line = re.sub(r'[ \t\r\f\v]+', ' ', block).strip()
        if line:
            paragraphs.append(line)
    return '\n\n'.join(paragraphs)


def _split_long(paragraph, max_chars):
    sentences = [s for s in _SENTENCE_END.split(paragraph) if s and s.strip()]
    pieces, current = [], ''
    for sentence in sentences:
        sentence = sentence.strip()
        while len(sentence) > max_chars:
            cut = sentence.rfind(' ', 0, max_chars)
            cut = cut if cut > max_chars // 2 else max_chars
            head, sentence = sentence[:cut].strip(), sentence[cut:].strip()
            if current:
                pieces.append(current)
                current = ''
            pieces.append(head)
        if not sentence:
            continue
        candidate = f'{current} {sentence}' if current else sentence
        if len(candidate) > max_chars and current:
            pieces.append(current)
            current = sentence
        else:
            current = candidate
    if current:
        pieces.append(current)
    return pieces


_QUESTION = re.compile(r'^Q\s*[.:)]\s*|^Q\s+')


def _units(text, max_chars):
    """Paragraphs, with each FAQ ``Q.`` joined to the answer paragraphs after it.

    A question and its answer must reach the LLM together, so a Q&A pair stays
    one unit up to ``2 * max_chars`` before it is split.
    """
    units, pair = [], None
    for paragraph in (p for p in text.split('\n\n') if p.strip()):
        if _QUESTION.match(paragraph):
            if pair:
                units.append(pair)
            pair = paragraph
        elif pair is not None:
            pair = f'{pair}\n\n{paragraph}'
        else:
            units.append(paragraph)
    if pair:
        units.append(pair)
    limit = 2 * max_chars
    for unit in units:
        yield unit, (limit if _QUESTION.match(unit) else max_chars)


def chunk_text(text, max_chars=600):
    """Group paragraphs into chunks of about ``max_chars``; each FAQ Q&A pair is a chunk of its own."""
    if max_chars < 50:
        raise ValueError('max_chars must be at least 50')
    chunks, current = [], ''
    for unit, limit in _units(text, max_chars):
        if len(unit) > limit:
            if current:
                chunks.append(current)
                current = ''
            chunks.extend(_split_long(unit.replace('\n\n', ' '), max_chars))
            continue
        if _QUESTION.match(unit):
            # One FAQ Q&A pair per chunk: packing two pairs together blurs both in retrieval.
            if current:
                chunks.append(current)
            chunks.append(unit)
            current = ''
            continue
        candidate = f'{current}\n\n{unit}' if current else unit
        if len(candidate) > max_chars:
            chunks.append(current)
            current = unit
        else:
            current = candidate
    if current:
        chunks.append(current)
    return chunks
