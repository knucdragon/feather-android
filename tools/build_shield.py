#!/usr/bin/env python3
"""깃털 방패(안드로이드) 데이터 만들기 — PC판과 같은 필터 목록에서
- net.fbs : 요청 차단용 호스트 해시 표 (정렬된 64비트 FNV-1a, 앱에서 메모리 매핑으로 바로 씀)
- cosm.fbs: 사이트별 화면 숨김 선택자 (키 정렬, 이진 탐색)

원칙: 사이트를 깨뜨리지 않는 쪽으로 보수적으로
- 호스트 단위 규칙(||host^)만 씀 · 경로·자원 종류·$domain 조건이 붙은 차단 규칙은 건너뜀
- 예외 규칙(@@)에 나온 호스트는 그 범위(전체/특정 사이트)에서 차단하지 않음
- 화면 숨김은 사이트별 규칙만 (+ 한국 목록의 일반 규칙 일부) · uBO 전용 확장 문법은 건너뜀

쓰는 법: python3 tools/build_shield.py <lists.zip> <assets/shield 폴더>
"""
import re, struct, sys, zipfile
from collections import defaultdict

FNV_OFF, FNV_PRIME, M64 = 0xcbf29ce484222325, 0x100000001b3, (1 << 64) - 1

def h64(s: str) -> int:
    h = FNV_OFF
    for b in s.encode('utf-8'):
        h = ((h ^ b) * FNV_PRIME) & M64
    return h - (1 << 64) if h >= (1 << 63) else h  # 앱(Kotlin Long)과 같은 부호 있는 순서

HOST_RE = re.compile(r'^[a-z0-9.-]+$')
OK_OPTS = {'third-party', '3p', 'important', 'all', 'doc', 'document'}
PROC = (':has-text(', ':upward(', ':xpath(', ':matches-css', ':min-text-length(', ':watch-attr(', ':remove(',
        ':style(', ':matches-path(', ':matches-attr(', ':matches-prop(', ':others(', ':remove-attr(', ':remove-class(',
        ':-abp-', ':contains(', ':if(', ':if-not(', ':matches-media(', ':shadow', ':nth-ancestor(', ':matches-css-')

def good_host(h):
    return bool(h) and HOST_RE.match(h) and '.' in h and not h.startswith('.') and not h.endswith('.') and '..' not in h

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

