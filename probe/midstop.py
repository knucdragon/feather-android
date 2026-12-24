"""곡이 중간에 멈추는 이유 찾기
1) 소리 형식 목록: 같은 itag에 DRC(소리 크기 고른) 판이 따로 있는지, 길이·바이트 수
2) 끝까지 받아 보기: 앱처럼 POST + &range= 로 조각조각 받아, 중간부터 403·끊김이 나는지 (PO 토큰 없이)
"""
import json, os, sys, time, random, string
import requests

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
log = open(os.path.join(out, "midstop.txt"), "w", encoding="utf-8")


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
}


def ctx(c, vis=None):
    cl = {"clientName": c, "clientVersion": C[c]["v"], "hl": "ko", "gl": "KR", "utcOffsetMinutes": 0, **C[c]["extra"]}
    if vis:
        cl["visitorData"] = vis
    return {"client": cl}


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
    except Exception:
        return None


def cpn():
    return "".join(random.choice(string.ascii_letters + string.digits + "-_") for _ in range(16))


def player(c, vid, vis):
    body = {"context": ctx(c, vis), "videoId": vid, "cpn": cpn(), "contentCheckOk": True, "racyCheckOk": True,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}}}
    r = requests.post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", json=body, headers=hdr(c, vis), timeout=20)
    return r.json()


def full(url, ua, total, chunk=512 * 1024):
    """앱(ExoPlayer DASH)처럼 조각으로 끝까지 — 첫 실패 위치 반환"""
    s = requests.Session()
    pos, rn, t0 = 0, 0, time.time()
    while pos < total:
        end = min(pos + chunk, total) - 1
        try:
            r = s.post(f"{url}&rn={rn}&range={pos}-{end}", data=b"\x78\x00", headers={"User-Agent": ua}, timeout=25)
        except Exception as e:
            return f"끊김 {pos}/{total} ({pos * 100 // total}%) {e}"
        rn += 1
        if r.status_code != 200 or len(r.content) != end - pos + 1:
            return f"실패 {pos}/{total} ({pos * 100 // total}%) HTTP {r.status_code} {len(r.content)}B"
        pos = end + 1
    return f"끝까지 OK {total}B {time.time() - t0:.1f}s ({rn}조각)"


vis = {c: visitor(c) for c in C}
ids = {"dQw4w9WgXcQ": "Rick", "kJQP7kiw5Fk": "Despacito"}
try:
    from ytmusicapi import YTMusic
    yt = YTMusic(language="ko", location="KR")
    for q in ["범진 인사", "아이유 밤편지", "로이킴 봄봄봄"]:
        for kind in ["songs", "videos"]:
            for r in yt.search(q, filter=kind, limit=3)[:1]:
                if r.get("videoId"):
                    ids[r["videoId"]] = f"[{kind}] {r.get('title')} / {r.get('videoType')}"
except Exception as e:
    p("ytmusic err", e)

for vid, name in ids.items():
    p(f"\n== {vid} {name}")
    for c in C:
        try:
            j = player(c, vid, vis[c])
        except Exception as e:
            p(" ", c, "ERR", e); continue
        ps = j.get("playabilityStatus", {})
        sd = j.get("streamingData", {})
        if ps.get("status") != "OK":
            p(" ", c, ps.get("status"), (ps.get("reason") or "")[:50]); continue
        aud = [f for f in sd.get("adaptiveFormats", []) if f.get("mimeType", "").startswith("audio")]
        p(" ", c, "len", j.get("videoDetails", {}).get("lengthSeconds"), "s")
        for f in aud:
            p(f"    itag {f.get('itag')} drc={f.get('isDrc', False)} xtags={f.get('xtags', '-')[:24]} track={(f.get('audioTrack') or {}).get('displayName', '-')} "
              f"bytes={f.get('contentLength')} dur={f.get('approxDurationMs')} kbps={int(f.get('averageBitrate', 0)) // 1000} url={'Y' if f.get('url') else 'N'}")
        # 앱이 고르는 소리(Opus 최고)와 AAC를 끝까지 받아 봄 — 첫 두 곡만 (시간)
        if vid in list(ids)[:4]:
            for itag in (251, 140):
                f = next((x for x in aud if x.get("itag") == itag and not x.get("isDrc") and x.get("url")), None)
                if f:
                    p(f"    받기 {itag}:", full(f["url"] + "&cpn=" + cpn(), C[c]["ua"], int(f["contentLength"])))
        time.sleep(0.5)
log.close()
