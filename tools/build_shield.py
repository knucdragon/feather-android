#!/usr/bin/env python3
"""깃털 방패(안드로이드) 데이터 만들기 — PC판과 같은 필터 목록에서
앱 안 ShieldBuilder.kt(기기에서 목록 자동 갱신)와 똑같은 규칙·출력 형식 (단위 테스트로 맞춤)

묶음(그룹)마다 두 파일
- <묶음>.net.fbs : 요청 차단용 호스트 해시 표 (정렬된 64비트 FNV-1a, 앱에서 메모리 매핑)
- <묶음>.cosm.fbs: 사이트별 화면 숨김 선택자 (키 정렬, 이진 탐색)
묶음: ads(광고·추적) · annoy(쿠키 동의창·앱으로 보기 띠) · social(SNS 버튼) · strict(강력 차단, 기기에서만)
      bad(위험 사이트 경고: 피싱·악성 사이트, net만)
+ sl.js / sl.txt : 주요 사이트용 스크립트릿(uBO +js) 코드와 적용 사이트
+ <묶음>.links.txt: 링크 정리 규칙 ($removeparam 꼬리표 지우기 · $urlskip 중간 거쳐 가기 건너뛰기)

+ <묶음>.path.fbs: 호스트별 경로 규칙 (||host/경로 — 한국 사이트 광고는 대개 자기 도메인 경로에 있음, 예: 파워링크 틀)
+ <묶음>.proc.fbs: 사이트별 확장 숨김 (:has-text·:matches-css·:upward·{ remove: true; } 등 — 앱의 proc.js가 실행)

원칙: 사이트를 깨뜨리지 않는 쪽으로 보수적으로
- 호스트 단위 규칙(||host^)은 net 표, 호스트 뒤 경로가 붙은 규칙은 path 표 (자원 종류 조건은 무시, ~종류·리다이렉트 등은 건너뜀)
- $badfilter로 끈 규칙은 같은 묶음에서 뺌
- 예외 규칙(@@)에 나온 호스트는 그 범위(전체/특정 사이트)에서 차단하지 않음
- 화면 숨김은 사이트별 규칙 + 일반 규칙은 단순 선택자(#id·.class)만, 예외가 없는 것만

쓰는 법: python3 tools/build_shield.py <목록 폴더> <assets/shield 폴더> [scriptlets.json]
목록 파일 이름 = 목록 id + .txt (LISTS 참고)
"""
import json, os, re, struct, sys, time
from collections import defaultdict

FNV_OFF, FNV_PRIME, M64 = 0xcbf29ce484222325, 0x100000001b3, (1 << 64) - 1

# 묶음별 목록 — ShieldBuilder.kt LISTS와 같게
GROUPS = {
    'ads': ['ubo-filters', 'ubo-quick-fixes', 'ubo-unbreak', 'easylist', 'adguard-base', 'ko', 'ubo-privacy', 'easyprivacy', 'ubo-badware', 'pgl'],
    'annoy': ['ubo-cookies', 'ubo-annoyances', 'adguard-cookies', 'adguard-appbanners'],
    'social': ['adguard-social'],
    'strict': ['adguard-tracking', 'hagezi-pro-mini'],
    'bad': ['ubo-badware', 'hagezi-tif'],
}
TRUSTED = {'ubo-filters', 'ubo-quick-fixes', 'ubo-unbreak', 'ubo-privacy', 'ubo-badware', 'ubo-cookies', 'ubo-annoyances'}
GENERIC_FROM = {'ko', 'ubo-cookies', 'ubo-annoyances', 'adguard-cookies', 'adguard-appbanners', 'adguard-social'}
GENERIC_MAX = 6000
# 스크립트릿을 넣을 주요 사이트 (등록 도메인) — Scriptlets.kt SITES와 같게
SCRIPT_SITES = ['youtube.com', 'youtube-nocookie.com', 'youtubekids.com', 'naver.com', 'daum.net', 'kakao.com', 'tistory.com', 'namu.wiki',
                'dcinside.com', 'fmkorea.com', 'ruliweb.com', 'inven.co.kr', 'theqoo.net', 'clien.net', 'ppomppu.co.kr', 'instiz.net',
                'nate.com', 'zum.com', 'chosun.com', 'joongang.co.kr', 'donga.com', 'hani.co.kr', 'khan.co.kr', 'mk.co.kr', 'hankyung.com',
                'yna.co.kr', 'coupang.com', '11st.co.kr', 'gmarket.co.kr', 'twitch.tv', 'reddit.com', 'x.com', 'twitter.com', 'facebook.com',
                'instagram.com']

