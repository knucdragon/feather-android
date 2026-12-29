"""SBS 선곡(SONG_TITLE) 자료 주소 찾기 + MBC somitem 몇 번 반복"""
import os, re, sys, time, datetime, requests

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15; SM-S938N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
S = requests.Session(); S.headers.update({"User-Agent": UA})
log = [f"at {datetime.datetime.now().isoformat()}"]

js = S.get("https://programs.sbs.co.kr/front-mobile/js/program-front-mobile-1.0.0.min.js", timeout=20).text
open(os.path.join(out, "sbs_front.js"), "w", encoding="utf-8").write(js)
log.append(f"sbs front js {len(js)}")
for kw in ["SONG_TITLE", "ALBUM_IMG", "mpl_", "musiclist", "music_list", "MUSIC", "songs", "radio-api", "gorealra"]:
    for m in list(re.finditer(re.escape(kw), js))[:4]:
        log.append(f"[{kw}] {js[max(0, m.start() - 400):m.end() + 300]!r}")

for i in range(6):
    try:
        r = S.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10)
        log.append(f"mbc {datetime.datetime.now().strftime('%H:%M:%S')} {r.text.replace(chr(13), '').replace(chr(10), ' ')[:400]}")
    except Exception as e:
        log.append(f"mbc 실패 {e}")
    time.sleep(20)

open(os.path.join(out, "song_scan3.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log)[:3000])
