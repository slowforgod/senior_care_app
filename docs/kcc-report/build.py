# -*- coding: utf-8 -*-
"""content.py → KCC 양식 DOCX + HTML(→ PDF). 사용법: python3 -I build.py <출력폴더>"""
import html, os, subprocess, sys, zipfile
from xml.sax.saxutils import escape

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import content as C  # noqa: E402

OUT = sys.argv[1] if len(sys.argv) > 1 else HERE
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
BASE = "최종보고서_carefull"
FIG_PNG = os.path.join(OUT, "fig1_pipeline.png")
# 그림 키 → (파일명, 가로 px, 세로 px)
FIGS = {"pipeline": ("fig1_pipeline.png", 640, 300), "screens": ("fig2_screens.png", 2400, 2020)}
SVG = open(os.path.join(HERE, "pipeline.svg"), encoding="utf-8").read()


def chrome(*args):
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
                    "--hide-scrollbars", *args], check=True, capture_output=True, timeout=120)


# ---------------------------------------------------------------- HTML / PDF
def build_html():
    h = []
    for b in C.BODY:
        k = b[0]
        if k == "h1":
            h.append(f"<h2>{html.escape(b[1])}</h2>")
        elif k == "h2":
            h.append(f"<h3>{html.escape(b[1])}</h3>")
        elif k == "p":
            h.append(f"<p>{html.escape(b[1])}</p>")
        elif k == "table":
            _, cap, rows, widths = b
            cols = "".join(f'<col style="width:{w*100:.0f}%">' for w in widths)
            trs = "".join("<tr>" + "".join(
                (f"<th>{html.escape(c)}</th>" if i == 0 else f"<td>{html.escape(c)}</td>") for c in r) + "</tr>"
                for i, r in enumerate(rows))
            h.append(f'<div class="tbl"><div class="cap">{html.escape(cap)}</div>'
                     f"<table><colgroup>{cols}</colgroup>{trs}</table></div>")
        elif k == "fig":
            inner = SVG if b[1] == "pipeline" else f'<img src="{FIGS[b[1]][0]}" style="width:100%">'
            h.append(f'<div class="fig">{inner}<div class="cap">{html.escape(b[2])}</div></div>')
    refs = "".join(f"<li><span>[{i}]</span> {html.escape(r)}</li>" for i, r in enumerate(C.REFERENCES, 1))
    return f"""<!doctype html><html lang="ko"><head><meta charset="utf-8"><title>{html.escape(C.TITLE_KO)}</title>
<style>
@page {{ size: A4; margin: 30mm 10mm 20mm 10mm; }}
body {{ margin:0; font-family: "AppleMyungjo","Batang","Nanum Myeongjo",serif; font-size: 9pt; line-height: 1.48;
        color:#000; text-align: justify; word-break: normal; line-break: normal; }}
.head {{ text-align:center; }}
.head h1 {{ font-size: 16pt; margin: 0 0 5pt; line-height:1.35; }}
.head .en {{ font-family: "Times New Roman", serif; font-size: 13pt; margin: 8pt 0 4pt; line-height:1.3; }}
.head .au {{ font-size: 10pt; margin: 1pt 0; }}
.abs {{ margin: 12pt 14mm 14pt; }}
.abs .t {{ text-align:center; font-weight:700; font-size:10.5pt; letter-spacing: 1em; margin-bottom:4pt; }}
.abs p {{ text-indent: 0.8em; margin:0; }}
.cols {{ column-count: 2; column-gap: 7mm; }}
h2 {{ font-size: 11pt; margin: 8pt 0 3pt; break-after: avoid; }}
h3 {{ font-size: 10pt; margin: 6pt 0 2pt; break-after: avoid; }}
p {{ margin: 0 0 2pt; text-indent: 0.8em; }}
.tbl, .fig {{ break-inside: avoid; margin: 5pt 0 6pt; }}
.cap {{ text-align:center; font-size: 9pt; margin: 2pt 0; }}
table {{ width:100%; border-collapse: collapse; font-size: 8.5pt; line-height:1.35; text-align:left; }}
th, td {{ border: 0.6pt solid #000; padding: 2pt 4pt; }}
th {{ background:#eee; text-align:center; }}
.fig svg {{ width:100%; height:auto; display:block; }}
.refs {{ list-style:none; padding:0; margin:0; font-size: 8.5pt; line-height:1.4; }}
.refs li {{ padding-left: 2.2em; text-indent: -2.2em; margin-bottom: 2pt; text-align:left; }}
</style></head><body>
<div class="head">
<h1>{html.escape(C.TITLE_KO)}</h1>
<div class="au">{html.escape(C.AUTHORS_KO)}</div><div class="au">{html.escape(C.AFFIL_KO)}</div>
<div class="au">{html.escape(C.EMAIL)}</div>
<div class="en">{html.escape(C.TITLE_EN)}</div>
<div class="au" style="font-family:'Times New Roman',serif">{html.escape(C.AUTHORS_EN)}</div>
<div class="au" style="font-family:'Times New Roman',serif">{html.escape(C.AFFIL_EN)}</div>
</div>
<div class="abs"><div class="t">요약</div><p>{html.escape(C.ABSTRACT)}</p></div>
<div class="cols">{''.join(h)}
<h2>참고문헌</h2><ul class="refs">{refs}</ul></div>
</body></html>"""