def h64(s: str) -> int:
    h = FNV_OFF
    for b in s.encode('utf-8'):
        h = ((h ^ b) * FNV_PRIME) & M64
    return h - (1 << 64) if h >= (1 << 63) else h  # 앱(Kotlin Long)과 같은 부호 있는 순서

HOST_RE = re.compile(r'^[a-z0-9.-]+$')
SIMPLE_SEL = re.compile(r'^[#.][A-Za-z0-9_-]+$')
OK_OPTS = {'third-party', '3p', 'important', 'all', 'doc', 'document'}
PROC = (':has-text(', ':upward(', ':xpath(', ':matches-css', ':min-text-length(', ':watch-attr(', ':remove(',
        ':style(', ':matches-path(', ':matches-attr(', ':matches-prop(', ':others(', ':remove-attr(', ':remove-class(',
        ':-abp-', ':contains(', ':if(', ':if-not(', ':matches-media(', ':shadow', ':nth-ancestor(', ':matches-css-')
PARAM_RE = re.compile(r'^[A-Za-z0-9_.\-\[\]]+$')
SKIP_PAT_RE = re.compile(r'^[A-Za-z0-9.\-_/*^?=&%~:]+$')
RP_OPTS = {'removeparam', 'domain', 'from', 'doc', 'document', 'important', '1p', 'first-party', '3p', 'third-party'}
SKIP_OPTS = {'urlskip', 'doc', 'document', 'important'}
SKIP_STEPS = {'-base64', '-safebase64', '-uricomponent', '+https'}
BAD_OPTS = {'doc', 'document', 'all', 'important'}
HIDE_ONLY = {'generichide', 'ghide', 'elemhide', 'ehide', 'specifichide', 'shide'}
# 경로 규칙(||host/경로): 자원 종류는 따지지 않음(웹뷰가 알려 주지 않음) — 종류를 빼는(~script) 규칙·리다이렉트 등은 건너뜀
TYPES = {'script', 'image', 'xhr', 'xmlhttprequest', 'stylesheet', 'css', 'subdocument', 'frame', 'media', 'font', 'object',
         'ping', 'other', 'websocket', 'fetch', 'beacon', 'all'}
P3 = {'third-party', '3p', '~first-party', '~1p'}
P1 = {'first-party', '1p', '~third-party', '~3p'}
HOST_PFX = re.compile(r'^[a-z0-9.-]+')
PATH_RE = re.compile(r"^[a-z0-9.\-_/*^?=&%~:;,+!@'()\[\]]+\|?$")
# 확장 숨김(절차형): 쓸 수 있는 것만 — 글자·계산된 스타일·위로·경로·글자 수·지우기 (+ 표준 :has/:not/:is)
PROC_ALIAS = ((':-abp-contains(', ':has-text('), (':contains(', ':has-text('), (':-abp-has(', ':has('))
PROC_BAD = (':xpath(', ':style(', ':remove-attr(', ':remove-class(', ':watch-attr(', ':matches-attr(', ':matches-prop(', ':others(',
            ':if(', ':if-not(', ':matches-media(', ':shadow', ':nth-ancestor(', ':-abp-properties(', ':-abp-')
