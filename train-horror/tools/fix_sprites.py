#!/usr/bin/env python3
"""Cleans extracted pixel-art sprites in app/src/main/assets/:
- Removes disconnected stray pieces (e.g. detached conductor cap under hero0..3,
  edge bleed on conductor2 right side, stray floating pixels).
- Cleans purple/magenta chroma-key fringe on hair/veil/dress edges.
- Aligns every sprite's feet strictly to the bottom row (y = h - 1) and centers
  frames of each character consistently to prevent jitter.
- Prints exact HERO_RATIO, COND_RATIO, and ENEMY_RATIO values for Render.java.
"""
import collections
import os
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")


def connected_components(img, alpha_thresh=20):
    w, h = img.size
    px = img.load()
    visited = bytearray(w * h)
    comps = []
    for y in range(h):
        for x in range(w):
            idx = y * w + x
            if visited[idx] or px[x, y][3] <= alpha_thresh:
                continue
            q = collections.deque([(x, y)])
            visited[idx] = 1
            pixels = []
            minx = maxx = x
            miny = maxy = y
            while q:
                cx, cy = q.popleft()
                pixels.append((cx, cy))
                if cx < minx: minx = cx
                if cx > maxx: maxx = cx
                if cy < miny: miny = cy
                if cy > maxy: maxy = cy
                # 8-connectivity keeps thin limbs/scarf/veil strands attached
                for ny in (cy - 1, cy, cy + 1):
                    if 0 <= ny < h:
                        row = ny * w
                        for nx in (cx - 1, cx, cx + 1):
                            if 0 <= nx < w:
                                nidx = row + nx
                                if not visited[nidx] and px[nx, ny][3] > alpha_thresh:
                                    visited[nidx] = 1
                                    q.append((nx, ny))
            comps.append((len(pixels), (minx, miny, maxx, maxy), pixels))
    comps.sort(key=lambda c: c[0], reverse=True)
    return comps


def clean_main_figure(img, keep_min_ratio=0.02, drop_bottom_gap=True, drop_edge_bleed=False):
    img = img.convert("RGBA")
    w, h = img.size
    comps = connected_components(img, alpha_thresh=20)
    if not comps:
        return img
    main_size, main_box, _ = comps[0]
    keep = set()
    for sz, box, pixels in comps:
        minx, miny, maxx, maxy = box
        # Drop tiny speckles
        if sz < max(12, int(main_size * 0.004)):
            continue
        # Drop detached fragments strictly below the main body (like conductor cap under hero)
        if drop_bottom_gap and miny > main_box[3] + 4:
            continue
        # Drop fragments clipped onto the far right/left border that belong to neighbor sprite sheet cells
        if drop_edge_bleed and sz < main_size * 0.25:
            if maxx >= w - 2 and minx > main_box[2] + 6:
                continue
            if minx <= 1 and maxx < main_box[0] - 6:
                continue
        # Keep only secondary parts close enough to main body or large enough (like hanging scarf/keys)
        if sz >= main_size * keep_min_ratio:
            keep.update(pixels)
        else:
            # Close to main bbox -> keep (e.g. torn dress tatters, lantern strap)
            pad = 12
            if not (maxx < main_box[0] - pad or minx > main_box[2] + pad or
                    maxy < main_box[1] - pad or miny > main_box[3] + pad):
                keep.update(pixels)

    px = img.load()
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    opx = out.load()
    for x, y in keep:
        r, g, b, a = px[x, y]
        if a > 20:
            opx[x, y] = (r, g, b, a)
    return out


def despill_magenta(img, aggressive=False):
    img = img.convert("RGBA")
    w, h = img.size
    px = img.load()
    # Identify edge pixels (adjacent to transparent)
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a == 0:
                continue
            is_edge = False
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    nx, ny = x + dx, y + dy
                    if nx < 0 or ny < 0 or nx >= w or ny >= h or px[nx, ny][3] < 40:
                        is_edge = True
                        break
                if is_edge:
                    break
            rb_excess = min(r - g, b - g)
            if is_edge and r > 80 and b > 80 and rb_excess > (18 if aggressive else 28):
                # Pull strong magenta fringe back to neutral gray/alpha
                if rb_excess > (48 if aggressive else 60) and a < 255:
                    px[x, y] = (0, 0, 0, 0)
                else:
                    lim = g + (10 if aggressive else 14)
                    nr = min(r, lim)
                    nb = min(b, lim)
                    px[x, y] = (nr, g, nb, a)
            elif aggressive and r > 110 and b > 105 and (r - g) > 22 and (b - g) > 22 and r > b - 20:
                # Subtle purple/pink cast inside translucent veil/dress fringes
                avg = (r + g + b) // 3
                if b > g + 16 and r > g + 16:
                    px[x, y] = (min(r, avg + 4), max(g, avg - 2), min(b, avg + 6), a)
            elif not aggressive and r > 120 and b > 120 and (r - g) > 45 and (b - g) > 45:
                px[x, y] = (min(r, g + 18), g, min(b, g + 18), a)
    return img


