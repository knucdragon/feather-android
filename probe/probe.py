#!/usr/bin/env python3
"""깃털뮤직 자료 확인용 (배포 안 함): 차트·가사 주소가 열리는지, 응답 모양, 유튜브 뮤직 검색 후보를 모아 out/ 에 저장"""
import json, os, re, sys, time, html, traceback, urllib.parse
import requests

OUT = sys.argv[1] if len(sys.argv) > 1 else "out"
os.makedirs(OUT + "/raw", exist_ok=True)
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
H = {"User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9"}
summary = []


def log(*a):
    s = " ".join(str(x) for x in a)
    print(s, flush=True)
    summary.append(s)


def get(name, url, headers=None, save=True, method="GET", data=None):
    h = dict(H)
    if headers:
        h.update(headers)
    t = time.time()
    try:
        r = requests.request(method, url, headers=h, data=data, timeout=20)
        body = r.content
        txt = body.decode(r.encoding or "utf-8", errors="replace") if body else ""
        log(f"- {name}: {r.status_code} {len(body)}B {int((time.time()-t)*1000)}ms {r.headers.get('content-type','')} ← {url}")
        if save:
            with open(f"{OUT}/raw/{name}.txt", "w", encoding="utf-8") as f:
                f.write(txt[:600000])
        return r.status_code, txt
    except Exception as e:
        log(f"- {name}: ERROR {e!r} ← {url}")
        return 0, ""


def strip(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s or "")).strip()


log("## 차트")
# 멜론
_, mel = get("melon", "https://www.melon.com/chart/index.htm", {"Referer": "https://www.melon.com/"})
melon = []
for r in mel.split('<tr class="lst')[1:]:
    b = r.split("</tr>")[0]
    m = re.search(r'<span class="rank\s*">\s*(\d+)', b)
    t = re.search(r'class="ellipsis rank01"[\s\S]*?<a[^>]*>([^<]+)</a>', b)
    a = re.search(r'class="ellipsis rank02"[\s\S]*?<a[^>]*>([^<]+)</a>', b)
    sid = re.search(r'data-song-no="(\d+)"', b)
    if m and t:
        melon.append((int(m.group(1)), strip(t.group(1)), strip(a.group(1)) if a else "", sid.group(1) if sid else ""))
    if len(melon) == 1:
        with open(f"{OUT}/raw/melon_row1.txt", "w", encoding="utf-8") as f:
            f.write(b)
log(f"  멜론 {len(melon)}곡: {melon[:5]}")

# 지니
genie = []
for pg in (1, 2):
    _, g = get(f"genie{pg}", f"https://www.genie.co.kr/chart/top200?ditc=D&rtm=Y&pg={pg}", {"Referer": "https://www.genie.co.kr/chart/top200"})
    for r in re.split(r'<tr class="list"', g)[1:]:
        b = r.split("</tr>")[0]
        sid = re.search(r'songid="(\d+)"', b)
        rank = re.search(r'<td class="number">\s*(\d+)', b)
        t = re.search(r'class="title ellipsis"[^>]*>([\s\S]*?)</a>', b)
        a = re.search(r'class="artist ellipsis"[^>]*>([\s\S]*?)</a>', b)
        if rank and t:
            genie.append((int(rank.group(1)), strip(t.group(1)), strip(a.group(1)) if a else "", sid.group(1) if sid else ""))
        if len(genie) == 1 and pg == 1:
            with open(f"{OUT}/raw/genie_row1.txt", "w", encoding="utf-8") as f:
                f.write(b)
log(f"  지니 {len(genie)}곡: {genie[:5]}")

