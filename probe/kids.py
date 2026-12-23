#!/usr/bin/env python3
"""깃털뮤직 키즈 모드 자료 찾기 (배포 안 함): 멜론·지니·FLO·벅스의 동요(키즈) 차트 주소, 유튜브 뮤직 동요 재생목록"""
import json, os, re, sys, html, time
import requests
OUT = sys.argv[1]
os.makedirs(OUT + "/kids", exist_ok=True)
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
H = {"User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9"}
lines = []
def log(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); lines.append(s)
def get(name, url, headers=None):
    h = dict(H); h.update(headers or {})
    try:
        r = requests.get(url, headers=h, timeout=20)
        txt = r.content.decode(r.encoding or "utf-8", errors="replace")
        log(f"- {name}: {r.status_code} {len(r.content)}B ← {url}")
        open(f"{OUT}/kids/{name}.txt", "w", encoding="utf-8").write(txt[:400000])
        return r.status_code, txt
    except Exception as e:
        log(f"- {name}: ERROR {e!r} ← {url}"); return 0, ""
def strip(s): return html.unescape(re.sub(r"<[^>]+>", "", s or "")).strip()
def ctx(txt, word, n=3, w=220):
    out = []
    for m in re.finditer(word, txt):
        out.append(txt[max(0, m.start()-w):m.end()+w].replace("\n", " "))
        if len(out) >= n: break
    return out

log("## 멜론")
_, t = get("melon_day", "https://www.melon.com/chart/day/index.htm", {"Referer": "https://www.melon.com/"})
for c in ctx(t, "classCd", 6, 160): log("  ", c)
for c in ctx(t, "동요|어린이|키즈|태교", 6): log("  ~", c)
_, g = get("melon_genre", "https://www.melon.com/genre/song_list.htm?gnrCode=GN0100", {"Referer": "https://www.melon.com/"})
codes = sorted(set(re.findall(r"(GN\d{4})", g)))
log("  장르 코드:", codes)
for c in ctx(g, "동요|어린이|키즈|태교", 6): log("  ~", c)
for code in ["GN2200", "GN2300", "GN2400", "GN2100", "GN2000"]:
    _, x = get(f"melon_{code}", f"https://www.melon.com/genre/song_list.htm?gnrCode={code}", {"Referer": "https://www.melon.com/"})
    title = re.search(r"<title>([^<]*)</title>", x)
    rows = re.findall(r'class="ellipsis rank01"[\s\S]*?<a[^>]*>([^<]+)</a>', x)
    log(f"   {code} {title.group(1).strip() if title else ''} → {len(rows)}곡 {[strip(r) for r in rows[:6]]}")
    for code2 in ["GN2201", "GN2202", "GN2203"] if code == "GN2200" else []:
        pass

log("## 지니")
_, t = get("genie_genre", "https://www.genie.co.kr/chart/genre")
for c in ctx(t, "동요|어린이|키즈|태교", 8): log("  ~", c)
gcodes = sorted(set(re.findall(r"genrecode=([A-Z]\d{4})", t)))
log("  genrecode:", gcodes)

log("## FLO")
for cid in list(range(1, 40)):
    try:
        r = requests.get(f"https://www.music-flo.com/api/meta/v1/chart/track/{cid}?size=5", headers=H, timeout=15)
        d = r.json().get("data") or {}
        tl = d.get("trackList") or []
        log(f"  {cid}: {r.status_code} name={d.get('name')!r} {d.get('basedOnUpdate')!r} {[x.get('name') for x in tl[:3]]}")
    except Exception as e:
        log(f"  {cid}: ERROR {e!r}")
_, t = get("flo_charts", "https://www.music-flo.com/api/display/v1/browser/chart/list")
_, t2 = get("flo_charts2", "https://www.music-flo.com/api/meta/v1/chart/list")

log("## 벅스")
_, t = get("bugs_genre", "https://music.bugs.co.kr/genre/home")
for c in ctx(t, "동요|키즈|kids", 6): log("  ~", c)
for u in ["https://music.bugs.co.kr/genre/chart/kids/kidssong/total/day", "https://music.bugs.co.kr/genre/chart/etc/kids/total/day"]:
    get("bugs_" + u.split("/")[-4], u)

log("## 유튜브 뮤직")
try:
    from ytmusicapi import YTMusic
    yt = YTMusic(language="ko", location="KR")
    for q in ["인기 동요", "동요 모음", "핑크퐁 동요", "베베핀", "뽀로로 동요", "어린이 동요 차트", "신나는 동요", "자장가 동요"]:
        try:
            res = yt.search(q, filter="playlists", limit=8)
            log(f"  [{q}]")
            for p in res[:8]:
                log(f"    {p.get('browseId')} | {p.get('title')} | {p.get('author')} | {p.get('itemCount')}")
        except Exception as e:
            log(f"  [{q}] ERROR {e!r}")
    try:
        cats = yt.get_mood_categories()
        for k, v in cats.items():
            log(f"  분위기·장르 {k}: {[x['title'] for x in v]}")
            for x in v:
                if re.search("어린이|키즈|동요|Kids|가족", x["title"]):
                    pl = yt.get_mood_playlists(x["params"])
                    log(f"    → {x['title']}: {[(p.get('playlistId'), p.get('title')) for p in pl[:12]]}")
    except Exception as e:
        log("  moods ERROR", repr(e))
    for q in ["아기상어", "곰 세 마리", "상어가족"]:
        res = yt.search(q, filter="songs", limit=5)
        log(f"  곡 [{q}]: {[(s.get('title'), [a['name'] for a in s.get('artists') or []], s.get('duration')) for s in res[:5]]}")
except Exception as e:
    log("ytm ERROR", repr(e))
open(OUT + "/kids.md", "w").write("\n".join(lines) + "\n")
