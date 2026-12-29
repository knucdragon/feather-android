"""SBS 선곡표(radio-api/playlist)가 방송 중에 바로바로 쌓이는지 + MBC somitem 같이 보기"""
import os, sys, time, json, datetime, requests

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15) FeatherMusic"
S = requests.Session(); S.headers.update({"User-Agent": UA})
KST = datetime.timezone(datetime.timedelta(hours=9))
log = []


def now():
    return datetime.datetime.now(KST)


sch = S.get("https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", timeout=15).json()["schedule"]


def cur(ch):
    t = now(); m = t.hour * 60 + t.minute
    for x in sch.get(ch, []):
        a = [int(v) for v in x["start_time"].split(":")]; b = [int(v) for v in x["end_time"].split(":")]
        s = a[0] * 60 + a[1]; e = b[0] * 60 + b[1]
        if e <= s:
            e += 24 * 60
        if s <= m < e or s <= m + 1440 < e:
            return x
    return None


for rnd in range(4):
    log.append(f"--- {now().strftime('%H:%M:%S')}")
    for ch in ("power", "love", "dmb"):
        p = cur(ch)
        if not p:
            log.append(f"{ch} 지금 방송 없음"); continue
        day = now().strftime("%Y%m%d")
        for host in ("https://apis.sbs.co.kr", "https://static.apis.sbs.co.kr"):
            u = f"{host}/radio-api/playlist/{p['vod_id']}/{day}"
            try:
                r = S.get(u, timeout=15)
                j = r.json() if r.status_code == 200 else {}
                pl = (j.get("data") or {}).get("playlist") or []
                last = pl[-3:]
                keys = sorted(pl[0].keys()) if pl else []
                log.append(f"{ch} {p['title']} ({p['start_time']}~{p['end_time']}) {host.split('//')[1]} {r.status_code} 곡 {len(pl)}개 keys={keys if rnd == 0 else ''}")
                for it in last:
                    log.append(f"     {it.get('START_TIME')} {it.get('SONG_TITLE')} / {it.get('DISPLAY_NAME')} img={str(it.get('ALBUM_IMG'))[:80]}")
                if rnd == 0 and pl:
                    log.append("     원본: " + json.dumps(pl[-1], ensure_ascii=False)[:600])
            except Exception as e:
                log.append(f"{ch} {host} 실패 {e}")
    try:
        log.append("mbc " + S.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10).text.replace("\r", "").replace("\n", " ")[:400])
    except Exception as e:
        log.append(f"mbc 실패 {e}")
    if rnd < 3:
        time.sleep(110)

open(os.path.join(out, "song_scan4.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
