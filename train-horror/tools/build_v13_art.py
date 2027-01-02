#!/usr/bin/env python3
"""VAGON 0 (1.0+13) polished painted-asset art builder.
Strictly preserves genuine hand-painted 16-bit pixel anatomy, wood grain, cloth folds,
and lighting — ZERO pasted heads, ZERO geometric shapes/trapezoids, ZERO double-exposures.
"""
import math
import os
import random
from PIL import Image, ImageDraw, ImageEnhance, ImageOps

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
SCREAMER_SRC = (
    "/data/user/0/com.agyru.t2/files/.gemini/antigravity-app/brain/"
    "4e1432d6-d7fa-4e81-b09a-b6f6406fb161/pixel_horror_jumpscare_face_1798827907870.jpg"
)


def load_rgb(name):
    return Image.open(os.path.join(ASSETS, f"{name}.png")).convert("RGB")


def load_rgba(name):
    return Image.open(os.path.join(ASSETS, f"{name}.png")).convert("RGBA")


def save_png(name, im):
    out = os.path.join(ASSETS, f"{name}.png")
    im.save(out, optimize=True)
    return out


def tint_rgb(im, mult, bias=(0, 0, 0), contrast=1.0, sat=1.0):
    if sat != 1.0:
        im = ImageEnhance.Color(im).enhance(sat)
    if contrast != 1.0:
        im = ImageEnhance.Contrast(im).enhance(contrast)
    px = im.load()
    w, h = im.size
    mr, mg, mb = mult
    br, bg, bb = bias
    for y in range(h):
        for x in range(w):
            r, g, b = px[x, y]
            px[x, y] = (
                max(0, min(255, int(r * mr + br))),
                max(0, min(255, int(g * mg + bg))),
                max(0, min(255, int(b * mb + bb))),
            )
    return im


def tint_rgba(im, mult, bias=(0, 0, 0), sat=1.0, warm_face=False):
    out = im.copy()
    if sat != 1.0:
        a = out.split()[3]
        rgb = ImageEnhance.Color(out.convert("RGB")).enhance(sat)
        out = rgb.convert("RGBA")
        out.putalpha(a)
    px = out.load()
    w, h = out.size
    mr, mg, mb = mult
    br, bg, bb = bias
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a < 10:
                continue
            if warm_face and y < h * 0.28:
                lum = (r + g + b) / 3.0
                if lum > 42:
                    t = max(0.0, min(1.0, (h * 0.28 - y) / (h * 0.12)))
                    wr = r * 0.96 + 12
                    wg = g * 0.92 + 4
                    wb = b * 0.88
                    br0 = r * mr + br
                    bg0 = g * mg + bg
                    bb0 = b * mb + bb
                    px[x, y] = (
                        max(0, min(255, int(br0 + (wr - br0) * t))),
                        max(0, min(255, int(bg0 + (wg - bg0) * t))),
                        max(0, min(255, int(bb0 + (wb - bb0) * t))),
                        a,
                    )
                    continue
            px[x, y] = (
                max(0, min(255, int(r * mr + br))),
                max(0, min(255, int(g * mg + bg))),
                max(0, min(255, int(b * mb + bb))),
                a,
            )
    return out


def make_seamless_strip(strip, target_w):
    sw, sh = strip.size
    flip = ImageOps.mirror(strip)
    out = Image.new("RGB", (target_w, sh))
    x = 0
    idx = 0
    while x < target_w:
        out.paste(strip if idx % 2 == 0 else flip, (x, 0))
        x += sw
        idx += 1
    return out