PROC_OPS = (':has-text(', ':matches-css(', ':matches-css-before(', ':matches-css-after(', ':upward(', ':min-text-length(', ':matches-path(', ':remove(')
EXT_RE = re.compile(r'^([^#$@]*)#(@?)(\?|\$|\$\?)#(.+)$')
STYLE_RE = re.compile(r'^(.*?)\s*\{([^{}]*)\}\s*$')
DECL_RE = re.compile(r'^[a-z-]+\s*:\s*[^;{}\\<>@]+(;\s*[a-z-]+\s*:\s*[^;{}\\<>@]+)*$')

def good_host(h):
    return bool(h) and bool(HOST_RE.match(h)) and '.' in h and not h.startswith('.') and not h.endswith('.') and '..' not in h

def bkey(x):
    return x.encode('utf-8')

def path_rule(line):
    """'||host/경로$옵션' · '@@||…' → (host, '종류+깃발\t사이트\t경로') — 못 쓰면 None
    종류 b 차단 · a 예외 / 깃발 1 같은 사이트만 · 3 다른 사이트만 · i 예외보다 우선 / 사이트 '*' 또는 a.com|~b.com"""
    exc = line.startswith('@@')
    body = line[2:] if exc else line
    if not body.startswith('||'):
        return None
    d = body.find('$')
    pat, opts = (body[2:], '') if d < 0 else (body[2:d], body[d + 1:])
    low = pat.lower()
    m = HOST_PFX.match(low)
    if not m:
        return None
    host, rest = m.group(0), low[len(m.group(0)):]
    if not good_host(host) or not rest or rest[0] not in '/^' or len(rest) > 300 or not PATH_RE.match(rest):
        return None
    party, imp, doms = set(), False, None
    for o in opts.split(','):
        o = o.strip().lower()
        if not o:
            continue
        n, _, v = o.partition('=')
        if n in TYPES:
            continue
        if n in P3:
            party.add('3')
        elif n in P1:
            party.add('1')
        elif n == 'important':
            imp = True
        elif n in ('domain', 'from') and v:
            doms = v
        else:
            return None
    if len(party) > 1:
        return None
    # 호스트 전체(||host^) 차단에 종류 조건이 붙은 것은 넓히지 않음 (예전처럼 건너뜀)
    if not exc and rest in ('^', '^|') and opts.strip():
        names = {o.strip().lower().partition('=')[0] for o in opts.split(',') if o.strip()}
        if names & (TYPES - {'all'}):
            return None
    dl = '*'
    if doms is not None:
        ds = [x.strip() for x in doms.split('|') if x.strip()]
        if not ds or any(not good_host(x[1:] if x.startswith('~') else x) for x in ds):
            return None
        dl = '|'.join(sorted(set(ds), key=bkey))
    flags = ''.join(sorted(party)) + ('i' if imp and not exc else '')
    return host, ('a' if exc else 'b') + flags + '\t' + dl + '\t' + rest

def is_proc(sel):
    return any(p in sel for p in PROC_OPS)

def proc_line(sel, style=None):
    """확장 숨김 → 'h\t선택자'(숨김) · 'r\t선택자'(지우기) · 's\t선택자\t스타일' (못 쓰면 None, 단순 CSS 숨김은 'css')"""
    for a, b in PROC_ALIAS:
        sel = sel.replace(a, b)
    sel = sel.strip()
    if not sel or any(p in sel for p in PROC_BAD) or '\t' in sel or len(sel) > 500:
        return None
    kind = 'h'
    if style is not None:
        st = style.strip().rstrip(';').strip()
        if re.fullmatch(r'remove\s*:\s*true', st):
            kind = 'r'
        elif not re.fullmatch(r'display\s*:\s*none(\s*!\s*important)?', st):
            low = st.lower()
            if is_proc(sel) or ':remove(' in sel or not DECL_RE.match(st) or 'url(' in low or 'expression' in low or len(st) > 200:
                return None
            return 's\t' + sel + '\t' + st
    if sel.endswith(':remove()'):
        sel, kind = sel[:-9], 'r'
    if ':remove(' in sel or not sel:
        return None
    if kind == 'h' and not is_proc(sel):
        return 'css'
    return kind + '\t' + sel

