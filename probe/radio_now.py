"""라디오 지금 방송(프로그램) 정보: 방송사 공식 편성 응답 구조와 지금 방송 계산 확인"""
import json, os, re, sys, datetime, concurrent.futures
import requests
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15) FeatherMusic"
KST = datetime.timezone(datetime.timedelta(hours=9))
now = datetime.datetime.now(KST)
L = [f"지금 {now:%Y-%m-%d %H:%M} KST"]
def get(u, t=12):
    r = requests.get(u, headers={"User-Agent": UA}, timeout=t); return r.status_code, r.headers.get("content-type",""), r.text
def short(o, n=700): return json.dumps(o, ensure_ascii=False)[:n]
def cut(s): return re.sub(r"([?&](?:token|Policy|Signature|Key-Pair-Id|auth)[^=]*=)[^&\"']+", r"\1…", s)
def run(name, url, fn):
    try:
        st, ct, t = get(url)
        L.append(f"== {name} {st} {ct} {len(t)}B")
        fn(t)
    except Exception as e:
        L.append(f"== {name} 실패 {type(e).__name__}: {str(e)[:120]}")
def kbs(t):
    j = json.loads(t)
    for ch in j:
        rows = ch.get("schedules") or []
        L.append(f"  ch {ch.get('channel_code')} local {ch.get('local_station_code')} keys={list(ch.keys())[:10]} rows={len(rows)}")
        for r in rows[:2]:
            L.append("    " + short({k: r.get(k) for k in ['channel_code','local_station_code','program_planned_date','program_planned_start_time','program_planned_end_time','program_title','image_w','image_h']}, 400))
def sbs(t):
    j = json.loads(t); s = j.get("schedule") or {}
    L.append(f"  top={list(j.keys())[:12]} schedule keys={list(s.keys())}")
    for k, rows in s.items():
        on = [r for r in rows if r.get("onair_flag") == "Y"]
        L.append(f"  {k}: {len(rows)}개, onair={len(on)} 예: " + short({kk: (on or rows)[0].get(kk) for kk in ['channel','title','start_time','end_time','onair_flag','hom_url']} if rows else {}, 300))
        if on and isinstance(on[0].get('onair'), dict): L.append("    onair keys=" + str(list(on[0]['onair'].keys())[:10]) + " image=" + str(on[0]['onair'].get('image'))[:120])
def mbc(t):
    j = json.loads(t)
    L.append(f"  {len(j)}개, keys={list(j[0].keys()) if j else []}")
    days = "월화수목금토일"; d = days[now.weekday()]; hm = int(now.strftime("%H%M"))
    for ch in ["STFM", "FM4U", "CHAM"]:
        rows = [r for r in j if r.get("Channel") == ch and d in (r.get("LiveDays") or "")]
        cur = [r for r in rows if int(r["StartTime"]) <= hm < (2400 if r["EndTime"] in ("0000","2400") else int(r["EndTime"])) or (int(r["EndTime"]) < int(r["StartTime"]) and (hm >= int(r["StartTime"]) or hm < int(r["EndTime"])))]
        L.append(f"  {ch} 오늘 {len(rows)}개, 지금: " + short([{k: c.get(k) for k in ['ProgramTitle','StartTime','EndTime','LiveDays','MiniAppPicture','ThumbnailPicture']} for c in cur], 400))
def cbs(t):
    j = json.loads(t); L.append(f"  keys={list(j.keys())[:10]}")
    for k in ["fm", "musicfm"]:
        rows = j.get(k) or []
        L.append(f"  {k}: {len(rows)}개 예: " + short({kk: rows[0].get(kk) for kk in ['date','startTime','endTime','title','name']} if rows else {}, 300))
        if rows: L.append("    program keys=" + str(list((rows[0].get('program') or {}).keys())[:12]) + " image=" + short((rows[0].get('program') or {}).get('image'), 300))
def ebs(t):
    j = json.loads(t); L.append(f"  keys={list(j.keys())[:10]}"); L.append("  nowProgram=" + short(j.get("nowProgram"), 600))
def febc(t):
    j = json.loads(t); L.append("  " + short(j, 600))
def html(tag_title, tag_time):
    def f(t):
        a = re.search(tag_title, t, re.S); b = re.search(tag_time, t, re.S)
        L.append(f"  제목={a.group(1).strip()[:60] if a else None!r} 시간={b.group(1).strip()[:80] if b else None!r}")
    return f
jobs = [
 ("KBS", "https://static.api.kbs.co.kr/mediafactory/v1/schedule/onair_now?local_station_code=00&channel_code=21,22,23,24,25,26", kbs),
 ("SBS", "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common", sbs),
 ("MBC", "https://miniapi.imbc.com/Schedule/schedulelist", mbc),
 ("CBS", "https://cbs.co.kr/schedule/all/ajax", cbs),
 ("EBS", "https://www.ebs.co.kr/onair/cururentOnair.json?channelCd=RADIO&nowDate=", ebs),
 ("FEBC", "https://seoul.febc.net/api/stream/current?channelId=175", febc),
 ("TBN 대구", "https://www.tbn.or.kr/onair/tbnlive.tbn?area_code=4", html(r'<b id="forumName">(.*?)</b>', r'<span id="mcInfo"[^>]*>(.*?)</span>')),
 ("TBN 경인", "https://www.tbn.or.kr/onair/tbnlive.tbn?area_code=6", html(r'<b id="forumName">(.*?)</b>', r'<span id="mcInfo"[^>]*>(.*?)</span>')),
 ("BBS", "https://www.bbs.or.kr/HOME2/?ACT=ONAIR&pType=RADIO", html(r'<h4 id="ProgramNamePage">(.*?)</h4>', r'id="BroadCastTimePage">(.*?)</span>')),
]
for name, url, fn in jobs: run(name, url, fn)
txt = cut("\n".join(L)) + "\n"
open(os.path.join(out, "radio_now.txt"), "w", encoding="utf-8").write(txt); print(txt)
