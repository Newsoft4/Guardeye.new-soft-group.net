import re, sys
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.misc.transform import Transform
F = TTFont('/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf')
GS, CMAP, UPM = F.getGlyphSet(), F.getBestCmap(), F['head'].unitsPerEm
fmt = lambda v: ('%.1f' % v).rstrip('0').rstrip('.')
def line_text(text, size, baseline, tracking, cx=256):
    s = size / UPM
    adv = [GS[CMAP[ord(c)]].width * s + tracking for c in text]
    x = cx - (sum(adv) - tracking) / 2
    out = []
    for c, a in zip(text, adv):
        pen = SVGPathPen(GS, ntos=fmt)
        GS[CMAP[ord(c)]].draw(TransformPen(pen, Transform().translate(x, baseline).scale(s, -s)))
        out.append(pen.getCommands()); x += a
    return ''.join(out)
src = open(sys.argv[1]).read()
WORD = line_text('Guard Eye', 54, 430, 3)
new = re.sub(r'(<path fill="url\(#gold\)" filter="url\(#emboss\)" d=")[^"]*(")', lambda m: m.group(1)+WORD+m.group(2), src, count=1)
new = new.replace('GuardFraud247', 'Guard Eye')
open('eye-animated.svg','w').write(new)
# static: drop the <style> block with animations
static = re.sub(r'<style>.*?</style>', '', new, flags=re.S)
open('eye.svg','w').write(static)
# foreground for the adaptive launcher icon: remove the background rect(s) that fill the full canvas
fg = re.sub(r'<rect[^>]*(width="512"|rx=)[^>]*/>', '', static, count=1)
open('eye-fg.svg','w').write(fg)
print('wordmark replaced', 'GuardFraud247' in new)
