"""어린이용(made for kids) 영상 재생 확인 — VISIONOS(지금 NewPipe) vs IOS_PRODUCER(yt-dlp 2026.11~)"""
import json, os, subprocess, sys, time, random, string
import requests

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
log = open(os.path.join(out, "kidsplay.txt"), "w", encoding="utf-8")


def p(*a):
    s = " ".join(str(x) for x in a)
    print(s)
    log.write(s + "\n")
    log.flush()


FF = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
CLIENTS = {
    "IOS_PRODUCER": dict(id="92", ver="0.147.945", make="Apple", model="iPhone16,2", os="iPhone", osv="18.3.2.22D82",
                         ua="com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"),
    "VISIONOS": dict(id="101", ver="1.04", make="Apple", model="RealityDevice17,1", os="visionOS", osv="26.6.0.23O770",
                     ua="com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; KR)"),
}


def ctx(c, visitor=None):
    cl = {"clientName": c, "clientVersion": CLIENTS[c]["ver"], "deviceMake": CLIENTS[c]["make"],
          "deviceModel": CLIENTS[c]["model"], "osName": CLIENTS[c]["os"], "osVersion": CLIENTS[c]["osv"],
          "hl": "ko", "gl": "KR", "utcOffsetMinutes": 0}
    if c == "VISIONOS":
        cl["platform"] = "MOBILE"; cl["clientScreen"] = "WATCH"
    if visitor:
        cl["visitorData"] = visitor
    return {"client": cl, "request": {"internalExperimentFlags": [], "useSsl": True}, "user": {"lockedSafetyMode": False}}


def hdr(c, visitor=None):
    h = {"User-Agent": CLIENTS[c]["ua"], "X-YouTube-Client-Name": CLIENTS[c]["id"],
         "X-YouTube-Client-Version": CLIENTS[c]["ver"], "Origin": "https://www.youtube.com",
         "Content-Type": "application/json", "X-Goog-Api-Format-Version": "2"}
    if visitor:
        h["X-Goog-Visitor-Id"] = visitor
    return h


def visitor(c):
    try:
        r = requests.post("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false",
                          json={"context": ctx(c)}, headers=hdr(c), timeout=20)
        return r.json().get("responseContext", {}).get("visitorData")
    except Exception as e:
        p("visitor err", c, e)
        return None


def cpn():
    return "".join(random.choice(string.ascii_letters + string.digits + "-_") for _ in range(16))


def player(c, vid, vis):
    body = {"context": ctx(c, vis), "videoId": vid, "cpn": cpn(), "contentCheckOk": True, "racyCheckOk": True,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}}}
    r = requests.post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", json=body, headers=hdr(c, vis), timeout=20)
    return r.status_code, r.json()


def fetch(u, ua, post=True):
    try:
        if post:
            r = requests.post(u + "&range=0-65535&rn=0", data=b"\x78\x00", headers={"User-Agent": ua}, timeout=20)
        else:
            r = requests.get(u, headers={"User-Agent": ua, "Range": "bytes=0-65535"}, timeout=20)
        return f"{r.status_code} {len(r.content)}B"
    except Exception as e:
        return f"ERR {e}"


ids = ["XqZsoesa55w", "dQw4w9WgXcQ"]
# 한국어 상어가족·Hello Mr. My Yesterday도 찾아서 (yt-dlp 검색)
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "-U", "yt-dlp"], check=False)
for q in ["상어가족 핑크퐁", "Hello Mr. My Yesterday 코난", "뽀로로 동요"]:
    try:
        r = subprocess.run(["yt-dlp", "--flat-playlist", "--print", "%(id)s\t%(title)s\t%(channel)s", f"ytsearch2:{q}"],
                           capture_output=True, text=True, timeout=90)
        p("search", q, "->", r.stdout.strip().replace("\n", " | "), r.stderr.strip()[-300:])
        for line in r.stdout.strip().splitlines():
            ids.append(line.split("\t")[0])
    except Exception as e:
        p("search err", q, e)

vis = {c: visitor(c) for c in CLIENTS}
p("visitor", {k: (v[:12] + "…") if v else None for k, v in vis.items()})
for vid in ids:
    p(f"\n== {vid}")
    for c in CLIENTS:
        try:
            code, j = player(c, vid, vis[c])
        except Exception as e:
            p(" ", c, "ERR", e); continue
        ps = j.get("playabilityStatus", {})
        sd = j.get("streamingData", {})
        fm = sd.get("formats", []) + sd.get("adaptiveFormats", [])
        withurl = [f for f in fm if f.get("url")]
        cipher = [f for f in fm if f.get("signatureCipher")]
        mfk = j.get("microformat", {}).get("playerMicroformatRenderer", {}).get("isFamilySafe")
        p(" ", c, code, ps.get("status"), (ps.get("reason") or "")[:80], f"fmts={len(fm)} url={len(withurl)} cipher={len(cipher)}",
          "hls" if sd.get("hlsManifestUrl") else "", "title=", j.get("videoDetails", {}).get("title", "")[:40])
        p("   itags", sorted(f.get("itag") for f in withurl))
        a = next((f for f in withurl if f.get("itag") == 140), None) or next((f for f in withurl if "audio" in f.get("mimeType", "")), None)
        if a:
            u = a["url"]
            p("   audio", a.get("itag"), a.get("mimeType"), "c=" + (u.split("&c=")[1].split("&")[0] if "&c=" in u else "?"),
              "pot" if "pot=" in u else "")
            p("   POST clientUA", fetch(u, CLIENTS[c]["ua"]))
            p("   POST firefox ", fetch(u, FF))
            p("   GET  firefox ", fetch(u, FF, post=False))
        time.sleep(1)

# yt-dlp 자체로 확인
for vid in ids[:3]:
    for pc in ["ios_producer", "default"]:
        args = ["yt-dlp", "-v", "--simulate", "-f", "ba", "--print", "%(format_id)s %(ext)s %(acodec)s %(filesize)s"]
        if pc != "default":
            args += ["--extractor-args", f"youtube:player_client={pc}"]
        r = subprocess.run(args + [f"https://www.youtube.com/watch?v={vid}"], capture_output=True, text=True, timeout=120)
        tail = "\n".join(l for l in r.stderr.splitlines() if "player" in l.lower() or "ERROR" in l or "WARNING" in l)[-800:]
        p(f"\n[yt-dlp {pc} {vid}] rc={r.returncode} out={r.stdout.strip()}\n{tail}")
    r = subprocess.run(["yt-dlp", "--extractor-args", "youtube:player_client=ios_producer", "-f", "140", "--test", "-o", os.path.join(out, "t_%(id)s.%(ext)s"),
                        f"https://www.youtube.com/watch?v={vid}"], capture_output=True, text=True, timeout=120)
    p(f"[yt-dlp download test {vid}] rc={r.returncode}", (r.stdout + r.stderr).strip()[-400:])
log.close()
