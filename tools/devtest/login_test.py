# 로그인 화면 비정상 종료 검사 (CI: .github/workflows/logintest.yml) — 에뮬레이터에서 실제 깃털 앱으로
# 1) 패스키: 로그인 페이지가 부르는 패스키(WebAuthn) 호출에도 앱이 살아 있는지
# 2) 실제 로그인 화면: 열고 아이디·비밀번호 칸에 글자 입력 (제출하지 않음)
# 3) 팝업 로그인: 팝업을 연 뒤 다른 앱에 다녀오기(뒤로 감 + 메모리 정리 신호) → 팝업에서 로그인 결과를 여는 탭에 돌려줌
# 4) 렌더러 강제 종료: 웹 엔진 렌더러를 죽여도 앱이 살아 있는지
# 5) 오류 기록: 앱을 강제로 오류 내고 다시 켜면 기록이 남는지
# 결과: devtest-out/result.json (+ 화면 사진) — LABEL 환경값으로 기준판·수정판 구분
import functools, http.server, json, os, re, socketserver, subprocess, threading, time, traceback
import requests, websocket

OUT = os.path.abspath('devtest-out')
WEB = '/tmp/lt'
PKG = 'com.featherx.browser'
LABEL = os.environ.get('LABEL', 'run')
R = {'label': LABEL, 'steps': [], 'notes': []}


def adb(*a, check=False, timeout=60):
    p = subprocess.run(['adb', *a], capture_output=True, text=True, timeout=timeout)
    if check and p.returncode:
        raise RuntimeError(' '.join(a) + ': ' + p.stderr)
    return p.stdout


def shot(name):
    try:
        with open(os.path.join(OUT, name + '.png'), 'wb') as f:
            f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=30).stdout)
    except Exception:
        pass


def note(k, v):
    print('::notice title=' + LABEL + ' ' + k + '::' + json.dumps(v, ensure_ascii=False)[:900], flush=True)
    R['steps'].append({k: v})


def pid():
    return adb('shell', 'pidof', PKG).strip()


def crashes():
    """앱 오류 기록 (오류 버퍼) — 지난 확인 뒤 새로 생긴 것"""
    out = adb('logcat', '-d', '-b', 'crash', timeout=30)
    adb('logcat', '-c', '-b', 'crash')
    keep = [l for l in out.splitlines() if PKG in l or 'FATAL' in l or 'Exception' in l or '\tat ' in l or 'Caused by' in l]
    return keep[:60]


def alive_check(label, pid0):
    p = pid()
    c = crashes()
    ok = bool(p) and (not pid0 or p == pid0) and not any('FATAL' in l for l in c)
    note(label, {'ok': ok, 'pid': p, 'pid0': pid0, 'crash': c[:30]})
    return ok


