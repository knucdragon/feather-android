import json, os, sys, requests, re
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15) FeatherMusic"
L = []
def g(u):
    r = requests.get(u, headers={"User-Agent": UA}, timeout=12); return r.status_code, r.text
def mask(s):
    return re.sub(r"([?&][^=&]+=)[^&\"']{12,}", r"\1…", s)
for code in ["30_21", "30_22", "30_24", "10_21", "21"]:
    try:
        st, t = g(f"https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/{code}")
        j = json.loads(t)
        L.append(f"KBS {code} {st} keys={list(j.keys())[:12]}")
        for it in (j.get("channel_item") or [])[:6]:
            L.append("   " + mask(json.dumps({k: v for k, v in it.items() if k in ("media_type","service_url","bitrate","channel_code","title","channel_type","is_live","onair_yn")}, ensure_ascii=False))[:300])
        if not j.get("channel_item"):
            L.append("   " + mask(t[:600]))
    except Exception as e:
        L.append(f"KBS {code} ERR {e}")
try:
    st, t = g("https://apis.cpbc.co.kr/play-api/2.0/onair/channel/radio?ssl=Y")
    L.append(f"CPBC {st} " + mask(t[:900]))
except Exception as e:
    L.append(f"CPBC ERR {e}")
# KBS channel list (regional codes)
try:
    st, t = g("https://cfpwwwapi.kbs.co.kr/api/v1/landing/live?channel_type=RADIO")
    L.append(f"KBS list {st} " + mask(t[:1500]))
except Exception as e:
    L.append(f"KBS list ERR {e}")
open(os.path.join(out, "radio_debug.txt"), "w", encoding="utf-8").write("\n".join(L) + "\n")
print("\n".join(L))