def parse_net(line):
    """'||host^$opts' → (host, opts) 또는 None"""
    if not line.startswith('||'):
        return None
    body, _, opts = line[2:].partition('$')
    if body.endswith('^|'):
        body = body[:-1]
    if not body.endswith('^'):
        return None
    host = body[:-1].lower()
    if not good_host(host):
        return None
    return host, [o.strip().lower() for o in opts.split(',') if o.strip()] if opts else []

COSM_RE = re.compile(r'^([^#$@]*)#(@?)#([^#].*)$')

def split_args(s):
    """uBO ArglistParser와 같은 규칙 (PC js.rs split_args)"""
    out, n, i = [], len(s), 0
    if not s.strip():
        return out
    while True:
        while i < n and s[i].isspace():
            i += 1
        q = s[i] if i < n else None
        if q in ('"', "'", '`'):
            j, arg, closed = i + 1, [], False
            while j < n:
                if s[j] == '\\' and j + 1 < n and s[j + 1] == q:
                    arg.append(q); j += 2; continue
                if s[j] == q:
                    closed = True; break
                arg.append(s[j]); j += 1
            if closed:
                k = j + 1
                while k < n and s[k].isspace():
                    k += 1
                if k >= n:
                    out.append(''.join(arg)); return out
                if s[k] == ',':
                    out.append(''.join(arg)); i = k + 1; continue
        j, arg = i, []
        while j < n:
            if s[j] == '\\' and j + 1 < n and s[j + 1] == ',':
                arg.append(','); j += 2; continue
            if s[j] == ',':
                break
            arg.append(s[j]); j += 1
        out.append(''.join(arg).rstrip())
        if j >= n:
            return out
        i = j + 1

def script_site(d):
    """화면 숨김 도메인이 주요 사이트에 속하는지 ('youtube.*' 같은 이름도)"""
    if d.endswith('.*'):
        last = d[:-2].rsplit('.', 1)[-1]
        return any(s.split('.')[0] == last for s in SCRIPT_SITES)
    return any(d == s or d.endswith('.' + s) for s in SCRIPT_SITES)

