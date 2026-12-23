#!/usr/bin/env python3
"""키즈 모드 2: 멜론 일간 '어린이/태교' 차트·지니 '동요/태교' 장르 차트 줄 모양·날짜, 유튜브 뮤직 공식 동요 재생목록 곡"""
import json, os, re, sys, html
import requests
OUT = sys.argv[1]; os.makedirs(OUT + "/kids", exist_ok=True)
H = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36", "Accept-Language": "ko-KR,ko;q=0.9"}
L = []
def log(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); L.append(s)
def strip(s): return html.unescape(re.sub(r"<[^>]+>", "", s or "")).replace("\xa0", " ").strip()
def get(name, url, ref=None):
    h = dict(H)
    if ref: h["Referer"] = ref
    r = requests.get(url, headers=h, timeout=20)
    t = r.content.decode(r.encoding or "utf-8", errors="replace")
    open(f"{OUT}/kids/{name}.txt", "w", encoding="utf-8").write(t[:500000])
    log(f"- {name}: {r.status_code} {len(r.content)}B ← {url}")
    return t

log("## 멜론 일간 어린이/태교 (chart/day?classCd=GN2200)")
for nm, u in [("melon_day_kids", "https://www.melon.com/chart/day/index.htm?classCd=GN2200"), ("melon_week_kids", "https://www.melon.com/chart/week/index.htm?classCd=GN2200")]:
    t = get(nm, u, "https://www.melon.com/")
    rows = []
    for r in re.split(r'<tr class="lst', t)[1:]:
        b = r.split("</tr>")[0]
        m = re.search(r'<span class="rank\s*">\s*(\d+)', b)
        ti = re.search(r'class="ellipsis rank01"[\s\S]*?<a[^>]*>([^<]+)</a>', b)
        a = re.search(r'class="ellipsis rank02"[\s\S]*?<a[^>]*>([^<]+)</a>', b)
        sid = re.search(r'data-song-no="(\d+)"', b)
        img = re.search(r'<img[^>]+src="([^"]+)"', b)
        if m and ti: rows.append((int(m.group(1)), strip(ti.group(1)), strip(a.group(1)) if a else "", sid.group(1) if sid else "", (img.group(1) if img else "")[:90]))
    log(f"  {nm}: {len(rows)}곡")
    for x in rows[:8]: log("   ", x)
    for x in rows[-3:]: log("   …", x)
    for k in ["year", "hour", "date", "calendar_prid", "basedate", "기준"]:
        for m in list(re.finditer(k, t))[:2]:
            log(f"   [{k}]", strip(t[max(0, m.start()-150):m.end()+200]).replace("\n", " ")[:260])

log("## 지니 동요/태교 장르 (chart/genre?ditc=D&genrecode=M0900)")
for pg in (1, 2):
    t = get(f"genie_kids_{pg}", f"https://www.genie.co.kr/chart/genre?ditc=D&genrecode=M0900&pg={pg}", "https://www.genie.co.kr/")
    rows = []
    for r in t.split('<tr class="list"')[1:]:
        b = r.split("</tr>")[0]
        n = re.search(r'class="number">\s*(\d+)', b)
        ti = re.search(r'class="title ellipsis"[^>]*>([\s\S]*?)</a>', b)
        a = re.search(r'class="artist ellipsis"[^>]*>([\s\S]*?)</a>', b)
        sid = re.search(r'songid="(\d+)"', b)
        rows.append((n.group(1) if n else "", strip(ti.group(1)) if ti else "", strip(a.group(1)) if a else "", sid.group(1) if sid else ""))
    log(f"  pg{pg}: {len(rows)}곡")
    for x in rows[:6]: log("   ", x)
    for x in rows[-2:]: log("   …", x)
    m = re.search(r"ymd=(\d{8})", t); log("   ymd:", m.group(1) if m else None)
    for m in list(re.finditer(r'class="(?:day|date|time)[^"]*"[^>]*>[^<]*', t))[:4]: log("   날짜?", strip(m.group(0))[:120])

log("## 유튜브 뮤직 공식 동요 재생목록")
from ytmusicapi import YTMusic
yt = YTMusic(language="ko", location="KR")
for pid in ["PLkYOuGXx_JGeDe61cuGXTTiF8405yfVvA", "PLawdY97HdndT1Qh8BEl_5jfKN2JWR6_PP", "PLCyW8sI2chNAeecB9scZnku-vZMilO55o", "PLhzBuObIigYONsGdEJVF75Zb94oIAYQig", "PLhzBuObIigYMlI3MbO78XG2C_6wUqgPSX", "PLCyW8sI2chNBj7ocXI65oMn9BU0m1vrjU", "PLCyW8sI2chNDT17kb-rX-l2GGyu-F8Wz0", "PLYQJaYq1SjygxeWIGJVs-GdlhkBP6uHCB", "PLawdY97HdndQVBmRVvuQU1mGgmRefS-rN", "PLCyW8sI2chNASRsK6KllTZlqCJ0W2dM2E", "PLhzBuObIigYPhNy0i1jPDdCyuhlpOjm6Z"]:
    try:
        p = yt.get_playlist(pid, limit=200)
        tr = p.get("tracks") or []
        durs = [t.get("duration_seconds") or 0 for t in tr]
        log(f"  {pid} | {p.get('title')} | {p.get('author',{}) and (p.get('author') or {}).get('name')} | {len(tr)}곡 | 길이 중간값 {sorted(durs)[len(durs)//2] if durs else 0}s 최대 {max(durs) if durs else 0}s | 종류 {sorted(set(t.get('videoType') or '' for t in tr))}")
        log("     ", [(t.get("title"), (t.get("artists") or [{}])[0].get("name"), t.get("duration")) for t in tr[:5]])
    except Exception as e:
        log(f"  {pid} ERROR {e!r}")
for q in ["아기상어 핑크퐁", "곰 세마리", "뽀로로 노래"]:
    res = yt.search(q, filter="songs", limit=5)
    log(f"  곡 [{q}]", [(s.get("title"), [a["name"] for a in s.get("artists") or []], s.get("duration")) for s in res[:5]])
open(OUT + "/kids2.md", "w").write("\n".join(L) + "\n")
