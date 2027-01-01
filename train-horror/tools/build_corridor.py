#!/usr/bin/env python3
"""Builds authentic 2D pixel-art train corridor, sliding compartment door leaf,
and aged railway parchment scroll directly from the existing painted wood, brass,
and carpet textures in app/src/main/assets/.

Exact geometry (matches Game.DOOR_X = {165, 385, 605, 825} in 0..1000):
  Canvas: 768x432 RGB (rendered to 1280x720, scale = 1.6667x)
  Floor line: asset y = 382 (screen y = 636)
  Door centers: asset x = 127, 296, 465, 634 (screen x = 211, 493, 774, 1056)
  Door opening: width = 83px (screen 138px), height = 207px (screen 345px, y=175..382)
  Solid wood wall sections between doors: 86px (screen 143px) — NO windows glued between doors.
"""
import math
import os
import random
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

W, H = 768, 432
FLOOR_Y = 382
DOOR_CENTERS = [127, 296, 465, 634]
DOOR_W = 83
DOOR_TOP = 175
DOOR_H = FLOOR_Y - DOOR_TOP  # 207


def backup_original_corridor():
    src = os.path.join(ASSETS, "bg_corridor.png")
    bak = os.path.join(ASSETS, "..", "..", "..", "build", "orig_bg_corridor.png")
    # Also keep backup in scratch if not yet saved
    os.makedirs(os.path.dirname(os.path.abspath(bak)), exist_ok=True)
    if os.path.exists(src) and not os.path.exists(bak):
        Image.open(src).save(bak)
    return bak if os.path.exists(bak) else src


def tile_sample(tex, tw, th, seed=1):
    rng = random.Random(seed)
    out = Image.new("RGB", (tw, th))
    sw, sh = tex.size
    for y in range(0, th, sh):
        for x in range(0, tw, sw):
            crop = tex
            if rng.random() < 0.5:
                crop = crop.transpose(Image.FLIP_LEFT_RIGHT)
            out.paste(crop, (x, y))
    return out


