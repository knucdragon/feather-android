# 유튜브 모바일 '가짜 로딩' 막기(assets/yt/mweb.js) 검사 — 흉내 낸 m.youtube.com·googlevideo에서
# 앱처럼 mweb.js를 먼저, 방패 스크립트릿(sl.js)을 그다음에 넣음 (Inject.apply 순서)
import asyncio, json, pathlib, re
from playwright.async_api import async_playwright

A = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/assets'
MWEB = re.sub(r'^/\*[\s\S]*?\*/\s*', '', (A / 'yt/mweb.js').read_text(encoding='utf-8')).strip()  # Inject.ytMweb처럼 머리 주석 뺌
SL = (A / 'shield/sl.js').read_text(encoding='utf-8')
OFF = 'if(!["blocked.example"].some(function(o){var h=location.hostname;return h===o||h.slice(-o.length-1)===\'.\'+o;}))'
VP = 'https://rr1---sn-test.googlevideo.com/videoplayback'


def uv(n):  # UMP 가변 길이 정수 (작은 값만)
    assert n < 16384
    return bytes([n]) if n < 128 else bytes([128 | (n & 63), n >> 6])


def pv(n):  # protobuf varint
    out = b''
    while True:
        b = n & 127; n >>= 7
        out += bytes([b | (128 if n else 0)])
        if not n:
            return out


def part(t, payload):
    return uv(t) + uv(len(payload)) + payload


BACKOFF = part(58, pv(8) + pv(1)) + part(35, pv(8) + pv(5000) + pv(32) + pv(12000) + pv(66) + pv(3) + b'abc')  # 1:5000, 4:12000, 8:'abc'
MEDIA = part(35, pv(32) + pv(0)) + part(20, b'\x08\x01' * 10) + part(21, b'\x00' * 300)

PLAYER = '''<div id="movie_player"><video></video></div><script>
var p=document.getElementById('movie_player'),v=p.querySelector('video');window.__calls=[];
p.loadVideoById=function(id,t){window.__calls.push([id,t]);};
p.getPlayerState=function(){return window.__state;};window.__state=%s;
p.getVideoData=function(){return {video_id:(/[?&]v=([\\w-]+)/.exec(location.search)||[])[1]};};
Object.defineProperty(v,'paused',{get:function(){return window.__paused;}});window.__paused=%s;
Object.defineProperty(v,'readyState',{get:function(){return window.__ready||0;}});
var ct=0;Object.defineProperty(v,'currentTime',{get:function(){if(window.__advance)ct+=0.5;return ct;},set:function(x){ct=x;}});
</script>'''


def init_resp(vid, ads):
    pr = {'playabilityStatus': {'status': 'OK'}, 'videoDetails': {'videoId': vid, 'isLive': False},
          'streamingData': {'serverAbrStreamingUrl': VP + '?sabr=1'}}
    if ads:
        pr['adPlacements'] = [{'adPlacementRenderer': {'x': 1}}]
    return '<script>var ytInitialPlayerResponse = ' + json.dumps(pr) + ';</script>'


def page(body):
    return '<!doctype html><html><head><meta charset="utf-8"></head><body>' + body + '</body></html>'


REQ = '(o)=>JSON.parse(JSON.stringify(o))'
PREQ = lambda vid: {'context': {'client': {'clientName': 'MWEB', 'clientVersion': '2.2026'}}, 'videoId': vid,
                    'playbackContext': {'contentPlaybackContext': {'html5Preference': 'HTML5_PREF_WANTS'}}}
DUMP = "document[Symbol.for('fbyt')].dump()"
NOAD1, NOAD2 = 'oAEBogYBLg', 'eAFgAQ'
FETCH_VP = '(u)=>fetch(u,{method:"POST",body:new Uint8Array([1,2,3])}).then(r=>r.arrayBuffer()).then(b=>b.byteLength)'


