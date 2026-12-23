#!/usr/bin/env python3
"""깃털 튜브·카튜브 아이콘 — 깃털x 캐릭터 '깃털이' (알 시리즈 방식: 같은 캐릭터에 색과 소품만 다르게)

  깃털 PDF 산호 빨강+문서 / 브라우저 파랑+지구본 / 플레이어 보라+재생 단추 / 뷰 초록+사진
  깃털 튜브 : 딸기 분홍 + 꼬마 텔레비전(안테나·재생 화면)
  카튜브    : 귤 주황 + 꼬마 자동차(문에 재생 표시)
  깃털뮤직  : 포도 보라 + 노란 음표(♫)

  python3 tube/tools/make_icons.py   → 런처 아이콘(적응형 앞면 PNG)·위 막대 로고·미리보기
필요: rsvg-convert, Pillow
"""
import io
import os
import subprocess

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # tube/

APPS = {
    # 이름: (밝은 색, 진한 색, 깃대 색, 소품, 바탕색, 판 폴더)
    "tube": ("#FFA8CB", "#E64980", "#C2255C", "tv", "#FFF0F6", "main"),
    "car": ("#FFC078", "#F76707", "#D9480F", "car", "#FFF4E6", "car"),
    "music": ("#D0BFFF", "#7950F2", "#5F3DC4", "note", "#F3F0FF", "music"),
}

# 깃털이 몸통 (깃털x 공통 모양)
VANE = ("M142 12 C178 44 198 96 194 142 C190 186 160 214 126 216 "
        "C92 214 64 188 62 146 C60 100 92 50 142 12 Z")
NOTCHES = ["M197 70 L160 100 L195 86 Z", "M194 156 L160 182 L188 176 Z",
           "M60 98 L94 116 L61 112 Z", "M68 182 L104 200 L78 198 Z"]


