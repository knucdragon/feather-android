"""앱의 SongFinder 그대로(finder.jar) 실시간 라디오 12초를 물어봄"""
import os, sys, subprocess, requests, datetime
sys.path.insert(0, os.path.dirname(__file__))
import radio_check_lib as L
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
KST = datetime.timezone(datetime.timedelta(hours=9)); log = []
subprocess.run("which ffmpeg || (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg)", shell=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
st = {s[0]: s for s in L.S}
def mbc(): return requests.get("https://miniapi.imbc.com/music/somitem?rtype=json", timeout=10).text.replace("\r\n", "")[:230]
JAR = os.path.join(os.path.dirname(__file__), "finder.jar")
# 작은 스피커에서 나와 방 안을 거쳐 폰 마이크로 들어온 소리 흉내: 저음·고음 깎기 + 울림 + 잡음 + 작게
ROOM = "highpass=f=250,lowpass=f=5500,aecho=0.8:0.7:23|47|89:0.35|0.25|0.18,volume=%s[a];anoisesrc=color=pink:amplitude=%s:sample_rate=16000[n];[a][n]amix=inputs=2:duration=first:normalize=0"
def room(sec, vol, noise):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", "16000", "-ac", "1", "-i", "/tmp/r.pcm", "-filter_complex", "[0:a]" + ROOM % (vol, noise), "-t", str(sec), "-ar", "16000", "-ac", "1", "-f", "s16le", "/tmp/m.pcm"], timeout=60)
    import time; time.sleep(2)
    return subprocess.run(["java", "-jar", JAR, "/tmp/m.pcm"], capture_output=True, text=True, timeout=60).stdout.split("/ http")[0].strip()
for rnd in range(3):
    for sid in ["mbc-mfm", "kbs-25", "kbs-22", "cbs-939", "tbn-daegu", "febc", "bbs"]:
        t = datetime.datetime.now(KST).strftime("%H:%M:%S")
        try:
            u = L.resolve(st[sid][1], st[sid][2])
            r = subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-user_agent", L.UA, "-i", u, "-t", "12", "-vn", "-ac", "1", "-ar", "16000", "-f", "s16le", "/tmp/r.pcm"], capture_output=True, text=True, timeout=60)
            if r.returncode: log.append(f"{t} {sid} 녹음 실패"); continue
            log.append(f"{t} {sid} " + subprocess.run(["java", "-jar", os.path.join(os.path.dirname(__file__), "finder.jar"), "/tmp/r.pcm"], capture_output=True, text=True, timeout=60).stdout.strip())
            log.append("      방 안 6초: " + room(6, 0.3, 0.01))
            log.append("      방 안 12초: " + room(12, 0.3, 0.01))
            log.append("      시끄러운 곳 12초: " + room(12, 0.2, 0.05))
            if sid == "mbc-mfm": log.append("   정답 " + mbc())
        except Exception as e: log.append(f"{t} {sid} 실패 {type(e).__name__}")
open(os.path.join(out, "finder.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")
