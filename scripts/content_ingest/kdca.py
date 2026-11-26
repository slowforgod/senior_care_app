"""KDCA 건강정보 콘텐츠 (XML) → source-tagged text chunks.

The service key is read from the environment (``KDCA_SERVICE_KEY``) or a
git-ignored ``.env`` file and is never printed. Redirects are refused: the
portal answers deleted pages with 302 → portal home, which would otherwise
look like a successful 200 response.
"""
import os
import pathlib
import re
import ssl
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

from . import text as _text

PUBLISHER = '질병관리청'
PORTAL = '국가건강정보포털'
LICENSE = '공공누리 제4유형 (출처표시·상업적 이용금지·변경금지)'
LICENSE_NOTE = ('원문을 바꾸지 않고 문단 단위로만 분할함. '
                'RAG 이용 범위는 질병관리청 문의 중 (research/정보-출처-레지스트리.md §7).')

ID_FIELDS = ('cntntsSn', 'contentsSn', 'cntntsId', 'contentsId', 'id', 'seq', 'sn')
TITLE_FIELDS = ('cntntsSj', 'contentsSj', 'title', 'sj', 'subject', 'cntntsNm')
DATE_FIELDS = ('lastUpdtPnttm', 'updtPnttm', 'lastUpdtDt', 'updtDt', 'mdfcnDt',
               'rgstPnttm', 'rgstDt', 'regDt', 'date')
URL_FIELDS = ('url', 'link', 'cntntsUrl', 'contentsUrl', 'detailUrl')


# From KDCA OpenAPI 활용 가이드 (KDCA17-HEALTH-API01) §다. OpenAPI 에러코드 정리.
ERROR_CODES = {
    '0': '정상', '1': '어플리케이션 에러', '2': '데이터베이스 에러', '3': '데이터 없음',
    '4': 'HTTP 에러', '5': '서비스 연결 실패', '10': '잘못된 요청 파라미터',
    '11': '필수 요청 파라미터 없음', '12': '해당 오픈API 서비스가 없거나 폐기됨',
    '20': '서비스 접근 거부', '21': '일시적으로 사용할 수 없는 서비스 키',
    '22': '서비스 요청 제한 횟수 초과', '30': '등록되지 않은 서비스 키',
    '31': '활용 기간 만료', '32': '등록되지 않은 IP', '33': '서명되지 않은 호출',
    '99': '기타 에러',
}
# Guide: max 30 requests/second, data refreshed once a day.
MIN_REQUEST_INTERVAL = 0.1


class KdcaError(RuntimeError):
    pass