def build_screamer_face():
    if not os.path.exists(SCREAMER_SRC):
        print("WARN: screamer source missing:", SCREAMER_SRC)
        return
    src = Image.open(SCREAMER_SRC).convert("RGB")
    sw, sh = src.size
    pad_top = int(sh * 0.08)
    padded = Image.new("RGB", (sw, sh + pad_top), (0, 0, 0))
    padded.paste(src, (0, pad_top))
    resized = padded.resize((512, 384), Image.LANCZOS)
    rgba = resized.convert("RGBA")
    px = rgba.load()
    w, h = rgba.size
    cx, cy = w * 0.5, h * 0.52
    for y in range(h):
        for x in range(w):
            r, g, b, _ = px[x, y]
            dx = (x - cx) / (w * 0.48)
            dy = (y - cy) / (h * 0.48)
            rad = math.sqrt(dx * dx + dy * dy)
            # Keep interior face/eyes/mouth 100% opaque pitch-black; fade only outer oval frame!
            if rad < 0.72:
                a = 255
            else:
                edge = max(0.0, min(1.0, (1.05 - rad) / 0.33))
                a = int(255 * edge)
            px[x, y] = (r, g, b, a)
    save_png("screamer_face", rgba)
    print("built screamer_face.png (opaque face + feathered oval)")


def build_journal_book():
    comp = load_rgb("bg_compartment")
    scroll = load_rgba("paper_scroll")
    # Desk background from clean vertical mahogany planks (x=694..762)
    wood_strip = comp.crop((694, 48, 762, 368))
    desk = make_seamless_strip(wood_strip, 768).resize((768, 432), Image.BILINEAR)
    desk = tint_rgb(desk, (0.34, 0.28, 0.24), contrast=1.12)
    dpx = desk.load()
    for y in range(432):
        for x in range(768):
            dx = (x - 384) / 384.0
            dy = (y - 216) / 216.0
            v = max(0.36, 1.08 - 0.52 * (dx * dx + dy * dy))
            r, g, b = dpx[x, y]
            dpx[x, y] = (int(r * v), int(g * v), int(b * v))

    d = ImageDraw.Draw(desk)
    d.rounded_rectangle([38, 34, 734, 418], radius=14, fill=(8, 4, 2))
    d.rounded_rectangle([34, 28, 730, 412], radius=12, fill=(44, 26, 16), outline=(18, 10, 6), width=3)
    d.rounded_rectangle([40, 34, 724, 406], radius=9, outline=(96, 62, 34), width=2)
    for cx, cy in ((34, 28), (710, 28), (34, 392), (710, 392)):
        d.rectangle([cx, cy, cx + 20, cy + 20], fill=(166, 126, 54), outline=(42, 28, 12), width=2)
        d.ellipse([cx + 7, cy + 7, cx + 13, cy + 13], fill=(238, 200, 114))

    d.rectangle([50, 44, 382, 400], fill=(168, 146, 114), outline=(72, 54, 36), width=2)
    d.rectangle([386, 44, 718, 400], fill=(168, 146, 114), outline=(72, 54, 36), width=2)

    # Sample CLEAN parchment region excluding paper_scroll's bottom-right oval stamp!
    parch_src = scroll.crop((56, 48, scroll.width - 156, scroll.height - 130)).convert("RGB")
    left_page = parch_src.resize((326, 348), Image.BILINEAR)
    right_page = ImageOps.mirror(parch_src).resize((326, 348), Image.BILINEAR)
    left_page = tint_rgb(left_page, (1.02, 0.99, 0.93), contrast=1.08)
    right_page = tint_rgb(right_page, (0.99, 0.96, 0.89), contrast=1.08)

    for side, pg in ((0, left_page), (1, right_page)):
        ppx = pg.load()
        pw, ph = pg.size
        pd = ImageDraw.Draw(pg)
        for ly in range(42, ph - 26, 22):
            pd.line([(16, ly), (pw - 16, ly)], fill=(176, 152, 118))
        mx = pw - 26 if side == 0 else 26
        pd.line([(mx, 18), (mx, ph - 18)], fill=(168, 108, 92))
        for y in range(ph):
            for x in range(pw):
                r, g, b = ppx[x, y]
                dist_spine = (pw - x) if side == 0 else x
                if dist_spine < 42:
                    sh = 0.56 + 0.44 * (dist_spine / 42.0) ** 0.75
                    r, g, b = int(r * sh), int(g * sh), int(b * sh)
                ppx[x, y] = (r, g, b)

    desk.paste(left_page, (56, 40))
    desk.paste(right_page, (386, 40))

    sd = ImageDraw.Draw(desk, "RGBA")
    scx, scy = 112, 336
    sd.ellipse([scx - 30, scy - 30, scx + 30, scy + 30], outline=(148, 38, 34, 148), width=3)
    sd.ellipse([scx - 23, scy - 23, scx + 23, scy + 23], outline=(148, 38, 34, 128), width=1)
    for k in range(8):
        ang = k * math.pi / 4.0
        sd.line([(scx + math.cos(ang) * 6, scy + math.sin(ang) * 6), (scx + math.cos(ang) * 20, scy + math.sin(ang) * 20)], fill=(148, 38, 34, 110), width=2)
    sd.ellipse([scx - 6, scy - 6, scx + 6, scy + 6], outline=(148, 38, 34, 142), width=2)
    sd.ellipse([610, 306, 680, 376], outline=(128, 92, 54, 60), width=5)

    d = ImageDraw.Draw(desk)
    d.rectangle([380, 34, 388, 404], fill=(28, 16, 10))
    for sy in range(62, 390, 56):
        d.line([(374, sy), (394, sy)], fill=(212, 188, 142), width=2)
    d.polygon([(378, 34), (390, 34), (396, 424), (384, 412), (372, 424)], fill=(128, 28, 26), outline=(56, 12, 10))
    d.line([(382, 36), (386, 410)], fill=(176, 52, 48), width=2)
    d.rectangle([376, 406, 392, 414], fill=(198, 158, 72))

    save_png("journal_book", desk)
    print("built journal_book.png (clean center spine)")


