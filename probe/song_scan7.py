"""SBS 파워FM 지금 프로그램 선곡표 마지막 곡들 (앱 시험 시각과 맞춰 보기)"""
import os, sys, datetime, requests
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
S = requests.Session(); S.headers.update({"User-Agent": "Mozilla/5.0 (Linux; Android 15) FeatherMusic"})
KST = datetime.timezone(datetime.timedelta(hours=9))
log = []
sch = S.get("https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", timeout=15).json()["schedule"]
now = datetime.datetime.now(KST); m = now.hour * 60 + now.minute
for ch in ("power", "love", "dmb"):
    for x in sch.get(ch, []):
        a = [int(v) for v in x["start_time"].split(":")]; b = [int(v) for v in x["end_time"].split(":")]
        s = a[0]*60+a[1]; e = b[0]*60+b[1]
        if e <= s: e += 1440
        if s <= m < e or s <= m + 1440 < e:
            r = S.get(f"https://apis.sbs.co.kr/radio-api/playlist/{x['vod_id']}/{now.strftime('%Y%m%d')}", timeout=15)
            pl = r.json()["data"]["playlist"]
            log.append(f"{ch} {x['title']} {x['vod_id']} {r.status_code} n={len(pl)}")
            for it in pl[-8:]:
                log.append(f"   {str(it['START_TIME'])[8:]}→{str(it['END_TIME'])[8:]} {it['SONG_TITLE']} / {it.get('DISPLAY_NAME')}")
log.append("now " + now.strftime("%H:%M:%S"))
open(os.path.join(out, "song_scan7.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
