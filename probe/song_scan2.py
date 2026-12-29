"""라디오 지금 곡 2차 — MBC somitem 반복, 방송 소리 조각 안 곡 정보(ID3·ICY), CBS·SBS 페이지"""
import os, re, sys, json, time, datetime, urllib.parse, requests
sys.path.insert(0, os.path.dirname(__file__))
import radio_check_lib as L

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15; SM-S938N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
S = requests.Session(); S.headers.update({"User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9"})
log = [f"at {datetime.datetime.now().isoformat()}"]


def get(u, **kw):
    try:
        r = S.get(u, timeout=15, **kw)
        return r.status_code, r
    except Exception as e:
        return -1, e


# 1) MBC — 전체·채널별 매개변수
for u in ["https://miniapi.imbc.com/music/somitem?rtype=json",
          "https://miniapi.imbc.com/music/somitem?rtype=json&channel=sfm",
          "https://miniapi.imbc.com/music/somitem?rtype=json&channel=chm",
          "https://miniapi.imbc.com/music/somitem?rtype=json&Channel=STFM",
          "https://miniapi.imbc.com/music/somlist?rtype=json&channel=FM4U",
          "https://miniapi.imbc.com/music/somlist?rtype=json"]:
    c, r = get(u)
    log.append(f"mbc {c} {u}\n   {r.text[:600] if c == 200 else ''}")

# 2) 소리 조각 안 곡 정보 (HLS 목록 태그, ID3, ICY)
pick = {"kbs-25", "kbs-22", "sbs-power", "sbs-love", "mbc-mfm", "cbs-939", "cbs-981", "ebs-fm", "bbs", "febc", "tbn-daegu", "ytn", "gugak"}
for sid, how, key in L.S:
    if sid not in pick:
        continue
    try:
        u = L.resolve(how, key)
        c, r = get(u); text = r.text
        if "#EXT-X-STREAM-INF" in text:
            sub = [l for l in text.splitlines() if l and not l.startswith("#")][0]
            u = urllib.parse.urljoin(r.url, sub); c, r = get(u); text = r.text
        tags = sorted({l.split(":")[0] for l in text.splitlines() if l.startswith("#")})
        odd = [l[:200] for l in text.splitlines() if l.startswith("#") and not re.match(r"#EXT(M3U|-X-VERSION|-X-TARGETDURATION|-X-MEDIA-SEQUENCE|INF|-X-DISCONTINUITY-SEQUENCE|-X-PROGRAM-DATE-TIME|-X-KEY|-X-INDEPENDENT-SEGMENTS|-X-ALLOW-CACHE)", l)]
        segs = [l for l in text.splitlines() if l and not l.startswith("#")]
        seg = urllib.parse.urljoin(r.url, segs[-1])
        c2, r2 = get(seg)
        b = r2.content if c2 == 200 else b""
        id3 = b.count(b"ID3"); found = []
        for fr in (b"TIT2", b"TPE1", b"TXXX", b"PRIV", b"StreamTitle", b"title", b"artist"):
            i = b.find(fr)
            if i >= 0:
                found.append(f"{fr.decode()}@{i}:{b[i:i+120]!r}")
        log.append(f"seg {sid} 태그={tags} 특이={odd[:5]} 조각={len(b)}B ID3={id3} {found[:4]}")
    except Exception as e:
        log.append(f"seg {sid} 실패 {type(e).__name__} {str(e)[:120]}")

# ICY (Shoutcast 식) — HLS 아닌 경우만 의미, 그래도 시도
for sid, u in [("ytn-icy", "https://radiolive.ytn.co.kr/radio/_definst_/20211118_fmlive/playlist.m3u8")]:
    c, r = get(u, headers={"Icy-MetaData": "1"})
    log.append(f"icy {sid} {c} icy-metaint={getattr(r, 'headers', {}).get('icy-metaint') if c == 200 else ''}")

# 3) CBS 온에어 페이지, SBS 프로그램 선곡표 페이지
for name, u in [("cbs_musicfm", "https://www.cbs.co.kr/onair/musicfm"), ("cbs_fm", "https://www.cbs.co.kr/onair/fm"),
                ("sbs_prog", "https://programs.sbs.co.kr/radio/lovegame"), ("sbs_prog_ml", "https://programs.sbs.co.kr/radio/lovegame/musiclist"),
                ("kbs_cool", "https://program.kbs.co.kr/2fm/radio/kbs2fm-song/mobile/index.html")]:
    c, r = get(u)
    if c == 200:
        t = r.text
        open(os.path.join(out, f"p2_{name}.html"), "w", encoding="utf-8").write(t)
        ctx = []
        for m in re.finditer(r"(?i)(선곡|곡명|가수|song|music_?list|nowplay|playlist)", t):
            ctx.append(t[max(0, m.start() - 80):m.end() + 120].replace("\n", " "))
            if len(ctx) > 12:
                break
        apis = sorted(set(re.findall(r"https?://[a-z0-9.\-]*(?:api|apis)[a-z0-9.\-]*\.[a-z.]+/[^\"'\s<>]{3,120}", t)))[:30]
        log.append(f"page {name} {c} {len(t)} api={apis}\n   " + "\n   ".join(ctx))
        for s in re.findall(r"""<script[^>]+src=["']([^"']+)["']""", t)[:30]:
            ju = urllib.parse.urljoin(r.url, s)
            if not any(k in ju for k in ("cbs.co.kr", "sbs.co.kr", "kbs.co.kr")):
                continue
            c3, r3 = get(ju)
            if c3 != 200:
                continue
            js = r3.text
            for m in re.finditer(r"(?i)(musiclist|music_list|song|선곡|nowplay|selection)", js):
                log.append(f"   js {ju.rsplit('/', 1)[-1][:40]}: {js[max(0, m.start() - 100):m.end() + 160]!r}"[:420])
                break
            for a in sorted(set(re.findall(r"""["'`](https?://[^"'`\s]*api[^"'`\s]{3,120}|/api/[^"'`\s]{3,100})["'`]""", js)))[:25]:
                log.append(f"   jsapi {ju.rsplit('/', 1)[-1][:30]}: {a}")
    else:
        log.append(f"page {name} {c}")

open(os.path.join(out, "song_scan2.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
print("\n".join(log))