def tighten_and_align_group(names, aggressive_despill=False, drop_edge_bleed=False):
    cleaned = []
    for n in names:
        p = os.path.join(ASSETS, n)
        im = Image.open(p)
        im = clean_main_figure(im, drop_bottom_gap=True, drop_edge_bleed=drop_edge_bleed)
        im = despill_magenta(im, aggressive=aggressive_despill)
        # Re-run tiny speckle cleanup after alpha despill
        im = clean_main_figure(im, drop_bottom_gap=True, drop_edge_bleed=drop_edge_bleed)
        bbox = im.getchannel("A").getbbox()
        if bbox:
            im = im.crop(bbox)
        cleaned.append((n, im))

    # Align horizontally by center of foot/body mass, vertically feet on y = target_h - 1
    max_h = max(im.height for _, im in cleaned)
    # Normalize slight frame-to-frame height only? Keep natural walk bob of ~2-5 px relative to feet
    # Compute torso centroid X so flipping/walking stays locked
    centers = []
    for _, im in cleaned:
        w, h = im.size
        px = im.load()
        sx = cnt = 0
        for y in range(h):
            for x in range(w):
                if px[x, y][3] > 60:
                    sx += x
                    cnt += 1
        cx = sx / cnt if cnt else w / 2.0
        centers.append(cx)

    # Canvas wide enough for every frame centered at its torso centroid with 1px padding
    left_ext = max(int(cx + 0.5) for cx in centers)
    right_ext = max(int(im.width - cx + 0.5) for (_, im), cx in zip(cleaned, centers))
    # Make symmetric so flip aligns smoothly on the same vertical axis
    half_w = max(left_ext, right_ext) + 1
    canvas_w = half_w * 2
    canvas_h = max_h

    for (n, im), cx in zip(cleaned, centers):
        canvas = Image.new("RGBA", (canvas_w, canvas_h), (0, 0, 0, 0))
        dx = int(round(half_w - cx))
        dy = canvas_h - im.height  # feet strictly on bottom row y = canvas_h - 1
        canvas.alpha_composite(im, (dx, dy))
        out_p = os.path.join(ASSETS, n)
        canvas.save(out_p, optimize=True)
        # Verify bottom row has solid pixels
        alpha = canvas.getchannel("A")
        bbox = alpha.getbbox()
        print(f"  {n:16s} -> {canvas_w}x{canvas_h} bbox={bbox} bottom_gap={canvas_h - bbox[3]}")
    return canvas_w, canvas_h


def main():
    print("=== Fixing hero0..3 ===")
    hw, hh = tighten_and_align_group([f"hero{i}.png" for i in range(4)],
                                     aggressive_despill=False, drop_edge_bleed=True)
    print(f"HERO_RATIO = {hw}f/{hh}  ({hw/hh:.4f})")

    print("\n=== Fixing conductor0..3 ===")
    cw, ch = tighten_and_align_group([f"conductor{i}.png" for i in range(4)],
                                     aggressive_despill=False, drop_edge_bleed=True)
    print(f"COND_RATIO = {cw}f/{ch}  ({cw/ch:.4f})")

    ratios = []
    for ei in range(5):
        print(f"\n=== Fixing enemy{ei}_0..1 ===")
        agg = ei in (1, 3)  # girl & bride had lavender/magenta veil fringe
        ew, eh = tighten_and_align_group([f"enemy{ei}_0.png", f"enemy{ei}_1.png"],
                                         aggressive_despill=agg, drop_edge_bleed=True)
        ratios.append(f"{ew}f/{eh}")
        print(f"enemy{ei} ratio = {ew}f/{eh} ({ew/eh:.4f})")

    print("\n=== SUMMARY FOR Render.java ===")
    print(f"static final float HERO_RATIO = {hw}f/{hh};")
    print(f"static final float COND_RATIO = {cw}f/{ch};")
    # Note: Render.ENEMY_SPRITE = {2, 3, 1, 0, 4}
    enemy_map = [2, 3, 1, 0, 4]
    print("ENEMY_SPRITE = {2, 3, 1, 0, 4}")
    print("ENEMY_RATIO = {" + ", ".join(ratios[i] for i in enemy_map) + "};")


if __name__ == "__main__":
    main()