# 벅스
_, bg = get("bugs", "https://music.bugs.co.kr/chart/track/realtime/total")
bugs = []
for r in re.split(r'<tr\s', bg)[1:]:
    b = r.split("</tr>")[0]
    tid = re.search(r'trackid="(\d+)"', b)
    rank = re.search(r'<div class="ranking">\s*<strong>(\d+)</strong>', b)
    t = re.search(r'<p class="title"[^>]*>\s*<a[^>]*>([\s\S]*?)</a>', b)
    a = re.search(r'<p class="artist"[^>]*>\s*<a[^>]*>([\s\S]*?)</a>', b)
    if rank and t:
        bugs.append((int(rank.group(1)), strip(t.group(1)), strip(a.group(1)) if a else "", tid.group(1) if tid else ""))
    if len(bugs) == 1:
        with open(f"{OUT}/raw/bugs_row1.txt", "w", encoding="utf-8") as f:
            f.write(b)
log(f"  벅스 {len(bugs)}곡: {bugs[:5]}")

# FLO
for i, u in enumerate([
    "https://www.music-flo.com/api/display/v1/browser/chart/1/track/list?size=100",
    "https://www.music-flo.com/api/display/v1/browser/chart/1/list?mixYn=N",
    "https://www.music-flo.com/api/meta/v1/chart/track/1?size=100",
]):
    get(f"flo{i}", u, {"Referer": "https://www.music-flo.com/browse", "Accept": "application/json"})

# 바이브 (2026.12.31 종료 예정 — 확인만)
get("vibe", "https://apis.naver.com/vibeWeb/musicapiweb/vibe/v1/chart/track/total", {"Accept": "application/json", "Referer": "https://vibe.naver.com/"})

# 애플 뮤직
_, ap = get("apple", "https://rss.applemarketingtools.com/api/v2/kr/music/most-played/100/songs.json")
try:
    j = json.loads(ap)
    rs = j["feed"]["results"]
    log(f"  애플 {len(rs)}곡: {[(x['name'], x['artistName']) for x in rs[:5]]} 갱신 {j['feed'].get('updated')}")
except Exception as e:
    log(f"  애플 풀이 실패 {e!r}")

# 스포티파이
_, kw = get("kworb_kr", "https://kworb.net/spotify/country/kr_daily.html")
rows = re.findall(r'<tr>([\s\S]*?)</tr>', kw)
log(f"  kworb 줄 {len(rows)}; 첫 줄: {rows[1][:600] if len(rows) > 1 else ''}")
_, emb = get("spotify_embed", "https://open.spotify.com/embed/playlist/37i9dQZEVXbNxXF4SkHj9F")
m = re.search(r'<script id="__NEXT_DATA__"[^>]*>([\s\S]*?)</script>', emb)
if m:
    try:
        nd = json.loads(m.group(1))
        tl = nd["props"]["pageProps"]["state"]["data"]["entity"]["trackList"]
        log(f"  스포티파이 임베드 {len(tl)}곡: {[(t.get('title'), t.get('subtitle')) for t in tl[:5]]}")
    except Exception as e:
        log(f"  임베드 풀이 실패 {e!r}")

# 써클차트 (주간 디지털) — 확인만
get("circle", "https://circlechart.kr/page_chart/onoff.circle?nationGbn=T&serviceGbn=ALL")

log("\n## 가사")
# 지니 싱크 가사
for (rk, t, a, sid) in genie[:3]:
    if sid:
        get(f"genie_msl_{rk}", f"https://dn.genie.co.kr/app/purchase/get_msl.asp?songid={sid}&callback=GenieCallBack", {"Referer": "https://www.genie.co.kr/"})
        get(f"genie_info_{rk}", f"https://www.genie.co.kr/detail/songInfo?xgnm={sid}")
# 벅스 싱크 가사
for (rk, t, a, tid) in bugs[:3]:
    if tid:
        get(f"bugs_T_{rk}", f"https://music.bugs.co.kr/player/lyrics/T/{tid}", {"Referer": "https://music.bugs.co.kr/"})
        get(f"bugs_N_{rk}", f"https://music.bugs.co.kr/player/lyrics/N/{tid}", {"Referer": "https://music.bugs.co.kr/"})