def make_wood_panel(w, h, base_rgb=(66, 38, 22), grain_amp=14, seed=7, vertical=True):
    rng = random.Random(seed)
    im = Image.new("RGB", (w, h))
    px = im.load()
    if vertical:
        col_bias = [rng.randint(-8, 8) for _ in range(w)]
        plank_w = max(8, w // max(1, w // 14))
        for x in range(w):
            seam = (x % plank_w == 0)
            bevel = -12 if seam else (5 if (x % plank_w == 1) else 0)
            cb = col_bias[x]
            for y in range(h):
                wave = math.sin(y * 0.08 + x * 0.65) * 0.5 + math.sin(y * 0.23 + x * 0.2) * 0.3
                n = rng.randint(-4, 4) + int(wave * grain_amp) + cb + bevel
                # Gentle dark vignette top/bottom for depth
                vy = y / float(max(1, h - 1))
                shade = 0.80 + 0.26 * math.sin(vy * math.pi)
                r = max(8, min(255, int((base_rgb[0] + n) * shade)))
                g = max(6, min(255, int((base_rgb[1] + n * 0.72) * shade)))
                b = max(4, min(255, int((base_rgb[2] + n * 0.48) * shade)))
                px[x, y] = (r, g, b)
    else:
        row_bias = [rng.randint(-7, 7) for _ in range(h)]
        for y in range(h):
            seam = (y % 12 == 0)
            bevel = -11 if seam else (4 if (y % 12 == 1) else 0)
            rb = row_bias[y]
            for x in range(w):
                wave = math.sin(x * 0.05 + y * 0.8) * 0.6
                n = rng.randint(-3, 3) + int(wave * grain_amp) + rb + bevel
                r = max(8, min(255, base_rgb[0] + n))
                g = max(6, min(255, base_rgb[1] + int(n * 0.72)))
                b = max(4, min(255, base_rgb[2] + int(n * 0.48)))
                px[x, y] = (r, g, b)
    return im


def sample_wood_color(orig_im, box):
    crop = orig_im.crop(box).convert("RGB")
    data = list(crop.get_flattened_data()) if hasattr(crop, "get_flattened_data") else list(crop.getdata())
    n = len(data)
    return (
        sum(p[0] for p in data) // n,
        sum(p[1] for p in data) // n,
        sum(p[2] for p in data) // n,
    )


def draw_sconce(dr, cx, cy):
    # Brass wall bracket
    dr.rectangle([cx - 5, cy - 3, cx + 5, cy + 12], fill=(82, 58, 28))
    dr.rectangle([cx - 7, cy - 5, cx + 7, cy - 2], fill=(156, 118, 56))
    dr.rectangle([cx - 2, cy - 11, cx + 2, cy - 4], fill=(120, 88, 40))
    # Frosted glass lampshade
    dr.polygon([(cx - 12, cy - 11), (cx + 12, cy - 11), (cx + 7, cy - 22), (cx - 7, cy - 22)],
               fill=(242, 198, 118), outline=(92, 62, 26))
    dr.rectangle([cx - 5, cy - 20, cx + 5, cy - 13], fill=(255, 240, 196))
    dr.rectangle([cx - 8, cy - 24, cx + 8, cy - 21], fill=(116, 86, 40))


def apply_radial_light(base, cx, cy, rx, ry, rgb, strength):
    ov = Image.new("RGBA", base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(ov, "RGBA")
    steps = 10
    for i in range(steps, 0, -1):
        t = i / float(steps)
        a = int(strength * (1.0 - t) ** 1.55)
        if a <= 0:
            continue
        d.ellipse([cx - rx * t, cy - ry * t, cx + rx * t, cy + ry * t], fill=rgb + (a,))
    return Image.alpha_composite(base.convert("RGBA"), ov).convert("RGB")


def draw_vestibule_door(dr, x0, x1, floor_y):
    w = x1 - x0
    # Riveted dark steel end bulkhead
    dr.rectangle([x0, 48, x1, floor_y], fill=(32, 35, 40))
    dr.rectangle([x0 + 3, 170, x1 - 3, floor_y], fill=(44, 38, 34), outline=(18, 18, 22))
    # Small frosted glass slit window
    gx0, gx1 = x0 + 10, x1 - 10
    if gx1 > gx0 + 4:
        dr.rectangle([gx0, 210, gx1, 290], fill=(48, 66, 86), outline=(22, 24, 28))
        dr.rectangle([gx0 + 2, 212, gx1 - 2, 288], fill=(72, 98, 122))
        dr.line([(gx0 + 3, 216), (gx1 - 6, 250)], fill=(128, 160, 188), width=2)
    # Steel rivets
    for ry in range(60, floor_y, 26):
        dr.point([(x0 + 3, ry), (x1 - 4, ry)], fill=(96, 102, 110))
    # Brass handle & threshold
    hx = x1 - 10 if x0 == 0 else x0 + 10
    dr.rectangle([hx - 3, 296, hx + 3, 306], fill=(168, 130, 62))
    dr.rectangle([hx - 6 if x0 == 0 else hx, 299, hx if x0 == 0 else hx + 6, 303], fill=(214, 174, 92))
    dr.rectangle([x0, floor_y - 4, x1, floor_y], fill=(116, 92, 52))


def build_corridor():
    bak = backup_original_corridor()
    orig = Image.open(bak).convert("RGB")
    rng = random.Random(2027)

    # Sample authentic wood and carpet tones from original art
    wood_dark = sample_wood_color(orig, (190, 260, 220, 340))
    wood_mid = (min(255, wood_dark[0] + 24), min(255, wood_dark[1] + 15), min(255, wood_dark[2] + 8))
    wood_warm = (min(255, wood_dark[0] + 38), min(255, wood_dark[1] + 22), min(255, wood_dark[2] + 10))

    canvas = Image.new("RGB", (W, H), (14, 10, 8))
    # Dark vaulted train ceiling (y=0..82)
    ceil = make_wood_panel(W, 84, base_rgb=(28, 20, 16), grain_amp=8, seed=11, vertical=False)
    canvas.paste(ceil, (0, 0))

    # Main upper frieze & luggage wall (y=82..175)
    upper_wall = make_wood_panel(W, 96, base_rgb=wood_dark, grain_amp=10, seed=17, vertical=True)
    canvas.paste(upper_wall, (0, 82))

    # Main vertical paneled corridor wall (y=175..FLOOR_Y)
    lower_wall = make_wood_panel(W, FLOOR_Y - 175, base_rgb=wood_mid, grain_amp=13, seed=23, vertical=True)
    canvas.paste(lower_wall, (0, 175))

    dr = ImageDraw.Draw(canvas)

    # Decorative wainscoting dado rail & molding across solid wall sections
    dr.rectangle([0, 78, W, 86], fill=(32, 18, 11))
    dr.line([(0, 86), (W, 86)], fill=(128, 92, 44), width=1)
    dr.rectangle([0, 152, W, 162], fill=(42, 24, 14))
    dr.line([(0, 152), (W, 152)], fill=(154, 112, 54), width=1)
    dr.line([(0, 162), (W, 162)], fill=(20, 12, 8), width=2)

    # Overhead brass luggage rack across the corridor (y=98..134)
    dr.line([(48, 128), (W - 48, 128)], fill=(158, 120, 58), width=2)
    dr.line([(48, 130), (W - 48, 130)], fill=(54, 38, 18), width=1)
    for bx in range(72, W - 56, 48):
        dr.line([(bx, 128), (bx - 4, 148)], fill=(138, 102, 48), width=2)
        dr.rectangle([bx - 7, 146, bx - 1, 151], fill=(176, 136, 68))
    # Subtle mesh cross-hatch on luggage rack
    for mx in range(52, W - 52, 8):
        dr.line([(mx, 120), (mx + 5, 128)], fill=(86, 66, 36), width=1)
        dr.line([(mx + 5, 120), (mx, 128)], fill=(86, 66, 36), width=1)
    # Vintage suitcases sitting realistically on luggage rack
    suitcases = [
        (68, 98, 42, 28, (76, 44, 28)),
        (114, 106, 32, 20, (44, 54, 62)),
        (232, 102, 48, 24, (92, 50, 26)),
        (366, 104, 36, 22, (62, 38, 24)),
        (408, 96, 44, 30, (82, 36, 32)),
        (532, 102, 42, 24, (68, 52, 32)),
        (672, 104, 38, 22, (48, 44, 42)),
    ]
    for sx, sy, sw, sh, sc in suitcases:
        dr.rectangle([sx, sy, sx + sw, sy + sh], fill=sc, outline=(22, 14, 10))
        dr.rectangle([sx + 6, sy + 2, sx + 9, sy + sh - 2], fill=(138, 102, 48))
        dr.rectangle([sx + sw - 9, sy + 2, sx + sw - 6, sy + sh - 2], fill=(138, 102, 48))
        dr.rectangle([sx + sw // 2 - 5, sy - 3, sx + sw // 2 + 5, sy + 1], fill=(104, 76, 36))

    # Solid wall section details between compartment doors (wainscoting panels, handrail, sconce, plaques)
    wall_spans = [(48, DOOR_CENTERS[0] - DOOR_W // 2 - 5)]
    for i in range(3):
        wall_spans.append((DOOR_CENTERS[i] + DOOR_W // 2 + 5, DOOR_CENTERS[i + 1] - DOOR_W // 2 - 5))
    wall_spans.append((DOOR_CENTERS[3] + DOOR_W // 2 + 5, W - 48))

    for idx, (wx0, wx1) in enumerate(wall_spans):
        ww = wx1 - wx0
        if ww < 24:
            continue
        # Recessed upper wood panel
        if ww >= 40:
            dr.rectangle([wx0 + 8, 184, wx1 - 8, 286], fill=(56, 32, 18), outline=(28, 15, 9))
            dr.rectangle([wx0 + 10, 186, wx1 - 10, 284], outline=(102, 68, 36))
            # Lower wainscoting panel
            dr.rectangle([wx0 + 8, 304, wx1 - 8, FLOOR_Y - 12], fill=(48, 26, 15), outline=(24, 13, 8))
            dr.rectangle([wx0 + 10, 306, wx1 - 10, FLOOR_Y - 14], outline=(90, 58, 30))
        # Subtle brass handrail on wall sections
        dr.rectangle([wx0 + 2, 293, wx1 - 2, 297], fill=(166, 126, 58), outline=(48, 32, 14))
        dr.line([(wx0 + 2, 294), (wx1 - 2, 294)], fill=(218, 182, 102), width=1)
        # Framed vintage train placard / schedule on inner walls
        if idx in (1, 3) and ww >= 60:
            pcx = (wx0 + wx1) // 2
            dr.rectangle([pcx - 16, 214, pcx + 16, 264], fill=(28, 20, 14), outline=(146, 110, 52))
            dr.rectangle([pcx - 13, 217, pcx + 13, 261], fill=(198, 182, 148))
            for ly in range(224, 256, 6):
                dr.line([(pcx - 9, ly), (pcx + 8, ly)], fill=(66, 52, 38), width=1)
        if idx == 2 and ww >= 60:
            # Emergency fire/brake box detail on center wall
            pcx = (wx0 + wx1) // 2
            dr.rectangle([pcx - 12, 224, pcx + 12, 266], fill=(116, 28, 24), outline=(30, 12, 10))
            dr.rectangle([pcx - 9, 227, pcx + 9, 248], fill=(60, 74, 82))
            dr.line([(pcx, 232), (pcx + 4, 244)], fill=(224, 82, 72), width=2)

    # Wooden baseboard along entire floor line
    dr.rectangle([0, FLOOR_Y - 10, W, FLOOR_Y], fill=(34, 20, 12))
    dr.line([(0, FLOOR_Y - 10), (W, FLOOR_Y - 10)], fill=(118, 84, 42), width=1)

    # Corridor floor (y=FLOOR_Y..H) with authentic crimson & gold runner carpet sampled from original
    floor_wood = make_wood_panel(W, H - FLOOR_Y, base_rgb=(36, 22, 14), grain_amp=8, seed=41, vertical=False)
    canvas.paste(floor_wood, (0, FLOOR_Y))
    # Crop crimson carpet band from original bg_corridor.png (y=375..418)
    carpet_strip = orig.crop((40, 376, W - 40, 418)).resize((W - 96, 36), Image.NEAREST)
    carpet_strip = ImageEnhance.Contrast(carpet_strip).enhance(1.10)
    canvas.paste(carpet_strip, (48, FLOOR_Y + 4))
    dr = ImageDraw.Draw(canvas)
    dr.line([(48, FLOOR_Y + 4), (W - 48, FLOOR_Y + 4)], fill=(168, 126, 62), width=1)
    dr.line([(48, FLOOR_Y + 40), (W - 48, FLOOR_Y + 40)], fill=(122, 86, 40), width=1)

    # 4 identical REAL compartment doorways (dark shadowed interior recess behind frame; door_leaf drawn dynamically!)
    for cx in DOOR_CENTERS:
        x0 = cx - DOOR_W // 2
        x1 = cx + DOOR_W // 2
        # Dark recessed interior visible when sliding door opens
        dr.rectangle([x0, DOOR_TOP, x1, FLOOR_Y], fill=(12, 9, 8))
        # Subtle warm interior bunk edge hint inside the open doorway
        dr.rectangle([x0 + 6, DOOR_TOP + 62, x0 + 36, DOOR_TOP + 76], fill=(42, 30, 22))
        dr.rectangle([x0 + 6, DOOR_TOP + 132, x0 + 40, DOOR_TOP + 150], fill=(38, 26, 18))
        # Deep door track slot at top
        dr.rectangle([x0 - 4, DOOR_TOP - 8, x1 + 4, DOOR_TOP], fill=(22, 16, 12))
        dr.line([(x0 - 6, DOOR_TOP - 3), (x1 + 6, DOOR_TOP - 3)], fill=(128, 96, 48), width=2)
        # Outer mahogany jamb/architrave frame (identical on all 4 doors)
        dr.rectangle([x0 - 6, DOOR_TOP - 6, x0, FLOOR_Y], fill=(78, 46, 26), outline=(22, 12, 8))
        dr.rectangle([x1, DOOR_TOP - 6, x1 + 6, FLOOR_Y], fill=(78, 46, 26), outline=(22, 12, 8))
        dr.rectangle([x0 - 6, DOOR_TOP - 10, x1 + 6, DOOR_TOP - 2], fill=(86, 52, 28), outline=(22, 12, 8))
        dr.line([(x0 - 5, DOOR_TOP - 9), (x1 + 5, DOOR_TOP - 9)], fill=(156, 114, 54), width=1)
        # Brass threshold flush on floor line
        dr.rectangle([x0 - 2, FLOOR_Y - 3, x1 + 2, FLOOR_Y + 2], fill=(158, 122, 58), outline=(44, 30, 14))
        dr.line([(x0 - 1, FLOOR_Y - 2), (x1 + 1, FLOOR_Y - 2)], fill=(216, 180, 104), width=1)

    # Vestibule steel-and-wood end doors at far left and far right
    draw_vestibule_door(dr, 0, 46, FLOOR_Y)
    draw_vestibule_door(dr, W - 46, W, FLOOR_Y)

    # Warm brass wall sconces strictly centered over the wooden wall sections between doors
    sconce_xs = [(wx0 + wx1) // 2 for wx0, wx1 in wall_spans if (wx1 - wx0) >= 60]
    for scx in sconce_xs:
        draw_sconce(dr, scx, 196)
    for scx in sconce_xs:
        canvas = apply_radial_light(canvas, scx, 184, 110, 130, (255, 190, 96), 44)
        canvas = apply_radial_light(canvas, scx, 345, 76, 42, (255, 178, 86), 20)

    # Quantize slightly to crisp pixel-art palette matching existing backgrounds
    canvas = ImageEnhance.Contrast(canvas).enhance(1.06)
    canvas = canvas.quantize(colors=128, method=Image.MEDIANCUT, dither=Image.FLOYDSTEINBERG).convert("RGB")
    out_corr = os.path.join(ASSETS, "bg_corridor.png")
    canvas.save(out_corr, optimize=True)
    print(f"bg_corridor.png -> {canvas.size} RGB bytes={os.path.getsize(out_corr)}")

    # --- Build door_leaf.png (90x210 RGBA sliding wooden compartment door) ---
    dw, dh = 90, 210
    door = make_wood_panel(dw, dh, base_rgb=wood_warm, grain_amp=12, seed=99, vertical=True).convert("RGBA")
    dd = ImageDraw.Draw(door, "RGBA")
    # Crisp outer frame edge
    dd.rectangle([0, 0, dw - 1, dh - 1], outline=(24, 14, 8, 255), width=2)
    dd.line([(2, 2), (dw - 3, 2)], fill=(158, 114, 62, 180), width=1)
    # Recessed top beveled glass/frosted-amber window panel
    dd.rectangle([16, 26, dw - 16, 108], fill=(32, 20, 12, 255), outline=(146, 108, 52, 255), width=2)
    for gy in range(28, 107):
        t = (gy - 28) / 79.0
        r = int(172 - 58 * t)
        g = int(122 - 44 * t)
        b = int(68 - 26 * t)
        dd.line([(18, gy), (dw - 18, gy)], fill=(r, g, b, 235))
    # Subtle curtain/reflection lines inside frosted glass
    dd.line([(24, 34), (42, 74)], fill=(238, 204, 138, 90), width=3)
    dd.line([(32, 34), (46, 62)], fill=(255, 232, 178, 70), width=2)
    # Lower recessed carved mahogany panel
    dd.rectangle([16, 124, dw - 16, 182], fill=(56, 32, 18, 255), outline=(28, 15, 9, 255), width=2)
    dd.rectangle([19, 127, dw - 19, 179], outline=(112, 74, 40, 220), width=1)
    # Brass kick-plate flush at door bottom
    dd.rectangle([2, dh - 18, dw - 3, dh - 2], fill=(142, 106, 48, 255), outline=(58, 40, 18, 255))
    dd.line([(4, dh - 16), (dw - 5, dh - 16)], fill=(214, 178, 102, 220), width=1)
    # Brass handle at human hand height (y ~ 116 of 210 -> screen ~484, hero waist/hand height!)
    dd.rectangle([dw - 18, 104, dw - 8, 132], fill=(146, 110, 50, 255), outline=(42, 28, 12, 255))
    dd.ellipse([dw - 15, 123, dw - 11, 127], fill=(24, 16, 10, 255))  # keyhole
    dd.rectangle([dw - 29, 112, dw - 11, 117], fill=(224, 188, 108, 255), outline=(58, 40, 16, 255))
    # Hinged vertical shadow groove on left edge
    dd.rectangle([0, 0, 3, dh - 1], fill=(18, 10, 6, 160))
    # Corner rivets
    for rx, ry in [(6, 6), (dw - 7, 6), (6, dh - 22), (dw - 7, dh - 22)]:
        dd.point((rx, ry), fill=(216, 180, 104, 255))
    out_door = os.path.join(ASSETS, "door_leaf.png")
    door.save(out_door, optimize=True)
    print(f"door_leaf.png   -> {door.size} RGBA bytes={os.path.getsize(out_door)}")

    # --- Build paper_scroll.png (560x380 RGBA aged vintage railway parchment scroll) ---
    sw, sh = 560, 380
    scroll = Image.new("RGBA", (sw, sh), (0, 0, 0, 0))
    sd = ImageDraw.Draw(scroll, "RGBA")
    spx = scroll.load()
    srng = random.Random(313)
    # Aged parchment body (x=18..sw-18, y=22..sh-22)
    for y in range(22, sh - 22):
        edge_y = min(y - 22, sh - 23 - y)
        dark_y = max(0.0, 1.0 - edge_y / 28.0)
        for x in range(18, sw - 18):
            # Subtle deckled left/right edge
            wob = int(math.sin(y * 0.14) * 2 + math.sin(y * 0.37) * 1.2)
            if x < 18 + max(0, wob) or x >= sw - 18 + min(0, wob):
                continue
            edge_x = min(x - 18, sw - 19 - x)
            dark_x = max(0.0, 1.0 - edge_x / 32.0)
            stain = math.sin(x * 0.03 + y * 0.025) * 6 + math.cos(x * 0.08 - y * 0.04) * 4
            crease = -12 if abs(y - sh // 2) < 2 else (-5 if abs(x - sw // 2) < 2 else 0)
            n = srng.randint(-5, 5) + stain + crease
            vig = 1.0 - 0.24 * max(dark_x, dark_y) ** 1.3
            r = max(40, min(248, int((228 + n) * vig)))
            g = max(32, min(234, int((204 + n * 0.88) * vig)))
            b = max(20, min(195, int((156 + n * 0.68) * vig)))
            spx[x, y] = (r, g, b, 252)

    # Subtle ruled vintage ledger lines & corner border ornament (alpha-composited so parchment stays opaque!)
    ov = Image.new("RGBA", (sw, sh), (0, 0, 0, 0))
    od = ImageDraw.Draw(ov, "RGBA")
    od.rectangle([38, 44, sw - 38, sh - 44], outline=(112, 82, 48, 125), width=2)
    od.rectangle([44, 50, sw - 44, sh - 50], outline=(138, 102, 62, 75), width=1)
    for ly in range(118, sh - 60, 26):
        od.line([(54, ly), (sw - 54, ly)], fill=(122, 92, 58, 42), width=1)
    # Subtle circular railway seal watermark in bottom-right
    od.ellipse([sw - 146, sh - 134, sw - 64, sh - 52], outline=(132, 44, 34, 58), width=3)
    od.ellipse([sw - 138, sh - 126, sw - 72, sh - 60], outline=(132, 44, 34, 40), width=1)
    scroll = Image.alpha_composite(scroll, ov)
    sd = ImageDraw.Draw(scroll, "RGBA")

    # Turned wooden & brass roller rods top and bottom
    for ry in (8, sh - 26):
        sd.rectangle([22, ry, sw - 22, ry + 18], fill=(78, 46, 24, 255), outline=(28, 16, 8, 255), width=2)
        sd.line([(24, ry + 4), (sw - 24, ry + 4)], fill=(154, 110, 62, 220), width=2)
        sd.line([(24, ry + 13), (sw - 24, ry + 13)], fill=(42, 22, 10, 220), width=2)
        # Brass end-caps / finials
        for cx in (14, sw - 24):
            sd.ellipse([cx - 6, ry - 2, cx + 16, ry + 20], fill=(176, 134, 62, 255), outline=(56, 38, 16, 255), width=2)
            sd.ellipse([cx, ry + 3, cx + 6, ry + 9], fill=(238, 204, 126, 220))

    out_scroll = os.path.join(ASSETS, "paper_scroll.png")
    scroll.save(out_scroll, optimize=True)
    print(f"paper_scroll.png -> {scroll.size} RGBA bytes={os.path.getsize(out_scroll)}")


if __name__ == "__main__":
    build_corridor()