def main(zpath, out):
    block, block3p, allow, page_allow = set(), set(), set(), set()
    allow_on = set()  # 'host|사이트'
    cosm = defaultdict(set)
    cosm_exc = defaultdict(set)
    generic_ko, generic_exc = set(), set()
    with zipfile.ZipFile(zpath) as z:
        for name in z.namelist():
            for raw in z.read(name).decode('utf-8', 'replace').splitlines():
                line = raw.strip()
                if not line or line.startswith('!') or (line.startswith('[') and line.endswith(']')):
                    continue
                if name == 'pgl.txt' and (line.startswith('127.0.0.1 ') or line.startswith('0.0.0.0 ')):
                    h = line.split()[1].lower()
                    if good_host(h):
                        block.add(h)
                    continue
                # 화면 숨김
                m = re.match(r'^([^#$@]*)#(@?)#([^#].*)$', line)
                if m and not line.startswith('||') and not line.startswith('@@'):
                    doms, exc, sel = m.group(1), m.group(2), m.group(3).strip()
                    if sel.startswith('+js') or sel.startswith('^') or sel.startswith('%') or any(p in sel for p in PROC):
                        continue
                    if '{' in sel or '}' in sel or len(sel) > 400:
                        continue
                    ds = [d.strip().lower() for d in doms.split(',') if d.strip()]
                    if any(d.startswith('~') for d in ds):
                        continue
                    if not ds:
                        (generic_exc if exc else (generic_ko if name == 'ko.txt' else set())).add(sel)
                        continue
                    for d in ds:
                        if d.endswith('.*'):
                            if not good_host(d[:-2] + '.x') and not re.match(r'^[a-z0-9-]+$', d[:-2]):
                                continue
                        elif not good_host(d):
                            continue
                        (cosm_exc if exc else cosm)[d].add(sel)
                        if exc:
                            generic_exc.add(sel)
                    continue
                if '#' in line and ('#$#' in line or '#?#' in line or '#@$#' in line or '#@?#' in line):
                    continue
                # 예외
                if line.startswith('@@'):
                    r = parse_net(line[2:]) if line[2:].startswith('||') else None
                    exact = r is not None
                    if r is None:
                        m2 = re.match(r'^@@\|\|([a-z0-9.-]+)[/^:?]', line.lower())
                        if not m2 or not good_host(m2.group(1)):
                            continue
                        host, opts = m2.group(1), [o.strip() for o in line.lower().partition('$')[2].split(',') if o.strip()]
                    else:
                        host, opts = r
                    names = {o.split('=')[0] for o in opts}
                    if names and names <= {'generichide', 'ghide', 'elemhide', 'ehide', 'specifichide', 'shide'}:
                        continue  # 화면 숨김만 끄는 예외
                    dom = next((o.split('=', 1)[1] for o in opts if o.startswith('domain=') or o.startswith('from=')), None)
                    if names & {'document', 'doc', 'all'} and not dom:
                        if exact:
                            page_allow.add(host)  # 그 사이트 전체에서 차단 끔
                        continue  # 특정 주소만 여는 예외는 호스트 전체로 넓히지 않음
                    if dom:
                        for d in dom.split('|'):
                            d = d.strip()
                            if d and not d.startswith('~') and good_host(d):
                                allow_on.add(host + '|' + d)
                    else:
                        allow.add(host)
                    continue
                r = parse_net(line)
                if r is None:
                    continue
                host, opts = r
                names = {o.split('=')[0] for o in opts}
                if not names <= OK_OPTS:
                    continue
                if names & {'third-party', '3p'}:
                    block3p.add(host)
                else:
                    block.add(host)
    block3p -= block
    print('예외 때문에 덜 막는 차단 호스트', len(allow & (block | block3p)))
    # 일반 숨김: 한국 목록에서 예외가 한 번도 없는 단순 선택자만 (모든 사이트에 붙으므로 적게)
    generic = sorted(s for s in generic_ko - generic_exc if re.match(r'^[#.][A-Za-z0-9_-]+$', s))
    for d, sels in cosm_exc.items():
        cosm[d] -= sels
    cosm = {d: v for d, v in cosm.items() if v}
    if generic:
        cosm['*'] = set(generic)

    def arr(s):
        return sorted({h64(x) for x in s})
    secs = [arr(block), arr(block3p), arr(allow), arr(allow_on), arr(page_allow)]
    with open(f'{out}/net.fbs', 'wb') as f:
        f.write(b'FBS1')
        f.write(struct.pack('<5I', *[len(a) for a in secs]))
        for a in secs:
            f.write(struct.pack(f'<{len(a)}q', *a))
    keys = sorted(cosm, key=lambda k: k.encode('utf-8'))
    blobs = [k.encode('utf-8') + b'\0' + '\n'.join(sorted(cosm[k])).encode('utf-8') for k in keys]
    head = 8 + 4 * (len(blobs) + 1)
    offs, pos = [], head
    for b in blobs:
        offs.append(pos)
        pos += len(b)
    offs.append(pos)
    with open(f'{out}/cosm.fbs', 'wb') as f:
        f.write(b'FBC1')
        f.write(struct.pack('<I', len(blobs)))
        f.write(struct.pack(f'<{len(offs)}I', *offs))
        for b in blobs:
            f.write(b)
    print(f'차단 {len(secs[0])} · 제3자만 {len(secs[1])} · 예외 {len(secs[2])} · 사이트별 예외 {len(secs[3])} · 페이지 예외 {len(secs[4])}')
    print(f'화면 숨김 사이트 {len(keys)} · 일반 {len(generic)} · net {pos and 0}', end='')
    import os
    print(f' · 파일 net {os.path.getsize(out + "/net.fbs") // 1024}KB cosm {os.path.getsize(out + "/cosm.fbs") // 1024}KB')

if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
