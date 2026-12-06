#!/usr/bin/env python3
"""
깃털 튜브 글꼴 줄이기 — 앱에서 실제로 쓰는 글자만 남김 (APK 21MB → 6MB 언저리)

- 토스페이스(그림 글자, 원본 12.7MB): 코드에 적힌 그림 글자만
- 페이퍼로지(제목, 원본 1.3MB ×2): 코드에 적힌 글자 + 영문·숫자·기호
  (제목·머리말은 모두 코드에 적힌 고정 글자라서. 혹시 빠진 글자는 폰 기본 글꼴로 자연스럽게 대신 나옴)
- 프리텐다드(본문)는 영상 제목·댓글처럼 아무 글자나 나오므로 그대로 둠

원본: tube/fonts-src/ (APK에 안 들어감) → 결과: tube/src/main/res/font/
코드에 그림 글자·제목 글자를 새로 넣었으면 다시 돌림 (CI도 빌드 전에 돌림)
    python3 tube/tools/subset_fonts.py
"""
import pathlib
import sys

from fontTools import subset
from fontTools.ttLib import TTFont

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "fonts-src"
OUT = ROOT / "src" / "main" / "res" / "font"


def used_chars() -> set:
    chars = set()
    for p in list((ROOT / "src").rglob("*.kt")) + list((ROOT / "src").rglob("*.xml")):
        chars.update(p.read_text(encoding="utf-8", errors="ignore"))
    return {c for c in chars if ord(c) >= 0x20}


def make(name: str, keep: set) -> None:
    src = SRC / f"{name}.ttf"
    font = TTFont(str(src))
    cmap = font.getBestCmap()
    uni = sorted(ord(c) for c in keep if ord(c) in cmap)
    opts = subset.Options()
    opts.layout_features = ["*"]  # 그림 글자 묶음(ZWJ)·글자 사이 간격 그대로
    opts.name_IDs = ["*"]
    opts.notdef_outline = True
    opts.glyph_names = False
    opts.hinting = True
    opts.legacy_kern = True
    sub = subset.Subsetter(opts)
    sub.populate(unicodes=uni)
    sub.subset(font)
    out = OUT / f"{name}.ttf"
    font.save(str(out))
    print(f"{name}: {len(uni)}자 · {src.stat().st_size // 1024}KB → {out.stat().st_size // 1024}KB")


def main() -> int:
    chars = used_chars()
    # 그림 글자 묶음에 쓰는 보이지 않는 글자 (VS16·ZWJ·피부색 등)
    emoji = chars | {"️", "‍", "⃣"}
    make("tossface", emoji)
    ascii_ = {chr(c) for c in range(0x20, 0x7F)}
    extra = set("·…‘’“”–—•※→←↑↓✓")
    for n in ("paperlogy_bold", "paperlogy_medium"):
        make(n, chars | ascii_ | extra)
    return 0


if __name__ == "__main__":
    sys.exit(main())
