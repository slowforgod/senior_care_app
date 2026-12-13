"""Unit tests for scripts/content_ingest (synthetic fixtures, no network)."""
import datetime as dt
import io
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest
import unittest.mock
import urllib.error

import openpyxl

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from content_ingest import bm25, dense, kdca, nutrition, scope, text  # noqa: E402

SCRIPT = HERE / 'ingest-content.py'

KDCA_XML = '''<?xml version="1.0" encoding="UTF-8"?>
<response><header><resultCode>00</resultCode><resultMsg>NORMAL</resultMsg></header>
<body><totalCount>2</totalCount><items>
<item><cntntsSn>5301</cntntsSn><cntntsSj>고혈압 &amp; 생활습관</cntntsSj>
<lastUpdtPnttm>2025-03-02</lastUpdtPnttm>
<cntntsCn><![CDATA[<h3>개요</h3><p>혈압이 높은 상태를&nbsp;말합니다.</p><script>x()</script><p>싱겁게 먹습니다.</p>]]></cntntsCn>
</item>
<item><cntntsSn>5302</cntntsSn><cntntsSj>당뇨병</cntntsSj>
<cntntsCn>&lt;p&gt;혈당이 높은 상태입니다. 꾸준한 식사 조절과 운동으로 관리할 수 있습니다.&lt;/p&gt;</cntntsCn></item>
</items></body></response>'''.encode('utf-8')


class TextTest(unittest.TestCase):
    def test_strip_html_keeps_wording_and_paragraphs(self):
        plain = text.strip_html('<p>첫 문단&nbsp;입니다.</p><ul><li>하나</li><li>둘</li></ul>'
                                '<style>p{}</style>')
        self.assertEqual(plain, '첫 문단 입니다.\n\n하나\n\n둘')

    def test_double_escaped_html(self):
        self.assertEqual(text.strip_html('&lt;p&gt;가&lt;/p&gt;&lt;p&gt;나&lt;/p&gt;'), '가\n\n나')

    def test_chunks_respect_limit_and_preserve_text(self):
        paragraph = ' '.join(f'문장{i}입니다.' for i in range(80))
        source = f'짧은 문단.\n\n{paragraph}\n\n마지막 문단.'
        chunks = text.chunk_text(source, max_chars=120)
        self.assertTrue(all(len(c) <= 120 for c in chunks))
        squash = lambda s: ''.join(s.split())  # noqa: E731
        self.assertEqual(squash(''.join(chunks)), squash(source))


class QaAndBm25Test(unittest.TestCase):
    def test_faq_question_stays_with_answer(self):
        filler = '\n\n'.join(f'Q. 질문{i}?\n\nA. ' + '답' * 250 for i in range(3))
        chunks = text.chunk_text(filler, max_chars=300)
        for chunk in chunks:
            if chunk.startswith('Q.'):
                self.assertIn('A. ', chunk)
        self.assertEqual(sum(c.count('Q.') for c in chunks), 3)

    def test_each_faq_pair_is_its_own_chunk(self):
        intro = '자주하는 질문을 모았습니다.'
        one = 'Q. 운동은 언제 하는 것이 좋나요?\n\nA. 잠들기 최소 1~3시간 전에 운동을 끝내는 것이 좋습니다.'
        two = 'Q. 운동 전에 준비 운동을 꼭 해야 하나요?\n\nA. 준비 운동은 다치는 것을 막아주므로 꼭 필요합니다.'
        self.assertEqual(text.chunk_text(f'{intro}\n\n{one}\n\n{two}'), [intro, one, two])

    def test_tokenizer_bigrams_hangul_and_keeps_latin(self):
        self.assertEqual(bm25.tokenize('혈압을 DASH 5g'), ['혈압', '압을', 'dash', '5g'])

    def test_search_ranks_matching_chunk_first(self):
        chunks = [
            {'chunk_id': 'a#1', 'doc_id': 'a', 'field': '운동', 'text': '유산소 운동은 혈압을 낮춥니다.',
             'source': {'title': '운동요법'}},
            {'chunk_id': 'b#1', 'doc_id': 'b', 'field': '식사', 'text': '소금은 하루 5 g 이하로 줄입니다.',
             'source': {'title': '식이요법'}},
        ]
        index = bm25.build(chunks)
        self.assertEqual(bm25.search(index, '소금 얼마나 먹어?')[0][0], 'b#1')
        self.assertEqual(bm25.search(index, '외계어'), [])


