"""Nutrition xlsx → normalised JSONL records with source metadata.

Supported layouts (files in ``data/``):
- MFDS 식품영양성분DB exports (음식DB, 건강기능식품DB): one header row, units in
  the header text like ``철(mg)``, provenance columns at the end.
- RDA 국가표준식품성분표: one sheet per DB version, a group row, a name row
  and a units row; food codes come from the 부록2 sheet keyed by DB 색인.
"""
import datetime as _dt
import re
import unicodedata

import openpyxl

NUTRIENT_UNITS = {
    'kcal', 'kJ', 'g', 'mg', 'μg', 'ug', 'μg RAE', 'μg DFE', 'mg α-TE', 'mg NE',
}
_UNIT_HEADER = re.compile(r'^(?P<name>.*\S)\s*\((?P<unit>[^()]*)\)$')
_RDA_SHEET = re.compile(r'Database\s+(\d+)\.(\d+)\s*$')

MFDS_LICENSE = '이용허락범위 제한 없음 (공공데이터포털)'
RDA_LICENSE = '공공누리 제1유형'


def clean_header(value):
    if value is None:
        return ''
    return re.sub(r'\s+', ' ', str(value).replace('\n', ' ')).strip()


def split_unit(header):
    """``'철(mg)'`` → ``('철', 'mg')``; returns ``None`` if no nutrient unit."""
    match = _UNIT_HEADER.match(clean_header(header))
    if not match or match.group('unit').strip() not in NUTRIENT_UNITS:
        return None
    return match.group('name').strip(), match.group('unit').strip()


def parse_value(value):
    """Number, ``'tr'`` for trace, or ``None`` when not analysed/blank."""
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        return value
    text = str(value).strip().replace(',', '')
    if text in ('', '-', '—', 'N/A', 'NA'):
        return None
    if text.lower() == 'tr':
        return 'tr'
    try:
        number = float(text)
    except ValueError:
        return None
    return int(number) if number.is_integer() and '.' not in text else number


def _iso(value):
    if value is None or value == '':
        return None
    if isinstance(value, (_dt.datetime, _dt.date)):
        return value.strftime('%Y-%m-%d')
    return str(value).strip() or None


def _text(value):
    if value is None:
        return None
    text = str(value).strip()
    return text if text and text != '해당없음' else None


def _first(row, *keys):
    for key in keys:
        value = _text(row.get(key))
        if value:
            return value
    return None


def read_mfds(path, dataset):
    """Yield records from a MFDS 식품영양성분DB xlsx export."""
    workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
    try:
        sheet = workbook.worksheets[0]
        rows = sheet.iter_rows(values_only=True)
        headers = [clean_header(h) for h in next(rows)]
        nutrient_cols = [(i, split_unit(h)) for i, h in enumerate(headers)]
        nutrient_cols = [(i, nu) for i, nu in nutrient_cols if nu]
        for raw in rows:
            if not raw or not raw[0]:
                continue
            row = dict(zip(headers, raw))
            nutrients = {}
            for index, (name, unit) in nutrient_cols:
                value = parse_value(raw[index] if index < len(raw) else None)
                if value is not None:
                    nutrients[name] = {'value': value, 'unit': unit}
            yield {
                'id': f"mfds:{str(row['식품코드']).strip()}",
                'name': str(row['식품명']).strip(),
                'kind': _first(row, '데이터구분명'),
                'category': _first(row, '식품대분류명'),
                'representative': _first(row, '대표식품명'),
                'origin': _first(row, '식품기원명'),
                'basis': _first(row, '영양성분함량기준량', '영양성분제공단위량'),
                'serving': _first(row, '1인(회)분량 참고량', '1회분량중량/부피'),
                'daily_servings': _first(row, '1일섭취횟수'),
                'weight': _first(row, '식품중량', '식품중량/부피'),
                'maker': _first(row, '제조사명', '업체명'),
                'nutrients': nutrients,
                'source': {
                    'publisher': _first(row, '출처명') or '식품의약품안전처',
                    'dataset': dataset,
                    'license': MFDS_LICENSE,
                    'generation_method': _first(row, '데이터생성방법명'),
                    'created': _iso(row.get('데이터생성일자')),
                    'reference_date': _iso(row.get('데이터기준일자')),
                },
            }
    finally:
        workbook.close()


