# 유튜브 모바일 '가짜 로딩' 막기(assets/yt/mweb.js) 검사 — 흉내 낸 m.youtube.com 페이지에서
# 앱처럼 방패 스크립트릿(sl.js)을 먼저 넣고, 그다음 mweb.js를 넣음
import asyncio, json, pathlib, re
from playwright.async_api import async_playwright

A = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/assets'
RAW = (A / 'yt/mweb.js').read_text(encoding='utf-8')
MWEB = re.sub(r'^/\*[\s\S]*?\*/\s*', '', RAW).strip()  # Inject.ytMweb와 같게 머리 주석을 뺌
SL = (A / 'shield/sl.js').read_text(encoding='utf-8')
OFF = 'if(!["blocked.example"].some(function(o){var h=location.hostname;return h===o||h.slice(-o.length-1)===\'.\'+o;}))'

PLAYER = '''<div id="movie_player"><video></video></div><script>
var p=document.getElementById('movie_player'),v=p.querySelector('video');window.__calls=[];
p.loadVideoById=function(id,t){window.__calls.push([id,t]);};
p.getPlayerState=function(){return window.__state;};window.__state=%s;
Object.defineProperty(v,'paused',{get:function(){return window.__paused;}});window.__paused=%s;
var ct=0;Object.defineProperty(v,'currentTime',{get:function(){if(window.__advance)ct+=0.5;return ct;},set:function(x){ct=x;}});
</script>'''


def page(body):
    return '<!doctype html><html><head><meta charset="utf-8"></head><body>' + body + '</body></html>'


REQ = '''(o)=>JSON.parse(JSON.stringify(o))'''


