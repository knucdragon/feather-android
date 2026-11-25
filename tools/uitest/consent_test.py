# 쿠키 동의창 자동 거절 검사 — 감지기(detect.js)가 동의창을 알아채면 본체(ac.js)를 넣고, 규칙을 받아 '거부'를 누르는지
# 앱(Consent.kt)이 하는 일을 파이썬으로 흉내 냄 (페이지 공간 모드: isMainWorld=true)
import asyncio, json, pathlib
from playwright.async_api import async_playwright

C = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/assets/consent'
CFG = {"enabled": True, "autoAction": "optOut", "disabledCmps": [], "enablePrehide": True, "enableCosmeticRules": True, "enableGeneratedRules": True,
       "detectRetries": 20, "isMainWorld": True, "prehideTimeout": 2000, "enableHeuristicDetection": False, "enablePopupMutationObserver": False,
       "visualTest": False, "performanceLoggingEnabled": False, "logs": {k: False for k in ["lifecycle", "rulesteps", "detectionsteps", "evals", "errors", "messages", "waits"]}}
PAGE = '''<!doctype html><html><head><title>shop</title></head><body><h1>가게</h1>
<div id="onetrust-banner-sdk" style="position:fixed;bottom:0;left:0;right:0;height:120px;background:#eee">쿠키를 씁니다
<button id="onetrust-accept-btn-handler" onclick="window.__choice='accept'">모두 허용</button>
<button id="onetrust-reject-all-handler" onclick="window.__choice='reject';document.getElementById('onetrust-banner-sdk').style.display='none'">모두 거부</button></div>
</body></html>'''
SHIM = '''window.__out=[];window.__ls=[];window.fbAc={postMessage:function(m){window.__out.push(m);window.__native(m);},addEventListener:function(t,f){window.__ls.push(f);}};
window.__deliver=function(d){window.__ls.forEach(function(f){f({data:d});});};'''

def init_resp():
    g = '{"v":1,"s":' + (C / 'gstrings.json').read_text(encoding='utf-8') + ',"r":[' + (C / 'grules.txt').read_text(encoding='utf-8') + ']}'
    return '{"type":"initResp","config":' + json.dumps(CFG) + ',"rules":{"compact":' + g + '}}'

async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch(args=['--no-sandbox'])
        ctx = await b.new_context(viewport={'width': 384, 'height': 740})
        await ctx.route('https://shop.example.com/**', lambda r: r.fulfill(status=200, body=PAGE, headers={'content-type': 'text/html; charset=utf-8'}))
        pg = await ctx.new_page()
        msgs, errs = [], []
        pg.on('pageerror', lambda e: errs.append(str(e)))

        async def native(m):
            msgs.append(m)
            if m == 'cmp':
                await pg.evaluate((C / 'ac.js').read_text(encoding='utf-8'))
            elif m.startswith('{') and json.loads(m).get('type') == 'init':
                await pg.evaluate('(d) => window.__deliver(d)', init_resp())
        await pg.expose_function('__native', native)
        await pg.add_init_script(SHIM)
        await pg.add_init_script((C / 'detect.js').read_text(encoding='utf-8'))
        await pg.goto('https://shop.example.com/')
        for _ in range(60):
            if await pg.evaluate('window.__choice'):
                break
            await pg.wait_for_timeout(200)
        choice = await pg.evaluate('window.__choice')
        types = [json.loads(m).get('type') for m in msgs if m.startswith('{')]
        assert any(m.startswith('dcl https://shop.example.com/') for m in msgs), msgs[:3]
        assert 'cmp' in msgs, msgs[:5]
        assert choice == 'reject', (choice, types)
        assert 'optOutResult' in types, types
        # 동의창이 없는 페이지에서는 본체를 넣지 않음
        msgs.clear()
        await ctx.route('https://plain.example.com/**', lambda r: r.fulfill(status=200, body='<html><body>글</body></html>', headers={'content-type': 'text/html'}))
        await pg.goto('https://plain.example.com/')
        await pg.wait_for_timeout(5200)
        assert 'cmp' not in msgs and not await pg.evaluate('window.__fbAcOn'), msgs
        assert not errs, errs
        await b.close()
    print('consent ok', types)

if __name__ == '__main__':
    asyncio.run(main())
