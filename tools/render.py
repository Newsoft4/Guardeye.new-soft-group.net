import sys
from playwright.sync_api import sync_playwright
src, out, w, h = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
transparent = len(sys.argv) > 5
svg = open(src).read()
with sync_playwright() as p:
    b = p.chromium.launch()
    pg = b.new_page(viewport={'width': w, 'height': h})
    pg.set_content(f'<html><body style="margin:0;background:{"transparent" if transparent else "#fff"}"><div style="width:{w}px;height:{h}px">{svg}</div><style>svg{{width:{w}px;height:{h}px;display:block}}</style></body></html>')
    pg.screenshot(path=out, omit_background=transparent, clip={'x':0,'y':0,'width':w,'height':h})
    b.close()