def latest_rda_sheet(sheetnames):
    versions = []
    for name in sheetnames:
        match = _RDA_SHEET.search(name)
        if match:
            versions.append(((int(match.group(1)), int(match.group(2))), name))
    if not versions:
        raise ValueError('국가표준식품성분 Database 시트를 찾지 못했습니다')
    return max(versions)


def _rda_codes(workbook):
    sheet = next((workbook[n] for n in workbook.sheetnames
                  if n.strip().startswith('부록2')), None)
    if sheet is None:
        return {}
    codes, header = {}, None
    for raw in sheet.iter_rows(values_only=True):
        cells = [clean_header(c) for c in raw]
        if header is None:
            if 'DB색인' in cells and '식품코드' in cells:
                header = cells
            continue
        row = dict(zip(header, raw))
        if row.get('DB색인') is not None and row.get('식품코드'):
            codes[str(row['DB색인']).strip()] = {
                'code': str(row['식품코드']).strip(),
                'name': _text(row.get('식품명_국문명')),
                'name_en': _text(row.get('식품명_영문명')),
            }
    return codes


def read_rda(path):
    """Yield records from the newest DB sheet of 국가표준식품성분표.xlsx."""
    workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
    try:
        (major, minor), sheet_name = latest_rda_sheet(workbook.sheetnames)
        version = f'{major}.{minor}'
        codes = _rda_codes(workbook)
        rows = workbook[sheet_name].iter_rows(values_only=True)
        names = None
        for raw in rows:
            cells = [clean_header(c) for c in raw]
            if '식품명' in cells:
                names = cells
                break
        if names is None:
            raise ValueError(f'{sheet_name}: 식품명 헤더 행이 없습니다')
        units = [clean_header(u) for u in next(rows)]
        col = {name: i for i, name in enumerate(names) if name}
        index_col = next(i for i, n in enumerate(names) if n.endswith('색인'))
        nutrient_cols = [
            (i, names[i], units[i]) for i in range(len(names))
            if i < len(units) and names[i] and units[i] in NUTRIENT_UNITS
        ]
        for raw in rows:
            if not raw or raw[col['식품명']] in (None, ''):
                continue
            index = str(raw[index_col]).strip()
            nutrients = {}
            for i, name, unit in nutrient_cols:
                value = parse_value(raw[i] if i < len(raw) else None)
                if value is not None:
                    nutrients[name] = {'value': value, 'unit': unit}
            code = codes.get(index, {})
            name = str(raw[col['식품명']]).strip()
            if code.get('name') and code['name'] != name:
                code = {}  # index points at a different food: do not guess
            yield {
                'id': f"rda:{code['code']}" if code else f'rda{version}:{index}',
                'name': name,
                'name_en': code.get('name_en'),
                'kind': '식품(원재료)',
                'category': _text(raw[col['식품군']]) if '식품군' in col else None,
                'basis': '가식부 100g',
                'nutrients': nutrients,
                'source': {
                    'publisher': '농촌진흥청',
                    'dataset': f'국가표준식품성분표 DB {version}',
                    'license': RDA_LICENSE,
                    'origin': _text(raw[col['출처']]) if '출처' in col else None,
                },
            }
    finally:
        workbook.close()


def detect(path):
    """Return ``('rda'|'mfds', dataset_label)`` for a known xlsx file."""
    # macOS stores Hangul file names decomposed (NFD); compare in NFC.
    name = unicodedata.normalize('NFC', str(path))
    if '국가표준식품성분' in name:
        return 'rda', None
    if '건강기능식품' in name:
        return 'mfds', '식품의약품안전처 식품영양성분DB (건강기능식품)'
    if '음식' in name:
        return 'mfds', '식품의약품안전처 식품영양성분DB (음식)'
    if '가공식품' in name:
        return 'mfds', '식품의약품안전처 식품영양성분DB (가공식품)'
    if '원재료' in name:
        return 'mfds', '식품의약품안전처 식품영양성분DB (원재료성식품)'
    return None, None


def read_any(path):
    kind, dataset = detect(path)
    if kind == 'rda':
        return read_rda(path)
    if kind == 'mfds':
        return read_mfds(path, dataset)
    raise ValueError(f'알 수 없는 영양성분 파일: {path}')