def badge(kind):
    if kind == "tv":
        return (
            '<g transform="translate(188 190) scale(0.86)">'
            # 안테나
            '<path d="M-12 -50 L-30 -80" stroke="#fff" stroke-width="16" stroke-linecap="round"/>'
            '<path d="M14 -50 L34 -80" stroke="#fff" stroke-width="16" stroke-linecap="round"/>'
            '<path d="M-12 -50 L-30 -80" stroke="#495057" stroke-width="7" stroke-linecap="round"/>'
            '<path d="M14 -50 L34 -80" stroke="#495057" stroke-width="7" stroke-linecap="round"/>'
            '<circle cx="-30" cy="-80" r="9" fill="#FFD43B" stroke="#fff" stroke-width="4"/>'
            '<circle cx="34" cy="-80" r="9" fill="#74C0FC" stroke="#fff" stroke-width="4"/>'
            # 다리
            '<path d="M-34 44 L-42 62" stroke="#495057" stroke-width="9" stroke-linecap="round"/>'
            '<path d="M34 44 L42 62" stroke="#495057" stroke-width="9" stroke-linecap="round"/>'
            # 몸통 (흰 테두리로 깃털과 떨어져 보이게)
            '<rect x="-68" y="-58" width="136" height="110" rx="32" fill="#fff"/>'
            '<rect x="-60" y="-50" width="120" height="94" rx="26" fill="#F03E3E"/>'
            '<rect x="-60" y="-50" width="120" height="94" rx="26" fill="none" stroke="#C92A2A" stroke-width="3"/>'
            # 화면 + 재생
            '<rect x="-46" y="-36" width="78" height="66" rx="16" fill="#fff"/>'
            '<path d="M-17 -16 L13 -3 L-17 10 Z" fill="#F03E3E" stroke="#F03E3E" stroke-width="10" stroke-linejoin="round"/>'
            # 손잡이 단추
            '<circle cx="46" cy="-18" r="7" fill="#FFE3E3"/><circle cx="46" cy="6" r="7" fill="#FFE3E3"/>'
            '<ellipse cx="-28" cy="-26" rx="10" ry="5" fill="#fff" opacity="0.0"/>'
            '</g>')
    if kind == "car":
        body = ("M-66 6 Q-66 -10 -50 -12 L-36 -14 L-22 -40 Q-17 -50 -6 -50 H22 Q34 -50 40 -40 "
                "L54 -14 Q66 -11 68 4 V22 Q68 34 56 34 H-54 Q-66 34 -66 22 Z")
        return (
            '<g transform="translate(186 192) scale(0.92)">'
            f'<path d="{body}" fill="#fff" stroke="#fff" stroke-width="18" stroke-linejoin="round"/>'
            f'<path d="{body}" fill="#339AF0"/>'
            f'<path d="{body}" fill="none" stroke="#1C7ED6" stroke-width="3"/>'
            # 창
            '<path d="M-18 -40 H-2 V-16 H-30 Z" fill="#D0EBFF"/>'
            '<path d="M4 -40 H20 Q27 -40 31 -33 L40 -16 H4 Z" fill="#D0EBFF"/>'
            # 문의 재생 표시
            '<path d="M-10 -2 L12 9 L-10 20 Z" fill="#fff" stroke="#fff" stroke-width="7" stroke-linejoin="round"/>'
            # 바퀴·전조등
            '<circle cx="-36" cy="34" r="17" fill="#fff"/><circle cx="-36" cy="34" r="13" fill="#343A40"/><circle cx="-36" cy="34" r="5" fill="#ADB5BD"/>'
            '<circle cx="38" cy="34" r="17" fill="#fff"/><circle cx="38" cy="34" r="13" fill="#343A40"/><circle cx="38" cy="34" r="5" fill="#ADB5BD"/>'
            '<circle cx="58" cy="6" r="6" fill="#FFE066"/>'
            '</g>')
    if kind == "note":
        parts = [
            '<path d="M-34 -50 L54 -70 L54 -46 L-34 -26 Z"/>',
            '<rect x="-34" y="-46" width="13" height="80" rx="4"/>',
            '<rect x="41" y="-66" width="13" height="80" rx="4"/>',
            '<ellipse cx="-46" cy="34" rx="25" ry="19" transform="rotate(-22 -46 34)"/>',
            '<ellipse cx="29" cy="14" rx="25" ry="19" transform="rotate(-22 29 14)"/>',
        ]
        shape = "".join(parts)
        return (
            '<g transform="translate(182 188) scale(0.9)">'
            # 흰 테두리로 깃털과 떨어져 보이게
            f'<g fill="#fff" stroke="#fff" stroke-width="20" stroke-linejoin="round">{shape}</g>'
            f'<g fill="#FCC419" stroke="#E67700" stroke-width="4" stroke-linejoin="round">{shape}</g>'
            '<ellipse cx="-52" cy="28" rx="8" ry="4" fill="#fff" opacity="0.7" transform="rotate(-22 -52 28)"/>'
            '<ellipse cx="23" cy="8" rx="8" ry="4" fill="#fff" opacity="0.7" transform="rotate(-22 23 8)"/>'
            '</g>')
    return ""


def svg(app):
    light, deep, quill, kind, _bg, _ = APPS[app]
    mask = "".join(f'<path d="{n}" fill="#000"/>' for n in NOTCHES)
    tilt = "translate(-22 -4) rotate(24 128 128) scale(0.9) translate(14 8)"
    face = (
        '<g>'
        '<ellipse cx="104" cy="128" rx="11" ry="14" fill="#212529"/>'
        '<ellipse cx="150" cy="128" rx="11" ry="14" fill="#212529"/>'
        '<circle cx="108" cy="122" r="4" fill="#fff"/><circle cx="154" cy="122" r="4" fill="#fff"/>'
        '<ellipse cx="88" cy="152" rx="13" ry="8" fill="#FF8FA3" opacity="0.75"/>'
        '<ellipse cx="166" cy="152" rx="13" ry="8" fill="#FF8FA3" opacity="0.75"/>'
        '<path d="M118 150 Q127 160 136 150" fill="none" stroke="#212529" stroke-width="6" stroke-linecap="round"/>'
        '</g>')
    vein = (
        f'<path d="M128 170 C127 186 127 200 126 214" fill="none" stroke="{quill}" stroke-opacity="0.55" '
        'stroke-width="7" stroke-linecap="round"/>'
        '<path d="M140 30 C136 50 133 70 131 88" fill="none" stroke="#fff" stroke-opacity="0.45" '
        'stroke-width="6" stroke-linecap="round"/>')
    gloss = '<ellipse cx="96" cy="72" rx="20" ry="34" fill="#fff" opacity="0.28" transform="rotate(28 96 72)"/>'
    body = (
        f'<g transform="{tilt}">'
        f'<path d="M126 206 C126 228 120 240 106 252" fill="none" stroke="{quill}" stroke-width="12" stroke-linecap="round"/>'
        f'<path d="{VANE}" fill="url(#g)" mask="url(#m)"/>'
        f'{vein}{gloss}{face}'
        '</g>')
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="256" height="256">'
        '<defs>'
        f'<linearGradient id="g" x1="0.2" y1="0" x2="0.8" y2="1"><stop offset="0" stop-color="{light}"/>'
        f'<stop offset="1" stop-color="{deep}"/></linearGradient>'
        '<mask id="m" maskUnits="userSpaceOnUse" x="0" y="0" width="256" height="256">'
        f'<rect width="256" height="256" fill="#fff"/>{mask}</mask>'
        '<filter id="sh" x="-20%" y="-20%" width="140%" height="140%">'
        '<feDropShadow dx="0" dy="6" stdDeviation="6" flood-color="#000" flood-opacity="0.16"/></filter>'
        '</defs>'
        f'<g filter="url(#sh)">{body}{badge(kind)}</g>'
        '</svg>')