class Group:
    def __init__(self, bad=False):
        self.block, self.block3p, self.allow, self.page_allow, self.allow_on = set(), set(), set(), set(), set()
        self.cosm, self.cosm_exc = defaultdict(set), defaultdict(set)
        self.generic, self.generic_exc = set(), set()
        self.links = set()  # 링크 정리 규칙 줄
        self.paths = defaultdict(set)  # 호스트 → 경로 규칙 줄
        self.bad_block, self.bad_block3p, self.bad_paths = set(), set(), set()  # $badfilter로 끈 규칙
        self.proc, self.proc_exc, self.proc_gexc = defaultdict(set), defaultdict(set), set()  # 확장 숨김
        self.bad = bad

    def link_rule(self, line):
        """$removeparam / $urlskip 규칙 → links 줄 (쓸 수 없는 것은 건너뜀)"""
        exc = line.startswith('@@')
        body = line[2:] if exc else line
        d = body.find('$')
        pat, opts = body[:d], [o.strip() for o in body[d + 1:].split(',') if o.strip()]
        names = {o.split('=')[0].lower() for o in opts}
        rp = [o for o in opts if o.lower().startswith('removeparam=')]
        if rp:
            val = rp[0][12:]
            if not PARAM_RE.match(val) or not names <= RP_OPTS:
                return
            host = ''
            if pat not in ('', '*'):
                if not pat.startswith('||'):
                    return
                host = pat[2:].lower()
                if host.endswith('^'):
                    host = host[:-1]
                if not good_host(host):
                    return
            dom = next((o.split('=', 1)[1] for o in opts if o.lower().startswith('domain=') or o.lower().startswith('from=')), None)
            targets = [host] if host else []
            if dom is not None:
                ds = [x.strip().lower() for x in dom.split('|') if x.strip()]
                if host or not ds or any(x.startswith('~') for x in ds):
                    return
                targets = [x for x in ds if good_host(x)]
                if not targets:
                    return
            p = val.lower()
            if exc:
                for t in targets or ['*']:
                    self.links.add('x\t' + t + '\t' + p)
            elif not targets:
                self.links.add('p\t' + p)
            else:
                for t in targets:
                    self.links.add('s\t' + t + '\t' + p)
            return
        if 'removeparam' in names:
            # 값 없는 예외(@@||host^$removeparam) = 그 사이트에서는 꼬리표를 지우지 않음
            if exc and pat.startswith('||') and names <= RP_OPTS:
                host = pat[2:].lower()
                if host.endswith('^'):
                    host = host[:-1]
                if good_host(host):
                    self.links.add('x\t' + host + '\t*')
            return
        us = [o for o in opts if o.lower().startswith('urlskip=')]
        if not us or exc or not names <= SKIP_OPTS or not pat.startswith('||'):
            return
        steps = us[0][8:].split()
        if not steps or not steps[0].startswith('?') or not PARAM_RE.match(steps[0][1:]) or any(x not in SKIP_STEPS for x in steps[1:]):
            return
        p = pat[2:]
        m = re.match(r'^[a-z0-9.-]+', p)
        if not SKIP_PAT_RE.match(p) or not m or not good_host(m.group(0)):
            return
        self.links.add('u\t' + p + '\t' + ' '.join(steps))

    def badfilter(self, line):
        """'규칙$badfilter' = 다른 목록의 같은 규칙을 끔 (같은 묶음 안에서)"""
        body, _, opts = line.partition('$')
        rest = [o for o in opts.split(',') if o.strip() and o.strip().lower() != 'badfilter']
        if len(rest) + 1 != len([o for o in opts.split(',') if o.strip()]):
            return
        orig = body + ('$' + ','.join(rest) if rest else '')
        if not orig.startswith('@@'):
            r = parse_net(orig)
            if r is not None:
                names = {o.split('=')[0] for o in r[1]}
                if names <= OK_OPTS:
                    (self.bad_block3p if names & {'third-party', '3p'} else self.bad_block).add(r[0])
                    return
        pr = path_rule(orig)
        if pr is not None:
            self.bad_paths.add(pr)

    def proc_rule(self, doms, exc, pl):
        ds = [d.strip().lower() for d in doms.split(',') if d.strip()]
        if any(d.startswith('~') for d in ds):
            return
        if not ds:
            if exc:
                self.proc_gexc.add(pl)
            return  # 모든 사이트용 확장 숨김은 쓰지 않음 (느려질 수 있음)
        for d in ds:
            if d.endswith('.*'):
                if not good_host(d[:-2] + '.x') and not re.match(r'^[a-z0-9-]+$', d[:-2]):
                    continue
            elif not good_host(d):
                continue
            (self.proc_exc if exc else self.proc)[d].add(pl)

    def feed(self, lid, raw, sl):
        line = raw.strip()
        if not line or line.startswith('!') or (line.startswith('[') and line.endswith(']')):
            return
        if self.bad:
            # 위험 사이트: 본 문서까지 막는 호스트 규칙만 (조건이 붙은 것은 건너뜀)
            exc = line.startswith('@@')
            r = parse_net(line[2:] if exc else line)
            if r is None:
                return
            host, opts = r
            if not {o.split('=')[0] for o in opts} <= BAD_OPTS:
                return
            (self.allow if exc else self.block).add(host)
            return
        d = line.find('$')
        if d >= 0 and ('removeparam' in line[d:] or 'urlskip=' in line[d:]):
            self.link_rule(line)
            return
        if lid == 'pgl' and (line.startswith('127.0.0.1 ') or line.startswith('0.0.0.0 ')):
            p = line.split()
            if len(p) > 1 and good_host(p[1].lower()):
                self.block.add(p[1].lower())
            return
        if d >= 0 and 'badfilter' in line[d:].lower():
            self.badfilter(line)
            return
        m = EXT_RE.match(line) if not line.startswith('||') and not line.startswith('@@') else None
        if m:
            doms, exc, mark, rest = m.group(1), m.group(2), m.group(3), m.group(4)
            if mark == '?':
                # ABP·AdGuard 확장 숨김 → 같은 ## 규칙으로
                for a, b in PROC_ALIAS:
                    rest = rest.replace(a, b)
                line = doms + '#' + exc + '#' + rest
            else:
                sm = STYLE_RE.match(rest)
                if not sm:
                    return
                pl = proc_line(sm.group(1), sm.group(2))
                if pl is None:
                    return
                if pl == 'css':
                    line = doms + '#' + exc + '#' + sm.group(1).strip()
                else:
                    self.proc_rule(doms, bool(exc), pl)
                    return
        m = COSM_RE.match(line)
        if m and not line.startswith('||') and not line.startswith('@@'):
            doms, exc, sel = m.group(1), m.group(2), m.group(3).strip()
            ds = [d.strip().lower() for d in doms.split(',') if d.strip()]
            if sel.startswith('+js(') and sel.endswith(')'):
                if sl is not None:
                    sl.add(lid, ds, bool(exc), sel[4:-1])
                return
            if sel.startswith('+js') or sel.startswith('^') or sel.startswith('%'):
                return
            if any(p in sel for p in PROC):
                pl = proc_line(sel)
                if pl is not None and pl != 'css':
                    self.proc_rule(doms, bool(exc), pl)
                return
            if '{' in sel or '}' in sel or len(sel) > 400:
                return
            if any(d.startswith('~') for d in ds):
                return
            if not ds:
                if exc:
                    self.generic_exc.add(sel)
                elif lid in GENERIC_FROM:
                    self.generic.add(sel)
                return
            for d in ds:
                if d.endswith('.*'):
                    if not good_host(d[:-2] + '.x') and not re.match(r'^[a-z0-9-]+$', d[:-2]):
                        continue
                elif not good_host(d):
                    continue
                (self.cosm_exc if exc else self.cosm)[d].add(sel)
                if exc:
                    self.generic_exc.add(sel)
            return
        if '#' in line and ('#$#' in line or '#?#' in line or '#@$#' in line or '#@?#' in line):
            return
        if line.startswith('@@'):
            pr = path_rule(line)
            if pr is not None:
                self.paths[pr[0]].add(pr[1])
            r = parse_net(line[2:]) if line[2:].startswith('||') else None
            exact = r is not None
            if r is None:
                m2 = re.match(r'^@@\|\|([a-z0-9.-]+)[/^:?]', line.lower())
                if not m2 or not good_host(m2.group(1)):
                    return
                host, opts = m2.group(1), [o.strip() for o in line.lower().partition('$')[2].split(',') if o.strip()]
            else:
                host, opts = r
            names = {o.split('=')[0] for o in opts}
            if names and names <= HIDE_ONLY:
                return  # 화면 숨김만 끄는 예외
            dom = next((o.split('=', 1)[1] for o in opts if o.startswith('domain=') or o.startswith('from=')), None)
            if names & {'document', 'doc', 'all'} and not dom:
                if exact:
                    self.page_allow.add(host)  # 그 사이트 전체에서 차단 끔
                return  # 특정 주소만 여는 예외는 호스트 전체로 넓히지 않음
            if dom:
                for d in dom.split('|'):
                    d = d.strip()
                    if d and not d.startswith('~') and good_host(d):
                        self.allow_on.add(host + '|' + d)
            else:
                self.allow.add(host)
            return
        r = parse_net(line)
        names = {o.split('=')[0] for o in r[1]} if r is not None else set()
        if r is None or not names <= OK_OPTS:
            pr = path_rule(line)
            if pr is not None:
                self.paths[pr[0]].add(pr[1])
            return
        host, opts = r
        if names & {'third-party', '3p'}:
            self.block3p.add(host)
        else:
            self.block.add(host)

    def write(self, out, name):
        self.block -= self.bad_block
        self.block3p -= self.bad_block3p
        for h, ln in self.bad_paths:
            self.paths.get(h, set()).discard(ln)
        block3p = self.block3p - self.block
        generic = sorted(s for s in self.generic - self.generic_exc if SIMPLE_SEL.match(s))[:GENERIC_MAX]
        cosm = {}
        for d, sels in self.cosm.items():
            v = sels - self.cosm_exc.get(d, set())
            if v:
                cosm[d] = v
        if generic:
            cosm['*'] = set(generic)

        def arr(s):
            return sorted({h64(x) for x in s})
        secs = [arr(self.block), arr(block3p), arr(self.allow), arr(self.allow_on), arr(self.page_allow)]
        with open(f'{out}/{name}.net.fbs', 'wb') as f:
            f.write(b'FBS1')
            f.write(struct.pack('<5I', *[len(a) for a in secs]))
            for a in secs:
                f.write(struct.pack(f'<{len(a)}q', *a))
        keys = sorted(cosm, key=lambda k: k.encode('utf-8'))
        if not self.bad:
            write_fbc(f'{out}/{name}.cosm.fbs', cosm)
            write_fbc(f'{out}/{name}.path.fbs', self.paths)
            proc = {}
            for d, ls in self.proc.items():
                v = ls - self.proc_exc.get(d, set()) - self.proc_gexc
                if v:
                    proc[d] = v
            write_fbc(f'{out}/{name}.proc.fbs', proc)
        if self.links:
            with open(f'{out}/{name}.links.txt', 'w', encoding='utf-8', newline='\n') as f:
                f.write('\n'.join(sorted(self.links, key=lambda x: x.encode('utf-8'))) + '\n')
        np = sum(len(v) for v in self.paths.values())
        return f'{name}: 경로 규칙 {np}(호스트 {len(self.paths)}) · 확장 숨김 사이트 {len(self.proc)} · 링크 규칙 {len(self.links)} · 차단 {len(secs[0])} · 제3자만 {len(secs[1])} · 예외 {len(secs[2])}/{len(secs[3])}/{len(secs[4])} · 숨김 사이트 {len(keys)} · 일반 {len(generic)}'