TOPICS = {
    'topics': {
        'hypertension': {'label': '고혈압', 'keywords': ['고혈압', '혈압']},
        'diabetes': {'label': '당뇨병', 'keywords': ['당뇨', '혈당']},
        'stroke': {'label': '뇌졸중', 'keywords': ['뇌졸중', '중풍']},
    },
    'documents': {'kdca:1': ['hypertension'], 'kdca:2': ['diabetes'], 'kdca:3': ['stroke']},
}


class ScopeTest(unittest.TestCase):
    def setUp(self):
        chunks = [
            {'chunk_id': f'{doc}#1', 'doc_id': doc, 'field': '식사', 'text': text_,
             'source': {'title': title}}
            for doc, title, text_ in [
                ('kdca:1', '고혈압 식사', '싱겁게 먹고 채소를 드세요.'),
                ('kdca:2', '당뇨 식사', '싱겁게 먹고 채소를 드세요. 싱겁게 먹기.'),
                ('kdca:3', '뇌졸중', '갑자기 한쪽 팔다리에 힘이 빠집니다.'),
                ('kdca:9', '건강한 식사', '채소를 싱겁게 먹습니다.'),
            ]
        ]
        self.index = bm25.build(chunks)

    def docs(self, question, conditions):
        found = bm25.search(self.index, question, k=10,
                            doc_filter=scope.doc_filter(TOPICS, conditions, question))
        return {cid.split('#')[0] for cid, _ in found}

    def test_user_conditions_hide_other_diseases(self):
        self.assertEqual(self.docs('싱겁게 먹는 법', ['hypertension']), {'kdca:1', 'kdca:9'})

    def test_condition_named_in_question_is_added(self):
        self.assertIn('kdca:3', self.docs('중풍 오면 팔다리에 힘이 빠져?', ['hypertension']))

    def test_no_conditions_searches_everything(self):
        self.assertIsNone(scope.doc_filter(TOPICS, [], '싱겁게 먹는 법'))
        self.assertEqual(self.docs('싱겁게 먹는 법', []), {'kdca:1', 'kdca:2', 'kdca:9'})

    def test_unknown_condition_code_is_rejected(self):
        with self.assertRaises(ValueError):
            scope.doc_filter(TOPICS, ['cancer'], '질문')

    def test_repo_topic_map_covers_known_codes(self):
        config = scope.load(HERE.parent / 'data' / 'kdca-topics.json')
        for doc, codes in config['documents'].items():
            self.assertTrue(set(codes) <= set(config['topics']), doc)


class DenseTest(unittest.TestCase):
    def test_fuse_rewards_agreement(self):
        fused = dense.fuse([[('a', 9), ('b', 8)], [('b', 0.9), ('c', 0.8)]], k=3)
        self.assertEqual([cid for cid, _ in fused], ['b', 'a', 'c'])

    def test_search_respects_filter(self):
        try:
            import numpy as np
        except ImportError:
            self.skipTest('numpy not installed')
        matrix = np.array([[1, 0], [0.8, 0.6], [0, 1]], dtype=np.float32)
        hits = dense.search(matrix, ['a#1', 'b#1', 'c#1'], ['a', 'b', 'c'],
                            np.array([1, 0], dtype=np.float32), k=2,
                            doc_filter=lambda doc: doc != 'a')
        self.assertEqual([cid for cid, _ in hits], ['b#1', 'c#1'])