def build_light_entity():
    # Pure genuine painted enemy4_0.png silhouette crushed into ink-black/indigo shadow phantom!
    # ZERO geometric black circle, ZERO floating triangles, ZERO straight diagonal lines!
    base = load_rgba("enemy4_0").resize((140, 264), Image.NEAREST)
    canvas = Image.new("RGBA", (156, 264), (0, 0, 0, 0))
    canvas.alpha_composite(base, (8, 0))
    px = canvas.load()
    w, h = canvas.size
    rng = random.Random(1602)
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a < 18:
                continue
            lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            n = rng.randint(-5, 6)
            if y < 58:
                # Deepen actual head pixels seamlessly into shadowed void (preserving exact painted contour!)
                nr = max(3, min(20, int(lum * 14 + n)))
                ng = max(5, min(26, int(lum * 18 + n)))
                nb = max(10, min(40, int(lum * 30 + n)))
            else:
                nr = max(4, min(68, int(lum * 28 + n)))
                ng = max(6, min(80, int(lum * 34 + n)))
                nb = max(12, min(110, int(lum * 56 + n)))
            na = a
            if y > h * 0.84:
                fade = 1.0 - (y - h * 0.84) / (h * 0.22)
                if rng.random() > fade + 0.22:
                    na = int(a * max(0.2, fade))
            px[x, y] = (nr, ng, nb, na)

    # Subtle cold aura + two tiny pinpoint white eyes directly on the blank front face (facing RIGHT)
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for ex, ey in ((96, 21), (105, 22)):
        gd.ellipse([ex - 5, ey - 5, ex + 5, ey + 5], fill=(160, 214, 255, 68))
        gd.ellipse([ex - 2, ey - 2, ex + 2, ey + 2], fill=(224, 242, 255, 200))
        gd.rectangle([ex - 1, ey - 1, ex, ey], fill=(255, 255, 255, 255))
    canvas = Image.alpha_composite(canvas, glow)
    save_png("light_entity", canvas)
    print("built light_entity.png (authentic painted phantom, zero geometric artifacts)")


