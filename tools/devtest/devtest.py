# 에뮬레이터에서 실제 깃털 앱으로 '뒤에서 재생'과 유튜브 시작 지연을 검사 (CI: .github/workflows/devtest.yml)
# - 깃털 디버그 빌드는 웹뷰 개발자 도구가 켜져 있어 CDP로 페이지 상태(영상 시간·멈춤 여부·유튜브 진단)를 읽음
# - 결과는 devtest-out/result.json 과 화면 사진으로 남김
import functools, http.server, json, os, re, socketserver, subprocess, threading, time, traceback
import requests, websocket

OUT = os.path.abspath('devtest-out')
MEDIA = '/tmp/dt'
PKG = 'com.featherx.browser'
R = {'steps': [], 'notes': []}


def adb(*a, check=False, timeout=60):
    p = subprocess.run(['adb', *a], capture_output=True, text=True, timeout=timeout)
    if check and p.returncode:
        raise RuntimeError(' '.join(a) + ': ' + p.stderr)
    return p.stdout


def shot(name):
    with open(os.path.join(OUT, name + '.png'), 'wb') as f:
        f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=30).stdout)


def note(k, v):
    print('::notice title=' + k + '::' + json.dumps(v, ensure_ascii=False)[:900], flush=True)
    R['steps'].append({k: v})