# 벅스 검색
q = "꿈꾸던 어른이 되었나요 머무르"
get("bugs_search", "https://music.bugs.co.kr/search/track?q=" + urllib.parse.quote(q))
get("bugs_search_json", "https://music.bugs.co.kr/search/integrated?q=" + urllib.parse.quote(q))
# 지니 검색
get("genie_search", "https://www.genie.co.kr/search/searchSong?query=" + urllib.parse.quote(q))
# 멜론 가사
for (rk, t, a, sid) in melon[:2]:
    if sid:
        get(f"melon_song_{rk}", f"https://www.melon.com/song/detail.htm?songId={sid}", {"Referer": "https://www.melon.com/"})
        get(f"melon_lyric_{rk}", f"https://www.melon.com/song/lyricInfo.json?songId={sid}", {"Referer": "https://www.melon.com/"})
# LRCLIB 적중률 (멜론 상위 30곡)
hit = syn = 0
for (rk, t, a, sid) in melon[:0]:
    s, body = get(f"lrclib_{rk}", "https://lrclib.net/api/search?" + urllib.parse.urlencode({"track_name": t, "artist_name": a}), save=False)
    try:
        arr = json.loads(body)
        if arr:
            hit += 1
            if any(x.get("syncedLyrics") for x in arr):
                syn += 1
    except Exception:
        pass
log(f"  LRCLIB 멜론 상위 30곡: 찾음 {hit}, 싱크 {syn}")

log("\n## 유튜브 뮤직 검색 후보 (노래)")
try:
    from ytmusicapi import YTMusic
    yt = YTMusic(language="ko", location="KR")
    cands = {}
    probes = [(0, "꿈꾸던 어른이 되었나요?", "머무르")] + [(r, t, a) for (r, t, a, _) in melon[:5]]
    for (r, t, a) in probes:
        q = f"{t} {a}".strip()
        res = []
        for flt in ("songs", "videos"):
            try:
                for x in yt.search(q, filter=flt, limit=8)[:8]:
                    res.append({
                        "f": flt, "id": x.get("videoId"), "title": x.get("title"),
                        "artists": ", ".join(y.get("name", "") for y in (x.get("artists") or [])),
                        "dur": x.get("duration_seconds") or x.get("duration"),
                        "album": (x.get("album") or {}).get("name") if isinstance(x.get("album"), dict) else None,
                    })
            except Exception as e:
                res.append({"f": flt, "err": repr(e)})
        cands[f"{r}|{t}|{a}"] = res
    with open(f"{OUT}/ytm_candidates.json", "w", encoding="utf-8") as f:
        json.dump(cands, f, ensure_ascii=False, indent=1)
    log(f"  {len(cands)}곡 후보 저장")
    # 유튜브 뮤직 가사 (모바일 앱 방식 = 시간 붙은 가사) 적중률: 각 곡의 첫 '노래' 후보로
    have = timed = 0
    lyr = {}
    for k, res in list(cands.items())[:3]:
        song = next((x for x in res if x.get("f") == "songs" and x.get("id")), None)
        if not song:
            continue
        try:
            wp = yt.get_watch_playlist(song["id"], limit=1)
            bid = wp.get("lyrics")
            if not bid:
                lyr[k] = "가사 없음"
                continue
            have += 1
            ly = yt.get_lyrics(bid, timestamps=True)
            if ly and ly.get("hasTimestamps"):
                timed += 1
                lyr[k] = f"시간 있음 {len(ly['lyrics'])}줄 {ly.get('source')}"
            else:
                lyr[k] = f"시간 없음 {ly.get('source') if ly else ''}"
        except Exception as e:
            lyr[k] = "오류 " + repr(e)[:120]
    log(f"  유튜브 뮤직 가사 30곡: 가사 {have}, 시간 붙음 {timed}")
    with open(f"{OUT}/ytm_lyrics.json", "w", encoding="utf-8") as f:
        json.dump(lyr, f, ensure_ascii=False, indent=1)
    # 모바일 앱 가사 응답 원본 한 개
    try:
        first = next(x for x in list(cands.values())[1] if x.get("f") == "songs")
        bid = yt.get_watch_playlist(first["id"], limit=1).get("lyrics")
        r = requests.post("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                          json={"context": {"client": {"clientName": "ANDROID_MUSIC", "clientVersion": "7.21.50", "hl": "ko", "gl": "KR"}}, "browseId": bid},
                          headers={"User-Agent": "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 14) gzip", "Content-Type": "application/json"}, timeout=20)
        with open(f"{OUT}/raw/ytm_timed_raw.txt", "w", encoding="utf-8") as f:
            f.write(r.text[:200000])
        log(f"  안드로이드 뮤직 가사 원본: {r.status_code} {len(r.text)}B timedLyricsModel={'timedLyricsModel' in r.text}")
    except Exception as e:
        log("  원본 실패 " + repr(e)[:200])