async def main():
    async with async_playwright() as pw:
        b = await pw.chromium.launch(args=['--no-sandbox'])
        ctx = await b.new_context(viewport={'width': 384, 'height': 740})
        bodies = {}

        async def serve(r):
            u = r.request.url
            key = next((k for k in bodies if k in u), None)
            await r.fulfill(status=200, body=page(bodies.get(key, '')), headers={'content-type': 'text/html; charset=utf-8'})
        await ctx.route('https://m.youtube.com/**', serve)
        await ctx.route('https://www.youtube.com/**', serve)
        await ctx.route('https://blocked.example/**', serve)
        await ctx.add_init_script(SL)
        await ctx.add_init_script(OFF + MWEB)
        pg = await ctx.new_page()
        errs = []
        pg.on('pageerror', lambda e: errs.append(str(e)))

        # 1) 재생 요청에 마지막 조작 시각을 넣음 (광고 요청·다른 물건은 그대로)
        bodies['/feed'] = '<p>홈</p>'
        await pg.goto('https://m.youtube.com/feed')
        player = {'context': {'client': {'clientName': 'MWEB', 'clientVersion': '2.2026'}}, 'videoId': 'abcdefghijk',
                  'playbackContext': {'contentPlaybackContext': {'html5Preference': 'HTML5_PREF_WANTS'}}}
        out = await pg.evaluate(REQ, player)
        n = out['playbackContext']['contentPlaybackContext'].get('lactMilliseconds')
        now = await pg.evaluate('Date.now()')
        assert n and n.isdigit() and abs(int(n) - now) < 5000, out
        assert out['playbackContext']['contentPlaybackContext']['html5Preference'] == 'HTML5_PREF_WANTS'
        ad = json.loads(json.dumps(player)); ad['playbackContext']['adPlaybackContext'] = {'pyv': True}
        out = await pg.evaluate(REQ, ad)
        assert 'lactMilliseconds' not in out['playbackContext']['contentPlaybackContext'], out
        watch = {'context': {'client': {'clientName': 'MWEB'}}, 'playerRequest': {'videoId': 'abcdefghijk', 'playbackContext': {'contentPlaybackContext': {}}}}
        out = await pg.evaluate(REQ, watch)
        assert out['playerRequest']['playbackContext']['contentPlaybackContext'].get('lactMilliseconds'), out
        plain = await pg.evaluate('''()=>[JSON.stringify({a:1,b:[1,2]},null,2),JSON.stringify({context:{x:1}}),JSON.stringify('x'),JSON.stringify(undefined)===undefined,JSON.stringify.name]''')
        assert plain == ['{\n  "a": 1,\n  "b": [\n    1,\n    2\n  ]\n}', '{"context":{"x":1}}', '"x"', True, 'stringify'], plain
        # 방패 스크립트릿(uBO)도 그대로 동작 — 재생 정보의 광고 자리를 지움
        pr = await pg.evaluate('''()=>{const o=JSON.parse('{"playerResponse":{"adPlacements":[1],"videoDetails":{"videoId":"x"}}}');return o.playerResponse;}''')
        assert 'adPlacements' not in pr and pr['videoDetails']['videoId'] == 'x', pr

        # 2) 쇼츠·다른 유튜브 주소·방패를 끈 사이트에서는 손대지 않음
        bodies['/shorts/'] = '<p>쇼츠</p>'
        await pg.goto('https://m.youtube.com/shorts/abc')
        out = await pg.evaluate(REQ, player)
        assert 'lactMilliseconds' not in out['playbackContext']['contentPlaybackContext'], out
        await pg.goto('https://www.youtube.com/feed')
        out = await pg.evaluate(REQ, player)
        assert 'lactMilliseconds' not in out['playbackContext']['contentPlaybackContext'], out

        # 3) 링크로 바로 연 영상이 재생하려는데 멈춰 있으면 3초 넘어서 한 번만 다시 불러옴
        bodies['v=AAAAAAAAAAA'] = PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=AAAAAAAAAAA')
        await pg.wait_for_timeout(2500)
        assert await pg.evaluate('window.__calls') == [], '너무 일찍 다시 불러옴'
        await pg.wait_for_timeout(2500)
        calls = await pg.evaluate('window.__calls')
        assert calls == [['AAAAAAAAAAA', 0]], calls
        await pg.wait_for_timeout(4500)
        assert await pg.evaluate('window.__calls.length') == 1, '두 번 이상 다시 불러옴'

        # 4) 잘 재생되면(시간이 흐르면) 건드리지 않음
        bodies['v=BBBBBBBBBBB'] = PLAYER % ('1', 'false') + '<script>window.__advance=true</script>'
        await pg.goto('https://m.youtube.com/watch?v=BBBBBBBBBBB')
        await pg.wait_for_timeout(5000)
        assert await pg.evaluate('window.__calls') == [], '재생 중인데 다시 불러옴'

        # 5) 아직 재생 버튼을 안 누른 영상은 건드리지 않음
        bodies['v=CCCCCCCCCCC'] = PLAYER % ('-1', 'true')
        await pg.goto('https://m.youtube.com/watch?v=CCCCCCCCCCC')
        await pg.wait_for_timeout(5000)
        assert await pg.evaluate('window.__calls') == [], '멈춰 둔 영상을 다시 불러옴'

        # 6) 이미 고친 요청으로 받은 영상(앱 안에서 눌러 연 영상)은 지켜보지 않음
        bodies['v=DDDDDDDDDDD'] = PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=DDDDDDDDDDD')
        await pg.evaluate(REQ, dict(player, videoId='DDDDDDDDDDD'))
        await pg.wait_for_timeout(5000)
        assert await pg.evaluate('window.__calls') == [], '고친 요청 뒤에도 다시 불러옴'

        # 7) 유튜브에서 방패를 끄면 아예 돌지 않음 (Inject.offGuard 앞붙임)
        ctx2 = await b.new_context()
        await ctx2.route('https://m.youtube.com/**', serve)
        await ctx2.add_init_script(OFF.replace('blocked.example', 'youtube.com') + MWEB)
        pg2 = await ctx2.new_page()
        pg2.on('pageerror', lambda e: errs.append(str(e)))
        await pg2.goto('https://m.youtube.com/feed')
        out = await pg2.evaluate(REQ, player)
        assert 'lactMilliseconds' not in out['playbackContext']['contentPlaybackContext'], out

        assert not errs, errs
        await b.close()
    print('yt mweb ok')

asyncio.run(main())
