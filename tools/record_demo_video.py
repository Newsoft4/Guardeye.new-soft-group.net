import base64, pathlib, sys, shutil
from playwright.sync_api import sync_playwright

DEMO = pathlib.Path('/home/claude/guardeye-work/site/demo.html').resolve().as_uri()
ICON = 'data:image/png;base64,' + base64.b64encode(pathlib.Path('/home/claude/guardeye-work/icon/guardeye-icon-512.png').read_bytes()).decode()
TEST = len(sys.argv) > 1 and sys.argv[1] == 'test'

SCENES = [
 ('scam',  'A caller posing as your bank asks you to install a remote-control app. Guard Eye warns you on the spot and cuts the app off from the internet.'),
 ('acc',   'An app is given the power to read your screen. Guard Eye alerts you at once and takes you to the setting that removes it.'),
 ('fake',  'A copy of your banking app is on the phone. Guard Eye checks its digital signature and tells you it is not genuine.'),
 ('vault', 'Someone tries to screenshot your private vault. The saved image is black.'),
 ('callrec', 'An app starts recording while you are on a call. Guard Eye warns you at once that the call is being recorded without your consent.'),
 ('off',   'A caller tells you to switch the Shield off. Guard Eye makes you wait 10 minutes, which breaks the scam.'),
 ('panic', 'You think someone is inside your phone. One button cuts the internet for every app. Calls and SMS still work.'),
 ('caller', 'A number other users have reported calls you. Guard Eye warns you before you answer. Numbers are scrambled; Newsoft never sees them.'),
 ('recover', 'You realise you have been scammed. Recovery mode cuts the internet, shows what was installed, writes the report and gives you the numbers to call.'),
 ('other', 'What Guard Eye cannot do: it cannot stop a screenshot inside another app. It says so plainly.'),
]

CSS = '''
:root{--accent:#1b7c80!important}
html,body{font-family:Carlito,"Liberation Sans",sans-serif!important;overflow:hidden}
h1,h2,.gh,.ring,.full h4,.wait h4{font-family:Carlito,"Liberation Sans",sans-serif!important}
.sim,.fp dd,.sb,.timer,.tl .k,.full .call{font-family:"DejaVu Sans Mono",monospace!important}
header a, .wrap > section:last-of-type, .again{display:none!important}
body{padding-block:12px 0!important;padding-inline:28px!important}
.wrap{max-width:none!important;gap:14px!important}
header p,.sim{display:none!important}
.sc{gap:6px!important}.sc button{padding:8px 12px!important}
.stage{gap:34px!important;grid-template-columns:minmax(0,.95fr) auto minmax(0,1.2fr)!important}
#cap{position:fixed;left:0;right:0;bottom:0;height:92px;background:#12202f;color:#fff;display:flex;align-items:center;gap:22px;padding:0 34px;font-size:23px;line-height:1.3;z-index:50}
#cap b{flex:none;font-size:15px;letter-spacing:.08em;background:#1b7c80;border-radius:99px;padding:5px 14px}
#card{position:fixed;inset:0;background:linear-gradient(135deg,#2A9CA0,#1B7C80);color:#fff;z-index:100;display:flex;align-items:center;justify-content:center;gap:48px;transition:opacity .6s}
#card img{width:300px;height:300px;border-radius:66px;box-shadow:0 20px 50px -20px rgba(0,0,0,.6)}
#card h1{font-family:"Liberation Sans",sans-serif!important;font-size:78px;font-weight:700;margin:0;letter-spacing:.02em;background:linear-gradient(90deg,#FF5A3C,#FFB199);-webkit-background-clip:text;color:transparent}
#card p{font-size:30px;max-width:560px;margin:14px 0 0;color:#fff}
#card small{display:block;font-size:17px;letter-spacing:.14em;margin-top:26px;opacity:.9}
.sc button.tap{outline:4px solid #f4ae8c;outline-offset:2px}
'''

def card(pg, title, text, small):
    pg.evaluate('''([t,x,s,icon])=>{let c=document.getElementById('card');if(!c){c=document.createElement('div');c.id='card';document.body.appendChild(c)}
      c.innerHTML=`<img src="${icon}"><div><h1>${t}</h1><p>${x}</p><small>${s}</small></div>`;c.style.opacity=1;c.style.display='flex'}''', [title, text, small, ICON])

def hide_card(pg):
    pg.evaluate("document.getElementById('card').style.opacity=0"); pg.wait_for_timeout(650)
    pg.evaluate("document.getElementById('card').style.display='none'")

with sync_playwright() as p:
    b = p.chromium.launch()
    kw = {} if TEST else dict(record_video_dir='raw', record_video_size={'width':1280,'height':720})
    ctx = b.new_context(viewport={'width':1280,'height':720}, **kw)
    pg = ctx.new_page()
    pg.goto(DEMO)
    pg.add_style_tag(content=CSS)
    pg.evaluate('''()=>{const c=document.createElement('div');c.id='cap';document.body.appendChild(c);
      const w=document.querySelector('.wrap');const avail=720-92-34;let z=1;
      for(let i=0;i<8;i++){w.style.zoom=z;const h=w.getBoundingClientRect().height;z=Math.min(1.25,z*avail/h)}
      w.style.zoom=z;window.__z=z}''')
    card(pg, 'Guard Eye', 'How it protects your phone from people who try to see or control it from far away.', 'PROTECTING BANK USERS FROM SCAMMERS  ·  A SIMULATION WITH SAMPLE DATA')
    pg.wait_for_timeout(600 if TEST else 4500)
    hide_card(pg)
    for i, (sid, text) in enumerate(SCENES, 1):
        pg.evaluate('''([n,t])=>{document.getElementById('cap').innerHTML=`<b>${n} OF 10</b><span>${t}</span>`}''', [i, text])
        pg.evaluate(f"document.getElementById('sc-{sid}').classList.add('tap')")
        pg.wait_for_timeout(200 if TEST else 900)
        pg.click(f'#sc-{sid}')
        pg.wait_for_timeout(300 if TEST else 700)
        pg.evaluate(f"document.getElementById('sc-{sid}').classList.remove('tap')")
        if TEST and sid in ('scam', 'panic'):
            pg.wait_for_timeout(2300); pg.screenshot(path=f'test-{sid}.png')
        pg.wait_for_timeout(100 if TEST else 8600)
    card(pg, 'Guard Eye', 'Blocks known remote-control apps. Alerts you to the rest. Collects no personal data.', 'NEWSOFT  ·  GUARDEYE.NEW-SOFT-GROUP.NET  ·  ENQUIRY@NEW-SOFT-GROUP.NET')
    pg.wait_for_timeout(300 if TEST else 5600)
    if TEST: pg.screenshot(path='test-card.png'); print('zoom', pg.evaluate('window.__z'))
    video = pg.video.path() if not TEST else None
    ctx.close(); b.close()
    if video: shutil.copy(video, 'guardeye-demo.webm'); print(video)