except Exception:
    log("  ytmusicapi 실패 " + traceback.format_exc()[-400:])

log("\n## 유튜브 뮤직 차트 재생목록")
try:
    pl = yt.get_playlist("PL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m", limit=100)
    ytc = [(i + 1, t.get("title"), ", ".join(a.get("name", "") for a in (t.get("artists") or [])), t.get("duration_seconds"), t.get("videoId")) for i, t in enumerate(pl.get("tracks", []))]
    log(f"  {pl.get('title')} {len(ytc)}곡: {ytc[:8]}")
except Exception as e:
    ytc = []
    log("  실패 " + repr(e)[:200])

# 종합 검증용 TSV (src rank title artist dur)
try:
    rows_out = []
    for r, t, a, _ in melon: rows_out.append(("melon", r, t, a, -1))
    for r, t, a, _ in genie[:100]: rows_out.append(("genie", r, t, a, -1))
    jf = json.load(open(f"{OUT}/raw/flo2.txt", encoding="utf-8"))
    for i, t in enumerate(jf["data"]["trackList"][:100]):
        m_, s_ = t["playTime"].split(":")
        rows_out.append(("flo", i + 1, t["name"], t["representationArtist"]["name"], int(m_) * 60 + int(s_)))
    ja = json.load(open(f"{OUT}/raw/apple.txt", encoding="utf-8"))["feed"]["results"]
    for i, x in enumerate(ja[:100]): rows_out.append(("apple", i + 1, x["name"], x["artistName"], -1))
    kwb = requests.get("https://kworb.net/spotify/country/kr_daily.html", headers=H, timeout=20).content.decode("utf-8")
    nd = json.loads(re.search(r'<script id="__NEXT_DATA__"[^>]*>([\s\S]*?)</script>', emb).group(1))
    durs = {t["uri"].split(":")[-1]: t["duration"] // 1000 for t in nd["props"]["pageProps"]["state"]["data"]["entity"]["trackList"]}
    for row in re.findall(r'<tr[^>]*>([\s\S]*?)</tr>', kwb):
        tds = re.findall(r'<td[^>]*>([\s\S]*?)</td>', row)
        if len(tds) < 3 or not tds[0].strip().isdigit(): continue
        rk = int(tds[0])
        if rk > 100: break
        tr = re.search(r'<a href="../track/([^".]+)\.html">([\s\S]*?)</a>', tds[2])
        arts = [html.unescape(x) for x in re.findall(r'<a href="../artist/[^"]+">([\s\S]*?)</a>', tds[2][:tr.start()])]
        rows_out.append(("spotify", rk, html.unescape(tr.group(2)), ", ".join(arts), durs.get(tr.group(1), -1)))
    for r, t, a, d, v in ytc: rows_out.append(("youtube", r, t, a, d or -1))
    with open(f"{OUT}/charts.tsv", "w", encoding="utf-8") as f:
        for x in rows_out: f.write("\t".join(str(y).replace("\t", " ").replace("\n", " ") for y in x) + "\n")
    log(f"  종합 검증용 {len(rows_out)}줄")
except Exception:
    log("  종합 검증용 TSV 실패 " + traceback.format_exc()[-300:])

with open(f"{OUT}/charts.json", "w", encoding="utf-8") as f:
    json.dump({"melon": melon, "genie": genie, "bugs": bugs, "ytm": ytc}, f, ensure_ascii=False, indent=1)
with open(f"{OUT}/summary.md", "w", encoding="utf-8") as f:
    f.write("\n".join(summary))
