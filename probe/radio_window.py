"""라디오 HLS 창 크기: 조각 길이·개수·창 길이 (실시간 위치를 얼마나 뒤로 둘지 정하려고)"""
import os, re, sys, urllib.parse, concurrent.futures, importlib.util
spec = importlib.util.spec_from_file_location("rc", os.path.join(os.path.dirname(__file__), "radio_check_lib.py"))
rc = importlib.util.module_from_spec(spec); spec.loader.exec_module(rc)
out = sys.argv[1]; os.makedirs(out, exist_ok=True)

def one(s):
    sid, how, key = s
    try:
        u = rc.resolve(how, key)
        for _ in range(3):
            t = rc.get(u)[0].decode(errors="ignore")
            if "#EXTINF" in t:
                d = [float(x) for x in re.findall(r"#EXTINF:([\d.]+)", t)]
                td = re.search(r"#EXT-X-TARGETDURATION:(\d+)", t)
                hb = re.search(r"HOLD-BACK=([\d.]+)", t)
                return f"{sid:14s} 조각 {len(d)}개 × 약 {sum(d)/len(d):.1f}초 = 창 {sum(d):.0f}초 · TARGET {td.group(1) if td else '-'}" + (f" · HOLD-BACK {hb.group(1)}" if hb else "")
            lines = [v.strip() for v in t.splitlines() if v.strip() and not v.startswith("#")]
            u = urllib.parse.urljoin(u, lines[0])
        return f"{sid:14s} 목록 깊이 초과"
    except Exception as e:
        return f"{sid:14s} 실패 {type(e).__name__}"

with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
    rows = list(ex.map(one, [s for s in rc.S if not s[0].startswith(("kbs-30", "cpbc", "kookbang"))]))
open(os.path.join(out, "radio_window.txt"), "w", encoding="utf-8").write("\n".join(rows) + "\n")
print("\n".join(rows))
