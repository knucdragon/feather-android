import os, re, sys, html, requests, datetime
from urllib.parse import quote, unquote
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
PC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
MO = "Mozilla/5.0 (Linux; Android 15; SM-S938N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
log = [str(datetime.datetime.now())]
def page(n, u, ua, pat):
    try:
        r = requests.get(u, headers={"User-Agent": ua, "Accept-Language": "ko"}, timeout=15)
    except Exception as e:
        log.append(f"== {n} 실패 {str(e)[:200]}"); return
    t = html.unescape(r.text)
    log.append(f"== {n} {r.status_code} {len(t)} -> {r.url}")
    open(os.path.join(out, f"p_{n}.html"), "w", encoding="utf-8").write(r.text)
    s = sorted({x for x in re.findall(r"""["'(]((?:https?:)?//?[^"'\s()<>]{4,220})""", t) if re.search(pat, x, re.I)})
    log.extend("   " + x for x in s[:45])
    txt = re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", re.sub(r"<(script|style).*?</\1>", " ", t, flags=re.S)))
    for m in list(re.finditer(r"방금\s*그\s*곡|선곡|온에어|라디오", txt))[:12]:
        log.append("   글: " + txt[max(0, m.start()-60):m.end()+90])
P = r"melon|onair|radio|song"
page("tv3", "https://www.melon.com/tv/menu/index.htm?menuSeq=3", PC, r"/tv/|onair|broad|radio")
page("tv", "https://www.melon.com/tv/index.htm", PC, r"/tv/|onair|broad|radio")
for q in ["멜론 방금그곡", "방금그곡 라디오", "방금그곡 KBS 쿨FM"]:
    page("daum_" + str(len(log)), "https://search.daum.net/search?w=tot&q=" + quote(q), PC, r"melon\.com|music\.daum|onair")
page("m2_menu", "https://m2.melon.com/index.htm", MO, r"m2\.melon|app\.melon|onair|radio|broad")
import socket
for h in ["music.daum.net", "m.music.daum.net", "onair.kakao.com", "m2.melon.com"]:
    try: log.append(f"dns {h} {socket.gethostbyname(h)}")
    except Exception as e: log.append(f"dns {h} 없음 {e}")
open(os.path.join(out, "melon_scan2.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