def write_fbc(path, d):
    """키(정렬) → 줄 묶음 표 (FBC1: 앱에서 메모리 매핑해 이진 탐색)"""
    keys = sorted((k for k in d if d[k]), key=bkey)
    blobs = [k.encode('utf-8') + b'\0' + '\n'.join(sorted(d[k], key=bkey)).encode('utf-8') for k in keys]
    head = 8 + 4 * (len(blobs) + 1)
    offs, pos = [], head
    for b in blobs:
        offs.append(pos)
        pos += len(b)
    offs.append(pos)
    with open(path, 'wb') as f:
        f.write(b'FBC1')
        f.write(struct.pack('<I', len(blobs)))
        f.write(struct.pack(f'<{len(offs)}I', *offs))
        for b in blobs:
            f.write(b)

RUNNER = r"""let hn=location.hostname;
if(!hn&&location.ancestorOrigins&&location.ancestorOrigins.length){try{hn=new URL(location.ancestorOrigins[0]).hostname;}catch(e){}}
if(!hn)return;
const ks=[];for(let h=hn;;){ks.push(h);const p=h.indexOf('.');if(p<0)break;h=h.slice(p+1);}
const es=[];for(const k of ks){let x=k;for(;;){const p=x.lastIndexOf('.');if(p<0)break;x=x.slice(0,p);es.push(x+'.*');}}
const all=ks.concat(es);
for(const k of all){const e=X[k];if(e)for(const c of e)G.x.add(c==='*'?'*':JSON.stringify(c));}
if(G.x.has('*'))return;
for(const k of all){const a=T[k];if(!a)continue;for(const c of a){const nm=N[c[0]];const ar=c.slice(1);const key=JSON.stringify([nm].concat(ar));
if(G.d.has(key)||G.x.has(key))continue;G.d.add(key);try{F[c[0]](...ar);}catch(e){}}}"""

