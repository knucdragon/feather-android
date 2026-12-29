"""앱의 SongFinder 그대로(finder.jar) 실시간 라디오 12초를 물어봄"""
import os, sys, subprocess, requests, datetime
sys.path.insert(0, os.path.dirname(__file__))
import radio_check_lib as L
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
KST = datetime.timezone(datetime.timedelta(hours=9)); log = []
subprocess.run("which ffmpeg || (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg)", shell=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
st = {s[0]: s for s in L.S}
def mbc(): return requests.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10).text.replace("\r\n", "")[:230]
for rnd in range(4):
    for sid in ["mbc-mfm", "kbs-25", "kbs-24", "kbs-22", "cbs-939", "tbn-daegu", "tbn-busan", "ebs-fm", "gugak", "febc", "bbs"]:
        t = datetime.datetime.now(KST).strftime("%H:%M:%S")
        try:
            u = L.resolve(st[sid][1], st[sid][2])
            r = subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-user_agent", L.UA, "-i", u, "-t", "12", "-vn", "-ac", "1", "-ar", "16000", "-f", "s16le", "/tmp/r.pcm"], capture_output=True, text=True, timeout=60)
            if r.returncode: log.append(f"{t} {sid} 녹음 실패"); continue
            log.append(f"{t} {sid} " + subprocess.run(["java", "-jar", os.path.join(os.path.dirname(__file__), "finder.jar"), "/tmp/r.pcm"], capture_output=True, text=True, timeout=60).stdout.strip())
            if sid == "mbc-mfm": log.append("   정답 " + mbc())
        except Exception as e: log.append(f"{t} {sid} 실패 {type(e).__name__}")
open(os.path.join(out, "finder.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