def _same_except_https(old, new):
    a, b = urllib.parse.urlsplit(old), urllib.parse.urlsplit(new)
    return (a.scheme == 'http' and b.scheme == 'https' and a.hostname == b.hostname
            and a.path == b.path and a.query == b.query)


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """Follow only an http→https upgrade of the very same URL."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        old = req.full_url if req is not None else ''
        if old and _same_except_https(old, newurl):
            return super().redirect_request(req, fp, code, msg, headers, newurl)
        target = urllib.parse.urlsplit(newurl)
        where = f'{target.scheme}://{target.netloc}{target.path}'
        raise KdcaError(f'HTTP {code} 리다이렉트 거부 → {where} '
                        '(삭제된 콘텐츠이거나 잘못된 주소일 수 있음)')


def load_env(repo_root):
    """Fill missing ``KDCA_*`` variables from ``<repo>/.env`` (never logged)."""
    path = pathlib.Path(repo_root) / '.env'
    if not path.is_file():
        return
    for line in path.read_text(encoding='utf-8').splitlines():
        line = line.strip()
        if not line or line.startswith('#') or '=' not in line:
            continue
        key, value = line.split('=', 1)
        key, value = key.strip(), value.strip().strip('"').strip("'")
        if key.startswith('KDCA_') and key not in os.environ:
            os.environ[key] = value


def mask(message, secret):
    if not secret:
        return str(message)
    message = str(message)
    for form in {secret, urllib.parse.quote(secret, safe=''), urllib.parse.quote_plus(secret)}:
        message = message.replace(form, '***')
    return message


def build_url(base_url, params, key, key_param='serviceKey'):
    query = dict(params)
    if key:
        query[key_param] = key
    # Portal keys are often issued already URL-encoded; do not encode them twice.
    encoded = []
    for name, value in query.items():
        if name == key_param and '%' in str(value):
            encoded.append(f'{name}={value}')
        else:
            encoded.append(urllib.parse.urlencode({name: value}))
    # A ready-made URL may already carry pageNo etc.: drop those so ours win.
    parts = urllib.parse.urlsplit(base_url)
    kept = [p for p in parts.query.split('&')
            if p and p.split('=', 1)[0] not in query]
    full_query = '&'.join(kept + encoded)
    return urllib.parse.urlunsplit(parts._replace(query=full_query))


def tls_context():
    """Verified TLS that also accepts api.kdca.go.kr's legacy renegotiation.

    OpenSSL 3 refuses servers without RFC 5746 secure renegotiation
    (UNSAFE_LEGACY_RENEGOTIATION_DISABLED). Certificate and hostname checks
    stay on; only the legacy-connect flag is added.
    """
    context = ssl.create_default_context()
    context.options |= getattr(ssl, 'OP_LEGACY_SERVER_CONNECT', 0x4)
    return context


def fetch(base_url, params, key, key_param='serviceKey', timeout=20, opener=None):
    """GET one page and return the raw XML bytes; errors never include the key."""
    url = build_url(base_url, params, key, key_param)
    opener = opener or urllib.request.build_opener(
        _NoRedirect, urllib.request.HTTPSHandler(context=tls_context()))
    try:
        with opener.open(url, timeout=timeout) as response:
            status = getattr(response, 'status', 200)
            body = response.read()
    except KdcaError:
        raise
    except urllib.error.HTTPError as exc:
        raise KdcaError(f'HTTP {exc.code}') from None
    except Exception as exc:  # network errors may echo the URL
        # The issued URL itself may embed a credential; never echo its query.
        bare = urllib.parse.urlsplit(url)._replace(query='').geturl()
        message = f'{type(exc).__name__}: {exc}'.replace(url, f'{bare}?***')
        raise KdcaError(mask(message, key)) from None
    if not 200 <= status < 300:  # KDCA answers data with 201
        raise KdcaError(f'HTTP {status}')
    return body


def _local(tag):
    return tag.rsplit('}', 1)[-1]


def parse_root(xml_bytes):
    try:
        root = ET.fromstring(xml_bytes)
    except ET.ParseError:
        head = xml_bytes[:200].lstrip().lower()
        hint = ' (HTML 페이지가 왔습니다: 주소·키 확인 필요)' if head.startswith((b'<!doctype', b'<html')) else ''
        raise KdcaError('응답이 XML이 아닙니다' + hint) from None
    code = _find_text(root, ('resultCode', 'returnReasonCode', 'errCode'))
    code = code if code is not None else _find_text(root, ('CODE',))
    if code is not None and code.strip() not in ('0', '00', '000', 'INFO-000', 'NORMAL_SERVICE', 'S001'):
        code = code.strip()
        message = (_find_text(root, ('resultMsg', 'returnAuthMsg', 'errMsg', 'MESSAGE')) or '').strip()
        meaning = ERROR_CODES.get(code.lstrip('0') or '0')
        detail = f' ({meaning})' if meaning else ''
        raise KdcaError(f'API 오류 코드 {code}{detail} {message}'.strip())
    return root


def _find_text(root, names):
    for element in root.iter():
        if _local(element.tag) in names and element.text and element.text.strip():
            return element.text
    return None


def _flatten(element):
    """Child fields of one item as ``{local_name: text}`` (nested items joined)."""
    fields = {}
    for child in element:
        name = _local(child.tag)
        if len(child):
            value = ''.join(child.itertext())
        else:
            value = child.text or ''
        if value.strip():
            fields[name] = f'{fields[name]}\n{value}' if name in fields else value
    return fields


def find_items(root, item_tag='item'):
    items = [e for e in root.iter() if _local(e.tag) == item_tag]
    if not items:
        # Detail responses may skip <item>: use elements that hold an ID field.
        items = [e for e in root.iter()
                 if any(_local(c.tag) in ID_FIELDS and not len(c) for c in e)]
    return [_flatten(e) for e in items]


def total_count(root):
    value = _find_text(root, ('totalCount', 'totCnt', 'total'))
    try:
        return int(value) if value is not None else None
    except ValueError:
        return None


def describe(items, limit=3):
    """Field names and value lengths only, so the schema can be mapped safely."""
    lines = []
    for number, item in enumerate(items[:limit], 1):
        lines.append(f'item {number}:')
        for name, value in item.items():
            has_html = '<' in value or '&lt;' in value
            lines.append(f'  {name}: {len(value)}자{" (HTML)" if has_html else ""}')
    return '\n'.join(lines)


def _pick(item, preferred, explicit=None):
    if explicit:
        return item.get(explicit)
    return next((item[f] for f in preferred if item.get(f)), None)


def to_document(item, mapping=None):
    """Map one XML item to ``{doc_id, title, updated, url, sections}``."""
    mapping = mapping or {}
    item_id = _pick(item, ID_FIELDS, mapping.get('id'))
    title = _pick(item, TITLE_FIELDS, mapping.get('title'))
    if not item_id or not title:
        raise KdcaError('콘텐츠 ID 또는 제목 필드를 찾지 못했습니다 (--map 으로 지정)')
    used = {mapping.get('id'), mapping.get('title'), mapping.get('date'), mapping.get('url')}
    used |= set(ID_FIELDS) | set(TITLE_FIELDS) | set(DATE_FIELDS) | set(URL_FIELDS)
    if mapping.get('body'):
        body_fields = [f for f in mapping['body'] if item.get(f)]
    else:
        body_fields = [f for f, v in item.items()
                       if f not in used and ('<' in v or '&lt;' in v or len(v.strip()) >= 40)]
    sections = []
    for field in body_fields:
        plain = _text.strip_html(item[field])
        if plain:
            sections.append({'field': field, 'text': plain})
    return {
        'doc_id': f'kdca:{str(item_id).strip()}',
        'title': _text.strip_html(title),
        'updated': (_pick(item, DATE_FIELDS, mapping.get('date')) or '').strip() or None,
        'url': (_pick(item, URL_FIELDS, mapping.get('url')) or '').strip() or None,
        'sections': sections,
    }


# Bing translator widget text that the portal leaks into some sections.
_WIDGET_MARKERS = ('LanguageMenu', 'TRANSLATE with', 'COPY THE URL BELOW',
                   'EMBED THE SNIPPET', 'Bing Webmaster', 'MtPopUpList',
                   'Microsoft Translator', 'setInterval(function')
_SKIP_SECTIONS = {'참고문헌', '연관 주제어'}
_URL_ONLY = re.compile(r'^https?://\S+$')


_HANGUL = re.compile(r'[가-힣]')


def _strip_widget(text):
    """Cut leaked widget text; return ``(kept_text, removed?)``.

    The widget is often glued to the end of a real paragraph
    ("...중요합니다.      TRANSLATE with"), so only the tail is removed.
    Whatever is left must still contain Hangul to count as content.
    """
    hits = [text.find(m) for m in _WIDGET_MARKERS if m in text]
    if text.startswith('var '):
        hits.append(0)
    if not hits:
        return text, False
    kept = text[:min(hits)].rstrip()
    return (kept if _HANGUL.search(kept) else ''), True


def parse_detail(root):
    """Parse a 건강정보 detail response (``<svc>`` + ``cntntsCl`` sections).

    Returns ``None`` when the XML is not in that layout. Widget noise is
    dropped, bare file links become ``attachments``, and consecutive segments
    under the same heading are joined. Source wording is never rewritten.
    """
    svc = next((e for e in root.iter() if _local(e.tag) == 'svc'), None)
    if svc is None:
        return None
    fields = {_local(c.tag): (c.text or '').strip() for c in svc if not len(c)}
    content_id, title = fields.get('CNTNTS_SN'), fields.get('CNTNTSSJ')
    if not content_id or not title:
        return None
    sections, attachments, keywords, dropped = [], [], [], 0
    for segment in (e for e in svc.iter() if _local(e.tag) == 'cntntsCl'):
        parts = {_local(c.tag): (c.text or '') for c in segment}
        heading = (parts.get('CNTNTS_CL_NM') or '').strip() or '본문'
        plain = _text.strip_html(parts.get('CNTNTS_CL_CN'))
        kept = []
        for paragraph in plain.split('\n\n'):
            paragraph, removed = _strip_widget(paragraph)
            dropped += removed
            if not paragraph:
                continue
            if _URL_ONLY.match(paragraph):
                if paragraph not in attachments:
                    attachments.append(paragraph)
            else:
                kept.append(paragraph)
        if not kept:
            continue
        body = '\n\n'.join(kept)
        if heading == '연관 주제어':
            keywords.extend(k.strip() for k in re.split(r'[,#\n]', body) if k.strip())
            continue
        if heading in _SKIP_SECTIONS:
            continue
        if sections and sections[-1]['field'] == heading:
            sections[-1]['text'] += '\n\n' + body
        else:
            sections.append({'field': heading, 'text': body})
    return {
        'doc_id': f'kdca:{content_id}',
        'title': title,
        'updated': None,  # the detail API does not return a revision date
        'url': None,
        'category_code': fields.get('LCLASSN') or None,
        'keywords': keywords,
        'attachments': attachments,
        'dropped_noise_segments': dropped,
        'sections': sections,
    }


def to_chunks(document, max_chars=600, min_chars=30):
    """Yield chunk records that each carry the full source citation.

    Chunks shorter than ``min_chars`` (e.g. a lone video title) are skipped.
    """
    source = {
        'publisher': PUBLISHER,
        'portal': PORTAL,
        'title': document['title'],
        'url': document['url'],
        'updated': document['updated'],
        'retrieved': document.get('retrieved'),
        'license': LICENSE,
        'license_note': LICENSE_NOTE,
    }
    seq = 0
    for section in document['sections']:
        for chunk in _text.chunk_text(section['text'], max_chars):
            if len(chunk) < min_chars:
                continue
            seq += 1
            yield {
                'chunk_id': f"{document['doc_id']}#{seq}",
                'doc_id': document['doc_id'],
                'seq': seq,
                'field': section['field'],
                'text': chunk,
                'source': source,
            }
