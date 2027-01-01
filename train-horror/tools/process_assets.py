#!/usr/bin/env python3
"""Post-processes the 7 newly generated pixel-art JPGs into game-ready PNG assets:
- Backgrounds -> 768x432 RGB with subtle pixel-art palette quantization (matching bg_compartment.png).
- Logo -> crisp transparent RGBA 600x167 cropped tightly around the brass "VAGON 0" plate.
"""
import collections
import os
from PIL import Image, ImageEnhance

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "assets")
BRAIN = "/data/user/0/com.agyru.t2/files/.gemini/antigravity-app/brain/4e1432d6-d7fa-4e81-b09a-b6f6406fb161"

BACKGROUNDS = {
    "bg_comp_kid.png": "train_child_compartment_ortho_bg_1798815527867.jpg",
    "bg_comp_wedding.png": "train_honeymoon_compartment_ortho_1798815508217.jpg",
    "bg_comp_military.png": "train_medic_compartment_orthographic_pixelart_1798815513078.jpg",
    "bg_comp_burnt.png": "burnt_train_compartment_ortho_px_1798815510187.jpg",
    "bg_smoking.png": "train_vestibule_safezone_pixel_1798815499192.jpg",
    "bg_locomotive.png": "locomotive_cab_pixel_art_1798815538229.jpg",
}
LOGO_SRC = "vagon_0_title_logo_1798815471652.jpg"


def pixelize_bg(im, w=768, h=432, colors=128):
    im = im.convert("RGB").resize((w, h), Image.LANCZOS)
    im = ImageEnhance.Contrast(im).enhance(1.06)
    im = ImageEnhance.Color(im).enhance(1.04)
    im = im.quantize(colors=colors, method=Image.MEDIANCUT, dither=Image.FLOYDSTEINBERG)
    return im.convert("RGB")


def extract_logo(src_path, out_path, target_w=600, target_h=167):
    im = Image.open(src_path).convert("RGBA")
    w, h = im.size
    px = im.load()

    # Flood-fill near-black background from all 4 borders so inner dark plate pixels remain opaque.
    visited = bytearray(w * h)
    q = collections.deque()

    def is_bg(r, g, b):
        return r < 22 and g < 22 and b < 22

    for x in range(w):
        for y in (0, h - 1):
            idx = y * w + x
            if not visited[idx] and is_bg(*px[x, y][:3]):
                visited[idx] = 1
                q.append((x, y))
    for y in range(h):
        for x in (0, w - 1):
            idx = y * w + x
            if not visited[idx] and is_bg(*px[x, y][:3]):
                visited[idx] = 1
                q.append((x, y))

    while q:
        cx, cy = q.popleft()
        px[cx, cy] = (0, 0, 0, 0)
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                idx = ny * w + nx
                if not visited[idx]:
                    r, g, b, _ = px[nx, ny]
                    if is_bg(r, g, b):
                        visited[idx] = 1
                        q.append((nx, ny))

    # Feather ultra-thin outer fringe (1px dark border touching transparent pixels)
    soft = []
    for y in range(1, h - 1):
        for x in range(1, w - 1):
            r, g, b, a = px[x, y]
            if a == 0:
                continue
            lum = max(r, g, b)
            if lum < 36 and (px[x - 1, y][3] == 0 or px[x + 1, y][3] == 0 or
                             px[x, y - 1][3] == 0 or px[x, y + 1][3] == 0):
                soft.append((x, y, int(a * (lum / 36.0))))
    for x, y, na in soft:
        r, g, b, _ = px[x, y]
        px[x, y] = (r, g, b, na)

    bbox = im.getchannel("A").getbbox()
    if bbox:
        im = im.crop(bbox)
    # Fit inside target_w x target_h preserving exact aspect ratio
    scale = min(target_w / im.width, target_h / im.height)
    nw = max(1, int(round(im.width * scale)))
    nh = max(1, int(round(im.height * scale)))
    resized = im.resize((nw, nh), Image.LANCZOS)
    canvas = Image.new("RGBA", (target_w, target_h), (0, 0, 0, 0))
    canvas.alpha_composite(resized, ((target_w - nw) // 2, (target_h - nh) // 2))
    canvas.save(out_path, optimize=True)
    print(f"  logo.png -> {canvas.size} content={nw}x{nh} bytes={os.path.getsize(out_path)}")


def main():
    os.makedirs(OUT, exist_ok=True)
    for out_name, src_name in BACKGROUNDS.items():
        sp = os.path.join(BRAIN, src_name)
        op = os.path.join(OUT, out_name)
        im = pixelize_bg(Image.open(sp))
        im.save(op, optimize=True)
        print(f"  {out_name:22s} -> {im.size} {im.mode} bytes={os.path.getsize(op)}")
    extract_logo(os.path.join(BRAIN, LOGO_SRC), os.path.join(OUT, "logo.png"))


if __name__ == "__main__":
    main()
