# 폰 화면 검사 — 앱의 InternalPages와 같은 방식으로 화면을 내주고, 앱 쪽 통로(MessagePort)를 흉내 냄
import asyncio, json, pathlib, sys
from playwright.async_api import async_playwright

A = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/assets'
OUT = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else '/tmp/fa-ui')
OUT.mkdir(parents=True, exist_ok=True)
MAP = {'/newtab': 'ui/pages/newtab.html', '/bookmarks': 'ui/pages/bookmarks.html', '/history': 'ui/pages/history.html',
       '/settings': 'ui/android/settings.html', '/reader': 'ui/android/reader.html', '/reading': 'ui/android/reading.html', '/warn': 'ui/android/warn.html', '/common.css': 'ui/common.css', '/pages.css': 'ui/pages/pages.css',
       '/pages.js': 'ui/pages/pages.js', '/android.css': 'ui/android/android.css', '/android.js': 'ui/android/android.js',
       '/bridge.js': 'ui/android/bridge.js', '/feather.svg': 'ui/feather.svg'}

def html(p):
    s = (A / p).read_text(encoding='utf-8')
    s = s.replace('</head>', '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">\n<link rel="stylesheet" href="/android.css">\n</head>')
    s = s.replace('<script src="/pages.js"></script>', '<script src="/bridge.js"></script>\n<script src="/pages.js"></script>\n<script src="/android.js"></script>')
    return s

async def route(r):
    path = r.request.url.split('feather.internal', 1)[1].split('?')[0]
    if path.startswith('/fonts/'):
        f = A / 'ui/fonts' / path[7:]
        return await r.fulfill(status=200, body=f.read_bytes(), headers={'content-type': 'font/woff2'}) if f.exists() else await r.fulfill(status=404)
    p = MAP.get(path)
    if not p:
        return await r.fulfill(status=404, body='')
    if p.endswith('.html'):
        return await r.fulfill(status=200, body=html(p), headers={'content-type': 'text/html; charset=utf-8',
            'content-security-policy': "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'none'"})
    ct = {'css': 'text/css', 'js': 'text/javascript', 'svg': 'image/svg+xml'}[p.rsplit('.', 1)[1]]
    await r.fulfill(status=200, body=(A / p).read_bytes(), headers={'content-type': ct})

# 앱 쪽 흉내: 통로를 넘기고, 받은 메시지는 window.__sent, 보낼 것은 window.__host(obj)
HOST = '''
window.__sent = [];
window.addEventListener('DOMContentLoaded', () => {});
window.__connect = () => {
  const ch = new MessageChannel();
  ch.port1.onmessage = (e) => window.__sent.push(JSON.parse(e.data));
  window.__host = (o) => ch.port1.postMessage(JSON.stringify(o));
  window.postMessage('feather:port', '*', [ch.port2]);
};
'''
COLORS = ["#3182F6", "#E8590C", "#2B8A3E", "#7048E8", "#C2255C", "#0B7285", "#5F3DC4", "#D9480F", "#1971C2", "#5C940D"]
NAMES = ['네이버', '나라장터', 'IRIS', '유튜브', '다음', '카카오', '쿠팡', '위키백과', '파파고', '네이버 지도', '구글', '정부24', '홈택스', '국민은행', '신한은행', '토스', '배달의민족', '당근', '무신사', '멜론', '지마켓']
TILES = [{"id": f"t{i}", "title": n, "url": f"https://s{i}.example.com/", "host": f"s{i}.example.com", "icon": "", "letter": n[0], "color": COLORS[i % 10]} for i, n in enumerate(NAMES)]