class Cdp:
    def __init__(self):
        self.ws = None
        self.n = 0

    def pages(self):
        for _ in range(30):
            socks = re.findall(r'@(webview_devtools_remote_\d+)', adb('shell', 'cat', '/proc/net/unix'))
            if socks:
                adb('forward', '--remove-all')
                adb('forward', 'tcp:9222', 'localabstract:' + socks[-1])
                try:
                    return [p for p in requests.get('http://127.0.0.1:9222/json', timeout=5).json() if p.get('type') == 'page']
                except Exception as e:
                    R['notes'].append('cdp ' + str(e)[:200])
            time.sleep(2)
        return []

    def connect(self, want):
        for _ in range(20):
            hit = [p for p in self.pages() if want in p.get('url', '')]
            if hit:
                if self.ws:
                    try: self.ws.close()
                    except Exception: pass
                self.ws = websocket.create_connection(hit[0]['webSocketDebuggerUrl'], timeout=30, suppress_origin=True)
                return hit[0]['url']
            time.sleep(2)
        raise RuntimeError('페이지에 못 붙음: ' + want)

    def call(self, method, **params):
        self.n += 1
        i = self.n
        self.ws.send(json.dumps({'id': i, 'method': method, 'params': params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get('id') == i:
                return m

    def ev(self, expr, gesture=False, wait=True):
        m = self.call('Runtime.evaluate', expression=expr, returnByValue=True, awaitPromise=wait, userGesture=gesture, timeout=20000)
        r = m.get('result', {})
        if 'exceptionDetails' in r:
            return {'error': str(r['exceptionDetails'])[:300]}
        return r.get('result', {}).get('value')


def step(name, f):
    try:
        return f()
    except Exception as e:
        R['notes'].append(name + ': ' + traceback.format_exc()[-700:])
        print('::warning title=' + LABEL + ' 단계 오류 ' + name + '::' + str(e)[:300], flush=True)


def screen_on():
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    time.sleep(1)
    adb('shell', 'wm', 'dismiss-keyguard')
    adb('shell', 'input', 'keyevent', '82')
    time.sleep(1)


def open_url(url, wait=8):
    adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', url, PKG, timeout=90)
    time.sleep(wait)


def webview_box():
    """화면에서 웹뷰 자리 (uiautomator) — 페이지 좌표를 화면 좌표로 바꿀 때"""
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml', timeout=60)
    xml = adb('shell', 'cat', '/sdcard/ui.xml')
    boxes = [tuple(map(int, b)) for b in re.findall(r'class="android\.webkit\.WebView"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)]
    boxes += [tuple(map(int, b)) for b in re.findall(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*class="android\.webkit\.WebView"', xml)]
    boxes.sort(key=lambda b: (b[2] - b[0]) * (b[3] - b[1]), reverse=True)
    return boxes[0] if boxes else None


FIELDS = '''(()=>{const vis=e=>{const r=e.getBoundingClientRect();return r.width>20&&r.height>10&&r.top>=0&&r.top<innerHeight&&getComputedStyle(e).visibility!=='hidden'};
const ins=[...document.querySelectorAll('input')].filter(vis);
const id=ins.find(e=>/^(text|email|tel)$/i.test(e.type||'text'));const pw=ins.find(e=>e.type==='password');
const c=e=>{if(!e)return null;const r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2]};
return {dpr:devicePixelRatio,iw:innerWidth,id:c(id),pw:c(pw),n:ins.length,title:document.title.slice(0,40)}})()'''


def tap_css(box, dpr, pt):
    x = int(box[0] + pt[0] * dpr)
    y = int(box[1] + pt[1] * dpr)
    adb('shell', 'input', 'tap', str(x), str(y))


def login_page(c, url, host):
    p0 = pid()
    open_url(url, 10)
    if not pid():
        return alive_check('로그인 화면 ' + host + ' 열기', p0)
    shot('login-' + host)
    f = None
    try:
        c.connect(host)
        f = c.ev(FIELDS)
    except Exception as e:
        R['notes'].append(host + ' cdp ' + str(e)[:200])
    box = webview_box()
    typed = []
    if isinstance(f, dict) and box:
        for key, text in (('id', 'feathertest'), ('pw', 'Pw12345test')):
            if f.get(key):
                tap_css(box, f['dpr'], f[key])
                time.sleep(2)
                adb('shell', 'input', 'text', text)
                time.sleep(2)
                typed.append(key)
                if not pid():
                    break
        if 'mInputShown=true' in adb('shell', 'dumpsys', 'input_method'):
            adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')  # 자판만 닫기 (페이지 뒤로 가기가 되지 않게)
            time.sleep(2)
    shot('login-' + host + '-typed')
    ok = alive_check('로그인 화면 ' + host, p0)
    R['steps'][-1]['로그인 화면 ' + host].update({'fields': f, 'typed': typed})
    return ok


PASSKEY = '''<!doctype html><meta name=viewport content="width=device-width"><title>passkey</title>
<input id=u autocomplete="username webauthn" placeholder="아이디"><button id=b onclick="modal()">패스키</button><pre id=o></pre>
<script>
window.__r={};const log=(k,v)=>{window.__r[k]=v;o.textContent=JSON.stringify(window.__r,null,1)};
const pk={challenge:new Uint8Array(32),rpId:location.hostname,allowCredentials:[],timeout:20000,userVerification:'preferred'};
log('has',typeof PublicKeyCredential);
if(window.PublicKeyCredential&&PublicKeyCredential.isConditionalMediationAvailable)PublicKeyCredential.isConditionalMediationAvailable().then(v=>log('cond',v),e=>log('condErr',String(e)));
if(navigator.credentials)navigator.credentials.get({mediation:'conditional',publicKey:pk}).then(v=>log('getCond','ok'),e=>log('getCondErr',e.name+' '+e.message));
function modal(){navigator.credentials.get({publicKey:pk}).then(v=>log('get','ok'),e=>log('getErr',e.name+' '+e.message));
 navigator.credentials.create({publicKey:{challenge:new Uint8Array(32),rp:{name:'t',id:location.hostname},user:{id:new Uint8Array(8),name:'t',displayName:'t'},pubKeyCredParams:[{type:'public-key',alg:-7}],timeout:20000}}).then(v=>log('create','ok'),e=>log('createErr',e.name+' '+e.message));}
</script>'''

OPENER = '''<!doctype html><meta name=viewport content="width=device-width"><title>opener</title>
<button id=b style="font-size:28px;width:90%;height:120px;margin:40px 5%" onclick="window.__w=window.open('/popup.html','login','width=420,height=640')">로그인 팝업</button>
<p id=s>기다리는 중</p>
<script>window.__born=Date.now();addEventListener('message',e=>{window.__got=e.data;document.getElementById('s').textContent='받음 '+e.data;document.title='GOT '+e.data})</script>'''

POPUP = '''<!doctype html><meta name=viewport content="width=device-width"><title>popup</title>
<form onsubmit="return false"><input id=u autocomplete=username placeholder=아이디><input id=p type=password autocomplete=current-password placeholder=비밀번호></form>
<script>function done(){const has=!!window.opener;try{window.opener&&window.opener.postMessage('ok','*')}catch(e){};setTimeout(()=>window.close(),300);return has}</script>'''


def serve():
    os.makedirs(WEB, exist_ok=True)
    for n, t in (('passkey.html', PASSKEY), ('opener.html', OPENER), ('popup.html', POPUP)):
        with open(os.path.join(WEB, n), 'w') as f:
            f.write(t)
    h = functools.partial(http.server.SimpleHTTPRequestHandler, directory=WEB)
    socketserver.TCPServer.allow_reuse_address = True
    s = socketserver.ThreadingTCPServer(('0.0.0.0', 8000), h)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    adb('reverse', 'tcp:8000', 'tcp:8000', check=True)


def t_passkey(c):
    p0 = pid()
    open_url('http://localhost:8000/passkey.html', 6)
    c.connect('passkey.html')
    alive_check('패스키 조건부 호출(페이지 열 때)', p0)
    c.ev("modal()", gesture=True, wait=False)
    time.sleep(8)
    shot('passkey-modal')
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')  # 뜬 창이 있으면 닫기
    time.sleep(3)
    ok = alive_check('패스키 호출(버튼)', p0)
    try:
        c.connect('passkey.html')
        note('패스키 결과', c.ev('window.__r'))
    except Exception as e:
        note('패스키 결과', {'error': str(e)[:200]})
    return ok


def t_popup(c):
    p0 = pid()
    open_url('http://localhost:8000/opener.html', 6)
    c.connect('opener.html')
    born = c.ev('window.__born')
    # 사용자가 누른 것과 같은 조건(사용자 동작)으로 버튼 누름 — 화면 좌표에 기대지 않음
    c.ev("document.getElementById('b').click()", gesture=True)
    time.sleep(5)
    shot('popup-open')
    pages = [p.get('url', '') for p in c.pages()]
    note('팝업 열림', {'pages': pages})
    # 인증번호 보러 다른 앱에 다녀오기: 홈 → 메모리 정리 신호 → 다시 깃털
    adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(3)
    for lvl in ('HIDDEN', 'BACKGROUND'):
        adb('shell', 'am', 'send-trim-memory', PKG, lvl)
        time.sleep(2)
    time.sleep(3)
    adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity')
    time.sleep(5)
    c.connect('popup.html')
    has = c.ev('done()', gesture=True)
    time.sleep(4)
    shot('popup-done')
    got = None
    born2 = None
    try:
        c.connect('opener.html')
        got = c.ev('window.__got||null')
        born2 = c.ev('window.__born')
    except Exception as e:
        R['notes'].append('opener ' + str(e)[:200])
    ok = alive_check('팝업 로그인 뒤 앱', p0)
    res = {'openerAliveInPopup': has, 'openerGot': got, 'openerReloaded': born2 != born}
    note('팝업 로그인 결과 전달', dict(res, ok=(got == 'ok' and born2 == born)))
    return ok


def t_renderer_kill():
    p0 = pid()
    adb('root')
    time.sleep(4)
    ps = adb('shell', 'ps', '-A', '-o', 'PID,NAME')
    rs = [l.split()[0] for l in ps.splitlines() if 'sandboxed_process' in l]
    for r in rs:
        adb('shell', 'kill', '-9', r)
    time.sleep(6)
    shot('renderer-killed')
    ok = alive_check('렌더러 강제 종료 ' + str(len(rs)) + '개', p0)
    return ok


def t_crash_record():
    gone = None
    if LABEL != 'rec':  # rec: 패스키 단계에서 이미 실제로 꺼짐 — 그 기록을 확인
        p0 = pid()
        adb('root')
        time.sleep(3)
        adb('shell', 'kill', '-6', p0)  # 네이티브 오류(SIGABRT) 흉내 — 안드로이드 종료 사유 기록 경로
        time.sleep(5)
        gone = pid() != p0
    crashes()
    adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity')
    time.sleep(8)
    shot('crash-relaunch')
    rep = adb('shell', 'run-as', PKG, 'cat', 'files/crash-report.txt')
    want = 'CREDENTIAL_MANAGER_SET_ORIGIN' if LABEL == 'rec' else '네이티브'
    note('오류 기록', {'killed': gone, 'report': rep[:1500] if rep else None, 'ok': '깃털 오류 기록' in rep and want in rep})


def main():
    os.makedirs(OUT, exist_ok=True)
    note('기기', {'sdk': adb('shell', 'getprop', 'ro.build.version.sdk').strip(),
                  'webview': re.findall(r'versionName=(\S+)', adb('shell', 'dumpsys', 'package', 'com.google.android.webview'))[:1]})
    adb('install', '-r', '-g', 'app/build/outputs/apk/debug/app-debug.apk', check=True, timeout=300)
    screen_on()
    adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000')
    adb('logcat', '-c', '-b', 'all')
    serve()
    open_url('http://localhost:8000/opener.html', 10)
    c = Cdp()
    step('패스키', lambda: t_passkey(c))
    for url, host in (
        ('https://nid.naver.com/nidlogin.login', 'nid.naver.com'),
        ('https://accounts.kakao.com/login/?continue=https%3A%2F%2Faccounts.kakao.com%2Fweblogin%2Faccount', 'accounts.kakao.com'),
        ('https://github.com/login', 'github.com'),
        ('https://login.live.com/', 'login.live.com'),
        ('https://www.instagram.com/accounts/login/', 'instagram.com'),
        ('https://x.com/i/flow/login', 'x.com'),
        ('https://login.coupang.com/login/login.pang', 'coupang.com'),
    ):
        step('로그인 ' + host, lambda u=url, h=host: login_page(c, u, h))
        if not pid():
            adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity')
            time.sleep(6)
    step('팝업 로그인', lambda: t_popup(c))
    step('렌더러 종료', t_renderer_kill)
    step('오류 기록', t_crash_record)


def summary():
    keep = {}
    for st in R['steps']:
        for k, v in st.items():
            if isinstance(v, dict) and 'ok' in v:
                keep[k] = v['ok']
    R['summary'] = keep
    print('::notice title=' + LABEL + ' 요약::' + json.dumps(keep, ensure_ascii=False)[:3800], flush=True)


try:
    main()
except Exception:
    R['error'] = traceback.format_exc()
    print('::warning title=' + LABEL + ' 검사 오류::' + R['error'].replace('\n', ' | ')[:900])
finally:
    try:
        summary()
    except Exception:
        pass
    try:
        R['exitinfo'] = adb('shell', 'dumpsys', 'activity', 'exit-info', PKG, timeout=30)[:8000]
        R['logcat'] = adb('logcat', '-d', '-t', '600', timeout=30)[-40000:]
    except Exception:
        pass
    with open(os.path.join(OUT, 'result.json'), 'w') as f:
        json.dump(R, f, ensure_ascii=False, indent=1)