def jdump(v):
    return json.dumps(v, ensure_ascii=False, separators=(',', ':'))

class Scriptlets:
    """+js 규칙 모아 주요 사이트용 코드 만들기 (PC js.rs page_code와 같은 실행기)"""
    def __init__(self, db):
        self.entries = db.get('entries', {})
        self.aliases = db.get('aliases', {})
        self.calls = defaultdict(list)   # 도메인 → [[이름, 인자...]]
        self.excs = defaultdict(list)    # 도메인 → [[이름, 인자...]] 또는 [] (전부 끔)

    def resolve(self, tok):
        n = tok.strip()
        if not n.endswith('.js'):
            n += '.js'
        n = self.aliases.get(n, n)
        return n if n in self.entries and self.entries[n].get('fn') else None

    def add(self, lid, ds, exc, inner):
        if not ds or any(d.startswith('~') for d in ds):
            return
        ds = [d for d in ds if script_site(d)]
        if not ds:
            return
        args = split_args(inner)
        if not args:
            if exc:
                for d in ds:
                    if [] not in self.excs[d]:
                        self.excs[d].append([])
            return
        name = self.resolve(args[0])
        if name is None:
            return
        if self.entries[name].get('trusted') and lid not in TRUSTED and not exc:
            return
        call = [name] + args[1:]
        for d in ds:
            tgt = self.excs[d] if exc else self.calls[d]
            if call not in tgt:
                tgt.append(call)

    def code(self):
        hosts = sorted(h for h, c in self.calls.items() if c)
        if not hosts:
            return None
        names, index, t, x = [], {}, {}, {}
        for h in hosts:
            arr = []
            for c in self.calls[h]:
                if c[0] not in index:
                    index[c[0]] = len(names)
                    names.append(c[0])
                arr.append([index[c[0]]] + c[1:])
            t[h] = arr
        for h in sorted(self.excs):
            if self.excs[h]:
                x[h] = ['*' if not e else e for e in self.excs[h]]
        # 필요한 함수 + 딸린 함수 (이름순)
        seen, out, todo = set(), [], list(names)
        while todo:
            n = todo.pop()
            e = self.entries.get(n)
            if not e or e['fn'] in seen:
                continue
            seen.add(e['fn'])
            out.append((e['fn'], e['code']))
            todo.extend(e.get('deps', []))
        out.sort()
        funcs = '\n\n'.join(c for _, c in out)
        fns = ','.join(self.entries[n]['fn'] for n in names)
        return ("(function(){'use strict';\nconst G={d:new Set(),x:new Set()};\nconst scriptletGlobals={warOrigin:''};\n" + funcs +
                "\nconst F=[" + fns + "];const N=" + jdump(names) + ";\nconst T=" + jdump(t) + ";\nconst X=" + jdump(x) + ";\n" + RUNNER + "\n})();\n")

