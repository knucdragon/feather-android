#!/usr/bin/env python3
"""앱 안 업데이트 등록 (GitHub 자동 빌드에서 실행) — 우리아이 앨범 scripts/publish-update.py와 같은 방식

1) 새 APK를 Firebase 저장소 feather/ 에 올리고, 추측할 수 없는 열쇠(토큰)를 붙인 받기 주소를 만듦
2) feather/update.json 에 새 버전 정보를 적음 (고정 열쇠 — 앱 Updater.kt INFO_TOKEN과 같은 값)
   → 앱이 열릴 때 '새 버전이 있어요' 창
3) 예전 APK는 최근 3개만 남기고 지움
4) feather/feather-latest.apk 를 새 APK로 덮어씀 (고정 열쇠 LATEST_TOKEN — 설치 안내 페이지의 '최신 버전 받기' 주소가 바뀌지 않음)

필요한 환경값: TOKEN(구글 액세스 토큰), BUCKET, INFO_TOKEN, CODE(versionCode), NAME(versionName), LATEST_TOKEN(없으면 4 건너뜀)
쓰는 법: python3 tools/publish_update.py <apk 파일>
"""
import hashlib
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid

PREFIX = "feather/"
KEEP = 3


def call(method, url, data=None, ctype="application/json", raw=False):
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", "Bearer " + os.environ["TOKEN"])
    if data is not None:
        req.add_header("Content-Type", ctype)
    with urllib.request.urlopen(req, timeout=300) as r:
        body = r.read()
        if raw:
            return body
        return json.loads(body) if body else {}


def upload(bucket, obj, data, ctype, token, extra=None):
    q = urllib.parse.quote(obj, safe="")
    call("POST", f"https://storage.googleapis.com/upload/storage/v1/b/{bucket}/o?uploadType=media&name={q}", data, ctype)
    meta = {"metadata": {"firebaseStorageDownloadTokens": token}}
    meta.update(extra or {})
    call("PATCH", f"https://storage.googleapis.com/storage/v1/b/{bucket}/o/{q}", json.dumps(meta).encode())
    return f"https://firebasestorage.googleapis.com/v0/b/{bucket}/o/{q}?alt=media&token={token}"


def main():
    apk = sys.argv[1]
    bucket = os.environ["BUCKET"]
    code = int(os.environ["CODE"])
    name = os.environ["NAME"]
    data = open(apk, "rb").read()
    sha = hashlib.sha256(data).hexdigest()
    file_name = f"feather-{name}.apk"
    obj = PREFIX + file_name

    # 지난 버전 정보 (지울 APK 목록)
    info_obj = urllib.parse.quote(PREFIX + "update.json", safe="")
    try:
        prev = json.loads(call("GET", f"https://storage.googleapis.com/storage/v1/b/{bucket}/o/{info_obj}?alt=media", raw=True))
    except urllib.error.HTTPError:
        prev = {}
    if int(prev.get("versionCode", 0)) >= code:
        print(f"이미 같은 버전 이상이 올라가 있음 ({prev.get('versionName')}) — 건너뜀")
        return

    url = upload(bucket, obj, data, "application/vnd.android.package-archive", str(uuid.uuid4()),
                 {"contentDisposition": f'attachment; filename="{file_name}"'})
    print(f"올림: gs://{bucket}/{obj} ({len(data):,} bytes)")

    try:
        notes = subprocess.check_output(["git", "log", "-1", "--pretty=%s"], text=True).strip()[:200]
    except Exception:
        notes = ""
    files = [obj] + [f for f in prev.get("files", []) if f != obj]
    keep, drop = files[:KEEP], files[KEEP:]
    info = {"versionCode": code, "versionName": name, "url": url, "size": len(data), "sha256": sha, "notes": notes, "files": keep}
    upload(bucket, PREFIX + "update.json", json.dumps(info, ensure_ascii=False).encode(), "application/json; charset=utf-8",
           os.environ["INFO_TOKEN"], {"cacheControl": "no-cache, max-age=0"})
    print(f"새 버전 알림 등록: {name} (번호 {code}) — {notes}")

    # 설치 안내 페이지용 고정 주소 — 매번 같은 이름·열쇠로 덮어써서 링크 하나로 항상 최신 버전
    latest_token = os.environ.get("LATEST_TOKEN", "")
    if latest_token:
        upload(bucket, PREFIX + "feather-latest.apk", data, "application/vnd.android.package-archive", latest_token,
               {"contentDisposition": 'attachment; filename="feather-browser.apk"', "cacheControl": "no-cache, max-age=0"})
        print(f"최신 버전 고정 주소 갱신: {PREFIX}feather-latest.apk ({name})")

    for old in drop:
        try:
            call("DELETE", f"https://storage.googleapis.com/storage/v1/b/{bucket}/o/{urllib.parse.quote(old, safe='')}")
            print("지움:", old)
        except urllib.error.HTTPError as e:
            print("못 지움:", old, e.code)


if __name__ == "__main__":
    main()
