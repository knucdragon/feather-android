"""멜론 '방금 그곡' 찾기 — 누리집·모바일 페이지와 스크립트에서 방송 선곡 주소를 뽑아 불러 봄"""
import os, re, sys, datetime, requests
from urllib.parse import urljoin
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
PC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
MO = "Mozilla/5.0 (Linux; Android 15; SM-S938N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
log = [f"at {datetime.datetime.now().isoformat()}"]
KEY = re.compile(r"(방금\s*그\s*곡|onair|on_air|airsong|broadcast|justsong|nowsong|radio|tvmusic|방송)", re.I)
def get(u, ua):
    try:
        r = requests.get(u, headers={"User-Agent": ua, "Accept-Language": "ko", "Referer": "https://www.melon.com/"}, timeout=15)
        return r.status_code, r.text, r.url
    except Exception as e:
        return -1, str(e)[:150], u
seen = set()
def page(name, u, ua):
    c, t, f = get(u, ua)
    title = re.search(r"<title>(.*?)</title>", t, re.S)
    log.append(f"== {name} {c} {len(t)} {u} -> {f} [{title.group(1).strip()[:80] if title else ''}]")
    if c != 200: return
    open(os.path.join(out, f"p_{name}.html"), "w", encoding="utf-8").write(t)
    got = set()
    for m in KEY.finditer(t):
        got.add(re.sub(r"\s+", " ", t[max(0, m.start()-90):m.end()+110]))
        if len(got) > 14: break
    log.extend("   " + g for g in got)
    for s in re.findall(r"""<script[^>]+src=["']([^"']+)["']""", t, re.I)[:30]:
        ju = urljoin(f, s)
        if ju in seen or "melon" not in ju and "kakao" not in ju and "daum" not in ju: continue
        seen.add(ju)
        c2, js, _ = get(ju, ua)
        for x in sorted(set(re.findall(r"""["'`]([^"'`\s]{3,160})["'`]""", js))):
            if re.search(r"(onair|airsong|broadcast|nowsong|justsong|radio)", x, re.I) and "/" in x:
                log.append(f"   js {ju.rsplit('/',1)[-1][:40]}: {x}")
for n, u, ua in [
    ("pc_home", "https://www.melon.com/index.htm", PC),
    ("mo_home", "https://m2.melon.com/index.htm", MO),
    ("mo_app", "https://m2.melon.com/m6/index.htm", MO),
    ("pc_onair", "https://www.melon.com/onair/index.htm", PC),
    ("pc_onairsong", "https://www.melon.com/onairsong/index.htm", PC),
    ("pc_broadcast", "https://www.melon.com/broadcast/index.htm", PC),
    ("pc_tvradio", "https://www.melon.com/genre/song_list.htm?gnrCode=GN1500", PC),
    ("daum_song", "https://music.daum.net/onair/songlist", PC),
    ("daum_onair", "https://music.daum.net/onair/timeline", PC),
    ("daum_m", "https://m.music.daum.net/onair", MO),
    ("kakao_onair", "https://onair.kakao.com/", MO),
    ("daum_search", "https://search.daum.net/search?w=tot&q=%EB%B0%A9%EA%B8%88%EA%B7%B8%EA%B3%A1", PC),
    ("daum_search_kbs", "https://search.daum.net/search?w=tot&q=KBS+%EC%BF%A8FM+%EC%84%A0%EA%B3%A1%ED%91%9C", PC),
    ("daum_msearch", "https://m.search.daum.net/search?w=tot&q=%EB%B0%A9%EA%B8%88%EA%B7%B8%EA%B3%A1", MO),
    ("robots_pc", "https://www.melon.com/robots.txt", PC),
    ("robots_m", "https://m2.melon.com/robots.txt", MO),
]:
    page(n, u, ua)
open(os.path.join(out, "melon_scan.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
