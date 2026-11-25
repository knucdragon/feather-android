#!/bin/sh
# PC판 깃털 화면(새 탭·즐겨찾기·방문 기록)을 그대로 가져옴 — 안드로이드 전용 손질은 ui/android/*에서
set -e
PC=${1:-../feather-browser}
A=app/src/main/assets/ui
cp "$PC/ui/common.css" "$PC/ui/feather.svg" "$A/"
for f in newtab.html bookmarks.html history.html pages.js pages.css; do cp "$PC/ui/pages/$f" "$A/pages/"; done
for w in Regular SemiBold Bold; do cp "$PC/ui/fonts/Pretendard-$w.subset.woff2" "$A/fonts/Pretendard-$w.woff2"; done
cp "$PC/ui/fonts/Pretendard-LICENSE.txt" "$A/fonts/"
echo "ui synced from $PC"