async def main():
    errs = []
    async with async_playwright() as p:
        b = await p.chromium.launch(args=['--no-sandbox'])
        for scheme in ['light', 'dark']:
            ctx = await b.new_context(viewport={'width': 384, 'height': 740}, device_scale_factor=2, is_mobile=True, has_touch=True, color_scheme=scheme, locale='ko-KR')
            await ctx.route('https://feather.internal/**', route)
            await ctx.add_init_script(HOST)
            pg = await ctx.new_page()
            pg.on('pageerror', lambda e: errs.append(str(e)))
            pg.on('console', lambda m: errs.append(m.text) if m.type == 'error' else None)
            await pg.goto('https://feather.internal/newtab')
            await pg.evaluate('window.__connect()')
            await pg.wait_for_timeout(150)
            sent = await pg.evaluate('window.__sent')
            assert {'t': 'ntp.get'} in sent, sent
            await pg.evaluate(f'window.__host({json.dumps({"t": "ntp", "tiles": TILES, "bg": {"kind": "gradient"}, "max": 120, "engine": "네이버", "mailAccounts": [], "mailDefault": "", "canImport": False, "stats": {"blocked": 4321, "ms": 216050, "bytes": 108025000, "consent": 7, "lcp": 1234}})})')
            await pg.wait_for_timeout(250)
            stats = await pg.inner_text('#fbstats')
            assert '4,321개' in stats and '4분' in stats and '108MB' in stats and '7번' in stats and '1.2초' in stats, stats
            # 폰: 한 줄 4칸, 가져오기·비밀번호·메일 ▾ 없음
            cols = await pg.evaluate("getComputedStyle(document.getElementById('tiles')).gridTemplateColumns.split(' ').length")
            assert cols == 4, cols
            for sel in ['#pw', '#mailmore', '#import', '.tile.imp']:
                assert not await pg.is_visible(sel), sel
            n1 = await pg.locator('.tile:not(.add)').count()
            await pg.screenshot(path=str(OUT / f'newtab-{scheme}.png'))
            # 손가락으로 옆으로 밀면 다음 쪽
            box = await pg.locator('.tile >> nth=1').bounding_box()
            cdp = await ctx.new_cdp_session(pg)
            async def touch(points, kind):
                await cdp.send('Input.dispatchTouchEvent', {'type': kind, 'touchPoints': [{'x': x, 'y': y} for x, y in points]})
            x0, y0 = box['x'] + box['width'] / 2, box['y'] + box['height'] / 2
            await touch([(x0, y0)], 'touchStart')
            for k in range(1, 8):
                await touch([(x0 - k * 20, y0)], 'touchMove'); await pg.wait_for_timeout(16)
            await touch([], 'touchEnd')
            await pg.wait_for_timeout(150)
            on = await pg.evaluate("[...document.querySelectorAll('.dot')].findIndex(d => d.classList.contains('on'))")
            assert on == 1, f'밀어서 쪽 넘김 실패 {on}'
            assert not [s for s in await pg.evaluate('window.__sent') if s.get('t') == 'ntp.open'], '밀기가 열기로 잘못 처리됨'
            # 길게 누르고 떼면 메뉴
            box = await pg.locator('.tile >> nth=0').bounding_box()
            x0, y0 = box['x'] + box['width'] / 2, box['y'] + box['height'] / 2
            await touch([(x0, y0)], 'touchStart'); await pg.wait_for_timeout(600); await touch([], 'touchEnd')
            await pg.wait_for_timeout(100)
            assert await pg.is_visible('#menu'), '길게 눌러도 메뉴가 안 뜸'
            await pg.screenshot(path=str(OUT / f'newtab-menu-{scheme}.png'))
            await pg.mouse.click(5, 5)
            # 톡 누르면 열기
            await pg.locator('.tile >> nth=0').tap()
            await pg.wait_for_timeout(80)
            opened = [s for s in await pg.evaluate('window.__sent') if s.get('t') == 'ntp.open']
            assert opened and opened[-1]['url'].startswith('https://s'), opened
            # 설정
            await pg.goto('https://feather.internal/settings')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            assert {'t': 'settings.get'} in await pg.evaluate('window.__sent')
            bools = ['bar_hide', 'annoy', 'social', 'strict', 'speculate', 'yt_shorts', 'yt_related', 'auto_update', 'link_clean', 'https_up', 'gpc', 'safe_browsing',
                     'block_3p_cookies', 'prefetch', 'block_app_redirect', 'ask_app', 'secret_lock', 'clear_on_exit', 'pip', 'bg_play', 'video_gestures',
                     'suggest', 'full_url', 'force_zoom', 'hide_status', 'pull_refresh', 'scroll_buttons', 'bad_sites', 'cookie_auto', 'one_tap', 'app_lock']
            sv = {"engine": "naver", "startup": "restore", "shield": True, "sleep_min": 10, "text_zoom": 100, "web_dark": False, "gmail_app": True, "mail_url": "https://mail.google.com/",
                  "bar_pos": "bottom", "bar_button": "home", "auto_close_days": 0, "clear_what": ["history", "cache", "tabs"], "fire_after": 15, "custom_lists": "https://lists.example.com/a.txt", "saver": "metered"}
            sv.update({k: k in ('bar_hide', 'annoy', 'link_clean', 'https_up', 'gpc', 'safe_browsing', 'prefetch') for k in bools})
            st = {"t": "settings", "s": sv, "consentTotal": 42, "version": "0.3.0", "engine": "142.0.7444.0", "isDefault": False, "gmailInstalled": True, "blockedTotal": 12345, "shieldOff": ["a.com"],
                  "shieldStamp": 1795590000000, "shieldDevice": True, "engines": [{"name": "쿠팡", "kw": "c", "url": "https://www.coupang.com/np/search?q=%s"}],
                  "lists": {"js_off": ["bad.com"], "desktop_sites": [], "forget": [], "http_ok": [], "site_zoom": [], "hidden": ["news.com (2)"], "cookie_ok": ["pay.example.com"]},
                  "autofill": {"supported": True, "on": True, "service": "삼성 패스"}, "buttons": [{"id": "home", "label": "첫 화면"}, {"id": "share", "label": "공유"}, {"id": "none", "label": "없음"}], "can": {"secret": True, "scripts": True, "pip": True}}
            await pg.evaluate(f'window.__host({json.dumps(st)})'); await pg.wait_for_timeout(120)
            assert '12,345' in await pg.inner_text('#blocked')
            await pg.click('.seg[data-key=engine] button[data-v=google]')
            await pg.wait_for_timeout(80)
            _s = await pg.evaluate('window.__sent')
            assert {'t': 'settings.set', 'key': 'engine', 'value': 'google'} in _s, _s
            assert await pg.locator('.seg[data-key=annoy] button.on').get_attribute('data-v') == 'true'
            assert await pg.locator('.seg[data-key=strict] button.on').get_attribute('data-v') == 'false'
            assert '쿠팡' in await pg.inner_text('#englist') and 'bad.com' in await pg.inner_text('#sitelists')
            assert await pg.is_visible('#offrow')
            assert '42번' in await pg.inner_text('#consent') and 'pay.example.com' in await pg.inner_text('#sitelists')
            assert await pg.locator('.seg[data-key=fire_after] button.on').get_attribute('data-v') == '15'
            assert await pg.inner_text('#afstate') == '켜짐 · 삼성 패스', await pg.inner_text('#afstate')
            await pg.click('#afopen'); await pg.wait_for_timeout(60)
            assert {'t': 'autofill.open'} in await pg.evaluate('window.__sent')
            assert await pg.locator('.seg[data-key=saver] button.on').get_attribute('data-v') == 'metered'
            await pg.click('.seg[data-key=saver] button[data-v=on]'); await pg.wait_for_timeout(60)
            assert {'t': 'settings.set', 'key': 'saver', 'value': 'on'} in await pg.evaluate('window.__sent')
            # 세 칸 단추가 줄 밖으로 넘치지 않음
            ov = await pg.evaluate("(() => { const s = document.querySelector('.seg[data-key=saver]'); const r = s.getBoundingClientRect(); return r.right <= document.documentElement.clientWidth + 1; })()")
            assert ov, 'saver seg overflow'
            assert await pg.input_value('#customlists') == 'https://lists.example.com/a.txt'
            await pg.fill('#customlists', 'https://lists.example.com/b.txt'); await pg.click('#customsave'); await pg.wait_for_timeout(60)
            assert {'t': 'shield.custom', 'value': 'https://lists.example.com/b.txt'} in await pg.evaluate('window.__sent')
            await pg.select_option('#barbtn', 'share'); await pg.wait_for_timeout(60)
            await pg.click('.seg[data-key=bar_pos] button[data-v=top]'); await pg.wait_for_timeout(60)
            await pg.fill('#engname', '지도'); await pg.fill('#engkw', 'mp'); await pg.fill('#engurl', 'https://map.example.com/?q=%s'); await pg.click('#engadd')
            await pg.wait_for_timeout(80)
            _s = await pg.evaluate('window.__sent')
            assert {'t': 'settings.set', 'key': 'bar_button', 'value': 'share'} in _s, _s
            assert {'t': 'settings.set', 'key': 'bar_pos', 'value': 'top'} in _s
            assert {'t': 'engine.add', 'name': '지도', 'kw': 'mp', 'url': 'https://map.example.com/?q=%s'} in _s
            await pg.screenshot(path=str(OUT / f'settings-{scheme}.png'), full_page=True)
            # 읽기 모드: 받은 본문의 스크립트·http 그림은 지우고 보여 줌
            await pg.goto('https://feather.internal/reader')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            assert {'t': 'reader.get'} in await pg.evaluate('window.__sent')
            art = {"t": "reader", "title": "깃털 브라우저 안드로이드판 나옴", "byline": "깃털 기자", "site": "news.example.com", "url": "https://news.example.com/1", "speak": False, "minutes": 3,
                   "html": '<p>첫 문단입니다. <a href="javascript:alert(1)">나쁜 링크</a> <a href="https://a.com">좋은 링크</a></p><script>window.__x=1</script><img src="http://x/a.png"><p onclick="x()">둘째 문단</p>'}
            await pg.evaluate(f'window.__host({json.dumps(art)})'); await pg.wait_for_timeout(100)
            assert await pg.evaluate("!document.querySelector('#rd script') && !document.querySelector('#rd img') && !document.querySelector('[onclick]')")
            assert await pg.evaluate("[...document.querySelectorAll('#rd a')].filter(a => a.href).length") == 1
            assert '둘째 문단' in await pg.inner_text('#rd')
            await pg.click('#rdsay'); await pg.wait_for_timeout(60)
            assert {'t': 'reader.speak'} in await pg.evaluate('window.__sent')
            await pg.screenshot(path=str(OUT / f'reader-{scheme}.png'))
            # 읽기 목록
            await pg.goto('https://feather.internal/reading')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            await pg.evaluate(f'window.__host({json.dumps({"t": "rl.list", "items": [{"id": "r1", "title": "나중에 읽을 글", "url": "https://blog.example.com/a"}]})})'); await pg.wait_for_timeout(80)
            await pg.click('#rllist .btn'); await pg.wait_for_timeout(60)
            assert {'t': 'rl.remove', 'id': 'r1'} in await pg.evaluate('window.__sent')
            # 저장본이 있는 항목: '📥 저장본' 단추가 먼저, 누르면 rl.offline
            await pg.evaluate(f'window.__host({json.dumps({"t": "rl.list", "items": [{"id": "r2", "title": "저장해 둔 글", "url": "https://news.example.com/b", "offline": 2097152}]})})'); await pg.wait_for_timeout(80)
            btns = await pg.locator('#rllist .btn').all_inner_texts()
            assert btns == ['📥 저장본', '다 읽음'], btns
            await pg.click('#rllist .btn >> nth=0'); await pg.wait_for_timeout(60)
            assert {'t': 'rl.offline', 'id': 'r2'} in await pg.evaluate('window.__sent')
            await pg.screenshot(path=str(OUT / f'reading-{scheme}.png'))
            # 위험 사이트 경고
            await pg.goto('https://feather.internal/warn?u=' + 'https%3A%2F%2Fphish.example.com%2Flogin%3Fa%3D1')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            assert await pg.inner_text('#whost') == 'phish.example.com'
            await pg.click('#wleave'); await pg.wait_for_timeout(60)
            assert {'t': 'warn.leave'} in await pg.evaluate('window.__sent')
            pg.once('dialog', lambda d: asyncio.ensure_future(d.accept()))
            await pg.click('#wgo'); await pg.wait_for_timeout(120)
            assert {'t': 'warn.go', 'url': 'https://phish.example.com/login?a=1'} in await pg.evaluate('window.__sent')
            await pg.screenshot(path=str(OUT / f'warn-{scheme}.png'))
            # 방문 기록·즐겨찾기
            await pg.goto('https://feather.internal/history')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            items = [{"url": f"https://news.example.com/{i}", "title": f"기사 제목 {i} — 아주 긴 제목이 들어가면 줄임표로", "time": 1795590000 - i * 3000, "visits": i % 3 + 1} for i in range(8)]
            await pg.evaluate(f'window.__host({json.dumps({"t": "hist.list", "items": items, "more": False, "q": ""})})'); await pg.wait_for_timeout(100)
            assert '이 폰' in await pg.inner_text('.lead')
            await pg.screenshot(path=str(OUT / f'history-{scheme}.png'))
            await pg.goto('https://feather.internal/bookmarks')
            await pg.evaluate('window.__connect()'); await pg.wait_for_timeout(100)
            bm = {"t": "bm.list", "items": [{"id": "b1", "title": "네이버", "url": "https://www.naver.com/", "folder": ""}, {"id": "b2", "title": "정부24", "url": "https://www.gov.kr/", "folder": "업무"}],
                  "folders": ["업무"], "barVisible": True, "importable": {}, "rootLabel": "즐겨찾기", "emptyHint": "x"}
            await pg.evaluate(f'window.__host({json.dumps(bm)})'); await pg.wait_for_timeout(100)
            txt = await pg.inner_text('#list')
            assert '즐겨찾기 바' not in txt and '즐겨찾기' in txt, txt
            assert not await pg.is_visible('#imports')
            await pg.screenshot(path=str(OUT / f'bookmarks-{scheme}.png'))
            await ctx.close()
        await b.close()
    errs = [e for e in errs if 'favicon' not in e]
    assert not errs, errs
    print('mobile ui ok', n1, 'tiles on page 1')

if __name__ == "__main__":
    asyncio.run(main())
