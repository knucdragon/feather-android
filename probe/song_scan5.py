"""SBS 선곡 END_TIME이 실시간으로 늘어나는지, 압축 크기, MBC 채널 이름"""
import os, sys, time, json, datetime, requests
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
S = requests.Session(); S.headers.update({"User-Agent": "Mozilla/5.0 (Linux; Android 15) FeatherMusic", "Accept-Encoding": "gzip"})
KST = datetime.timezone(datetime.timedelta(hours=9))
log = []
sch = S.get("https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", timeout=15).json()["schedule"]
def cur(ch):
    t = datetime.datetime.now(KST); m = t.hour * 60 + t.minute
    for x in sch.get(ch, []):
        a = [int(v) for v in x["start_time"].split(":")]; b = [int(v) for v in x["end_time"].split(":")]
        s = a[0]*60+a[1]; e = b[0]*60+b[1]
        if e <= s: e += 1440
        if s <= m < e or s <= m + 1440 < e: return x
for rnd in range(12):
    now = datetime.datetime.now(KST)
    log.append(f"--- {now.strftime('%H:%M:%S')}")
    for ch in ("power", "love"):
        p = cur(ch)
        if not p: log.append(f"{ch} 없음"); continue
        r = S.get(f"https://static.apis.sbs.co.kr/radio-api/playlist/{p['vod_id']}/{now.strftime('%Y%m%d')}", timeout=15)
        pl = r.json()["data"]["playlist"]
        it = pl[-1]
        log.append(f"{ch} {p['title']} enc={r.headers.get('content-encoding')} wire={r.headers.get('content-length')} raw={len(r.content)} n={len(pl)} | {it['START_TIME']}→{it['END_TIME']} play={it.get('PLAY_TIME')} act={it.get('IS_ACTIVE')} mod={it.get('MOD_DATE')} reg={it.get('REG_DATE')} {it['SONG_TITLE']}")
        if rnd == 0:
            log.append("   앞 곡들: " + " | ".join(f"{str(x['START_TIME'])[8:]}→{str(x['END_TIME'])[8:]} p={x.get('PLAY_TIME')}" for x in pl[-5:-1]))
    m = S.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10)
    log.append("mbc " + m.text.replace("\r", "").replace("\n", " ").replace("  ", "")[:300])
    if rnd < 11: time.sleep(30)
open(os.path.join(out, "song_scan5.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