class NutritionTest(unittest.TestCase):
    def test_split_unit_and_values(self):
        self.assertEqual(nutrition.split_unit('철(mg)'), ('철', 'mg'))
        self.assertEqual(nutrition.split_unit('비타민A(μg RAE)'), ('비타민A', 'μg RAE'))
        self.assertIsNone(nutrition.split_unit('1인(회)분량 참고량'))
        self.assertIsNone(nutrition.split_unit('식품명'))
        self.assertEqual(nutrition.parse_value('0.30'), 0.3)
        self.assertEqual(nutrition.parse_value('12'), 12)
        self.assertEqual(nutrition.parse_value('tr'), 'tr')
        for blank in ('', '-', None):
            self.assertIsNone(nutrition.parse_value(blank))

    def test_detect_handles_decomposed_hangul_names(self):
        import unicodedata
        name = unicodedata.normalize('NFD', '음식DB_19617건.xlsx')
        self.assertEqual(nutrition.detect(name)[0], 'mfds')

    def _mfds_file(self, folder):
        path = pathlib.Path(folder) / '음식DB_테스트.xlsx'
        book = openpyxl.Workbook()
        sheet = book.active
        sheet.append(['식품코드', '식품명', '데이터구분명', '식품기원명', '식품대분류명',
                      '대표식품명', '영양성분함량기준량', '에너지(kcal)', '철(mg)',
                      '나트륨(mg)', '1인(회)분량 참고량', '출처명', '데이터생성일자',
                      '데이터기준일자'])
        sheet.append(['D1', '흰죽', '음식', '급식', '죽 및 스프류', '흰죽', '100ml', '64',
                      '', '-', '', '식품의약품안전처', '2024-01-31', dt.datetime(2026, 8, 28)])
        book.save(path)
        return path

    def test_mfds_record_has_source_and_skips_blanks(self):
        with tempfile.TemporaryDirectory() as folder:
            records = list(nutrition.read_any(self._mfds_file(folder)))
        self.assertEqual(len(records), 1)
        record = records[0]
        self.assertEqual(record['id'], 'mfds:D1')
        self.assertEqual(record['nutrients'], {'에너지': {'value': 64, 'unit': 'kcal'}})
        self.assertEqual(record['basis'], '100ml')
        self.assertEqual(record['source']['reference_date'], '2026-08-28')
        self.assertIn('음식', record['source']['dataset'])

    def test_rda_uses_latest_sheet_and_code_lookup(self):
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / '국가표준식품성분표.xlsx'
            book = openpyxl.Workbook()
            book.remove(book.active)
            for version, energy in (('10.3', 1), ('10.4', 388)):
                sheet = book.create_sheet(f'국가표준식품성분 Database {version}')
                sheet.append([None, None, None, '가식부 100g 당', None, '일반성분'])
                sheet.append([f'DB{version}\n색인', '책자\n색인', '식품군', '식품명', '출처',
                              '에너지', '철', None])
                sheet.append([None, None, None, None, None, 'kcal', 'mg', None])
                sheet.append([1, 1, '곡류', '귀리, 생것', "농진청('21)", energy, '-', 0])
                sheet.append([2, 2, '곡류', '보리, 생것', "농진청('21)", 350, 'tr', 0])
            codes = book.create_sheet('부록2)식품코드,국문명,영문명,학명 정보 ')
            codes.append(['DB색인', '식품코드', '식품명_국문명', '식품명_영문명', '학명'])
            codes.append([1, 'A001', '귀리, 생것', 'Oat, Raw', 'Avena'])
            codes.append([2, 'A002', '다른 식품', 'Other', None])
            book.save(path)
            records = list(nutrition.read_any(path))
        self.assertEqual([r['id'] for r in records], ['rda:A001', 'rda10.4:2'])
        self.assertEqual(records[0]['nutrients'], {'에너지': {'value': 388, 'unit': 'kcal'}})
        self.assertEqual(records[1]['nutrients']['철'], {'value': 'tr', 'unit': 'mg'})
        self.assertEqual(records[0]['source']['dataset'], '국가표준식품성분표 DB 10.4')

    def test_cli_writes_jsonl_and_manifest(self):
        with tempfile.TemporaryDirectory() as folder:
            self._mfds_file(folder)
            out = pathlib.Path(folder) / 'out'
            result = subprocess.run([sys.executable, '-I', str(SCRIPT), 'nutrition',
                                     '--data-dir', folder, '--out', str(out)],
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            lines = (out / 'nutrition_foods.jsonl').read_text(encoding='utf-8').splitlines()
            manifest = json.loads((out / 'nutrition_foods.manifest.json').read_text('utf-8'))
        self.assertEqual(len(lines), 1)
        self.assertEqual(manifest['records'], 1)
        self.assertEqual(len(manifest['inputs'][0]['sha256']), 64)


class _FakeResponse(io.BytesIO):
    status = 200

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class _Opener:
    def __init__(self, behaviour):
        self.behaviour = behaviour
        self.urls = []

    def open(self, url, timeout):
        self.urls.append(url)
        return self.behaviour(url)


class KdcaTest(unittest.TestCase):
    def test_parse_items_documents_and_chunks(self):
        root = kdca.parse_root(KDCA_XML)
        items = kdca.find_items(root)
        self.assertEqual(kdca.total_count(root), 2)
        docs = [kdca.to_document(i) for i in items]
        self.assertEqual(docs[0]['doc_id'], 'kdca:5301')
        self.assertEqual(docs[0]['title'], '고혈압 & 생활습관')
        self.assertEqual(docs[0]['updated'], '2025-03-02')
        self.assertEqual(docs[0]['sections'][0]['text'],
                         '개요\n\n혈압이 높은 상태를 말합니다.\n\n싱겁게 먹습니다.')
        self.assertEqual(docs[1]['sections'][0]['text'], '혈당이 높은 상태입니다. 꾸준한 식사 조절과 운동으로 관리할 수 있습니다.')
        chunks = list(kdca.to_chunks(docs[0]))
        self.assertEqual(chunks[0]['chunk_id'], 'kdca:5301#1')
        self.assertEqual(chunks[0]['source']['publisher'], '질병관리청')
        self.assertIn('제4유형', chunks[0]['source']['license'])

    def test_api_error_code_and_html_page_are_rejected(self):
        with self.assertRaisesRegex(kdca.KdcaError, '30'):
            kdca.parse_root(b'<response><header><resultCode>30</resultCode>'
                            b'<resultMsg>SERVICE KEY IS NOT REGISTERED</resultMsg></header></response>')
        with self.assertRaisesRegex(kdca.KdcaError, 'HTML'):
            kdca.parse_root(b'<!DOCTYPE html><html><body>portal</body></html')

    def test_fetch_masks_key_and_keeps_preencoded_key(self):
        key = 'abc%2Bdef%3D%3D'
        opener = _Opener(lambda url: _FakeResponse(KDCA_XML))
        kdca.fetch('https://example.test/api', {'pageNo': 1}, key, opener=opener)
        self.assertIn('serviceKey=abc%2Bdef%3D%3D', opener.urls[0])

        def fail(url):
            raise urllib.error.URLError(f'boom {url}')
        with self.assertRaises(kdca.KdcaError) as caught:
            kdca.fetch('https://example.test/api', {}, key, opener=_Opener(fail))
        self.assertNotIn(key, str(caught.exception))
        self.assertIn('***', str(caught.exception))

    def test_detail_response_without_item_tag(self):
        root = kdca.parse_root('<response><header><resultCode>00</resultCode></header>'
                               '<body><cntntsSn>5301</cntntsSn><cntntsSj>고혈압</cntntsSj>'
                               '<cntntsCn>&lt;p&gt;본문&lt;/p&gt;</cntntsCn></body></response>'
                               .encode('utf-8'))
        items = kdca.find_items(root)
        self.assertEqual(len(items), 1)
        self.assertEqual(kdca.to_document(items[0])['sections'][0]['text'], '본문')

    def test_cli_fetch_reads_numbered_urls_and_saves_raw(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location('ingest_cli', SCRIPT)
        cli = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cli)
        calls = []

        def fake_fetch(url, params, key, key_param='serviceKey'):
            calls.append((url, params))
            return KDCA_XML
        env = {'KDCA_API_URL2': 'http://x.test/api?TOKEN=t&cntntsSn=2',
               'KDCA_API_URL1': 'http://x.test/api?TOKEN=t&cntntsSn=1'}
        with tempfile.TemporaryDirectory() as folder, \
                unittest.mock.patch.dict('os.environ', env), \
                unittest.mock.patch.object(cli.kdca, 'fetch', fake_fetch), \
                unittest.mock.patch.object(cli.kdca, 'load_env', lambda root: None):
            code = cli.main(['kdca', 'fetch', '--out', folder])
            raw = sorted(p.name for p in (pathlib.Path(folder) / 'kdca_raw').iterdir())
        self.assertEqual(code, 0)
        self.assertEqual([c[0][-1] for c in calls], ['1', '2'])
        self.assertTrue(all(c[1] == {} for c in calls))
        self.assertEqual(raw, ['1.xml', '2.xml'])

    def test_tls_context_keeps_verification(self):
        import ssl
        context = kdca.tls_context()
        self.assertEqual(context.verify_mode, ssl.CERT_REQUIRED)
        self.assertTrue(context.check_hostname)
        self.assertTrue(context.options & getattr(ssl, 'OP_LEGACY_SERVER_CONNECT', 0x4))

    def test_fetch_accepts_201(self):
        class Created(_FakeResponse):
            status = 201
        body = kdca.fetch('https://x.test/a', {}, None, opener=_Opener(lambda u: Created(KDCA_XML)))
        self.assertEqual(body, KDCA_XML)

    def test_detail_layout_sections_noise_and_attachments(self):
        xml = """<?xml version="1.0" encoding="UTF-8"?><XML><HEAD><CODE>S001</CODE>
<MESSAGE>OK</MESSAGE></HEAD><svc><CNTNTSSJ><![CDATA[고혈압]]></CNTNTSSJ>
<CNTNTS_SN><![CDATA[6765]]></CNTNTS_SN><LCLASSN><![CDATA[1]]></LCLASSN><cntntsClList>
<cntntsCl><CNTNTS_CL_NM><![CDATA[정의]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[첫 문단입니다.]]></CNTNTS_CL_CN></cntntsCl>
<cntntsCl><CNTNTS_CL_NM><![CDATA[정의]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[https://is.kdca.go.kr/f?SEQ=1]]></CNTNTS_CL_CN></cntntsCl>
<cntntsCl><CNTNTS_CL_NM><![CDATA[정의]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[x English &lt;{TABLE:LanguageMenu}&gt;]]></CNTNTS_CL_CN></cntntsCl>
<cntntsCl><CNTNTS_CL_NM><![CDATA[정의]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[둘째 문단입니다.          TRANSLATE with]]></CNTNTS_CL_CN></cntntsCl>
<cntntsCl><CNTNTS_CL_NM><![CDATA[참고문헌]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[대한고혈압학회]]></CNTNTS_CL_CN></cntntsCl>
<cntntsCl><CNTNTS_CL_NM><![CDATA[연관 주제어]]></CNTNTS_CL_NM><CNTNTS_CL_CN><![CDATA[고혈압, 혈압]]></CNTNTS_CL_CN></cntntsCl>
</cntntsClList></svc></XML>""".encode('utf-8')
        doc = kdca.parse_detail(kdca.parse_root(xml))
        self.assertEqual(doc['doc_id'], 'kdca:6765')
        self.assertEqual(doc['sections'], [{'field': '정의', 'text': '첫 문단입니다.\n\n둘째 문단입니다.'}])
        self.assertEqual(doc['attachments'], ['https://is.kdca.go.kr/f?SEQ=1'])
        self.assertEqual(doc['keywords'], ['고혈압', '혈압'])
        self.assertEqual(doc['dropped_noise_segments'], 2)
        self.assertIsNone(kdca.parse_detail(kdca.parse_root(KDCA_XML)))
        with self.assertRaisesRegex(kdca.KdcaError, 'E100'):
            kdca.parse_root(b'<XML><HEAD><CODE>E100</CODE><MESSAGE>bad token</MESSAGE></HEAD></XML>')

    def test_tiny_chunks_are_skipped(self):
        doc = {'doc_id': 'kdca:1', 'title': 't', 'url': None, 'updated': None,
               'sections': [{'field': '지원체계', 'text': '가정혈압의 올바른 측정법'}]}
        self.assertEqual(list(kdca.to_chunks(doc)), [])

    def test_error_code_meaning_from_guide(self):
        with self.assertRaisesRegex(kdca.KdcaError, '32 \\(등록되지 않은 IP\\)'):
            kdca.parse_root(b'<XML><HEAD><CODE>32</CODE><MESSAGE>UNREGISTERED_IP_ERROR</MESSAGE></HEAD></XML>')

    def test_one_bad_url_does_not_stop_the_run(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location('ingest_cli2', SCRIPT)
        cli = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cli)
        detail = """<XML><HEAD><CODE>S001</CODE></HEAD><svc><CNTNTSSJ>당뇨병</CNTNTSSJ>
<CNTNTS_SN>{sn}</CNTNTS_SN><cntntsClList><cntntsCl><CNTNTS_CL_NM>개요</CNTNTS_CL_NM>
<CNTNTS_CL_CN>당뇨병은 혈액 속 포도당이 높은 상태가 지속되는 대사 질환입니다.</CNTNTS_CL_CN>
</cntntsCl></cntntsClList></svc></XML>"""

        def fake_fetch(url, params, key, key_param='serviceKey'):
            sn = url.rsplit('=', 1)[-1]
            if sn == '2':
                raise kdca.KdcaError('HTTP 500')
            if sn == '3':
                return detail.format(sn='999').encode('utf-8')
            return detail.format(sn=sn).encode('utf-8')
        env = {f'KDCA_API_URL{i}': f'http://x.test/api?TOKEN=t&cntntsSn={i}' for i in (1, 2, 3)}
        with tempfile.TemporaryDirectory() as folder, \
                unittest.mock.patch.dict('os.environ', env), \
                unittest.mock.patch.object(cli.kdca, 'fetch', fake_fetch), \
                unittest.mock.patch.object(cli.kdca, 'MIN_REQUEST_INTERVAL', 0), \
                unittest.mock.patch.object(cli.kdca, 'load_env', lambda root: None):
            code = cli.main(['kdca', 'fetch', '--out', folder])
            manifest = json.loads((pathlib.Path(folder) / 'kdca_chunks.manifest.json').read_text('utf-8'))
        self.assertEqual(code, 1)
        self.assertEqual(manifest['documents'], 1)
        self.assertEqual(sorted(f['source'] for f in manifest['failed']), ['KDCA_API_URL2', 'KDCA_API_URL3'])

    def test_url_without_key(self):
        url = kdca.build_url('https://example.test/api?token=x', {'pageNo': 1}, None)
        self.assertEqual(url, 'https://example.test/api?token=x&pageNo=1')
        url = kdca.build_url('https://example.test/api?pageNo=9&key=%2Babc', {'pageNo': 2}, None)
        self.assertEqual(url, 'https://example.test/api?key=%2Babc&pageNo=2')

    def test_redirect_is_refused(self):
        import urllib.request
        handler = kdca._NoRedirect()
        with self.assertRaisesRegex(kdca.KdcaError, '302.*https://portal/home'):
            handler.redirect_request(None, None, 302, 'Found', {}, 'https://portal/home')
        req = urllib.request.Request('http://api.test/x?TOKEN=t&cntntsSn=1')
        with self.assertRaisesRegex(kdca.KdcaError, '301') as caught:
            handler.redirect_request(req, None, 301, 'Moved', {}, 'https://api.test/home?TOKEN=t')
        self.assertNotIn('TOKEN', str(caught.exception))
        upgraded = handler.redirect_request(req, None, 301, 'Moved', {},
                                            'https://api.test/x?TOKEN=t&cntntsSn=1')
        self.assertEqual(upgraded.full_url, 'https://api.test/x?TOKEN=t&cntntsSn=1')

    def test_missing_ids_require_mapping(self):
        with self.assertRaisesRegex(kdca.KdcaError, '--map'):
            kdca.to_document({'name': '제목', 'body': '<p>x</p>'})
        doc = kdca.to_document({'no': '7', 'name': '제목', 'body': '<p>본문</p>'},
                               {'id': 'no', 'title': 'name', 'body': ['body']})
        self.assertEqual(doc['doc_id'], 'kdca:7')

    def test_cli_from_file(self):
        with tempfile.TemporaryDirectory() as folder:
            xml_path = pathlib.Path(folder) / 'page1.xml'
            xml_path.write_bytes(KDCA_XML)
            out = pathlib.Path(folder) / 'out'
            result = subprocess.run([sys.executable, '-I', str(SCRIPT), 'kdca', 'fetch',
                                     '--from-file', str(xml_path), '--out', str(out)],
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            rows = [json.loads(l) for l in
                    (out / 'kdca_chunks.jsonl').read_text('utf-8').splitlines()]
        self.assertEqual([r['doc_id'] for r in rows], ['kdca:5301', 'kdca:5302'])


if __name__ == '__main__':
    unittest.main()
