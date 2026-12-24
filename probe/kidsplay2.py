"""어린이용 영상: 어느 클라이언트가 재생 정보를 주는지 + 동요 '노래'(ATV) 후보가 어린이용인지"""
import json, os, sys, time, random, string, re
import requests

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
log = open(os.path.join(out, "kidsplay2.txt"), "w", encoding="utf-8")


def p(*a):
    s = " ".join(str(x) for x in a)
    print(s)
    log.write(s + "\n")
    log.flush()


C = {
    "VISIONOS": dict(n="101", v="1.04", ua="com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; KR)",
                     extra=dict(deviceMake="Apple", deviceModel="RealityDevice17,1", osName="visionOS", osVersion="26.6.0.23O770", platform="MOBILE", clientScreen="WATCH")),
    "IOS_PRODUCER": dict(n="92", v="0.147.945", ua="com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                         extra=dict(deviceMake="Apple", deviceModel="iPhone16,2", osName="iPhone", osVersion="18.3.2.22D82")),
    "TVHTML5": dict(n="7", v="5.20260707", ua="Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
                    extra=dict(deviceMake="Samsung", deviceModel="UKS9800", osName="Tizen", osVersion="2.4.0")),
    "WEB_EMBEDDED_PLAYER": dict(n="56", v="2.20260708.00.00", ua="Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.5 Safari/605.1.15,gzip(gfe)",
                                extra=dict(), third="https://www.reddit.com/"),
    "ANDROID_VR": dict(n="28", v="1.65.10", ua="com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                       extra=dict(deviceMake="Oculus", deviceModel="Quest 3", osName="Android", osVersion="12L", androidSdkVersion=32)),
}


def ctx(c, vis=None):
    cl = {"clientName": c, "clientVersion": C[c]["v"], "hl": "ko", "gl": "KR", "utcOffsetMinutes": 0, **C[c]["extra"]}
    if vis:
        cl["visitorData"] = vis
    d = {"client": cl}
    if C[c].get("third"):
        d["thirdParty"] = {"embedUrl": C[c]["third"]}
    return d


def hdr(c, vis=None):
    h = {"User-Agent": C[c]["ua"], "X-YouTube-Client-Name": C[c]["n"], "X-YouTube-Client-Version": C[c]["v"],
         "Origin": "https://www.youtube.com", "Content-Type": "application/json"}
    if vis:
        h["X-Goog-Visitor-Id"] = vis
    return h


def visitor(c):
    try:
        r = requests.post("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", json={"context": ctx(c)}, headers=hdr(c), timeout=20)
        return r.json().get("responseContext", {}).get("visitorData")
    except Exception as e:
        return None


# signatureTimestamp (TV/임베드용)
sts = None
try:
    w = requests.get("https://www.youtube.com/embed/XqZsoesa55w", headers={"User-Agent": C["WEB_EMBEDDED_PLAYER"]["ua"]}, timeout=20).text
    m = re.search(r'"jsUrl":"([^"]+base\.js)"', w)
    if m:
        js = requests.get("https://www.youtube.com" + m.group(1), timeout=30).text
        s = re.search(r'(?:signatureTimestamp|sts):(\d{5})', js)
        sts = int(s.group(1)) if s else None
        p("player", m.group(1), "sts", sts)
except Exception as e:
    p("sts err", e)


def status(c, vid, vis):
    body = {"context": ctx(c, vis), "videoId": vid, "contentCheckOk": True, "racyCheckOk": True,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS", **({"signatureTimestamp": sts} if sts else {})}}}
    try:
        r = requests.post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", json=body, headers=hdr(c, vis), timeout=20)
        j = r.json()
    except Exception as e:
        return f"ERR {e}"
    ps = j.get("playabilityStatus", {})
    sd = j.get("streamingData", {})
    fm = sd.get("formats", []) + sd.get("adaptiveFormats", [])
    u = sum(1 for f in fm if f.get("url"))
    ci = sum(1 for f in fm if f.get("signatureCipher"))
    nn = sum(1 for f in fm if "&n=" in (f.get("url") or f.get("signatureCipher") or ""))
    sabr = "sabr" if sd.get("serverAbrStreamingUrl") else ""
    return f"{ps.get('status')} {(ps.get('reason') or '')[:30]} fm={len(fm)} url={u} cipher={ci} n={nn} {sabr}"


vis = {c: visitor(c) for c in C}
ids = {"XqZsoesa55w": "Baby Shark (EN, MFK)", "761ae_KDg_Q": "아기상어 상어가족 (KR, MFK)", "dQw4w9WgXcQ": "Rick (일반)"}

# 동요 '노래' 후보 (YouTube Music 노래 검색) — ATV(자동 생성 음원)가 어린이용인지
try:
    from ytmusicapi import YTMusic
    yt = YTMusic(language="ko", location="KR")
    for q in ["상어가족", "아기상어", "Hello Mr. My Yesterday", "곰 세 마리", "뽀로로 노래", "Baby Shark Pinkfong"]:
        for r in yt.search(q, filter="songs", limit=4)[:3]:
            vid = r.get("videoId")
            if vid and vid not in ids:
                ids[vid] = f"[노래 {q}] {r.get('title')} / {', '.join(a['name'] for a in r.get('artists') or [])} / {r.get('videoType')}"
        for r in yt.search(q, filter="videos", limit=4)[:2]:
            vid = r.get("videoId")
            if vid and vid not in ids:
                ids[vid] = f"[영상 {q}] {r.get('title')} / {', '.join(a['name'] for a in r.get('artists') or [])} / {r.get('videoType')}"
except Exception as e:
    p("ytmusic err", e)

for vid, name in ids.items():
    p(f"\n== {vid} {name}")
    for c in C:
        p(f"   {c:20s}", status(c, vid, vis[c]))
        time.sleep(0.3)
log.close()
