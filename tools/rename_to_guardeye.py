#!/usr/bin/env python3
"""Renames the GuardFraud247 source tree to Guard Eye.

    python3 tools/rename_to_guardeye.py /path/to/guardfraud247 [--package] [--codes]

What it changes, in every text file (Kotlin, Swift, Python, Markdown, HTML, JSON, XML, Gradle, YAML, CSS, JS, TOML, plist):
  GuardFraud247 / Guardfraud247 / GUARDFRAUD247 (word)  ->  Guard Eye            (display name everywhere)
  GUARDFRAUD247_ (settings / env prefix)                 ->  GUARDEYE_
  guardfraud247ListKey (gradle property)                 ->  guardeyeListKey
  with --codes only: GFD-/GFJ-/gf247_ code prefixes      ->  GEY-/GEJ-/gey_ (the live portal still issues GFD codes; leave this off unless the portal changes too)
  Guardfraud247-*.pdf / *.md document names              ->  GuardEye-*
  new-soft-group.net/privacy                             ->  guardeye.new-soft-group.net/privacy
Then it copies the new launcher icon from this repository's brand/ folder into the app.
With --package it also renames com.newsoftplc.guardfraud247 to com.newsoftplc.guardeye, moving the source folders.
The package name is left alone by default so phones with a test build installed can upgrade in place.
"""
import pathlib, re, shutil, sys

if len(sys.argv) < 2:
    sys.exit(__doc__)
root = pathlib.Path(sys.argv[1]).resolve()
do_package = '--package' in sys.argv
do_codes = '--codes' in sys.argv
here = pathlib.Path(__file__).resolve().parent.parent
EXTS = {'.kt', '.kts', '.swift', '.py', '.md', '.html', '.json', '.xml', '.gradle', '.yml', '.yaml', '.css', '.js',
        '.toml', '.plist', '.txt', '.sh', '.svg', '.cfg', '.ini', '.pro', '.properties'}
SKIP_DIRS = {'.git', 'build', '.gradle', 'node_modules', '__pycache__'}

RULES = [
    (re.compile(r'GUARDFRAUD247_'), 'GUARDEYE_'),
    (re.compile(r'guardfraud247ListKey'), 'guardeyeListKey'),
    (re.compile(r'Guardfraud247-'), 'GuardEye-'),
    (re.compile(r'GuardFraud247-'), 'GuardEye-'),
    (re.compile(r'Theme\.GuardFraud247'), 'Theme.GuardEye'),
    (re.compile(r'rootProject\.name = "GuardFraud247"'), 'rootProject.name = "GuardEye"'),
    (re.compile(r"(?<![A-Za-z0-9_])(GuardFraud247|Guardfraud247|GUARDFRAUD247)'s"), "Guard Eye's"),
    (re.compile(r'(?<![A-Za-z0-9_.])(GuardFraud247|Guardfraud247|GUARDFRAUD247)(?![A-Za-z0-9_])'), 'Guard Eye'),
    (re.compile(r'(?<![a-z.])new-soft-group\.net/privacy'), 'guardeye.new-soft-group.net/privacy'),
]
if do_codes:
    RULES[0:0] = [(re.compile(r'\bGFD-'), 'GEY-'), (re.compile(r'\bGFJ-'), 'GEJ-'),
                  (re.compile(r'\("GFD", ?"GFJ"\)'), '("GEY", "GEJ")'), (re.compile(r'\bgf247_'), 'gey_')]
if do_package:
    RULES.insert(0, (re.compile(r'com\.newsoftplc\.guardfraud247'), 'com.newsoftplc.guardeye'))

changed = 0
for p in root.rglob('*'):
    if not p.is_file() or p.suffix not in EXTS or any(d in p.parts for d in SKIP_DIRS):
        continue
    try:
        s = p.read_text(encoding='utf-8')
    except Exception:
        continue
    t = s
    for rx, rep in RULES:
        t = rx.sub(rep, t)
    if t != s:
        p.write_text(t, encoding='utf-8'); changed += 1
print(f'{changed} files changed')

# Files named after the old name
for p in list(root.rglob('*')):
    if any(d in p.parts for d in SKIP_DIRS) or not p.is_file():
        continue
    n = p.name
    m = n.replace('Guardfraud247-', 'GuardEye-').replace('GuardFraud247-', 'GuardEye-').replace('guardfraud247-', 'guardeye-')
    if m != n:
        p.rename(p.with_name(m))

# Package folders
if do_package:
    for src in root.rglob('com/newsoftplc/guardfraud247'):
        if src.is_dir() and not any(d in src.parts for d in SKIP_DIRS):
            dst = src.with_name('guardeye')
            shutil.move(str(src), str(dst))
            print('moved', src, '->', dst)

# Brand assets
brand = here / 'brand'
copies = [
    (brand / 'ic_launcher_foreground.png', root / 'android/app/src/main/res/drawable-nodpi/ic_launcher_foreground.png'),
    (brand / 'guardeye-icon-512.png', root / 'web/portal/static/img/guardeye-icon.png'),
    (brand / 'guardeye-icon-animated.svg', root / 'web/portal/static/img/guardeye-eye.svg'),
    (brand / 'guardeye-icon-512.png', root / 'docs/brand/guardeye-icon-512.png'),
    (brand / 'guardeye-icon-1024.png', root / 'docs/brand/guardeye-icon-1024.png'),
    (brand / 'guardeye-icon.svg', root / 'docs/brand/guardeye-icon.svg'),
    (brand / 'guardeye-icon-512.png', root / 'docs/play-store/graphics/icon-512.png'),
    (brand / 'feature-graphic-1024x500.png', root / 'docs/play-store/graphics/feature-graphic-1024x500.png'),
]
for s, d in copies:
    if s.exists() and d.parent.exists():
        shutil.copy(s, d)
# Old-named web assets referenced by the templates after the text rename
for old, new in [('guardfraud247-icon.png', 'guardeye-icon.png'), ('guardfraud247-eye.svg', 'guardeye-eye.svg'), ('guardfraud247-demo.mp4', 'guardeye-demo.mp4')]:
    for p in root.rglob('*'):
        if p.is_file() and p.suffix in EXTS and old in p.read_text(encoding='utf-8', errors='ignore'):
            p.write_text(p.read_text(encoding='utf-8').replace(old, new), encoding='utf-8')
    for p in list(root.rglob(old)):
        p.rename(p.with_name(new))
print('Done. Rebuild strings:  python3 tools/gen_strings.py   then build the app.')