# ---------------------------------------------------------------- DOCX
FONT = '<w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:eastAsia="바탕" w:cs="Times New Roman"/>'


def run(text, sz=18, bold=False, font=FONT):
    b = "<w:b/>" if bold else ""
    return (f'<w:r><w:rPr>{font}{b}<w:sz w:val="{sz}"/><w:szCs w:val="{sz}"/></w:rPr>'
            f'<w:t xml:space="preserve">{escape(text)}</w:t></w:r>')


def para(text="", sz=18, bold=False, jc="both", indent=True, before=0, after=40, keep=False, extra="", runs=None):
    ind = '<w:ind w:firstLine="190"/>' if indent else ""
    kn = "<w:keepNext/>" if keep else ""
    body = runs if runs is not None else run(text, sz, bold)
    # pPr 자식 순서는 스키마 순서(keepNext → wordWrap → spacing → ind → jc)를 따른다.
    # wordWrap=0: 한글을 음절 단위로 줄바꿈해 양쪽 정렬 시 단어 사이가 벌어지지 않게 한다.
    if extra:
        ind = extra
    return (f'<w:p><w:pPr>{kn}<w:wordWrap w:val="0"/>'
            f'<w:spacing w:before="{before}" w:after="{after}" w:line="276" w:lineRule="auto"/>'
            f'{ind}<w:jc w:val="{jc}"/></w:pPr>{body}</w:p>')


def table(rows, widths, total=5100):
    grid = "".join(f'<w:gridCol w:w="{int(total*w)}"/>' for w in widths)
    border = "".join(f'<w:{s} w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
                     for s in ("top", "left", "bottom", "right", "insideH", "insideV"))
    trs = []
    for i, r in enumerate(rows):
        tcs = []
        for c, w in zip(r, widths):
            shade = '<w:shd w:val="clear" w:color="auto" w:fill="EEEEEE"/>' if i == 0 else ""
            tcs.append(f'<w:tc><w:tcPr><w:tcW w:w="{int(total*w)}" w:type="dxa"/>{shade}</w:tcPr>'
                       + para(c, sz=17, bold=(i == 0), jc="center" if i == 0 else "left", indent=False, after=0)
                       + "</w:tc>")
        trs.append("<w:tr><w:trPr><w:cantSplit/></w:trPr>" + "".join(tcs) + "</w:tr>")
    return (f'<w:tbl><w:tblPr><w:tblW w:w="{total}" w:type="dxa"/><w:jc w:val="center"/>'
            f'<w:tblBorders>{border}</w:tblBorders><w:tblCellMar><w:left w:w="70" w:type="dxa"/>'
            f'<w:right w:w="70" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>{grid}</w:tblGrid>'
            + "".join(trs) + "</w:tbl>")


def image_para(rid, cx_mm, cy_mm, n=1):
    cx, cy = int(cx_mm * 36000), int(cy_mm * 36000)
    return (f'<w:p><w:pPr><w:keepNext/><w:spacing w:before="80" w:after="0"/><w:jc w:val="center"/></w:pPr><w:r><w:drawing>'
            f'<wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="{cx}" cy="{cy}"/>'
            f'<wp:docPr id="{n}" name="그림 {n}"/><a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">'
            f'<a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">'
            f'<pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">'
            f'<pic:nvPicPr><pic:cNvPr id="{n}" name="fig{n}.png"/><pic:cNvPicPr/></pic:nvPicPr>'
            f'<pic:blipFill><a:blip r:embed="{rid}"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>'
            f'<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="{cx}" cy="{cy}"/></a:xfrm>'
            f'<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic>'
            f'</wp:inline></w:drawing></w:r></w:p>')


def sect(cols, last=False):
    s = ('<w:sectPr><w:type w:val="continuous"/><w:pgSz w:w="11906" w:h="16838"/>'
         '<w:pgMar w:top="1701" w:right="567" w:bottom="1134" w:left="567" w:header="851" w:footer="567" w:gutter="0"/>'
         f'<w:cols w:num="{cols}" w:space="397"/></w:sectPr>')
    return s if last else f'<w:p><w:pPr>{s}</w:pPr></w:p>'


