"""uiautomator 화면 정보에서 글자(또는 설명)가 같은 칸을 찾아 가운데 좌표를 출력 (누를 수 있는 칸 먼저)"""
import re
import sys
import xml.etree.ElementTree as ET

path, want = sys.argv[1], sys.argv[2]
# 셋째 값 first = 화면 위쪽(먼저 나온) 칸, 없으면 마지막 칸
pick = 0 if len(sys.argv) > 3 and sys.argv[3] == "first" else -1
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(0)
parent = {c: p for p in root.iter() for c in p}


def clickable(n):
    while n is not None:
        if n.get("clickable") == "true":
            return True
        n = parent.get(n)
    return False


hits = []
for n in root.iter("node"):
    t = (n.get("text") or "").strip()
    d = (n.get("content-desc") or "").strip()
    if t == want or d == want:
        m = re.findall(r"\d+", n.get("bounds") or "")
        if len(m) == 4:
            x1, y1, x2, y2 = map(int, m)
            hits.append((clickable(n), (x1 + x2) // 2, (y1 + y2) // 2))
if hits:
    good = [h for h in hits if h[0]] or hits
    print(good[pick][1], good[pick][2])
