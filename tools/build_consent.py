#!/usr/bin/env python3
"""쿠키 동의창 자동 거절 데이터 만들기 — DuckDuckGo autoconsent(MPL-2.0)에서

앱은 페이지마다 작은 감지기(detect.js)만 넣고, 동의창이 보일 때만 본체(ac.js)와 규칙을 넣음
- ac.js        : autoconsent 본체(dist/autoconsent.esm.js 그대로) + 앱과 주고받는 연결부
- detect.js    : 동의창 감지기 (일반 규칙의 감지 선택자를 한데 모음)
- gstrings.json: 일반 규칙이 쓰는 문자열 (규칙 압축 형식 s 앞부분)
- strings.json : 모든 문자열 (특정 사이트 규칙이 맞을 때)
- grules.txt   : 일반 규칙 (쉼표로 이은 JSON)
- specific.txt : 특정 사이트 규칙 — 줄마다 "키(쉼표)\\t주소 패턴\\t규칙 JSON" (키 = 패턴에서 뽑은 도메인, 없으면 *)

쓰는 법: python3 tools/build_consent.py <autoconsent 패키지 폴더> <assets/consent 폴더>
"""
import json, os, re, sys

# 코드로 된 규칙(dynamicCMPs)의 감지 선택자 — 일반 규칙 감지 목록에 더함
CODE_SELECTORS = [
    '#onetrust-banner-sdk', '#onetrust-consent-sdk', '#CybotCookiebotDialog', '#CybotCookiebotDialogBodyUnderlay',
    'div[id^="sp_message_container_"]', '.message-overlay', '#truste-consent-track', '#truste-consent-content', '.truste_overlay',
    '#cmpbox', '#cmpbox2', '#_evidon_banner', '#_evidon-banner', '.klaro .cookie-notice', '.klaro .cookie-modal', '.unic .unic-box',
    '.unic .unic-bar', 'tiktok-cookie-banner', 'div > div > div[class*="ConsentBanner"]',
]

SEL_RE = re.compile(r'\\\.')


def js_str(s):
    return json.dumps(s, ensure_ascii=False)


def detect_selectors(rules, strings):
    """일반 규칙 감지 단계에서 '있으면 보이는' 선택자 하나씩"""
    out = []

    def first(steps):
        for st in steps:
            for k in ('e', 'v'):
                if k in st and isinstance(strings[st[k]], str):
                    return strings[st[k]]
            if 'exists' in st or 'visible' in st:
                v = st.get('exists', st.get('visible'))
                if isinstance(v, list) and v and isinstance(v[0], str):
                    return v[0]
                if isinstance(v, str):
                    return v
            if 'any' in st:
                r = first(st['any'])
                if r:
                    return r
        return None

    for r in rules:
        s = first(r[6])
        if s:
            out.append(s)
    seen, uniq = set(), []
    for s in out + CODE_SELECTORS:
        if s not in seen:
            seen.add(s)
            uniq.append(s)
    return uniq


def keys_of(pattern):
    """주소 패턴에서 도메인 뽑기 ('^https?://(www\\.)?a\\.com/' → a.com) — 못 뽑으면 '*'"""
    keys = []
    for alt in pattern.split('|'):
        m = re.search(r'://(?:\([^)]*\)[?*]?)*((?:[a-z0-9-]+\\\.)+[a-z0-9-]+)', alt)
        if not m:
            return ['*']
        keys.append(SEL_RE.sub('.', m.group(1)))
    return sorted(set(keys)) or ['*']


def main(pkg, out):
    os.makedirs(out, exist_ok=True)
    d = json.load(open(f'{pkg}/rules/compact-rules.json', encoding='utf-8'))
    ix, s, r = d['index'], d['s'], d['r']
    assert d['v'] == 1
    g = r[ix['genericRuleRange'][0]:ix['genericRuleRange'][1]]
    sp = r[ix['specificRuleRange'][0]:ix['specificRuleRange'][1]]
    dump = lambda x: json.dumps(x, ensure_ascii=False, separators=(',', ':'))
    open(f'{out}/gstrings.json', 'w', encoding='utf-8').write(dump(s[:ix['genericStringEnd']]))
    open(f'{out}/strings.json', 'w', encoding='utf-8').write(dump(s))
    open(f'{out}/grules.txt', 'w', encoding='utf-8').write(','.join(dump(x) for x in g))
    lines = []
    for x in sp:
        if x[4] == 1:  # 틀(iframe) 안에서만 도는 규칙은 건너뜀 (앱은 주 프레임만)
            continue
        pat = x[3] or ''
        lines.append(','.join(keys_of(pat) if pat else ['*']) + '\t' + pat + '\t' + dump(x))
    open(f'{out}/specific.txt', 'w', encoding='utf-8').write('\n'.join(lines) + '\n')

    sels = detect_selectors(g, s)
    det = open(os.path.join(os.path.dirname(__file__), 'consent_detect.js'), encoding='utf-8').read()
    open(f'{out}/detect.js', 'w', encoding='utf-8').write(det.replace('/*SELECTORS*/[]', dump(sels)))

    esm = open(f'{pkg}/dist/autoconsent.esm.js', encoding='utf-8').read()
    m = re.search(r'\nexport \{[^}]*\};?\s*$', esm)
    assert m, 'esm export 줄을 찾지 못함'
    body = esm[:m.start()]
    assert 'AutoConsent = class' in body
    glue = open(os.path.join(os.path.dirname(__file__), 'consent_glue.js'), encoding='utf-8').read()
    ver = json.load(open(f'{pkg}/package.json', encoding='utf-8'))['version']
    open(f'{out}/ac.js', 'w', encoding='utf-8').write(
        f'/* @duckduckgo/autoconsent {ver} — MPL-2.0 (https://github.com/duckduckgo/autoconsent) */\n'
        '(function(){if(window.__fbAcOn)return;window.__fbAcOn=1;\n' + body + '\n' + glue + '\n})();\n')
    print(f'autoconsent {ver}: 일반 {len(g)} · 특정 {len(lines)} · 감지 선택자 {len(sels)}')


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
