#!/usr/bin/env python3
"""Builds 6 genuinely distinct 2D pixel-art scrolling train carriage corridors
and matching sliding compartment door leaves for VAGON 0 (1.0+12).

Exact geometry (matches Game.WORLD_W = 2400f, Game.COMPS = 8):
  Canvas: 1440x432 RGB (rendered at 1.6667x to 2400x720 world)
  Floor line: asset y = 382 (screen y = 636)
  8 compartment door centers:
    asset x = [186, 333, 480, 627, 774, 921, 1068, 1215]
    world x = [310, 555, 800, 1045, 1290, 1535, 1780, 2025]
  Door opening: width = 83px (screen 138px), height = 207px (screen 345px, y=175..382)
  Solid wall sections between doors: 64px asset (107px screen)
  Electrical fuse box: asset x = 701 (world x = 1168)
  Service shortcut hatch: asset x = 995 (world x = 1658)
  Left vestibule exit door: asset x = 0..90 (world x = 0..150, center ~57/95)
  Right vestibule exit door: asset x = 1350..1440 (world x = 2250..2400, center ~1383/2305)

Themes (0..5):
  0: sleeper — Pre-war mahogany sleeper, crimson/gold carpet, brass sconces
  1: frozen  — Frost-rimmed blue-slate wood, icicles, snowdrifts, icy lanterns
  2: flooded — Damp mossy dark teak, standing teal water with reflections, rusted pipes
  3: dining  — Art-deco cream & burgundy salon, checkered floor, double globes, mirrors
  4: mail    — Olive-grey riveted steel, caged lamps, wooden crates & mail sacks
  5: burnt   — Charred slats exposing burnt ribs, ivy vines, ash & faint embers
"""
import math
import os
import random
import shutil
from PIL import Image, ImageDraw, ImageEnhance

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

W, H = 1440, 432
FLOOR_Y = 382
DOOR_CENTERS = [186, 333, 480, 627, 774, 921, 1068, 1215]
DOOR_W = 83
DOOR_TOP = 175
DOOR_H = FLOOR_Y - DOOR_TOP  # 207
FUSE_X = 701


def make_wood_panel(w, h, base_rgb=(66, 38, 22), grain_amp=14, seed=7, vertical=True, plank_step=14, rust=False):
    rng = random.Random(seed)
    im = Image.new("RGB", (w, h))
    px = im.load()
    if vertical:
        col_bias = [rng.randint(-8, 8) for _ in range(w)]
        for x in range(w):
            seam = (x % plank_step == 0)
            bevel = -13 if seam else (5 if (x % plank_step == 1) else 0)
            cb = col_bias[x]
            for y in range(h):
                wave = math.sin(y * 0.08 + x * 0.65) * 0.5 + math.sin(y * 0.23 + x * 0.2) * 0.3
                n = rng.randint(-4, 4) + int(wave * grain_amp) + cb + bevel
                vy = y / float(max(1, h - 1))
                shade = 0.78 + 0.28 * math.sin(vy * math.pi)
                r_add, g_add, b_add = 0, 0, 0
                if rust and y < 70 and ((x * 7 + y) % 31 < 3):
                    r_add, g_add, b_add = 26, 6, -12
                r = max(6, min(255, int((base_rgb[0] + n + r_add) * shade)))
                g = max(6, min(255, int((base_rgb[1] + n * 0.74 + g_add) * shade)))
                b = max(6, min(255, int((base_rgb[2] + n * 0.54 + b_add) * shade)))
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
                r = max(6, min(255, base_rgb[0] + n))
                g = max(6, min(255, base_rgb[1] + int(n * 0.75)))
                b = max(6, min(255, base_rgb[2] + int(n * 0.55)))
                px[x, y] = (r, g, b)
    return im


def make_steel_panel(w, h, base_rgb=(66, 72, 62), seed=31):
    rng = random.Random(seed)
    im = Image.new("RGB", (w, h))
    px = im.load()
    for y in range(h):
        vy = y / float(max(1, h - 1))
        shade = 0.82 + 0.22 * math.sin(vy * math.pi)
        for x in range(w):
            seam = (x % 96 == 0) or (y % 72 == 0)
            n = rng.randint(-5, 5) + (-16 if seam else 0)
            # Subtle brushed horizontal streak
            st = int(math.sin(y * 0.45 + x * 0.03) * 4)
            r = max(8, min(255, int((base_rgb[0] + n + st) * shade)))
            g = max(8, min(255, int((base_rgb[1] + n + st) * shade)))
            b = max(8, min(255, int((base_rgb[2] + n + st) * shade)))
            px[x, y] = (r, g, b)
    dr = ImageDraw.Draw(im)
    for x in range(0, w, 96):
        for y in range(8, h, 24):
            if x + 4 < w:
                dr.point((x + 4, y), fill=(min(255, base_rgb[0] + 38), min(255, base_rgb[1] + 38), min(255, base_rgb[2] + 32)))
            if x > 4:
                dr.point((x - 4, y), fill=(max(0, base_rgb[0] - 26), max(0, base_rgb[1] - 26), max(0, base_rgb[2] - 22)))
    return im


