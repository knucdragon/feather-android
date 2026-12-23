"""깃털x 모바일 자동 업데이트 확인 — 사이트의 update.json을 받고, 앱과 같은 드라이브 주소로 APK를 받아 sha256이 맞는지"""
import sys, json, hashlib, urllib.request
out = sys.argv[1]
lines = []
def get(u):
    r = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60)
    return r.status, r.headers.get("Content-Type", ""), r.read()
st, ct, body = get("https://knucdragon.github.io/featherx-mobile/update.json")
doc = json.loads(body)
lines.append(f"update.json {st} {len(body)}B")
for pkg, a in doc["apps"].items():
    for u in (f"https://drive.usercontent.google.com/download?id={a['drive']}&export=download&confirm=t",
              f"https://drive.google.com/uc?export=download&id={a['drive']}&confirm=t"):
        try:
            st, ct, data = get(u)
            sha = hashlib.sha256(data).hexdigest()
            ok = "OK" if sha == a["sha256"] and len(data) == a["size"] else "FAIL"
            lines.append(f"{ok} {pkg} {a['ver']} {u.split('/')[2]} {st} {ct} {len(data)}B")
        except Exception as e:
            lines.append(f"FAIL {pkg} {u.split('/')[2]} {e}")
open(out + "/release_check.md", "w").write("\n".join(lines) + "\n")
print("\n".join(lines))