class Cdp:
    def __init__(self):
        self.ws = None
        self.n = 0
        self.events = []
        self.workers = []

    def _event(self, m):
        meth = m.get('method', '')
        if meth == 'Target.attachedToTarget':
            ti = m['params'].get('targetInfo', {})
            self.workers.append(ti.get('type', '') + ' ' + ti.get('url', '')[:100])
            sid = m['params'].get('sessionId')
            if sid:
                self.n += 1
                self.ws.send(json.dumps({'id': self.n, 'sessionId': sid, 'method': 'Network.enable', 'params': {}}))
                self.n += 1
                self.ws.send(json.dumps({'id': self.n, 'sessionId': sid, 'method': 'Runtime.runIfWaitingForDebugger', 'params': {}}))
        elif meth.startswith('Network.') and len(self.events) < 4000:
            self.events.append(m)

    def connect(self, want):
        for _ in range(60):
            socks = re.findall(r'@(webview_devtools_remote_\d+)', adb('shell', 'cat', '/proc/net/unix'))
            if socks:
                adb('forward', 'tcp:9222', 'localabstract:' + socks[-1])
                try:
                    pages = [p for p in requests.get('http://127.0.0.1:9222/json', timeout=5).json() if p.get('type') == 'page']
                    hit = [p for p in pages if want in p.get('url', '')] or pages
                    if hit:
                        if self.ws:
                            try: self.ws.close()
                            except Exception: pass
                        self.ws = websocket.create_connection(hit[0]['webSocketDebuggerUrl'], timeout=30, suppress_origin=True)
                        return hit[0]['url']
                except Exception as e:
                    R['notes'].append('cdp ' + str(e)[:200])
            time.sleep(2)
        raise RuntimeError('웹뷰 개발자 도구에 못 붙음')

    def call(self, method, **params):
        self.n += 1
        i = self.n
        self.ws.send(json.dumps({'id': i, 'method': method, 'params': params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get('id') == i and not m.get('sessionId'):
                return m
            if 'method' in m:
                self._event(m)

    def ev(self, expr, gesture=False, wait=True):
        m = self.call('Runtime.evaluate', expression=expr, returnByValue=True, awaitPromise=wait, userGesture=gesture, timeout=20000)
        r = m.get('result', {})
        if 'exceptionDetails' in r:
            return {'error': str(r['exceptionDetails'])[:300]}
        return r.get('result', {}).get('value')


SAMPLE = 'https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4'
PLAY = "(()=>{const v=document.querySelector('video');if(!v)return 'none';v.play().catch(()=>{});return 'called'})()"
PROBE = "({fbMedia:typeof window.fbMedia,bg:!!window[Symbol.for('fbbg')],hidden:document.hidden,yt:!!document[Symbol.for('fbyt')]})"


YTINFO = '''(()=>{const p=document.getElementById('movie_player');const d=Object.getOwnPropertyDescriptor(window,'ytInitialPlayerResponse');
const ipr=window.ytInitialPlayerResponse;let pr=null;try{pr=p&&p.getPlayerResponse&&p.getPlayerResponse()}catch(e){}
const sc=[...document.scripts].map(s=>s.text||'').find(t=>t.includes('ytInitialPlayerResponse'))||'';
const i=sc.indexOf('ytInitialPlayerResponse');
return {desc:d?Object.keys(d).join(','):null,ipr:!!ipr,iprKeys:ipr?Object.keys(ipr).filter(k=>/ad|stream|play/i.test(k)):null,
 script:i>=0?sc.slice(Math.max(0,i-60),i+60):null,prKeys:pr?Object.keys(pr).filter(k=>/ad|stream|play/i.test(k)):null,
 sabr:!!(pr&&pr.streamingData&&pr.streamingData.serverAbrStreamingUrl),vd:p&&p.getVideoData&&(()=>{const v=p.getVideoData();return {id:!!v.video_id,title:!!v.title}})(),
 res:performance.getEntriesByType('resource').filter(e=>/googlevideo|youtubei/.test(e.name)).slice(0,20).map(e=>e.initiatorType+' '+e.name.replace(/\?.*/,'').slice(0,70))}})()'''


def net_list(c):
    out = []
    for m in c.events:
        p = m.get('params', {})
        meth = m['method']
        if meth == 'Network.requestWillBeSent':
            rq = p.get('request', {})
            u = rq.get('url', '')
            if not re.search(r'youtubei|googlevideo|videoplayback', u):
                continue
            pd = rq.get('postData') or ''
            out.append(['req', m.get('sessionId', 'page')[:6], rq.get('method'), re.sub(r'\?.*', '', u)[:80], p.get('type'), p.get('initiator', {}).get('type'),
                        'params=' + (re.search(r'"params":"([^"]{0,20})', pd).group(1) if '"params"' in pd else '-'), len(pd), p.get('requestId')])
        elif meth == 'Network.responseReceived':
            u = p.get('response', {}).get('url', '')
            if re.search(r'youtubei|googlevideo', u):
                out.append(['res', p.get('requestId'), p.get('response', {}).get('status'), re.sub(r'\?.*', '', u)[:60]])
        elif meth == 'Network.loadingFailed':
            out.append(['fail', p.get('requestId'), p.get('errorText'), p.get('blockedReason')])
    return out[:300]


def net_summary(c):
    L = net_list(c)
    reqs = [x for x in L if x[0] == 'req']
    return {'workers': c.workers[-6:], 'reqs': len(reqs), 'fails': [x for x in L if x[0] == 'fail'][:8],
            'first': [' '.join(map(str, x[:8])) for x in reqs[:14]]}


def step(f):
    try:
        return f()
    except Exception as e:
        R['notes'].append(traceback.format_exc()[-600:])
        print('::warning title=단계 오류::' + str(e)[:300], flush=True)


MEDIA_STATE = '''(()=>{const v=[...document.querySelectorAll('video,audio')].sort((a,b)=>b.duration-a.duration)[0];
if(!v)return {none:true,url:location.href};return {ct:+v.currentTime.toFixed(2),paused:v.paused,rs:v.readyState,ns:v.networkState,err:v.error&&v.error.code,hidden:document.hidden,vis:document.visibilityState,url:location.href.slice(0,60)};})()'''


def media(c):
    try:
        return c.ev(MEDIA_STATE)
    except Exception as e:
        return {'error': str(e)[:200]}


def sysinfo():
    svc = adb('shell', 'dumpsys', 'activity', 'services', PKG + '/.MediaService')
    power = adb('shell', 'dumpsys', 'power')
    locks = [l.strip() for l in power.splitlines() if 'feather' in l.lower()]
    screen = re.findall(r'mWakefulness=(\w+)', power)
    procstate = re.findall(r'(proc=\S+ ' + PKG + r'.*|\*\w+\* .*' + PKG + '.*)', adb('shell', 'dumpsys', 'activity', 'processes', PKG))[:2]
    return {'service': 'ServiceRecord' in svc, 'locks': locks[:4], 'screen': screen[:1], 'proc': procstate}


def watch(c, label, secs):
    a = media(c)
    t0 = time.time()
    time.sleep(secs)
    b = media(c)
    adv = (b.get('ct', 0) - a.get('ct', 0)) if isinstance(a, dict) and isinstance(b, dict) and 'ct' in a and 'ct' in b else None
    note(label, {'before': a, 'after': b, 'advanced': adv, 'secs': round(time.time() - t0), 'sys': sysinfo()})
    return adv


def screen_on():
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    time.sleep(1)
    adb('shell', 'wm', 'dismiss-keyguard')
    adb('shell', 'input', 'keyevent', '82')
    time.sleep(1)


def serve():
    os.makedirs(MEDIA, exist_ok=True)
    subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-f', 'lavfi', '-i', 'sine=frequency=440:duration=300',
                    '-f', 'lavfi', '-i', 'testsrc=size=320x240:rate=15:duration=300', '-c:v', 'libvpx', '-b:v', '150k',
                    '-c:a', 'libvorbis', '-shortest', MEDIA + '/bg.webm'], check=True)
    with open(MEDIA + '/index.html', 'w') as f:
        f.write('<!doctype html><meta name=viewport content="width=device-width"><title>bgtest</title>'
                '<video id=v src="bg.webm" controls playsinline loop style="width:100%"></video>')
    h = functools.partial(http.server.SimpleHTTPRequestHandler, directory=MEDIA)
    socketserver.TCPServer.allow_reuse_address = True
    s = socketserver.ThreadingTCPServer(('0.0.0.0', 8000), h)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    adb('reverse', 'tcp:8000', 'tcp:8000', check=True)


def bg_cycle(c, tag):
    # 화면 끄기 → 소리가 이어지는지
    adb('shell', 'input', 'keyevent', 'KEYCODE_SLEEP')
    time.sleep(2)
    watch(c, tag + ' 화면 끔 25초', 25)
    shot(tag + '-off')
    screen_on()
    watch(c, tag + ' 화면 켬', 4)
    # 홈으로 나가기 → 이어지는지
    adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(2)
    watch(c, tag + ' 홈으로 20초', 20)
    adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity')
    time.sleep(3)


def main():
    os.makedirs(OUT, exist_ok=True)
    note('기기', {'sdk': adb('shell', 'getprop', 'ro.build.version.sdk').strip(),
                  'webview': re.findall(r'versionName=(\S+)', adb('shell', 'dumpsys', 'package', 'com.google.android.webview'))[:1]})
    adb('install', '-r', '-g', 'app/build/outputs/apk/debug/app-debug.apk', check=True, timeout=300)
    screen_on()
    adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000')
    # 앱은 http(평문)를 막으므로 공개 https 예제 영상(소리 있음)으로
    adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', 'https://example.com/', PKG)
    time.sleep(10)
    shot('01-start')
    c = Cdp()
    note('붙음', c.connect('example.com'))
    step(lambda: note('영상 넣기', c.ev("(()=>{const v=document.createElement('video');v.src='" + SAMPLE + "';v.controls=true;v.playsInline=true;v.style.width='100%';document.body.prepend(v);return 'ok'})()")))
    time.sleep(3)

    # 1) 일반 영상: 재생 → 화면 끔·홈
    step(lambda: note('재생 시작', c.ev(PLAY, gesture=True, wait=False)))
    time.sleep(4)
    step(lambda: note('페이지 준비', c.ev(PROBE)))
    step(lambda: watch(c, '일반 영상 재생 중', 4))
    step(lambda: bg_cycle(c, '일반'))

    # 2) 유튜브: 광고가 붙는 영상 시작 지연 + 화면 끔
    step(lambda: c.call('Network.enable'))
    step(lambda: c.call('Target.setAutoAttach', autoAttach=True, waitForDebuggerOnStart=False, flatten=True))
    for vid in ['1ApyQW68E24', 'aik6pR52iX4']:
        c.events.clear()
        c.call('Page.navigate', url='https://m.youtube.com/watch?v=' + vid)
        t0 = time.time()
        started = None
        tried = 0
        for _ in range(90):
            time.sleep(1)
            st = media(c)
            if isinstance(st, dict) and st.get('paused') and tried < 5:
                tried += 1
                try: c.ev(PLAY, gesture=True, wait=False)
                except Exception: pass
            if isinstance(st, dict) and st.get('ct', 0) > 0.5:
                started = round(time.time() - t0, 1)
                break
        info = c.ev("(()=>{const p=document.getElementById('movie_player');return {ad:!!(p&&p.className.includes('ad-showing')),err:(document.querySelector('.ytp-error')||{}).innerText||null,state:p&&p.getPlayerState&&p.getPlayerState()}})()")
        dump = c.ev("(()=>{try{const s=document[Symbol.for('fbyt')];return s&&s.dump?s.dump():'none'}catch(e){return 'err '+e}})()")
        note('유튜브 ' + vid + ' 시작까지', {'secs': started, 'info': info, 'media': media(c)})
        R['ytdump_' + vid] = dump
        shot('yt-' + vid)
        step(lambda: note('유튜브 페이지', c.ev(PROBE)))
        step(lambda: note('유튜브 재생 정보', c.ev(YTINFO)))
        step(lambda: note('유튜브 네트워크', net_summary(c)))
        R['net_' + vid] = net_list(c)
        if started:
            step(lambda: bg_cycle(c, '유튜브'))
            break


def summary():
    keep = {}
    for st in R['steps']:
        for k, v in st.items():
            if k.startswith(('일반', '유튜브', '페이지')):
                if isinstance(v, dict) and 'before' in v:
                    v = {'adv': v.get('advanced'), 'after': {x: v['after'].get(x) for x in ('ct', 'paused', 'rs', 'vis', 'err')} if isinstance(v.get('after'), dict) else v.get('after'), 'svc': v['sys'].get('service'), 'locks': len(v['sys'].get('locks', []))}
                keep[k] = v
    for k, v in R.items():
        if k.startswith('ytdump'):
            keep[k] = v.splitlines()[:25]
    print('::notice title=요약::' + json.dumps(keep, ensure_ascii=False)[:3800], flush=True)


try:
    main()
except Exception:
    R['error'] = traceback.format_exc()
    print('::warning title=검사 오류::' + R['error'].replace('\n', ' | ')[:900])
finally:
    try:
        summary()
    except Exception:
        pass
    try:
        R['logcat'] = adb('logcat', '-d', '-t', '400', timeout=30)[-30000:]
    except Exception:
        pass
    with open(os.path.join(OUT, 'result.json'), 'w') as f:
        json.dump(R, f, ensure_ascii=False, indent=1)
