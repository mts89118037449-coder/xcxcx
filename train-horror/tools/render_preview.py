#!/usr/bin/env python3
"""Renders JSON command dumps from tools/RenderDump.java into exact 1280x720 PNGs
using Pillow + real Android fonts (DroidSans + NotoSerif), full support for
ROUND_RECT, ROUND_RECT_STROKE, rotated/pivoted IMAGE (imageXform), and serif text.
"""
import json
import os
import sys
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

FONT_SANS = "/system/fonts/DroidSans.ttf"
FONT_SANS_B = "/system/fonts/DroidSans-Bold.ttf"
FONT_SERIF = "/system/fonts/NotoSerif-Regular.ttf"
FONT_SERIF_B = "/system/fonts/NotoSerif-Bold.ttf"

RECT, TEXT, CIRCLE, LINE, IMAGE, POLY, ROUND_RECT, ROUND_RECT_STROKE, CLIP_PUSH, CLIP_POP = range(10)

img_cache = {}
font_cache = {}


def load_img(name):
    im = img_cache.get(name)
    if im is None:
        p = os.path.join(ASSETS, name + ".png")
        im = Image.open(p).convert("RGBA") if os.path.exists(p) else Image.new("RGBA", (2, 2), (255, 0, 255, 255))
        img_cache[name] = im
    return im


def get_font(size, bold, serif=False):
    key = (int(max(8, round(size))), bool(bold), bool(serif))
    f = font_cache.get(key)
    if f is None:
        if serif:
            path = FONT_SERIF_B if bold else FONT_SERIF
            if not os.path.exists(path):
                path = FONT_SANS_B if bold else FONT_SANS
        else:
            path = FONT_SANS_B if bold else FONT_SANS
        f = ImageFont.truetype(path, key[0])
        font_cache[key] = f
    return f


