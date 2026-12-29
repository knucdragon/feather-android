"""SBS 선곡: 가벼운 길 찾기 — 압축·ETag·짧은 목록·지금 곡 주소"""
import os, sys, datetime, requests
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
S = requests.Session(); S.headers.update({"User-Agent": "Mozilla/5.0 (Linux; Android 15) FeatherMusic", "Accept-Encoding": "gzip, deflate, br"})
KST = datetime.timezone(datetime.timedelta(hours=9))
log = []
sch = S.get("https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", timeout=15).json()["schedule"]
now = datetime.datetime.now(KST); m = now.hour * 60 + now.minute
def cur(ch):
    for x in sch.get(ch, []):
        a = [int(v) for v in x["start_time"].split(":")]; b = [int(v) for v in x["end_time"].split(":")]
        s = a[0]*60+a[1]; e = b[0]*60+b[1]
        if e <= s: e += 1440
        if s <= m < e or s <= m + 1440 < e: return x
p = cur("power"); vod = p["vod_id"]; d8 = now.strftime("%Y%m%d")
log.append(f"power {p['title']} vod={vod}")
def show(name, u, **kw):
    try:
        r = S.get(u, timeout=15, **kw)
        h = {k: r.headers.get(k) for k in ("content-encoding", "content-length", "etag", "last-modified", "cache-control", "age", "x-cache")}
        log.append(f"{name} {r.status_code} raw={len(r.content)} {h} :: {r.text[:200]!r}")
        return r
    except Exception as e:
        log.append(f"{name} 실패 {e}")
for host in ("https://apis.sbs.co.kr", "https://static.apis.sbs.co.kr"):
    r = show(f"{host} 기본", f"{host}/radio-api/playlist/{vod}/{d8}")
    if r is not None and r.headers.get("etag"):
        show(f"{host} ETag 다시", f"{host}/radio-api/playlist/{vod}/{d8}", headers={"If-None-Match": r.headers["etag"]})
    if r is not None and r.headers.get("last-modified"):
        show(f"{host} LM 다시", f"{host}/radio-api/playlist/{vod}/{d8}", headers={"If-Modified-Since": r.headers["last-modified"]})
base = "https://static.apis.sbs.co.kr/radio-api"
for path in [f"/playlist/{vod}/{d8}?limit=1", f"/playlist/{vod}/{d8}?size=1", f"/playlist/{vod}/{d8}/last", f"/playlist/{vod}/now", f"/playlist/now/{vod}",
             "/gorealra/1.0/onair/RA02", "/gorealra/1.0/onair/powerfm", "/gorealra/1.0/onair/power/song", "/gorealra/1.0/onair/channel/power",
             "/gorealra/1.0/song/RA02", "/gorealra/1.0/nowsong/power", "/gorealra/1.0/playlist/power", "/gorealra/1.0/main/onair",
             "/gorealra/1.0/main/section/onair", "/gorealra/1.0/main/section/power", "/gorealra/1.0/live/power", "/gorealra/2.0/main/section/common"]:
    show(path, base + path)
open(os.path.join(out, "song_scan6.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
