"""라디오 '지금 나오는 곡' 정보 찾기 — 방송사 웹 플레이어 HTML·JS에서 선곡 관련 주소를 뽑고, 후보 주소를 직접 불러 봄"""
import os, re, sys, json, datetime, requests
from urllib.parse import urljoin, urlparse

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15; SM-S938N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
S = requests.Session(); S.headers.update({"User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9"})
log = [f"at {datetime.datetime.now().isoformat()}"]

PAGES = {
    "mbc": ["https://mini.imbc.com/", "https://mini.imbc.com/webapp/index.html", "https://mini.imbc.com/v2/index.html"],
    "sbs": ["https://www.sbs.co.kr/radio/gorealra.html", "https://gorealra.sbs.co.kr/", "https://play.sbs.co.kr/onair/pc/index.html?div=pc_onair",
            "https://www.sbs.co.kr/radio/live.html"],
    "kbs": ["https://onair.kbs.co.kr/index.html?sname=onair&stype=live&ch_code=25", "https://kong.kbs.co.kr/", "https://kong.kbs.co.kr/onair",
            "https://radio.kbs.co.kr/"],
    "cbs": ["https://www.cbs.co.kr/radio/", "https://rainbow.cbs.co.kr/", "https://www.cbs.co.kr/onair/radio"],
    "ebs": ["https://www.ebs.co.kr/radio/home", "https://home.ebs.co.kr/bandi/index"],
}
KEY = re.compile(r"(song|music|select|playlist|nowplay|now_play|onair|track|선곡|artist|singer)", re.I)
URLRE = re.compile(r"""["'`]((?:https?:)?//[^"'`\s]{6,200}|/[A-Za-z0-9_\-./]{3,120}(?:\?[^"'`\s]{0,80})?)["'`]""")


def get(u, n=None):
    try:
        r = S.get(u, timeout=20)
        return r.status_code, r.text, r.url
    except Exception as e:
        return -1, str(e), u


hits = {}
for prov, pages in PAGES.items():
    found = set(); js_seen = set()
    for p in pages:
        code, html, final = get(p)
        log.append(f"{prov} page {code} {len(html)} {p} -> {final}")
        if code != 200:
            continue
        open(os.path.join(out, f"page_{prov}_{abs(hash(p)) % 10000}.html"), "w", encoding="utf-8").write(html)
        srcs = re.findall(r"""<script[^>]+src=["']([^"']+)["']""", html, re.I)
        for m in URLRE.findall(html):
            if KEY.search(m):
                found.add(("html", m))
        for s in srcs:
            ju = urljoin(final, s)
            host = urlparse(ju).netloc
            if any(x in host for x in ("google", "facebook", "kakao", "naver", "doubleclick", "criteo", "jquery", "cloudflare", "gstatic")):
                continue
            if ju in js_seen or len(js_seen) > 25:
                continue
            js_seen.add(ju)
            c2, js, _ = get(ju)
            log.append(f"  js {c2} {len(js)} {ju}")
            if c2 != 200:
                continue
            for m in URLRE.findall(js):
                if KEY.search(m):
                    found.add((ju.rsplit('/', 1)[-1][:40], m))
            # 키워드 주변 문맥도 조금
            for mm in re.finditer(r"(?i)(song|selec|nowplay|music)[A-Za-z_]{0,20}\s*[:=(]", js):
                a = max(0, mm.start() - 120); b = min(len(js), mm.end() + 160)
                found.add(("ctx:" + ju.rsplit('/', 1)[-1][:30], js[a:b].replace("\n", " ")))
                if len([f for f in found if f[0].startswith("ctx")]) > 120:
                    break
    hits[prov] = sorted(found)
    with open(os.path.join(out, f"hits_{prov}.txt"), "w", encoding="utf-8") as f:
        for src, m in sorted(found):
            f.write(f"{src}\t{m}\n")
    log.append(f"{prov} 후보 {len(found)}개")

# 짐작 주소 직접 (있으면 원문 저장)
GUESS = {
    "mbc_somitem_fm4u": "https://miniapi.imbc.com/music/somitem?rtype=json&channel=fm4u",
    "mbc_somitem_sfm": "https://miniapi.imbc.com/music/somitem?rtype=json&channel=sfm",
    "mbc_musiclist": "https://miniapi.imbc.com/Music/MusicList?channel=FM4U",
    "mbc_nowsong": "https://miniapi.imbc.com/Music/NowSong?channel=FM4U",
    "mbc_aod": "https://miniapi.imbc.com/aod/onairsong?channel=FM4U",
    "sbs_onair_power": "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/onair/power",
    "sbs_music_power": "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/music/power",
    "sbs_song_power": "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/song/power",
    "kbs_song": "https://static.api.kbs.co.kr/mediafactory/v1/song/onair_now?channel_code=25",
    "kbs_music": "https://static.api.kbs.co.kr/mediafactory/v1/music/onair_now?channel_code=25",
    "kbs_select": "https://static.api.kbs.co.kr/mediafactory/v1/schedule/onair_now?local_station_code=00&channel_code=25&with_song=Y",
}
for k, u in GUESS.items():
    code, body, _ = get(u)
    log.append(f"guess {k} {code} {len(body)} {body[:160]!r}")
    if code == 200 and len(body) > 20:
        open(os.path.join(out, f"guess_{k}.txt"), "w", encoding="utf-8").write(body)

open(os.path.join(out, "song_scan.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
