"""라디오 편성 원본 저장 (앱 읽기 코드 시험용) + 받은 시각"""
import os, sys, datetime, requests
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
UA = "Mozilla/5.0 (Linux; Android 15) FeatherMusic"
J = {
 "kbs": "https://static.api.kbs.co.kr/mediafactory/v1/schedule/onair_now?local_station_code=00&channel_code=21,22,23,24,25,26",
 "mbc": "https://miniapi.imbc.com/Schedule/schedulelist",
 "sbs": "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common",
 "cbs": "https://cbs.co.kr/schedule/all/ajax",
 "ebs": "https://www.ebs.co.kr/onair/cururentOnair.json?channelCd=RADIO&nowDate=",
 "febc": "https://seoul.febc.net/api/stream/current?channelId=175",
 "bbs": "https://www.bbs.or.kr/HOME2/?ACT=ONAIR&pType=RADIO",
 "tbn_daegu": "https://www.tbn.or.kr/onair/tbnlive.tbn?area_code=4",
 "tbn_kyungbuk": "https://www.tbn.or.kr/onair/tbnlive.tbn?area_code=11",
}
lines = [f"at {int(datetime.datetime.now().timestamp()*1000)}"]
for k, u in J.items():
    try:
        r = requests.get(u, headers={"User-Agent": UA, "Accept-Encoding": "gzip"}, timeout=15)
        open(os.path.join(out, f"raw_{k}.txt"), "w", encoding="utf-8").write(r.text)
        lines.append(f"{k} {r.status_code} {len(r.text)} enc={r.headers.get('content-encoding')} wire={r.headers.get('content-length')}")
    except Exception as e:
        lines.append(f"{k} 실패 {e}")
open(os.path.join(out, "radio_raw.txt"), "w").write("\n".join(lines) + "\n"); print("\n".join(lines))
