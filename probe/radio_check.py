"""라디오 실시간 방송: 공식 주소 → HLS 목록 → 첫 소리 조각까지 (주소·토큰은 출력하지 않음)"""
import json, os, re, sys, urllib.parse, concurrent.futures
import requests

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15) FeatherMusic"
S = [(f"tbn-{k}", "fixed", f"https://www.tbn.it.kr/{k}/myStream/playlist.m3u8") for k in ["busan","ulsan","gyeongnam","gwangju","jeonbuk","daejeon","chungbuk","chungnam","gangwon","jeju"]] + [
    ("febc-daegu", "fixed", "https://mlive3.febc.net/live5/daegulive/playlist.m3u8"),
    ("kbs-23", "kbs", "23"), ("kbs-26", "kbs", "26"),
    ("tbn-daegu", "fixed", "https://www.tbn.it.kr/daegu/myStream/playlist.m3u8"),
    ("tbn-kyungbuk", "fixed", "https://www.tbn.it.kr/kyungbuk/myStream/playlist.m3u8"),
    ("tbn-gyeongin", "fixed", "https://www.tbn.it.kr/gyeongin/myStream/playlist.m3u8"),
    ("kbs-21", "kbs", "21"), ("kbs-22", "kbs", "22"), ("kbs-24", "kbs", "24"), ("kbs-25", "kbs", "25"),
    ("kbs-30_21", "kbs", "30_21"), ("kbs-30_22", "kbs", "30_22"), ("kbs-30_24", "kbs", "30_24"),
    ("mbc-sfm", "mbc", "sfm"), ("mbc-mfm", "mbc", "mfm"), ("mbc-chm", "mbc", "chm"),
    ("dgmbc-am", "fixed", "https://5ee1ec6f32118.streamlock.net/amradio/am/playlist.m3u8"),
    ("dgmbc-fm", "fixed", "https://5ee1ec6f32118.streamlock.net/fmradio/fm/playlist.m3u8"),
    ("sbs-power", "sbs", "powerpc/powerfm"), ("sbs-love", "sbs", "lovepc/lovefm"), ("sbs-gorealra", "sbs", "sbsdmbpc/sbsdmb"),
    ("cbs-981", "fixed", "https://m-aac.cbs.co.kr/mweb_cbs981/_definst_/cbs981.stream/playlist.m3u8"),
    ("cbs-939", "fixed", "https://m-aac.cbs.co.kr/mweb_cbs939/_definst_/cbs939.stream/playlist.m3u8"),
    ("cbs-daegu", "fixed", "https://m-aac.cbs.co.kr/daegu/_definst_/daegu.stream/playlist.m3u8"),
    ("ebs-fm", "ebs", ""),
    ("ytn", "fixed", "https://radiolive.ytn.co.kr/radio/_definst_/20211118_fmlive/playlist.m3u8"),
    ("gugak", "fixed", "https://mgugaklive.nowcdn.co.kr/gugakradio/gugakradio.stream/playlist.m3u8"),
    ("tbs-fm", "fixed", "https://cdnfm.tbs.seoul.kr/tbs/_definst_/tbs_fm_web_360.smil/playlist.m3u8"),
    ("ifm", "fixed", "https://stream.ifm.kr/live/aod1/playlist.m3u8"),
    ("bbs", "fixed", "https://bbslive.clouducs.com/bbsradio-mlive/radio.stream/playlist.m3u8"),
    ("cpbc", "cpbc", ""),
    ("febc", "fixed", "https://mlive3.febc.net/live5/seoulfm/playlist.m3u8"),
    ("kookbang", "fixed", "https://mediaworks.dema.mil.kr/live_edge/audio.sdp/playlist.m3u8"),
]


def get(u, n=262144):
    r = requests.get(u, headers={"User-Agent": UA}, timeout=12)
    r.raise_for_status()
    return r.content[:n], r.headers.get("content-type", "")


def resolve(how, key):
    if how == "fixed":
        return key
    if how == "kbs":
        j = json.loads(get(f"https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/{key}")[0])
        items = j.get("channel_item") or []
        return next(x["service_url"] for x in items if str(x.get("service_url", "")).startswith("http") and ".m3u8" in x["service_url"])
    if how == "mbc":
        b = get(f"https://sminiplay.imbc.com/aacplay.ashx?channel={key}&protocol=M3U8&agent=webapp&callback=__aacplay")[0].decode().strip()
        if b.startswith("http"):
            return b
        m = re.fullmatch(r"__aacplay\((.*)\);?", b, re.S)
        return json.loads(m.group(1))["AACLiveURL"]
    if how == "sbs":
        return get(f"https://apis.sbs.co.kr/play-api/1.0/livestream/{key}?protocol=hls&ssl=Y")[0].decode().strip()
    if how == "ebs":
        b = get("https://www.ebs.co.kr/onair?channelCodeString=radio")[0].decode(errors="ignore")
        return re.search(r"https://liveotu\.ebs\.co\.kr/fm/[^\s\"'<>]+", b).group().replace("&amp;", "&")
    if how == "cpbc":
        j = json.loads(get("https://apis.cpbc.co.kr/play-api/2.0/onair/channel/radio?ssl=Y")[0])
        return j["onair"]["source"]["mediasource"]["mediaurl"]


def check(s):
    sid, how, key = s
    try:
        u = resolve(how, key)
    except Exception as e:
        return f"{sid:14s} 주소 실패 {type(e).__name__}: {str(e)[:60]}"
    try:
        for _ in range(3):
            b, ct = get(u)
            t = b.decode(errors="ignore")
            if not t.startswith("#EXTM3U"):
                return f"{sid:14s} 목록 아님 {ct} {len(b)}B"
            lines = [v.strip() for v in t.splitlines() if v.strip() and not v.startswith("#")]
            child = urllib.parse.urljoin(u, lines[0])
            if "#EXTINF" in t:
                seg, sct = get(child, 65536)
                return f"{sid:14s} OK 조각 {sct} {len(seg)}B · {urllib.parse.urlsplit(u).hostname}"
            u = child
        return f"{sid:14s} 깊이 초과"
    except Exception as e:
        return f"{sid:14s} 재생 실패 {type(e).__name__}: {str(e)[:60]}"


with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
    rows = list(ex.map(check, S))
open(os.path.join(out, "radio_check.txt"), "w", encoding="utf-8").write("\n".join(rows) + "\n")
print("\n".join(rows))