def build_docx(path):
    en = '<w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:eastAsia="바탕"/>'
    x = []
    x.append(para(C.TITLE_KO, sz=32, bold=True, jc="center", indent=False, after=120))
    for t in (C.AUTHORS_KO, C.AFFIL_KO, C.EMAIL):
        x.append(para(t, sz=20, jc="center", indent=False, after=20))
    x.append(para(jc="center", indent=False, after=60, runs=run(C.TITLE_EN, 26, font=en), before=120))
    for t in (C.AUTHORS_EN, C.AFFIL_EN):
        x.append(para(jc="center", indent=False, after=20, runs=run(t, 20, font=en)))
    x.append(para("요    약", sz=21, bold=True, jc="center", indent=False, before=240, after=60))
    x.append(para(C.ABSTRACT, extra='<w:ind w:left="794" w:right="794" w:firstLine="190"/>', indent=False, after=200))
    x.append(sect(1))
    for b in C.BODY:
        k = b[0]
        if k == "h1":
            x.append(para(b[1], sz=22, bold=True, jc="left", indent=False, before=160, after=60, keep=True))
        elif k == "h2":
            x.append(para(b[1], sz=20, bold=True, jc="left", indent=False, before=100, after=40, keep=True))
        elif k == "p":
            x.append(para(b[1]))
        elif k == "table":
            _, cap, rows, widths = b
            x.append(para(cap, sz=18, jc="center", indent=False, before=100, after=40, keep=True))
            x.append(table(rows, widths))
            x.append(para("", sz=8, indent=False, after=60))
        elif k == "fig":
            n = list(FIGS).index(b[1]) + 1
            _, w, hgt = FIGS[b[1]]
            width = 88 if b[1] == "pipeline" else 80
            x.append(image_para(f"rIdImg{n}", width, width * hgt / w, n))
            x.append(para(b[2], sz=18, jc="center", indent=False, before=40, after=100))
    x.append(para("참고문헌", sz=22, bold=True, jc="left", indent=False, before=160, after=60, keep=True))
    for i, r in enumerate(C.REFERENCES, 1):
        x.append(para(f"[{i}] {r}", sz=17, jc="left", indent=False, after=30,
                      extra='<w:ind w:left="397" w:hanging="397"/>'))
    body = "".join(x) + sect(2, last=True)
    doc = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
           '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
           'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" '
           'xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" '
           'xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
           'xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">'
           f"<w:body>{body}</w:body></w:document>")
    ct = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
          '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
          '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
          '<Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/>'
          '<Override PartName="/word/document.xml" '
          'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
          '<Override PartName="/word/styles.xml" '
          'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>')
    rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" '
            'Target="word/document.xml"/></Relationships>')
    drels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
             '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
             '<Relationship Id="rIdImg1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" '
             'Target="media/fig1.png"/><Relationship Id="rIdImg2" '
             'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" '
             'Target="media/fig2.png"/><Relationship Id="rIdSt" '
             'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>'
             '</Relationships>')
    styles = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
              '<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
              f'<w:docDefaults><w:rPrDefault><w:rPr>{FONT}<w:sz w:val="18"/><w:lang w:val="en-US" w:eastAsia="ko-KR"/>'
              '</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="0"/></w:pPr></w:pPrDefault></w:docDefaults>'
              '<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style></w:styles>')
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", ct)
        z.writestr("_rels/.rels", rels)
        z.writestr("word/document.xml", doc)
        z.writestr("word/_rels/document.xml.rels", drels)
        z.writestr("word/styles.xml", styles)
        z.write(FIG_PNG, "word/media/fig1.png")
        z.write(os.path.join(HERE, FIGS["screens"][0]), "word/media/fig2.png")


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    # 그림 PNG (DOCX용, 3배 해상도)
    fig_html = os.path.join(OUT, "_fig.html")
    big = SVG.replace("<svg ", '<svg style="zoom:3" ', 1)
    open(fig_html, "w", encoding="utf-8").write(
        '<html><body style="margin:0;background:#fff">' + big + "</body></html>")
    chrome(f"--screenshot={FIG_PNG}", "--window-size=1920,900", f"file://{fig_html}")
    os.remove(fig_html)
    # HTML → PDF
    html_path = os.path.join(OUT, BASE + ".html")
    open(html_path, "w", encoding="utf-8").write(build_html())
    chrome(f"--print-to-pdf={os.path.join(OUT, BASE + '.pdf')}", f"file://{html_path}")
    build_docx(os.path.join(OUT, BASE + ".docx"))
    print("ok")
