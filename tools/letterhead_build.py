#!/usr/bin/env python3
"""Sets Markdown documents on the Newsoft letterhead.

    python3 build.py LETTERHEAD.pdf OUT_DIR  name=source.md:Short title  [more...]

Page 1 of each document uses the letterhead's first page (with the Newsoft wordmark);
every later page uses its continuation page, which carries no wordmark.
"""
import io
import re
import sys
from pathlib import Path

import markdown
from playwright.sync_api import sync_playwright
from pypdf import PdfReader, PdfWriter
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

CSS = """
@page { size: 612pt 792pt; margin: 66pt 54pt 108pt 54pt; }
@page :first { margin-top: 124pt; }
html { font-family: Carlito, Calibri, sans-serif; font-size: 10.5pt; line-height: 1.42; color: #1d2a30; }
body { margin: 0; }
h1 { font-size: 21pt; line-height: 1.15; color: #248F93; margin: 0 0 6pt; font-weight: 700; }
h2 { font-size: 13.5pt; color: #248F93; margin: 16pt 0 5pt; padding-bottom: 3pt; border-bottom: 0.75pt solid #F4AE8C; break-after: avoid; }
h3 { font-size: 11.5pt; color: #1d2a30; margin: 12pt 0 4pt; break-after: avoid; }
p { margin: 0 0 7pt; }
ul, ol { margin: 0 0 7pt; padding-left: 18pt; }
li { margin-bottom: 2.5pt; }
li.task { list-style: none; margin-left: -14pt; }
a { color: #1B7C80; text-decoration: none; overflow-wrap: anywhere; }
table { border-collapse: collapse; width: 100%; margin: 4pt 0 10pt; font-size: 9.5pt; line-height: 1.32; }
th { background: #E4F1F1; color: #14575A; text-align: left; font-weight: 700; }
th, td { border: 0.5pt solid #B9D6D7; padding: 4pt 6pt; vertical-align: top; }
tr { break-inside: avoid; }
thead { display: table-header-group; }
code { font-family: "DejaVu Sans Mono", monospace; font-size: 8.4pt; background: #EEF4F4; padding: 0 2pt; border-radius: 2pt; overflow-wrap: anywhere; }
pre { background: #EEF4F4; padding: 6pt 8pt; border-radius: 3pt; white-space: pre-wrap; break-inside: avoid; margin: 0 0 8pt; }
pre code { background: none; padding: 0; }
.byline { color: #5b6a72; margin-bottom: 10pt; }
.pagebreak { break-after: page; }
.letter { font-size: 11pt; line-height: 1.5; }
.letter p { margin-bottom: 9pt; }
.letter .date { margin-bottom: 14pt; }
.letter .addr { margin-bottom: 14pt; }
.letter .subject { font-weight: 700; color: #14575A; }
.letter .sign { margin-top: 34pt; }
"""


def to_html(md_text: str) -> str:
    md_text = re.sub(r"^(\s*)- \[ \] ", r"\1- TASKBOX ", md_text, flags=re.M)
    md_text = re.sub(r"^(\s*)- \[[xX]\] ", r"\1- TASKDONE ", md_text, flags=re.M)
    body = markdown.markdown(md_text, extensions=["tables", "fenced_code", "sane_lists", "md_in_html"])
    body = body.replace("<li>TASKBOX ", '<li class="task">☐ ').replace("<li>\n<p>TASKBOX ", '<li class="task">\n<p>☐ ')
    body = body.replace("<li>TASKDONE ", '<li class="task">☑ ').replace("<li>\n<p>TASKDONE ", '<li class="task">\n<p>☑ ')
    return f'<!doctype html><html><head><meta charset="utf-8"><style>{CSS}</style></head><body>{body}</body></html>'


def stamp(text: str) -> bytes:
    """A transparent page carrying the running title and page number for continuation pages."""
    buf = io.BytesIO()
    c = canvas.Canvas(buf, pagesize=(612, 792))
    c.setFont("Carlito", 8.5)
    c.setFillColorRGB(0.42, 0.47, 0.50)
    c.drawString(54, 792 - 39.5, text)
    c.save()
    return buf.getvalue()


def build(letterhead: Path, out_dir: Path, jobs: list[tuple[str, Path, str]]) -> None:
    pdfmetrics.registerFont(TTFont("Carlito", "/usr/share/fonts/truetype/crosextra/Carlito-Regular.ttf"))
    out_dir.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as p:
        browser = p.chromium.launch()
        for name, source, title in jobs:
            page = browser.new_page()
            page.set_content(to_html(source.read_text(encoding="utf-8")))
            content = page.pdf(prefer_css_page_size=True, print_background=True)
            page.close()
            body = PdfReader(io.BytesIO(content))
            writer = PdfWriter()
            total = len(body.pages)
            sheets = PdfReader(str(letterhead)).pages
            for i, sheet in enumerate(body.pages):
                # The letterhead goes underneath the text. Its images are stored once and shared by every page.
                sheet.merge_page(sheets[0 if i == 0 else 1], over=False)
                if i > 0:
                    sheet.merge_page(PdfReader(io.BytesIO(stamp(f"{title}  ·  Page {i + 1} of {total}"))).pages[0])
                writer.add_page(sheet)
            writer.compress_identical_objects()
            writer.add_metadata({"/Title": title, "/Author": "Newsoft"})
            target = out_dir / f"{name}.pdf"
            with open(target, "wb") as f:
                writer.write(f)
            print(f"{target.name}: {total} pages, {target.stat().st_size // 1024} KB")
        browser.close()


if __name__ == "__main__":
    lh, out = Path(sys.argv[1]), Path(sys.argv[2])
    jobs = []
    for arg in sys.argv[3:]:
        name, rest = arg.split("=", 1)
        src, title = rest.split(":", 1)
        jobs.append((name, Path(src), title))
    build(lh, out, jobs)