def render(svg_text, size):
    p = subprocess.run(["rsvg-convert", "-w", str(size), "-h", str(size), "-f", "png"],
                       input=svg_text.encode(), capture_output=True, check=True)
    return Image.open(io.BytesIO(p.stdout)).convert("RGBA")


# 적응형 아이콘 앞면: 108dp 판, 캐릭터는 가운데 66dp 안전 구역 언저리에 (원·둥근 네모 모양 둘 다 안 잘리게)
DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
ART_DP = 64
SHIFT_DP = (-1, -1)


def foreground(art, scale):
    px = int(108 * scale)
    canvas = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    a = int(ART_DP * scale)
    im = art.resize((a, a), Image.LANCZOS)
    off = int((px - a) / 2 + SHIFT_DP[0] * scale), int((px - a) / 2 + SHIFT_DP[1] * scale)
    canvas.paste(im, off, im)
    return canvas


def preview(app, art, bg, path):
    """원·둥근 네모 모양으로 잘랐을 때 (런처 모양 확인)"""
    s = 216
    tiles = []
    for shape in ["circle", "squircle"]:
        base = Image.new("RGBA", (s, s), bg)
        fg = foreground(art, 2)
        base.paste(fg, (0, 0), fg)
        m = Image.new("L", (s, s), 0)
        d = ImageDraw.Draw(m)
        inset = 18 * 2
        if shape == "circle":
            d.ellipse([inset, inset, s - inset, s - inset], fill=255)
        else:
            d.rounded_rectangle([inset, inset, s - inset, s - inset], radius=26 * 2, fill=255)
        out = Image.new("RGBA", (s, s), (255, 255, 255, 0))
        out.paste(base, (0, 0), m)
        tiles.append(out)
    sheet = Image.new("RGBA", (s * 2 + 20, s), "#E9ECEF")
    sheet.paste(tiles[0], (0, 0), tiles[0])
    sheet.paste(tiles[1], (s + 20, 0), tiles[1])
    sheet.save(path)


if __name__ == "__main__":
    for app, (_l, _d, _q, _k, bg, flavor) in APPS.items():
        text = svg(app)
        art = render(text, 512)
        res = os.path.join(ROOT, "src", flavor, "res")
        for dens, sc in DENS.items():
            d = os.path.join(res, f"mipmap-{dens}")
            os.makedirs(d, exist_ok=True)
            foreground(art, sc).save(os.path.join(d, "ic_launcher_fg.png"), optimize=True)
        d = os.path.join(res, "drawable-nodpi")
        os.makedirs(d, exist_ok=True)
        render(text, 144).save(os.path.join(d, "logo_char.png"), optimize=True)
        os.makedirs(os.path.join(ROOT, "tools", "out"), exist_ok=True)
        with open(os.path.join(ROOT, "tools", "out", f"feather-{app}.svg"), "w") as f:
            f.write(text)
        art.save(os.path.join(ROOT, "tools", "out", f"feather-{app}-512.png"))
        preview(app, art, bg, os.path.join(ROOT, "tools", "out", f"preview-{app}.png"))
    print("ok")