async def main():
    async with async_playwright() as pw:
        b = await pw.chromium.launch(args=['--no-sandbox'])
        ctx = await b.new_context(viewport={'width': 384, 'height': 740})
        bodies, vp_body, seen = {}, {'b': BACKOFF}, []

        async def serve(r):
            u = r.request.url
            key = next((k for k in bodies if k in u), None)
            await r.fulfill(status=200, body=page(bodies.get(key, '')), headers={'content-type': 'text/html; charset=utf-8'})

        async def yti(r):
            seen.append((r.request.url, r.request.post_data))
            await r.fulfill(status=200, body='{}', headers={'content-type': 'application/json'})

        async def gv(r):
            await r.fulfill(status=200, body=vp_body['b'], headers={'content-type': 'application/vnd.yt-ump', 'access-control-allow-origin': '*'})
        await ctx.route('https://m.youtube.com/**', serve)
        await ctx.route('https://m.youtube.com/youtubei/**', yti)  # 나중에 건 것이 먼저
        await ctx.route('https://www.youtube.com/**', serve)
        await ctx.route('https://rr1---sn-test.googlevideo.com/**', gv)
        await ctx.add_init_script(OFF + MWEB)
        await ctx.add_init_script(SL)
        pg = await ctx.new_page()
        errs = []
        pg.on('pageerror', lambda e: errs.append(str(e)))

        # 1) 재생 요청에 마지막 조작 시각 — JSON.stringify·fetch·Request·XHR·빈 iframe의 깨끗한 함수 모두
        bodies['/feed'] = '<p>홈</p>'
        await pg.goto('https://m.youtube.com/feed')
        out = await pg.evaluate(REQ, PREQ('abcdefghijk'))
        assert out['params'] == NOAD1 and out['playbackContext']['contentPlaybackContext'] == {'html5Preference': 'HTML5_PREF_WANTS'}, out
        had = PREQ('abcdefghijk'); had['params'] = '8AEB'
        assert (await pg.evaluate(REQ, had))['params'] == NOAD1, '원래 params는 통째로 바꿈(덧붙이면 재생 불가)'
        ad = PREQ('abcdefghijk'); ad['playbackContext']['adPlaybackContext'] = {'pyv': True}
        out = await pg.evaluate(REQ, ad)
        assert 'params' not in out, out
        watch = {'context': {'client': {'clientName': 'MWEB'}}, 'playerRequest': {'videoId': 'abcdefghijk', 'playbackContext': {'contentPlaybackContext': {}}}, 'watchNextRequest': {'videoId': 'abcdefghijk'}}
        out = await pg.evaluate(REQ, watch)
        assert out['playerRequest']['params'] == NOAD1 and 'params' not in out['watchNextRequest'], out
        raw = json.dumps(PREQ('zzzzzzzzzzz'))
        await pg.evaluate('''(s)=>{
          const f=document.createElement('iframe');document.body.appendChild(f);
          const J=f.contentWindow.JSON, F=f.contentWindow.fetch;
          const o=JSON.parse(s);
          return Promise.all([
            fetch('/youtubei/v1/player?prettyPrint=false',{method:'POST',body:s}),
            fetch(new Request('/youtubei/v1/player?r=1',{method:'POST',body:s})),
            new Promise(res=>{const x=new XMLHttpRequest();x.open('POST','/youtubei/v1/player?x=1');x.onload=res;x.send(s);}),
            F.call(window,'/youtubei/v1/get_watch?i=1',{method:'POST',body:J.stringify({context:{client:{clientName:'MWEB'}},playerRequest:o})}),
            fetch('/youtubei/v1/next?n=1',{method:'POST',body:s})]);}''', raw)
        got = {re.sub(r'.*/youtubei/v1/', '', u): json.loads(d) for u, d in seen}
        for k in ['player?prettyPrint=false', 'player?r=1', 'player?x=1']:
            assert got[k].get('params') == NOAD1, (k, got[k])
        assert got['get_watch?i=1']['playerRequest'].get('params') == NOAD1, got
        assert got['next?n=1'] == json.loads(raw), '다른 요청 본문은 그대로'
        plain = await pg.evaluate('''()=>[JSON.stringify({a:1,b:[1,2]},null,2),JSON.stringify({context:{x:1}}),JSON.stringify('x'),JSON.stringify(undefined)===undefined,
          JSON.stringify.name,String(JSON.stringify),String(fetch),Function.prototype.toString.call(XMLHttpRequest.prototype.send)]''')
        assert plain[:5] == ['{\n  "a": 1,\n  "b": [\n    1,\n    2\n  ]\n}', '{"context":{"x":1}}', '"x"', True, 'stringify'], plain
        # fetch는 uBO 스크립트릿이 감싸서 원래도 'function () { [native code] }'
        assert plain[5] == 'function stringify() { [native code] }' and 'native code' in plain[6] and plain[7] == 'function send() { [native code] }', plain
        # 방패 스크립트릿(uBO)도 그대로 — 재생 정보의 광고 자리를 지움
        pr = await pg.evaluate('''()=>{const o=JSON.parse('{"playerResponse":{"adPlacements":[1],"videoDetails":{"videoId":"x"}}}');return o.playerResponse;}''')
        assert 'adPlacements' not in pr and pr['videoDetails']['videoId'] == 'x', pr

        # 2) 쇼츠·www·방패를 끈 경우는 손대지 않음
        for u in ['https://m.youtube.com/shorts/abc', 'https://www.youtube.com/feed']:
            await pg.goto(u)
            out = await pg.evaluate(REQ, PREQ('abcdefghijk'))
            assert 'params' not in out, (u, out)
        ctx2 = await b.new_context()
        await ctx2.route('https://m.youtube.com/**', serve)
        await ctx2.add_init_script(OFF.replace('blocked.example', 'youtube.com') + MWEB)
        pg2 = await ctx2.new_page()
        await pg2.goto('https://m.youtube.com/feed')
        out = await pg2.evaluate(REQ, PREQ('abcdefghijk'))
        assert 'params' not in out, out
        await ctx2.close()

        # 3) 링크로 바로 연 영상: 광고가 붙은 첫 재생 정보 → 방패가 광고 자리를 지워도 진단엔 ads=1
        #    서버가 시작에 '기다려라'(12초)를 보내면 → 1단계 요청으로 다시 → 또 그러면 미리 보기 표시까지 → 그다음엔 포기
        bodies['v=AAAAAAAAAAA'] = init_resp('AAAAAAAAAAA', True) + PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=AAAAAAAAAAA')
        assert await pg.evaluate('window.ytInitialPlayerResponse.adPlacements') is None, '방패가 광고 자리를 못 지움'
        assert await pg.evaluate('window.ytInitialPlayerResponse.videoDetails.videoId') == 'AAAAAAAAAAA'
        assert await pg.evaluate(FETCH_VP, VP + '?expire=1&sabr=1') == len(BACKOFF)
        await pg.wait_for_timeout(300)
        assert await pg.evaluate('window.__calls') == [['AAAAAAAAAAA', 0]], await pg.evaluate(DUMP)
        out = await pg.evaluate(REQ, PREQ('AAAAAAAAAAA'))
        assert out['params'] == NOAD1, out
        await pg.wait_for_timeout(2100)
        await pg.evaluate(FETCH_VP, VP + '?expire=2&sabr=1')
        await pg.wait_for_timeout(300)
        assert len(await pg.evaluate('window.__calls')) == 2, await pg.evaluate(DUMP)
        out = await pg.evaluate(REQ, PREQ('AAAAAAAAAAA'))
        assert out['params'] == NOAD2, out
        await pg.wait_for_timeout(2100)
        await pg.evaluate(FETCH_VP, VP + '?expire=3&sabr=1')
        await pg.wait_for_timeout(300)
        assert len(await pg.evaluate('window.__calls')) == 2, '세 번째는 포기해야 함'
        dump = await pg.evaluate(DUMP)
        assert 'pr init V1 ads=1 sabr=1 OK' in dump and 'backoff 12000 V1' in dump and 'give-up' in dump, dump
        assert '"4":12000' in dump and '"8":"b3"' in dump, dump
        assert 'AAAAAAAAAAA' not in dump, '진단에 영상 ID가 남으면 안 됨'

        # 4) 앱 안에서 연 영상(이미 1단계 요청) + 시작 대기 → 바로 미리 보기 표시 단계로
        bodies['v=BBBBBBBBBBB'] = PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=BBBBBBBBBBB')
        await pg.evaluate(REQ, PREQ('BBBBBBBBBBB'))
        await pg.evaluate(FETCH_VP, VP + '?expire=4&sabr=1')
        await pg.wait_for_timeout(300)
        assert await pg.evaluate('window.__calls') == [['BBBBBBBBBBB', 0]]
        out = await pg.evaluate(REQ, PREQ('BBBBBBBBBBB'))
        assert out['params'] == NOAD2, out
        # 대안 값으로 받은 재생 정보가 재생 불가면 → 기본 값으로 한 번만 되돌림
        await pg.evaluate('''()=>JSON.parse(JSON.stringify({playerResponse:{playabilityStatus:{status:'UNPLAYABLE'},videoDetails:{videoId:'BBBBBBBBBBB'},pad:'x'.repeat(4000)}}))''')
        await pg.wait_for_timeout(200)
        assert len(await pg.evaluate('window.__calls')) == 2
        out = await pg.evaluate(REQ, PREQ('BBBBBBBBBBB'))
        assert out['params'] == NOAD1, out

        # 4-2) 기본 값(oAEB…)으로 받은 재생 정보가 재생 불가면 → 손대지 않은 요청으로 한 번만
        bodies['v=IIIIIIIIIII'] = PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=IIIIIIIIIII')
        await pg.evaluate(REQ, PREQ('IIIIIIIIIII'))
        await pg.evaluate('''()=>JSON.parse(JSON.stringify({playerResponse:{playabilityStatus:{status:'LOGIN_REQUIRED'},videoDetails:{videoId:'IIIIIIIIIII'},pad:'x'.repeat(4000)}}))''')
        await pg.wait_for_timeout(200)
        assert await pg.evaluate('window.__calls') == [['IIIIIIIIIII', 0]]
        out = await pg.evaluate(REQ, PREQ('IIIIIIIIIII'))
        assert 'params' not in out, out
        await pg.evaluate('''()=>JSON.parse(JSON.stringify({playerResponse:{playabilityStatus:{status:'LOGIN_REQUIRED'},videoDetails:{videoId:'IIIIIIIIIII'},pad:'x'.repeat(4000)}}))''')
        await pg.wait_for_timeout(200)
        assert len(await pg.evaluate('window.__calls')) == 1, '되돌리기는 한 번만'

        # 5) 재생 중(데이터 넉넉)에 오는 보통 대기·영상 데이터가 먼저 온 응답은 건드리지 않음
        bodies['v=CCCCCCCCCCC'] = init_resp('CCCCCCCCCCC', True) + PLAYER % ('1', 'false') + '<script>window.__ready=4</script>'
        await pg.goto('https://m.youtube.com/watch?v=CCCCCCCCCCC')
        await pg.evaluate(FETCH_VP, VP + '?expire=5&sabr=1')
        await pg.wait_for_timeout(300)
        assert await pg.evaluate('window.__calls') == [], '재생 중 대기로 다시 불러옴'
        bodies['v=DDDDDDDDDDD'] = init_resp('DDDDDDDDDDD', True) + PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=DDDDDDDDDDD')
        vp_body['b'] = MEDIA
        await pg.evaluate(FETCH_VP, VP + '?expire=6&sabr=1')
        vp_body['b'] = BACKOFF
        await pg.evaluate(FETCH_VP, VP + '?expire=7&sabr=1')
        await pg.wait_for_timeout(300)
        assert await pg.evaluate('window.__calls') == [], '데이터가 온 뒤의 대기로 다시 불러옴'

        # 6) 영상 데이터 응답을 못 볼 때의 대비: 광고가 붙었던 영상이 재생하려는데 3초 넘게 멈춤 → 한 번 다시
        bodies['v=EEEEEEEEEEE'] = init_resp('EEEEEEEEEEE', True) + PLAYER % ('3', 'false')
        await pg.goto('https://m.youtube.com/watch?v=EEEEEEEEEEE')
        await pg.wait_for_timeout(2500)
        assert await pg.evaluate('window.__calls') == [], '너무 일찍 다시 불러옴'
        await pg.wait_for_timeout(2500)
        assert await pg.evaluate('window.__calls') == [['EEEEEEEEEEE', 0]], await pg.evaluate(DUMP)
        # 광고가 없던 영상·잘 재생되는 영상·재생 전 영상은 그대로
        for vid, state, paused, extra in [('FFFFFFFFFFF', '3', 'false', ''), ('GGGGGGGGGGG', '1', 'false', '<script>window.__advance=true</script>'), ('HHHHHHHHHHH', '-1', 'true', '')]:
            bodies['v=' + vid] = init_resp(vid, vid != 'FFFFFFFFFFF') + PLAYER % (state, paused) + extra
            await pg.goto('https://m.youtube.com/watch?v=' + vid)
            await pg.wait_for_timeout(4500)
            assert await pg.evaluate('window.__calls') == [], vid

        assert not errs, errs
        await b.close()
    print('yt mweb ok')

asyncio.run(main())