def argb_to_rgba(c):
    c = c & 0xFFFFFFFF
    return ((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF, (c >> 24) & 0xFF)


def render_image_cmd(base, d):
    name = d["txt"]
    x, y, w, h = d["x"], d["y"], d["w"], d["h"]
    alpha = max(0, min(255, d["c"]))
    if alpha <= 0 or w <= 0 or h <= 0:
        return
    src = load_img(name)
    nw, nh = max(1, int(round(w))), max(1, int(round(h)))
    smooth = name.startswith("logo") or name.startswith("bg_") or name.startswith("paper_")
    filt = Image.LANCZOS if smooth else Image.NEAREST
    im = src.resize((nw, nh), filt)
    if d["s"] == 1:
        im = im.transpose(Image.FLIP_LEFT_RIGHT)
    if alpha < 255:
        r, g, b, a = im.split()
        a = a.point(lambda v: (v * alpha) // 255)
        im = Image.merge("RGBA", (r, g, b, a))

    rot = d.get("rot", 0.0)
    if abs(rot) > 0.05:
        # Match Canvas.rotate(rot, px, py) clockwise positive!
        px = d.get("px", x + w / 2.0)
        py = d.get("py", y + h / 2.0)
        import math
        rad = math.radians(rot)
        ca, sa = math.cos(rad), math.sin(rad)
        # Compute sprite center after rotation around (px, py)
        cx0, cy0 = x + nw / 2.0, y + nh / 2.0
        dx, dy = cx0 - px, cy0 - py
        cx1 = px + dx * ca - dy * sa
        cy1 = py + dx * sa + dy * ca
        rot_im = im.rotate(-rot, resample=Image.BICUBIC, expand=True)
        paste_x = int(round(cx1 - rot_im.width / 2.0))
        paste_y = int(round(cy1 - rot_im.height / 2.0))
        # Crop against canvas safely before alpha_composite
        ox = max(0, -paste_x)
        oy = max(0, -paste_y)
        dest_x = max(0, paste_x)
        dest_y = max(0, paste_y)
        cw = min(rot_im.width - ox, base.width - dest_x)
        ch = min(rot_im.height - oy, base.height - dest_y)
        if cw > 0 and ch > 0:
            base.alpha_composite(rot_im.crop((ox, oy, ox + cw, oy + ch)), (dest_x, dest_y))
    else:
        paste_x, paste_y = int(round(x)), int(round(y))
        ox = max(0, -paste_x)
        oy = max(0, -paste_y)
        dest_x = max(0, paste_x)
        dest_y = max(0, paste_y)
        cw = min(im.width - ox, base.width - dest_x)
        ch = min(im.height - oy, base.height - dest_y)
        if cw > 0 and ch > 0:
            base.alpha_composite(im.crop((ox, oy, ox + cw, oy + ch)), (dest_x, dest_y))


def render_cmds(data):
    W, H = data["w"], data["h"]
    base = Image.new("RGBA", (W, H), (5, 7, 10, 255))
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    dr = ImageDraw.Draw(overlay, "RGBA")
    dirty = False
    clip_stack = []

    def cur_clip():
        if not clip_stack:
            return None
        cx0, cy0, cx1, cy1 = 0, 0, W, H
        for (rx0, ry0, rx1, ry1) in clip_stack:
            cx0 = max(cx0, rx0)
            cy0 = max(cy0, ry0)
            cx1 = min(cx1, rx1)
            cy1 = min(cy1, ry1)
        return (int(round(cx0)), int(round(cy0)), int(round(cx1)), int(round(cy1)))

    def flush():
        nonlocal overlay, dr, dirty
        if dirty:
            base.alpha_composite(overlay)
            overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
            dr = ImageDraw.Draw(overlay, "RGBA")
            dirty = False

    def composite_clipped(tmp_layer):
        cc = cur_clip()
        if cc is None:
            base.alpha_composite(tmp_layer)
        else:
            cx0, cy0, cx1, cy1 = max(0, cc[0]), max(0, cc[1]), min(W, cc[2]), min(H, cc[3])
            if cx1 > cx0 and cy1 > cy0:
                base.alpha_composite(tmp_layer.crop((cx0, cy0, cx1, cy1)), (cx0, cy0))

    for d in data["cmds"]:
        t = d["t"]
        if t == CLIP_PUSH:
            flush()
            clip_stack.append((d["x"], d["y"], d["x"] + d["w"], d["y"] + d["h"]))
            continue
        if t == CLIP_POP:
            flush()
            if clip_stack:
                clip_stack.pop()
            continue
        if t == IMAGE:
            flush()
            if clip_stack:
                tmp = Image.new("RGBA", (W, H), (0, 0, 0, 0))
                render_image_cmd(tmp, d)
                composite_clipped(tmp)
            else:
                render_image_cmd(base, d)
            continue

        x, y, w, h = d["x"], d["y"], d["w"], d["h"]
        rgba = argb_to_rgba(d["c"])
        if rgba[3] < 255 or clip_stack:
            flush()
            tmp = Image.new("RGBA", (W, H), (0, 0, 0, 0))
            td = ImageDraw.Draw(tmp, "RGBA")
            draw_prim(td, t, d, x, y, w, h, rgba)
            composite_clipped(tmp)
        else:
            draw_prim(dr, t, d, x, y, w, h, rgba)
            dirty = True

    flush()
    return base.convert("RGB")


def draw_prim(dr, t, d, x, y, w, h, rgba):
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
        font = get_font(d["s"], d["b"] == 1, d.get("sf", 0) == 1)
        tx = x
        if d["ct"] == 1:
            tx -= dr.textlength(txt, font=font) / 2.0
        dr.text((tx, y), txt, font=font, fill=rgba, anchor="ls")


def render_file(json_path, png_path):
    with open(json_path, "r", encoding="utf-8") as f:
        data = json.load(f)
    im = render_cmds(data)
    os.makedirs(os.path.dirname(png_path), exist_ok=True)
    im.save(png_path, optimize=True)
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