def recolor_painted_npc(idx, src_name, mult, bias=(0, 0, 0), sat=0.55, warm_face=True, flip=False):
    """Keeps 100% genuine original painted head, hair, coat folds, and pixel anatomy (N4)!"""
    im = load_rgba(src_name)
    if flip:
        im = ImageOps.mirror(im)
    bw, bh = im.size
    sc = min(130.0 / bw, 208.0 / bh)
    nbw, nbh = int(bw * sc), int(bh * sc)
    res = im.resize((nbw, nbh), Image.NEAREST)
    res = tint_rgba(res, mult, bias, sat=sat, warm_face=warm_face)
    canvas = Image.new("RGBA", (136, 215), (0, 0, 0, 0))
    canvas.alpha_composite(res, ((136 - nbw) // 2, 213 - nbh))
    save_png(f"npc_{idx}", canvas)


def build_all_npcs():
    # Every NPC retains its OWN authentic hand-painted pixel-art sprite proportions & shading!
    recolor_painted_npc(0, "enemy3_0", (0.58, 0.44, 0.48), (12, 4, 6), sat=0.45, warm_face=False)    # elderly woman / mourner
    recolor_painted_npc(1, "enemy2_0", (0.90, 0.86, 0.72), (8, 6, 0), sat=0.62, warm_face=True)     # wounded soldier/medic
    recolor_painted_npc(2, "enemy3_0", (0.78, 0.80, 0.88), (4, 6, 12), sat=0.48, warm_face=False)    # pale bride/woman
    recolor_painted_npc(3, "enemy1_0", (0.86, 0.86, 0.90), (2, 2, 6), sat=0.72, warm_face=True)     # haunted child
    recolor_painted_npc(4, "conductor0", (0.96, 0.92, 0.88), (14, 10, 6), sat=0.78, warm_face=True) # old attendant/conductor
    recolor_painted_npc(5, "enemy4_0", (0.94, 0.90, 0.86), (10, 8, 6), sat=0.65, warm_face=True)    # gaunt clerk/passenger
    print("built 6 authentic painted-style NPCs (npc_0..5, zero pasted heads/shapes)")


def build_corridors_and_doors():
    comp = load_rgb("bg_compartment")  # 768x432
    mil = load_rgb("bg_comp_military")
    burnt = load_rgb("bg_comp_burnt")
    loco = load_rgb("bg_locomotive")

    # Sample ONLY clean vertical wood planks (NO curtains/windows/bunks behind corridor doors!)
    clean_wood_plank = comp.crop((694, 48, 764, 378))
    clean_burnt_plank = burnt.crop((670, 48, 756, 378))
    clean_steel_plate = loco.crop((64, 96, 200, 360)).resize((90, 330), Image.BILINEAR)
    # Real painted wooden door leaf cropped from bg_compartment.png
    real_door_leaf = comp.crop((584, 108, 680, 360)).resize((90, 210), Image.BILINEAR)
    burnt_door_leaf = burnt.crop((565, 110, 665, 360)).resize((90, 210), Image.BILINEAR)

    themes = [
        ("sleeper", clean_wood_plank, (0.94, 0.86, 0.78), (4, 0, 0), 0.92, real_door_leaf, (0.96, 0.88, 0.80), (92, 26, 22), "carpet"),
        ("frozen", clean_wood_plank, (0.58, 0.74, 0.96), (0, 8, 22), 0.42, real_door_leaf, (0.64, 0.80, 1.00), (168, 194, 216), "frost"),
        ("flooded", clean_wood_plank, (0.48, 0.68, 0.64), (0, 4, 8), 0.55, real_door_leaf, (0.56, 0.72, 0.66), (18, 46, 52), "water"),
        ("dining", clean_wood_plank, (0.88, 0.54, 0.52), (10, 0, 0), 0.85, real_door_leaf, (0.92, 0.60, 0.56), (40, 38, 38), "checker"),
        ("mail", clean_steel_plate, (0.78, 0.82, 0.86), (4, 6, 8), 0.25, clean_steel_plate.resize((90, 210), Image.BILINEAR), (0.82, 0.86, 0.92), (52, 54, 58), "mail"),
        ("burnt", clean_burnt_plank, (0.78, 0.68, 0.62), (0, 0, 0), 0.75, burnt_door_leaf, (0.74, 0.64, 0.58), (28, 20, 18), "burnt"),
    ]

    door_cx_px = [170, 340, 510, 680, 850, 1020, 1190, 1360]
    door_w_px = 82
    door_top_px = 175
    door_bot_px = 382

    for key, wall_src, wmult, wbias, sat, d_src, dmult, fcol, extra in themes:
        wall = make_seamless_strip(wall_src, 1600).resize((1600, 382), Image.BILINEAR)
        wall = tint_rgb(wall, wmult, wbias, contrast=1.08, sat=sat)
        bg = Image.new("RGB", (1600, 432), fcol)
        bg.paste(wall, (0, 0))

        d = ImageDraw.Draw(bg, "RGBA")
        # Ceiling beam, wainscoting & continuous riveted brass strip
        d.rectangle([0, 0, 1600, 62], fill=(14, 10, 8, 225))
        d.line([(0, 62), (1600, 62)], fill=(154, 120, 56, 220), width=3)
        d.rectangle([0, 336, 1600, 382], fill=(12, 8, 6, 85))
        d.line([(0, 126), (1600, 126)], fill=(168, 132, 62, 195), width=2)
        d.line([(0, 132), (1600, 132)], fill=(96, 72, 34, 185), width=2)
        d.line([(0, 336), (1600, 336)], fill=(138, 106, 48, 190), width=2)

        # Painted floor textures
        if extra == "carpet":
            floor_src = make_seamless_strip(comp.crop((100, 382, 668, 432)), 1600)
            bg.paste(floor_src, (0, 382))
        elif extra == "checker":
            for tx in range(0, 1600, 32):
                for row in range(2):
                    col = (192, 180, 160, 215) if ((tx // 32) + row) % 2 == 0 else (30, 24, 24, 235)
                    d.rectangle([tx, 382 + row * 25, tx + 32, 382 + (row + 1) * 25], fill=col)
        elif extra == "water":
            for wy in range(384, 432, 5):
                d.line([(0, wy), (1600, wy)], fill=(78, 146, 152, min(145, 70 + (wy - 384) * 2)), width=1)
        elif extra == "frost":
            pts = [(0, 432)]
            for sx in range(0, 1601, 36):
                pts.append((sx, 392 + int(math.sin(sx * 0.03) * 7 + math.cos(sx * 0.08) * 4)))
            pts.append((1600, 432))
            d.polygon(pts, fill=(198, 218, 234, 210))
        elif extra == "burnt":
            rng = random.Random(666)
            for _ in range(140):
                ex = rng.randint(0, 1598)
                ey = rng.randint(385, 428)
                d.rectangle([ex, ey, ex + 2, ey + 2], fill=(226, 98, 36, rng.randint(90, 220)))
        d.line([(0, 382), (1600, 382)], fill=(142, 108, 52, 220), width=2)

        # REAL painted brass wall sconce cropped from bg_compartment.png (x=502..540, y=126..206)
        sconce = comp.crop((500, 126, 540, 206)).resize((30, 60), Image.BILINEAR)
        if extra == "frost":
            sconce = tint_rgb(sconce, (0.72, 0.88, 1.08), sat=0.5)
        elif extra == "water":
            sconce = tint_rgb(sconce, (0.68, 0.86, 0.82), sat=0.6)
        sc_rgba = sconce.convert("RGBA")
        spx = sc_rgba.load()
        sw0, sh0 = sc_rgba.size
        for sy0 in range(sh0):
            for sx0 in range(sw0):
                dx = (sx0 - sw0 * 0.5) / (sw0 * 0.46)
                dy = (sy0 - sh0 * 0.5) / (sh0 * 0.48)
                rr = math.sqrt(dx * dx + dy * dy)
                a = 255 if rr < 0.62 else int(255 * max(0.0, min(1.0, (1.02 - rr) / 0.40)))
                r0, g0, b0, _ = spx[sx0, sy0]
                spx[sx0, sy0] = (r0, g0, b0, a)
        for lx in (255, 425, 595, 765, 935, 1105, 1275):
            # Subtle warm sconce light pool behind painted sconce
            for ri in range(4, 0, -1):
                rad = ri * 15
                d.ellipse([lx - rad, 154 - rad, lx + rad, 154 + rad], fill=(255, 198, 108, 18))
            bg.paste(sc_rgba, (lx - 15, 134), sc_rgba)

        # Subtle painted rivets along vertical wall pilasters between doors
        for vx in range(255, 1400, 170):
            d.line([(vx, 62), (vx, 336)], fill=(20, 14, 10, 120), width=2)
            for ry in range(78, 326, 36):
                d.ellipse([vx - 2, ry - 2, vx + 2, ry + 2], fill=(168, 132, 62, 150))

        # Theme details
        if extra == "frost":
            for ix in range(85, 1520, 85):
                il = 14 + (ix % 22)
                d.polygon([(ix - 3, 132), (ix + 3, 132), (ix, 132 + il)], fill=(186, 222, 248, 200))
        elif extra == "water":
            d.rectangle([0, 92, 1600, 102], fill=(92, 64, 46, 240))
            d.rectangle([0, 106, 1600, 114], fill=(74, 54, 40, 230))
        elif extra == "mail":
            for mx in (425, 1275):
                d.rounded_rectangle([mx - 24, 334, mx + 24, 381], radius=8, fill=(108, 94, 76, 245), outline=(32, 26, 20, 255), width=2)
                d.line([(mx - 20, 348), (mx + 20, 348)], fill=(72, 60, 48, 200), width=2)

        # Carve recessed dark doorway frames for the 8 doors
        for cx in door_cx_px:
            dx0 = cx - door_w_px // 2
            d.rectangle([dx0 - 6, door_top_px - 6, dx0 + door_w_px + 6, door_bot_px], fill=(28, 18, 12, 255), outline=(148, 114, 54, 240), width=2)
            d.rectangle([dx0, door_top_px, dx0 + door_w_px, door_bot_px], fill=(12, 9, 8, 255))

        # End vestibule exit doors (left x=50, right x=1550)
        for ex in (50, 1550):
            dx0 = ex - 38
            d.rectangle([dx0 - 6, door_top_px - 8, dx0 + 82, door_bot_px], fill=(32, 24, 20, 255), outline=(172, 136, 62, 255), width=2)
            d.rectangle([dx0, door_top_px, dx0 + 76, door_bot_px], fill=(22, 18, 18, 255))
            d.rectangle([dx0 + 18, door_top_px + 22, dx0 + 58, door_top_px + 102], fill=(24, 44, 62, 220), outline=(142, 112, 54, 230), width=2)
            d.line([(dx0 + 24, door_top_px + 30), (dx0 + 52, door_top_px + 86)], fill=(154, 184, 208, 140), width=2)
            d.rectangle([dx0 + 12, door_top_px + 118, dx0 + 64, door_top_px + 126], fill=(182, 144, 66, 255))
            d.rectangle([dx0 + 6, door_bot_px - 10, dx0 + 70, door_bot_px], fill=(154, 122, 56, 255))

        leaf = tint_rgb(d_src.copy(), dmult, (0, 0, 0), contrast=1.08, sat=sat).convert("RGBA")
        ld = ImageDraw.Draw(leaf)
        ld.rectangle([0, 0, 89, 209], outline=(24, 16, 10, 255), width=2)
        ld.rectangle([4, 4, 85, 205], outline=(142, 108, 52, 190), width=1)
        ld.rectangle([18, 24, 72, 92], fill=(26, 38, 48, 215), outline=(156, 122, 58, 230), width=2)
        ld.line([(26, 32), (62, 82)], fill=(168, 196, 214, 95), width=2)
        if key == "mail":
            # Steel mail door plate has no painted handle — add one matching brass lever handle.
            ld.rectangle([14, 114, 24, 138], fill=(168, 132, 60, 255), outline=(42, 28, 12, 255))
            ld.rectangle([18, 120, 40, 126], fill=(214, 178, 92, 255), outline=(42, 28, 12, 255))
        ld.rectangle([6, 192, 84, 206], fill=(138, 108, 48, 220))

        save_png(f"bg_corr_{key}", bg)
        save_png(f"door_leaf_{key}", leaf)
        if key == "sleeper":
            save_png("bg_corridor", bg)
            save_png("door_leaf", leaf)
    print("built 6 clean painted-wood/steel 1600x432 corridors + door leaves")


def build_varied_compartments():
    comp = load_rgb("bg_compartment")  # 768x432

    # 1) Pure razor-sharp mirrored coupe (door LEFT, window+table CENTER, bunks RIGHT — ZERO ghosting!)
    alt = tint_rgb(ImageOps.mirror(comp).copy(), (0.94, 0.96, 1.02), contrast=1.06, sat=0.88)
    save_png("bg_comp_coupe_alt", alt)

    # 2) Clean lounge compartment (window LEFT, single low berth CENTER, exit door RIGHT — clean vertical wood wall!)
    lounge = Image.new("RGB", (768, 432))
    clean_wall = make_seamless_strip(comp.crop((694, 0, 764, 382)), 768).resize((768, 382), Image.BILINEAR)
    lounge.paste(tint_rgb(clean_wall, (0.92, 0.86, 0.80)), (0, 0))
    # Ceiling molding across top
    lounge.paste(comp.crop((0, 0, 768, 52)), (0, 0))
    floor = make_seamless_strip(comp.crop((100, 382, 668, 432)), 768)
    lounge.paste(tint_rgb(floor, (0.90, 0.82, 0.78)), (0, 382))
    # Real curtained window & table on LEFT (source x=275..495 -> dest x=18..238)
    lounge.paste(comp.crop((275, 86, 495, 368)), (18, 86))
    # Real single low berth in CENTER (source x=0..268, y=206..382 -> dest x=258..526)
    lounge.paste(tint_rgb(comp.crop((0, 206, 268, 382)), (0.94, 0.88, 0.86)), (258, 206))
    # Clean real brass wall sconce centered above low berth (feathered ellipse, zero rectangular patch!)
    sc_l = comp.crop((500, 126, 540, 206)).convert("RGBA")
    lpx = sc_l.load()
    sw0, sh0 = sc_l.size
    for sy0 in range(sh0):
        for sx0 in range(sw0):
            dx = (sx0 - sw0 * 0.5) / (sw0 * 0.44)
            dy = (sy0 - sh0 * 0.48) / (sh0 * 0.46)
            rr = math.sqrt(dx * dx + dy * dy)
            a = 255 if rr < 0.55 else int(255 * max(0.0, min(1.0, (0.98 - rr) / 0.43)))
            r0, g0, b0, _ = lpx[sx0, sy0]
            lpx[sx0, sy0] = (r0, g0, b0, a)
    lounge.paste(sc_l, (372, 102), sc_l)
    # Vertical dark mahogany pilasters hiding edges naturally
    ld = ImageDraw.Draw(lounge)
    ld.rectangle([244, 50, 258, 382], fill=(44, 28, 16), outline=(20, 12, 8))
    ld.rectangle([526, 50, 540, 382], fill=(44, 28, 16), outline=(20, 12, 8))
    # Real exit door on RIGHT (darkened gently to match lounge planks)
    lounge.paste(tint_rgb(comp.crop((548, 50, 768, 382)), (0.90, 0.86, 0.82)), (540, 50))
    save_png("bg_comp_lounge", lounge)
    print("built clean bg_comp_coupe_alt.png & bg_comp_lounge.png")


def main():
    build_screamer_face()
    build_journal_book()
    build_light_entity()
    build_all_npcs()
    build_corridors_and_doors()
    build_varied_compartments()


if __name__ == "__main__":
    main()