def main(lists_dir, out, scriptlets=None):
    os.makedirs(out, exist_ok=True)
    sl = Scriptlets(json.load(open(scriptlets, encoding='utf-8'))) if scriptlets else None
    only = os.environ.get('FB_GROUPS', 'ads,annoy,bad').split(',')  # APK에는 기본으로 켜진 묶음만
    for g, ids in GROUPS.items():
        if g not in only:
            continue
        present = [i for i in ids if os.path.isfile(f'{lists_dir}/{i}.txt')]
        if not present:
            continue
        grp = Group(bad=g == 'bad')
        for lid in present:
            with open(f'{lists_dir}/{lid}.txt', encoding='utf-8', errors='replace') as f:
                for raw in f:
                    grp.feed(lid, raw, sl if g == 'ads' else None)
        print(grp.write(out, g))
    with open(f'{out}/stamp', 'w') as f:
        f.write(str(int(time.time() * 1000)))  # 앱: 기기에서 만든 표가 이보다 새것이면 그것을 씀
    if sl is not None:
        code = sl.code() or ''
        with open(f'{out}/sl.js', 'w', encoding='utf-8') as f:
            f.write(code)
        print(f'스크립트릿 {len(code) // 1024}KB · 사이트 {len([h for h in sl.calls if sl.calls[h]])}')

if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None)
