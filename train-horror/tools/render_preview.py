#!/usr/bin/env python3
"""Renders JSON command dumps produced by tools/RenderDump.java into exact
1280x720 PNG screenshots using Pillow and Android system fonts.
"""
import json
import os
import sys
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
FONT_REG = "/system/fonts/DroidSans.ttf"
FONT_BOLD = "/system/fonts/DroidSans-Bold.ttf"
FONT_FALLBACK = "/system/fonts/NotoSansCJK-Regular.ttc"
FONT_SYM = "/system/fonts/NotoSansSymbols-Regular-Subsetted.ttf"

# DrawCmd constants
RECT, TEXT, CIRCLE, LINE, IMAGE, POLY, ROUND_RECT, ROUND_RECT_STROKE = range(8)

img_cache = {}
font_cache = {}


def load_img(name):
    im = img_cache.get(name)
    if im is None:
        p = os.path.join(ASSETS, name + ".png")
        im = Image.open(p).convert("RGBA") if os.path.exists(p) else Image.new("RGBA", (2, 2), (255, 0, 255, 255))
        img_cache[name] = im
    return im


def get_font(size, bold):
    key = (int(max(8, round(size))), bool(bold))
    f = font_cache.get(key)
    if f is None:
        path = FONT_BOLD if bold else FONT_REG
        if not os.path.exists(path):
            path = FONT_REG if os.path.exists(FONT_REG) else FONT_FALLBACK
        f = ImageFont.truetype(path, key[0])
        font_cache[key] = f
    return f


def argb_to_rgba(c):
    c = c & 0xFFFFFFFF
    a = (c >> 24) & 0xFF
    r = (c >> 16) & 0xFF
    g = (c >> 8) & 0xFF
    b = c & 0xFF
    return (r, g, b, a)


def render_file(json_path, png_path):
    with open(json_path, "r", encoding="utf-8") as f:
        data = json.load(f)
    W, H = data["w"], data["h"]
    base = Image.new("RGBA", (W, H), (5, 7, 10, 255))

    for d in data["cmds"]:
        t = d["t"]
        x, y, w, h = d["x"], d["y"], d["w"], d["h"]
        col = d["c"]

        if t == IMAGE:
            name = d["txt"]
            alpha = max(0, min(255, col))
            src = load_img(name)
            nw, nh = max(1, int(round(w))), max(1, int(round(h)))
            filt = Image.LANCZOS if (name.startswith("logo") or name.startswith("bg_")) else Image.NEAREST
            im = src.resize((nw, nh), filt)
            if d["s"] == 1:
                im = im.transpose(Image.FLIP_LEFT_RIGHT)
            if alpha < 255:
                r, g, b, a = im.split()
                a = a.point(lambda v: (v * alpha) // 255)
                im = Image.merge("RGBA", (r, g, b, a))
            base.alpha_composite(im, (int(round(x)), int(round(y))))
            continue

        overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        dr = ImageDraw.Draw(overlay, "RGBA")
        rgba = argb_to_rgba(col)

        if t == RECT:
            dr.rectangle([x, y, x + w, y + h], fill=rgba)
        elif t == ROUND_RECT:
            dr.rounded_rectangle([x, y, x + w, y + h], radius=d.get("r", 8), fill=rgba)
        elif t == ROUND_RECT_STROKE:
            dr.rounded_rectangle([x, y, x + w, y + h], radius=d.get("r", 8),
                                 outline=rgba, width=max(1, int(d["s"])))
        elif t == CIRCLE:
            dr.ellipse([x - w, y - h, x + w, y + h], fill=rgba)
        elif t == LINE:
            dr.line([x, y, w, h], fill=rgba, width=max(1, int(d["s"])))
        elif t == POLY:
            pts = d.get("pts", [])
            if len(pts) >= 6:
                dr.polygon([(pts[i], pts[i + 1]) for i in range(0, len(pts), 2)], fill=rgba)
        elif t == TEXT:
            txt = d.get("txt", "")
            font = get_font(d["s"], d["b"] == 1)
            tx = x
            if d["ct"] == 1:
                tx -= dr.textlength(txt, font=font) / 2.0
            # Match Android baseline positioning (y is baseline in Canvas.drawText)
            dr.text((tx, y), txt, font=font, fill=rgba, anchor="ls")

        base.alpha_composite(overlay)

    os.makedirs(os.path.dirname(png_path), exist_ok=True)
    base.convert("RGB").save(png_path, optimize=True)
    print(f"rendered {png_path}")


def main():
    in_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "build", "render_json")
    out_dir = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "build", "renders")
    os.makedirs(out_dir, exist_ok=True)
    files = sorted(f for f in os.listdir(in_dir) if f.endswith(".json"))
    for f in files:
        render_file(os.path.join(in_dir, f), os.path.join(out_dir, f[:-5] + ".png"))


if __name__ == "__main__":
    main()
