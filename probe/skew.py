"""맞는 답/틀린 답 가르기: 겹치지 않는 두 구간을 물어 matches 값 비교"""
import os, sys, subprocess, requests, datetime, base64, uuid, time, json
sys.path.insert(0, os.path.dirname(__file__))
import numpy as np
import radio_check_lib as L
out = sys.argv[1]; os.makedirs(out, exist_ok=True); log = []
subprocess.run("which ffmpeg || (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg)", shell=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
JAR = os.path.join(os.path.dirname(__file__), "finder.jar")
def ask(x):
    x.astype("<i2").tofile("/tmp/x.pcm"); subprocess.run(["java", "-jar", JAR, "/tmp/x.pcm", "/tmp/x.sig"], capture_output=True)
    n = min(len(x), 192000)//128*128; u = "data:audio/vnd.shazam.sig;base64," + base64.b64encode(open("/tmp/x.sig", "rb").read()).decode()
    for i in range(6):
        time.sleep(2 + 3*i)
        r = requests.post(f"https://amp.shazam.com/discovery/v5/ko-KR/KR/android/-/tag/{str(uuid.uuid4()).upper()}/{str(uuid.uuid4()).upper()}?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3",
            json={"timezone":"Asia/Seoul","signature":{"uri":u,"samplems":n*1000//16000},"timestamp":int(time.time()*1000),"context":{},"geolocation":{}},
            headers={"X-Shazam-Platform":"IPHONE","X-Shazam-AppVersion":"14.1.0","Accept-Language":"ko-KR","User-Agent":"Dalvik/2.1.0 (Linux; U; Android 15)"}, timeout=20)
        if r.status_code == 200: break
    else: return "429"
    j = r.json(); t = j.get("track") or {}
    return f"{t.get('title')} / {t.get('subtitle')} | n={len(j.get('matches') or [])} " + json.dumps([{k: v for k, v in m.items() if k != 'id'} for m in (j.get('matches') or [])[:3]])
def both(name, x):
    log.append(f"{datetime.datetime.now():%M:%S} {name}\n   앞 6초  {ask(x[:96000])}\n   앞 12초 {ask(x[:192000])}\n   뒤 12초 {ask(x[-192000:])}")
t = np.arange(16000*24)/16000; r = np.random.default_rng(0)
def beep(f, on, per): return np.where((t % per) < on, 9000*np.sin(2*np.pi*f*t), 0)
for nm, x in [("삐 1000Hz 1초", beep(1000,.1,1)), ("삐 440Hz 1초", beep(440,.05,1)), ("삐 800Hz 0.5초", beep(800,.1,.5)), ("이어진 음", beep(600,1,1)), ("잡음", r.normal(0,1500,len(t))), ("화음 깜빡", beep(440,.3,.6)/3+beep(554,.3,.6)/3+beep(659,.3,.6)/3)]:
    both(nm, x)
st = {s[0]: s for s in L.S}
for rnd in range(3):
    for sid in ["mbc-mfm", "kbs-21", "kbs-25", "kbs-22", "cbs-939", "tbn-daegu", "febc", "bbs", "ebs-fm"]:
        if sid not in st: continue
        try:
            subprocess.run(["ffmpeg","-y","-loglevel","error","-user_agent",L.UA,"-i",L.resolve(st[sid][1],st[sid][2]),"-t","24","-vn","-ac","1","-ar","16000","-f","s16le","/tmp/r.pcm"],timeout=70,check=True)
            both(sid, np.fromfile("/tmp/r.pcm","<i2"))
        except Exception as e: log.append(f"{sid} 실패 {type(e).__name__}")
open(os.path.join(out,"skew.txt"),"w",encoding="utf-8").write("\n".join(log)+"\n")