def apply_radial_light(base, cx, cy, rx, ry, rgb, strength):
    ov = Image.new("RGBA", base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(ov, "RGBA")
    steps = 9
    for i in range(steps, 0, -1):
        t = i / float(steps)
        a = int(strength * (1.0 - t) ** 1.5)
        if a <= 0:
            continue
        d.ellipse([cx - rx * t, cy - ry * t, cx + rx * t, cy + ry * t], fill=rgb + (a,))
    return Image.alpha_composite(base.convert("RGBA"), ov).convert("RGB")


def draw_sconce(dr, cx, cy, style="brass"):
    if style == "frozen":
        dr.rectangle([cx - 5, cy - 3, cx + 5, cy + 12], fill=(64, 78, 96))
        dr.polygon([(cx - 12, cy - 11), (cx + 12, cy - 11), (cx + 7, cy - 22), (cx - 7, cy - 22)],
                   fill=(178, 218, 246), outline=(58, 86, 114))
        dr.rectangle([cx - 5, cy - 20, cx + 5, cy - 13], fill=(230, 248, 255))
        # Tiny icicle under lamp
        dr.polygon([(cx - 3, cy + 12), (cx + 3, cy + 12), (cx, cy + 24)], fill=(190, 228, 248))
    elif style == "flooded":
        dr.rectangle([cx - 4, cy - 4, cx + 4, cy + 10], fill=(58, 72, 66))
        dr.ellipse([cx - 10, cy - 24, cx + 10, cy - 6], fill=(142, 206, 192), outline=(42, 64, 58))
        dr.rectangle([cx - 4, cy - 20, cx + 4, cy - 11], fill=(214, 248, 236))
    elif style == "dining":
        # Art-deco gilded double globe lamp
        dr.rectangle([cx - 4, cy - 6, cx + 4, cy + 14], fill=(176, 134, 58))
        dr.line([(cx - 14, cy - 10), (cx + 14, cy - 10)], fill=(214, 174, 86), width=3)
        for gx in (cx - 13, cx + 13):
            dr.ellipse([gx - 7, cy - 25, gx + 7, cy - 11], fill=(255, 228, 166), outline=(146, 108, 44))
            dr.ellipse([gx - 3, cy - 22, gx + 3, cy - 16], fill=(255, 250, 232))
    elif style == "mail":
        # Industrial caged lamp
        dr.rectangle([cx - 8, cy - 26, cx + 8, cy - 20], fill=(58, 62, 54))
        dr.rectangle([cx - 6, cy - 20, cx + 6, cy - 6], fill=(238, 196, 118), outline=(42, 44, 38))
        dr.line([(cx - 6, cy - 13), (cx + 6, cy - 13)], fill=(42, 44, 38), width=1)
        dr.line([(cx, cy - 20), (cx, cy - 6)], fill=(42, 44, 38), width=1)
    elif style == "burnt":
        # Broken crooked sconce with dim ember bulb
        dr.rectangle([cx - 4, cy - 2, cx + 4, cy + 10], fill=(44, 30, 24))
        dr.polygon([(cx - 10, cy - 9), (cx + 11, cy - 12), (cx + 7, cy - 20), (cx - 6, cy - 18)],
                   fill=(172, 92, 52), outline=(28, 16, 12))
        dr.rectangle([cx - 3, cy - 16, cx + 3, cy - 11], fill=(255, 174, 102))
    else:
        dr.rectangle([cx - 5, cy - 3, cx + 5, cy + 12], fill=(82, 58, 28))
        dr.rectangle([cx - 7, cy - 5, cx + 7, cy - 2], fill=(156, 118, 56))
        dr.rectangle([cx - 2, cy - 11, cx + 2, cy - 4], fill=(120, 88, 40))
        dr.polygon([(cx - 12, cy - 11), (cx + 12, cy - 11), (cx + 7, cy - 22), (cx - 7, cy - 22)],
                   fill=(242, 198, 118), outline=(92, 62, 26))
        dr.rectangle([cx - 5, cy - 20, cx + 5, cy - 13], fill=(255, 240, 196))
        dr.rectangle([cx - 8, cy - 24, cx + 8, cy - 21], fill=(116, 86, 40))


def draw_vestibule_door(dr, x0, x1, floor_y, is_left, pal):
    # Real physical bulkhead door with riveted steel frame, frosted glass, brass handle & threshold light
    dr.rectangle([x0, 48, x1, floor_y], fill=pal["bulk_bg"])
    dx0, dx1 = x0 + 8, x1 - 8
    dr.rectangle([dx0 - 4, 162, dx1 + 4, floor_y], fill=pal["frame_col"], outline=(18, 16, 14))
    dr.rectangle([dx0, 170, dx1, floor_y], fill=pal["vest_door"], outline=(18, 16, 14))
    # Frosted exterior window slit
    gx0, gx1 = dx0 + 14, dx1 - 14
    dr.rectangle([gx0, 204, gx1, 294], fill=(26, 38, 54), outline=pal["trim_col"], width=2)
    dr.rectangle([gx0 + 2, 206, gx1 - 2, 292], fill=pal["vest_glass"])
    dr.line([(gx0 + 4, 212), (gx1 - 8, 258)], fill=(180, 212, 232), width=2)
    dr.line([(gx0 + 4, 234), (gx1 - 14, 276)], fill=(156, 188, 210), width=1)
    # Lower kickplate & push bar
    dr.rectangle([dx0 + 2, floor_y - 26, dx1 - 2, floor_y - 2], fill=pal["trim_col"], outline=(28, 20, 12))
    dr.rectangle([dx0 + 10, 312, dx1 - 10, 320], fill=(196, 158, 76), outline=(58, 42, 18))
    # Handle at waist height
    hx = dx1 - 14 if is_left else dx0 + 14
    dr.rectangle([hx - 4, 298, hx + 4, 322], fill=(168, 130, 62), outline=(42, 28, 12))
    dr.rectangle([hx - 12 if is_left else hx - 2, 304, hx + 2 if is_left else hx + 12, 310], fill=(228, 190, 108))
    # Rivets along bulkhead
    for ry in range(60, floor_y, 24):
        dr.point([(x0 + 4, ry), (x1 - 5, ry)], fill=(140, 146, 154))
    # Illuminated exit strip right under door threshold!
    dr.rectangle([dx0, floor_y - 4, dx1, floor_y + 3], fill=(255, 212, 118))


def draw_fuse_box(dr, cx, floor_y):
    bx0, bx1 = cx - 18, cx + 18
    by0, by1 = 224, 282
    dr.rectangle([bx0, by0, bx1, by1], fill=(54, 58, 60), outline=(22, 20, 18), width=2)
    dr.rectangle([bx0 + 3, by0 + 3, bx1 - 3, by1 - 3], outline=(112, 116, 108), width=1)
    # Danger lightning stripe
    dr.rectangle([bx0 + 6, by0 + 8, bx1 - 6, by0 + 22], fill=(196, 158, 42))
    dr.line([(cx + 2, by0 + 10), (cx - 3, by0 + 15), (cx + 1, by0 + 15), (cx - 2, by0 + 20)], fill=(28, 18, 10), width=2)
    # Handle & conduit pipes
    dr.rectangle([bx1 - 9, by0 + 32, bx1 - 5, by0 + 44], fill=(214, 174, 92))
    dr.rectangle([cx - 3, 152, cx + 3, by0], fill=(42, 44, 46))
    dr.rectangle([cx - 3, by1, cx + 3, floor_y - 10], fill=(42, 44, 46))


def build_door_leaf(theme, pal, seed):
    dw, dh = 90, 210
    if theme == "mail":
        door = make_steel_panel(dw, dh, base_rgb=pal["door_base"], seed=seed).convert("RGBA")
    else:
        door = make_wood_panel(dw, dh, base_rgb=pal["door_base"], grain_amp=13, seed=seed, vertical=True, plank_step=15, rust=(theme == "flooded")).convert("RGBA")
    dd = ImageDraw.Draw(door, "RGBA")
    dd.rectangle([0, 0, dw - 1, dh - 1], outline=(20, 14, 10, 255), width=2)
    dd.line([(2, 2), (dw - 3, 2)], fill=pal["trim_col"] + (200,), width=1)
    # Recessed frosted glass window
    gtop, gbot = (28, 104) if theme != "mail" else (34, 86)
    dd.rectangle([16, gtop, dw - 16, gbot], fill=(26, 20, 16, 255), outline=pal["trim_col"] + (255,), width=2)
    gc0, gc1 = pal["door_glass_top"], pal["door_glass_bot"]
    for gy in range(gtop + 2, gbot - 1):
        t = (gy - gtop) / float(max(1, gbot - gtop))
        r = int(gc0[0] + (gc1[0] - gc0[0]) * t)
        g = int(gc0[1] + (gc1[1] - gc0[1]) * t)
        b = int(gc0[2] + (gc1[2] - gc0[2]) * t)
        dd.line([(18, gy), (dw - 18, gy)], fill=(r, g, b, 240))
    # Specular reflection lines
    dd.line([(24, gtop + 8), (44, gbot - 18)], fill=(255, 248, 224, 80), width=3)
    dd.line([(32, gtop + 8), (48, gbot - 28)], fill=(255, 248, 224, 55), width=2)
    # Theme-specific door wear
    if theme == "frozen":
        for fy in range(gtop + 4, gbot - 4, 8):
            dd.line([(18, fy), (26 + (fy % 12), fy + 4)], fill=(224, 242, 255, 130), width=2)
            dd.line([(dw - 18, fy), (dw - 26 - (fy % 10), fy + 3)], fill=(214, 236, 255, 115), width=2)
    elif theme == "flooded":
        dd.rectangle([2, dh - 64, dw - 3, dh - 2], fill=(22, 54, 52, 85))
    elif theme == "dining":
        # Arched brass pinstripe molding
        dd.rectangle([12, 122, dw - 12, 184], outline=(214, 174, 86, 215), width=2)
        dd.rectangle([18, 128, dw - 18, 178], fill=(92, 24, 30, 220), outline=(146, 108, 44, 180))
    elif theme == "mail":
        # Crossed iron bars on mail glass + cargo stencil
        dd.line([(dw // 2, gtop), (dw // 2, gbot)], fill=(38, 42, 36, 255), width=3)
        dd.line([(16, (gtop + gbot) // 2), (dw - 16, (gtop + gbot) // 2)], fill=(38, 42, 36, 255), width=2)
        dd.rectangle([20, 118, dw - 20, 134], fill=(188, 174, 132, 190))
    elif theme == "burnt":
        # Scorched diagonal black cracks & vine tendril
        dd.line([(14, 116), (62, 152)], fill=(14, 10, 8, 220), width=4)
        dd.line([(20, 136), (72, 172)], fill=(14, 10, 8, 190), width=3)
        dd.line([(18, 4), (24, 48), (18, 86)], fill=(48, 72, 42, 210), width=2)

    if theme != "dining":
        dd.rectangle([16, 124, dw - 16, 182], fill=pal["panel_recess"] + (255,), outline=(22, 14, 10, 255), width=2)
        dd.rectangle([19, 127, dw - 19, 179], outline=pal["trim_col"] + (165,), width=1)

    # Kick-plate
    dd.rectangle([2, dh - 18, dw - 3, dh - 2], fill=pal["kick_col"] + (255,), outline=(36, 26, 14, 255))
    dd.line([(4, dh - 16), (dw - 5, dh - 16)], fill=(228, 196, 124, 190), width=1)
    # Handle at hand height
    dd.rectangle([dw - 18, 104, dw - 8, 132], fill=pal["trim_col"] + (255,), outline=(32, 22, 10, 255))
    dd.ellipse([dw - 15, 123, dw - 11, 127], fill=(18, 12, 8, 255))
    dd.rectangle([dw - 29, 112, dw - 11, 117], fill=(228, 192, 112, 255), outline=(48, 34, 14, 255))
    # Left groove shadow
    dd.rectangle([0, 0, 3, dh - 1], fill=(14, 10, 8, 165))
    out_p = os.path.join(ASSETS, f"door_leaf_{theme}.png")
    door.save(out_p, optimize=True)
    return out_p


THEMES = [
    ("sleeper", {
        "ceil": (30, 20, 15), "upper": (58, 33, 20), "lower": (82, 47, 27),
        "panel_recess": (54, 30, 17), "dado": (42, 24, 14),
        "trim_col": (154, 114, 54), "kick_col": (142, 106, 48),
        "floor_base": (36, 22, 14), "carpet_a": (108, 28, 26), "carpet_b": (168, 126, 56),
        "bulk_bg": (32, 34, 38), "frame_col": (76, 46, 26), "vest_door": (48, 36, 30), "vest_glass": (66, 90, 112),
        "door_base": (96, 56, 32), "door_glass_top": (172, 122, 68), "door_glass_bot": (110, 74, 40),
        "sconce_rgb": (255, 192, 98), "sconce_str": 44, "sconce_style": "brass",
    }),
    ("frozen", {
        "ceil": (24, 34, 46), "upper": (42, 58, 76), "lower": (56, 76, 98),
        "panel_recess": (38, 52, 68), "dado": (30, 44, 58),
        "trim_col": (148, 178, 204), "kick_col": (118, 142, 166),
        "floor_base": (34, 46, 58), "carpet_a": (164, 188, 212), "carpet_b": (214, 232, 248),
        "bulk_bg": (28, 38, 52), "frame_col": (62, 86, 110), "vest_door": (46, 66, 86), "vest_glass": (144, 186, 220),
        "door_base": (68, 92, 118), "door_glass_top": (172, 214, 244), "door_glass_bot": (110, 152, 192),
        "sconce_rgb": (178, 222, 255), "sconce_str": 46, "sconce_style": "frozen",
    }),
    ("flooded", {
        "ceil": (20, 28, 26), "upper": (36, 48, 42), "lower": (46, 62, 52),
        "panel_recess": (30, 42, 36), "dado": (26, 36, 32),
        "trim_col": (108, 114, 82), "kick_col": (72, 86, 72),
        "floor_base": (18, 48, 48), "carpet_a": (28, 78, 74), "carpet_b": (76, 136, 126),
        "bulk_bg": (24, 34, 34), "frame_col": (48, 60, 50), "vest_door": (36, 48, 44), "vest_glass": (66, 108, 104),
        "door_base": (58, 68, 54), "door_glass_top": (114, 158, 148), "door_glass_bot": (64, 98, 92),
        "sconce_rgb": (146, 224, 206), "sconce_str": 42, "sconce_style": "flooded",
    }),
    ("dining", {
        "ceil": (38, 26, 28), "upper": (116, 104, 86), "lower": (94, 32, 36),
        "panel_recess": (72, 22, 26), "dado": (56, 20, 22),
        "trim_col": (198, 158, 76), "kick_col": (176, 138, 62),
        "floor_base": (32, 28, 28), "carpet_a": (178, 166, 142), "carpet_b": (36, 30, 30),
        "bulk_bg": (42, 22, 24), "frame_col": (122, 88, 38), "vest_door": (82, 28, 32), "vest_glass": (166, 132, 84),
        "door_base": (116, 40, 44), "door_glass_top": (228, 186, 114), "door_glass_bot": (152, 106, 56),
        "sconce_rgb": (255, 218, 136), "sconce_str": 50, "sconce_style": "dining",
    }),
    ("mail", {
        "ceil": (32, 34, 30), "upper": (58, 62, 52), "lower": (68, 72, 60),
        "panel_recess": (48, 52, 44), "dado": (42, 44, 36),
        "trim_col": (132, 124, 88), "kick_col": (84, 82, 66),
        "floor_base": (44, 42, 38), "carpet_a": (68, 64, 56), "carpet_b": (108, 96, 72),
        "bulk_bg": (38, 42, 36), "frame_col": (62, 66, 56), "vest_door": (52, 56, 48), "vest_glass": (98, 116, 98),
        "door_base": (76, 80, 68), "door_glass_top": (156, 148, 108), "door_glass_bot": (98, 92, 66),
        "sconce_rgb": (244, 206, 132), "sconce_str": 38, "sconce_style": "mail",
    }),
    ("burnt", {
        "ceil": (18, 14, 12), "upper": (36, 26, 22), "lower": (44, 30, 24),
        "panel_recess": (24, 18, 15), "dado": (22, 16, 14),
        "trim_col": (96, 74, 48), "kick_col": (64, 50, 36),
        "floor_base": (26, 22, 20), "carpet_a": (44, 38, 36), "carpet_b": (162, 74, 36),
        "bulk_bg": (22, 18, 16), "frame_col": (46, 32, 24), "vest_door": (34, 24, 20), "vest_glass": (86, 62, 50),
        "door_base": (52, 36, 26), "door_glass_top": (146, 84, 50), "door_glass_bot": (78, 46, 30),
        "sconce_rgb": (255, 146, 74), "sconce_str": 36, "sconce_style": "burnt",
    }),
]


def build_theme(theme, pal, idx):
    rng = random.Random(1000 + idx * 97)
    canvas = Image.new("RGB", (W, H), pal["ceil"])

    # Ceiling
    ceil = make_wood_panel(W, 84, base_rgb=pal["ceil"], grain_amp=8, seed=11 + idx, vertical=False)
    canvas.paste(ceil, (0, 0))

    # Upper & lower corridor walls
    if theme == "mail":
        upper = make_steel_panel(W, 96, base_rgb=pal["upper"], seed=21 + idx)
        lower = make_steel_panel(W, FLOOR_Y - 175, base_rgb=pal["lower"], seed=31 + idx)
    else:
        upper = make_wood_panel(W, 96, base_rgb=pal["upper"], grain_amp=10, seed=21 + idx, vertical=True, rust=(theme == "flooded"))
        lower = make_wood_panel(W, FLOOR_Y - 175, base_rgb=pal["lower"], grain_amp=14, seed=31 + idx, vertical=True, rust=(theme == "flooded"))
    canvas.paste(upper, (0, 82))
    canvas.paste(lower, (0, 175))

    dr = ImageDraw.Draw(canvas)

    # Vaulted ceiling ribs & horizontal moldings
    for rx in range(60, W, 148):
        dr.rectangle([rx - 4, 0, rx + 4, 82], fill=pal["dado"])
        dr.line([(rx + 4, 0), (rx + 4, 82)], fill=pal["trim_col"], width=1)
    dr.rectangle([0, 78, W, 86], fill=pal["dado"])
    dr.line([(0, 86), (W, 86)], fill=pal["trim_col"], width=1)
    dr.rectangle([0, 152, W, 162], fill=pal["dado"])
    dr.line([(0, 152), (W, 152)], fill=pal["trim_col"], width=1)
    dr.line([(0, 162), (W, 162)], fill=(18, 12, 10), width=2)

    # Theme-specific upper ceiling/pipe details
    if theme == "frozen":
        # Hanging icicles along ceiling molding & frost patches
        for ix in range(36, W - 36, 22):
            il = rng.randint(8, 28)
            dr.polygon([(ix - 4, 86), (ix + 4, 86), (ix, 86 + il)], fill=(192, 228, 250))
            dr.line([(ix - 1, 88), (ix, 86 + il - 2)], fill=(236, 248, 255), width=1)
    elif theme == "flooded":
        # Overhead dripping brass/iron water pipes
        dr.rectangle([0, 96, W, 104], fill=(78, 86, 72), outline=(26, 30, 26))
        dr.rectangle([0, 114, W, 120], fill=(96, 68, 48), outline=(26, 20, 16))
        for px in range(110, W - 80, 150):
            dr.rectangle([px - 4, 92, px + 4, 124], fill=(64, 52, 42))
            # Water drip streak on wall
            dr.line([(px, 124), (px, 124 + rng.randint(60, 140))], fill=(96, 156, 152), width=2)
    elif theme == "burnt":
        # Exposed charred ribs & creeping dark ivy vines from ceiling
        for bx in range(120, W - 120, 260):
            dr.rectangle([bx, 88, bx + 54, 152], fill=(18, 12, 10))
            for sy in range(94, 150, 9):
                dr.line([(bx + 4, sy), (bx + 50, sy)], fill=(48, 32, 22), width=3)
        for vx in range(70, W - 70, 95):
            vy_end = rng.randint(145, 250)
            cxv = vx
            for vy in range(82, vy_end, 12):
                nx = cxv + rng.randint(-6, 6)
                dr.line([(cxv, vy), (nx, vy + 12)], fill=(44, 68, 40), width=2)
                if rng.random() < 0.7:
                    dr.ellipse([nx - 4, vy + 4, nx + 4, vy + 10], fill=(56, 86, 48))
                cxv = nx

    # Overhead luggage rack (not on flooded/burnt broken spots)
    if theme in ("sleeper", "frozen", "dining", "mail"):
        rack_y = 128
        rack_col = pal["trim_col"]
        dr.line([(92, rack_y), (W - 92, rack_y)], fill=rack_col, width=2)
        dr.line([(92, rack_y + 2), (W - 92, rack_y + 2)], fill=(38, 28, 18), width=1)
        for bx in range(120, W - 100, 74):
            dr.line([(bx, rack_y), (bx - 4, 150)], fill=rack_col, width=2)
        # Props sitting realistically on rack
        for sx in range(118, W - 140, 147):
            if rng.random() < 0.65:
                sw = rng.randint(34, 52)
                sh = rng.randint(20, 30)
                if theme == "mail":
                    # Cargo crates & tied mail sacks
                    col = (118, 98, 68) if rng.random() < 0.5 else (138, 126, 98)
                    dr.rectangle([sx, rack_y - sh, sx + sw, rack_y], fill=col, outline=(28, 24, 18))
                    dr.line([(sx + 2, rack_y - sh + 2), (sx + sw - 2, rack_y - 2)], fill=(72, 58, 38), width=2)
                elif theme == "dining":
                    # Fancy brass-rimmed hatboxes & champagne crates
                    dr.ellipse([sx, rack_y - sh, sx + sw, rack_y + 2], fill=(122, 42, 46), outline=rack_col, width=2)
                else:
                    col = rng.choice([(82, 48, 30), (54, 64, 74), (96, 56, 30), (68, 42, 34)])
                    dr.rectangle([sx, rack_y - sh, sx + sw, rack_y], fill=col, outline=(20, 14, 12))
                    dr.rectangle([sx + 6, rack_y - sh + 2, sx + 9, rack_y - 2], fill=rack_col)
                    dr.rectangle([sx + sw - 9, rack_y - sh + 2, sx + sw - 6, rack_y - 2], fill=rack_col)
                    if theme == "frozen":
                        dr.rectangle([sx, rack_y - sh, sx + sw, rack_y - sh + 4], fill=(214, 234, 250))

    # Solid wall sections between the 8 doors
    wall_spans = [(90, DOOR_CENTERS[0] - DOOR_W // 2 - 5)]
    for i in range(7):
        wall_spans.append((DOOR_CENTERS[i] + DOOR_W // 2 + 5, DOOR_CENTERS[i + 1] - DOOR_W // 2 - 5))
    wall_spans.append((DOOR_CENTERS[7] + DOOR_W // 2 + 5, W - 90))

    sconce_xs = []
    for wi, (wx0, wx1) in enumerate(wall_spans):
        ww = wx1 - wx0
        if ww < 20:
            continue
        pcx = (wx0 + wx1) // 2
        if ww >= 34:
            dr.rectangle([wx0 + 6, 186, wx1 - 6, 286], fill=pal["panel_recess"], outline=(24, 16, 12))
            dr.rectangle([wx0 + 8, 188, wx1 - 8, 284], outline=pal["trim_col"])
            dr.rectangle([wx0 + 6, 304, wx1 - 6, FLOOR_Y - 12], fill=pal["panel_recess"], outline=(22, 14, 10))
            if theme == "dining":
                # Arched brass mirror in salon wall bay
                if wi % 2 == 1:
                    dr.rectangle([pcx - 14, 206, pcx + 14, 270], fill=(168, 192, 198), outline=pal["trim_col"], width=2)
                    dr.line([(pcx - 10, 212), (pcx + 8, 248)], fill=(236, 246, 248), width=2)
            elif theme == "mail" and wi in (2, 5, 8):
                # Stacked mail sacks / crates along wall floor
                dr.rectangle([wx0 + 6, FLOOR_Y - 52, wx0 + 36, FLOOR_Y - 4], fill=(116, 94, 60), outline=(32, 24, 16))
                dr.line([(wx0 + 6, FLOOR_Y - 52), (wx0 + 36, FLOOR_Y - 4)], fill=(76, 58, 34), width=2)
                dr.ellipse([wx0 + 26, FLOOR_Y - 38, wx1 - 4, FLOOR_Y - 2], fill=(142, 128, 96), outline=(44, 38, 28))
            elif theme == "sleeper" and wi in (1, 6):
                # Framed schedule placard
                dr.rectangle([pcx - 14, 216, pcx + 14, 266], fill=(28, 20, 14), outline=pal["trim_col"])
                dr.rectangle([pcx - 11, 219, pcx + 11, 263], fill=(208, 190, 152))
                for ly in range(226, 258, 6):
                    dr.line([(pcx - 7, ly), (pcx + 7, ly)], fill=(66, 50, 34), width=1)
        # Handrail on solid wall sections
        dr.rectangle([wx0 + 2, 293, wx1 - 2, 297], fill=pal["trim_col"], outline=(38, 26, 14))
        if ww >= 46 and wi % 2 == 0:
            sconce_xs.append(pcx)

    # Center Electrical Fuse Box on wall between Door 4 and Door 5
    draw_fuse_box(dr, FUSE_X, FLOOR_Y)

    # Baseboard & distinctive floor per carriage theme!
    dr.rectangle([0, FLOOR_Y - 10, W, FLOOR_Y], fill=pal["dado"])
    dr.line([(0, FLOOR_Y - 10), (W, FLOOR_Y - 10)], fill=pal["trim_col"], width=1)

    floor_im = make_wood_panel(W, H - FLOOR_Y, base_rgb=pal["floor_base"], grain_amp=7, seed=41 + idx, vertical=False)
    canvas.paste(floor_im, (0, FLOOR_Y))
    dr = ImageDraw.Draw(canvas)

    if theme == "sleeper":
        dr.rectangle([90, FLOOR_Y + 6, W - 90, H - 10], fill=pal["carpet_a"])
        dr.line([(90, FLOOR_Y + 6), (W - 90, FLOOR_Y + 6)], fill=pal["carpet_b"], width=2)
        dr.line([(90, H - 10), (W - 90, H - 10)], fill=pal["carpet_b"], width=2)
        for rx in range(110, W - 110, 48):
            dr.polygon([(rx, FLOOR_Y + 24), (rx + 12, FLOOR_Y + 14), (rx + 24, FLOOR_Y + 24), (rx + 12, FLOOR_Y + 34)], outline=pal["carpet_b"])
    elif theme == "frozen":
        # Organic windswept snowdrifts along floor edge (varied irregular shapes, no uniform bubbles)
        pts_top = []
        for sx in range(0, W + 24, 24):
            h_drift = 4 + int((math.sin(sx * 0.017) * 0.5 + 0.5) * 14 + (math.cos(sx * 0.043) * 0.5 + 0.5) * 8)
            pts_top.append((sx, FLOOR_Y + h_drift))
        dr.polygon(pts_top + [(W, FLOOR_Y + 38), (0, FLOOR_Y + 38)], fill=(158, 188, 214))
        pts_hi = [(x, y + 4) for x, y in pts_top]
        dr.polygon(pts_hi + [(W, FLOOR_Y + 38), (0, FLOOR_Y + 38)], fill=(208, 228, 246))
        # Dark blue shadow edge along floor planks
        dr.line(pts_top, fill=(92, 126, 158), width=2)
    elif theme == "flooded":
        # Standing teal-green water surface with shimmer bands
        dr.rectangle([0, FLOOR_Y + 2, W, H], fill=(22, 66, 66))
        for ry in range(FLOOR_Y + 8, H - 4, 8):
            for rx in range(40, W - 40, 86):
                dr.line([(rx + (ry % 16), ry), (rx + 36 + (ry % 12), ry)], fill=(76, 146, 138), width=2)
    elif theme == "dining":
        # Art-deco cream & obsidian checkered marble tile floor
        tw, th = 32, 16
        for row, ty in enumerate(range(FLOOR_Y, H, th)):
            for col_i, tx in enumerate(range(0, W, tw)):
                fc = pal["carpet_a"] if (row + col_i) % 2 == 0 else pal["carpet_b"]
                dr.rectangle([tx, ty, tx + tw, ty + th], fill=fc)
    elif theme == "mail":
        # Steel tread-plate strips down aisle
        dr.rectangle([90, FLOOR_Y + 6, W - 90, H - 10], fill=(56, 56, 52))
        for tx in range(100, W - 100, 18):
            for ty in range(FLOOR_Y + 12, H - 14, 12):
                dr.line([(tx, ty), (tx + 6, ty + 4)], fill=(96, 94, 86), width=1)
    elif theme == "burnt":
        # Ash drifts & glowing tiny embers on charred floor
        for ax in range(96, W - 96, 70):
            dr.ellipse([ax - 16, FLOOR_Y + 8, ax + 48, FLOOR_Y + 34], fill=(48, 42, 40))
            if rng.random() < 0.55:
                dr.rectangle([ax + 10, FLOOR_Y + 18, ax + 14, FLOOR_Y + 21], fill=(255, 118, 44))
                dr.point((ax + 24, FLOOR_Y + 15), fill=(255, 194, 88))

    # 8 identical compartment doorway recesses
    for cx in DOOR_CENTERS:
        x0 = cx - DOOR_W // 2
        x1 = cx + DOOR_W // 2
        dr.rectangle([x0, DOOR_TOP, x1, FLOOR_Y], fill=(12, 9, 8))
        dr.rectangle([x0 + 6, DOOR_TOP + 62, x0 + 36, DOOR_TOP + 76], fill=(42, 30, 22))
        dr.rectangle([x0 + 6, DOOR_TOP + 132, x0 + 40, DOOR_TOP + 150], fill=(38, 26, 18))
        # Track & mahogany/steel frame
        dr.rectangle([x0 - 4, DOOR_TOP - 8, x1 + 4, DOOR_TOP], fill=(22, 16, 12))
        dr.line([(x0 - 6, DOOR_TOP - 3), (x1 + 6, DOOR_TOP - 3)], fill=pal["trim_col"], width=2)
        dr.rectangle([x0 - 6, DOOR_TOP - 6, x0, FLOOR_Y], fill=pal["frame_col"], outline=(20, 14, 10))
        dr.rectangle([x1, DOOR_TOP - 6, x1 + 6, FLOOR_Y], fill=pal["frame_col"], outline=(20, 14, 10))
        dr.rectangle([x0 - 6, DOOR_TOP - 10, x1 + 6, DOOR_TOP - 2], fill=pal["frame_col"], outline=(20, 14, 10))
        dr.line([(x0 - 5, DOOR_TOP - 9), (x1 + 5, DOOR_TOP - 9)], fill=pal["trim_col"], width=1)
        # Flush threshold
        dr.rectangle([x0 - 2, FLOOR_Y - 3, x1 + 2, FLOOR_Y + 2], fill=pal["trim_col"], outline=(36, 26, 14))

    # Left & Right Vestibule Exit Doors
    draw_vestibule_door(dr, 0, 90, FLOOR_Y, True, pal)
    draw_vestibule_door(dr, W - 90, W, FLOOR_Y, False, pal)

    # Sconces + radial light pools
    for scx in sconce_xs:
        draw_sconce(dr, scx, 196, pal["sconce_style"])
    for scx in sconce_xs:
        canvas = apply_radial_light(canvas, scx, 184, 118, 134, pal["sconce_rgb"], pal["sconce_str"])
        canvas = apply_radial_light(canvas, scx, 345, 84, 46, pal["sconce_rgb"], pal["sconce_str"] // 2)

    canvas = ImageEnhance.Contrast(canvas).enhance(1.06)
    canvas = canvas.quantize(colors=96, method=Image.MEDIANCUT, dither=Image.FLOYDSTEINBERG).convert("RGB")
    out_corr = os.path.join(ASSETS, f"bg_corr_{theme}.png")
    canvas.save(out_corr, optimize=True)

    door_path = build_door_leaf(theme, pal, 500 + idx * 17)
    print(f"theme {idx} ({theme:7s}): corr={os.path.getsize(out_corr)//1024}KB door={os.path.getsize(door_path)//1024}KB")
    return out_corr, door_path


def main():
    first_corr, first_door = None, None
    for idx, (theme, pal) in enumerate(THEMES):
        c, d = build_theme(theme, pal, idx)
        if idx == 0:
            first_corr, first_door = c, d
    # Keep legacy filenames synced with sleeper theme
    shutil.copyfile(first_corr, os.path.join(ASSETS, "bg_corridor.png"))
    shutil.copyfile(first_door, os.path.join(ASSETS, "door_leaf.png"))
    print("synced legacy bg_corridor.png and door_leaf.png")


if __name__ == "__main__":
    main()
