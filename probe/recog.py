"""음악 인식 시험: 실시간 라디오 12초를 AudD(문서에 공개된 test 토큰, 하루 10번)로 — 최대 9번"""
import os, sys, subprocess, requests, datetime
sys.path.insert(0, os.path.dirname(__file__))
import radio_check_lib as L
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
KST = datetime.timezone(datetime.timedelta(hours=9)); log = []
if subprocess.run(["which", "ffmpeg"], capture_output=True).returncode:
    subprocess.run("sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg", shell=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
st = {s[0]: s for s in L.S}
for sid in ["mbc-mfm", "sbs-power", "kbs-25", "kbs-24", "kbs-22", "cbs-939", "tbn-daegu", "kbs-25", "cbs-939"]:
    t = datetime.datetime.now(KST).strftime("%H:%M:%S")
    try:
        f = os.path.join("/tmp", "r.mp3"); u = L.resolve(st[sid][1], st[sid][2])
        r = subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-user_agent", L.UA, "-i", u, "-t", "12", "-vn", "-ac", "1", "-ar", "44100", "-b:a", "96k", f], capture_output=True, text=True, timeout=90)
        if r.returncode: log.append(f"{t} {sid} 녹음 실패 {r.returncode}"); continue
        j = requests.post("https://api.audd.io/", data={"api_token": "test"}, files={"file": open(f, "rb")}, timeout=40).json()
        s = j.get("result")
        log.append(f"{t} {sid} {os.path.getsize(f)}B {j.get('status')} " + (f"{s.get('title')} / {s.get('artist')} / {s.get('timecode')}" if s else f"못 찾음 {j.get('error')}"))
    except Exception as e:
        log.append(f"{t} {sid} 실패 {type(e).__name__}")
    if sid == "mbc-mfm":
        log.append("   MBC 정답: " + requests.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10).text.replace("\r\n", " ")[:250])
    if sid == "sbs-power":
        try:
            m = datetime.datetime.now(KST); d = m.strftime("%Y%m%d")
            sc = requests.get("https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", timeout=10).json()["schedule"]["power"]
            def mm(x): a, b = x.split(":"); return int(a)*60+int(b)
            n = m.hour*60+m.minute
            p = next(x for x in sc if mm(x["start_time"]) <= n < (mm(x["end_time"]) or 1440))
            pl = requests.get(f"https://apis.sbs.co.kr/radio-api/playlist/{p['vod_id']}/{d}", timeout=10).json()["data"]["playlist"][-2:]
            log.append("   SBS 정답: " + " | ".join(f"{x['START_TIME']}~{x['END_TIME']} {x['SONG_TITLE']} / {x['DISPLAY_NAME']}" for x in pl))
        except Exception as e: log.append(f"   SBS 정답 실패 {type(e).__name__}")
open(os.path.join(out, "recog.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
