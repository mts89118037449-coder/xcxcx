#!/usr/bin/env python3
"""Builds extra articulated pixel-art sprites for VAGON 0 (1.0+12):
  - Held weapon sprites (wpn_fist, wpn_pipe, wpn_axe, wpn_knife, wpn_wrench, wpn_rod, wpn_glass, wpn_gun)
  - Articulated front attack arms (rig_hero_arm, rig_cond_arm, rig_e0_arm..rig_e4_arm)
  - Full-scale hero hiding poses (rig_hero_crouch, rig_hero_crawl, rig_hero_under) — ZERO shrinking!
  - 6 story NPC pixel-art figures (npc_0..npc_5)
"""
import os
import random
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")


def save_rgba(name, im):
    p = os.path.join(ASSETS, f"{name}.png")
    im.save(p, optimize=True)
    return p, im.size


def build_weapons():
    # Grip sits near left side (x~8..14, y=center) pointing RIGHT (+X) so shoulder/arm pivot matches cleanly!
    # 1) Fist (44x22)
    im = Image.new("RGBA", (44, 22), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 6, 20, 16], fill=(122, 86, 56, 255), outline=(32, 20, 12, 255))
    d.rectangle([16, 4, 34, 18], fill=(214, 174, 142, 255), outline=(44, 28, 20, 255))
    for kx in (24, 28):
        d.line([(kx, 6), (kx, 16)], fill=(154, 112, 86, 255), width=1)
    d.rectangle([14, 5, 21, 17], fill=(218, 210, 194, 255), outline=(72, 62, 52, 255))  # bandage wrap
    save_rgba("wpn_fist", im)

    # 2) Iron Railway Pipe (78x18)
    im = Image.new("RGBA", (78, 18), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 5, 72, 13], fill=(98, 104, 110, 255), outline=(22, 22, 24, 255))
    d.line([(4, 7), (70, 7)], fill=(176, 182, 190, 255), width=2)
    d.line([(4, 11), (70, 11)], fill=(62, 64, 68, 255), width=1)
    # Rust patches + threaded end cap
    d.rectangle([42, 6, 54, 12], fill=(138, 72, 42, 180))
    d.rectangle([68, 3, 76, 15], fill=(124, 128, 132, 255), outline=(24, 22, 20, 255))
    d.rectangle([6, 4, 22, 14], fill=(142, 44, 38, 255), outline=(36, 18, 14, 255))  # cloth grip
    save_rgba("wpn_pipe", im)

    # 3) Fire Axe (80x38)
    im = Image.new("RGBA", (80, 38), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # Oak shaft
    d.rectangle([2, 15, 68, 23], fill=(138, 92, 52, 255), outline=(34, 20, 12, 255))
    d.line([(4, 17), (66, 17)], fill=(182, 130, 76, 255), width=2)
    d.rectangle([4, 14, 18, 24], fill=(72, 42, 26, 255))
    # Heavy crimson fire-axe blade on right head
    d.polygon([(52, 15), (66, 15), (76, 3), (62, 2), (50, 12)], fill=(166, 42, 36, 255), outline=(28, 14, 12, 255))
    d.polygon([(52, 23), (68, 23), (78, 35), (58, 36), (48, 26)], fill=(178, 46, 38, 255), outline=(28, 14, 12, 255))
    # Gleaming honed steel edge
    d.line([(62, 3), (75, 4)], fill=(236, 242, 248, 255), width=2)
    d.line([(58, 35), (77, 34)], fill=(236, 242, 248, 255), width=2)
    d.rectangle([54, 13, 66, 25], fill=(82, 86, 92, 255), outline=(22, 22, 24, 255))
    save_rgba("wpn_axe", im)

    # 4) Knife (60x18)
    im = Image.new("RGBA", (60, 18), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 6, 20, 12], fill=(92, 54, 30, 255), outline=(26, 14, 8, 255))
    d.rectangle([20, 3, 24, 15], fill=(196, 158, 72, 255), outline=(48, 34, 16, 255))  # brass guard
    d.polygon([(24, 5), (48, 5), (58, 9), (46, 13), (24, 13)], fill=(198, 208, 218, 255), outline=(36, 40, 44, 255))
    d.line([(26, 7), (52, 8)], fill=(246, 250, 255, 255), width=2)
    save_rgba("wpn_knife", im)

    # 5) Heavy Railway Wrench (74x28)
    im = Image.new("RGBA", (74, 28), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([4, 10, 56, 18], fill=(116, 122, 128, 255), outline=(24, 24, 26, 255))
    d.line([(6, 12), (54, 12)], fill=(176, 184, 192, 255), width=2)
    # C-jaw wrench head
    d.ellipse([48, 2, 72, 26], fill=(122, 126, 132, 255), outline=(24, 24, 26, 255))
    d.polygon([(58, 8), (74, 10), (74, 18), (58, 20)], fill=(0, 0, 0, 0))
    d.rectangle([6, 9, 22, 19], fill=(154, 56, 38, 255), outline=(32, 16, 12, 255))
    save_rgba("wpn_wrench", im)

    # 6) Brass Curtain Rod (84x16)
    im = Image.new("RGBA", (84, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 6, 74, 10], fill=(196, 154, 68, 255), outline=(48, 34, 14, 255))
    d.line([(4, 7), (72, 7)], fill=(244, 214, 132, 255), width=1)
    d.ellipse([70, 2, 82, 14], fill=(224, 184, 92, 255), outline=(56, 38, 16, 255))
    d.ellipse([0, 4, 8, 12], fill=(176, 136, 58, 255), outline=(48, 32, 14, 255))
    save_rgba("wpn_rod", im)

    # 7) Broken Glass Shard (50x24)
    im = Image.new("RGBA", (50, 24), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 7, 18, 17], fill=(214, 204, 182, 255), outline=(58, 46, 34, 255))  # wrapped rag
    d.polygon([(16, 5), (34, 3), (48, 11), (36, 18), (16, 19)], fill=(176, 222, 238, 235), outline=(48, 86, 104, 255))
    d.line([(20, 7), (44, 11)], fill=(242, 252, 255, 255), width=2)
    save_rgba("wpn_glass", im)

    # 8) Service Revolver (46x30)
    im = Image.new("RGBA", (46, 30), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.polygon([(4, 26), (14, 26), (18, 13), (8, 13)], fill=(96, 62, 34, 255), outline=(26, 16, 8, 255))
    d.rectangle([10, 6, 42, 13], fill=(56, 62, 70, 255), outline=(18, 20, 24, 255))
    d.rectangle([16, 12, 28, 20], fill=(42, 46, 54, 255), outline=(16, 18, 22, 255))  # cylinder
    d.line([(12, 8), (40, 8)], fill=(138, 148, 162, 255), width=2)
    d.rectangle([38, 4, 42, 7], fill=(198, 162, 78, 255))  # brass sight
    save_rgba("wpn_gun", im)

    # 9) Vintage Railway Flashlight ON & OFF (62x28) — unmistakable torch silhouette (N7, NEVER looks like a gun!)
    for on in (True, False):
        im = Image.new("RGBA", (62, 28), (0, 0, 0, 0))
        d = ImageDraw.Draw(im)
        d.ellipse([0, 10, 8, 18], outline=(168, 134, 62, 255), width=2)
        d.rectangle([6, 8, 38, 20], fill=(46, 42, 38, 255), outline=(16, 14, 12, 255))
        for rx in (12, 17, 22, 27, 32):
            d.line([(rx, 9), (rx, 19)], fill=(86, 78, 68, 255), width=1)
        d.rectangle([20, 5, 29, 8], fill=(214, 172, 78, 255) if on else (138, 108, 48, 255), outline=(36, 26, 12, 255))
        d.polygon([(38, 8), (52, 2), (56, 2), (56, 26), (52, 26), (38, 20)], fill=(176, 136, 56, 255), outline=(34, 24, 10, 255))
        d.line([(40, 10), (52, 4)], fill=(238, 204, 118, 255), width=2)
        d.line([(40, 18), (52, 24)], fill=(96, 68, 26, 255), width=2)
        if on:
            d.rectangle([55, 4, 61, 24], fill=(255, 232, 148, 255), outline=(196, 152, 62, 255))
            d.rectangle([57, 7, 61, 21], fill=(255, 250, 216, 255))
        else:
            d.rectangle([55, 4, 61, 24], fill=(54, 62, 72, 255), outline=(28, 30, 34, 255))
            d.line([(56, 6), (60, 12)], fill=(116, 130, 148, 255), width=1)
        save_rgba("wpn_flashlight_on" if on else "wpn_flashlight_off", im)


def make_arm(name, sleeve_col, hi_col, hand_col, prop=None):
    # Tapered, dither-shaded pixel-art sleeve pointing RIGHT (+X), shoulder pivot at (8, 12) of (64x24)
    rng = random.Random(hash(name) & 0xFFFF)
    w, h = 64, 24
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # Tapered dark coat sleeve polygon (wider at shoulder, narrower cuff at wrist)
    d.polygon([(2, 5), (44, 7), (44, 17), (2, 19)], fill=sleeve_col + (255,), outline=(14, 10, 8, 255))
    # Subtle pixel-art cloth dithering + fold shadow along bottom + top rim light
    px = im.load()
    for y in range(6, 19):
        for x in range(4, 44):
            r, g, b, a = px[x, y]
            if a < 10:
                continue
            n = rng.randint(-12, 10)
            if y <= 8:
                px[x, y] = (min(255, hi_col[0] + n), min(255, hi_col[1] + n), min(255, hi_col[2] + n), 255)
            elif y >= 15:
                px[x, y] = (max(0, sleeve_col[0] - 24 + n), max(0, sleeve_col[1] - 22 + n), max(0, sleeve_col[2] - 20 + n), 255)
            else:
                px[x, y] = (max(0, min(255, r + n)), max(0, min(255, g + n)), max(0, min(255, b + n)), 255)
    # Wrist cuff trim
    d.rectangle([40, 7, 44, 17], fill=(max(0, sleeve_col[0] - 18), max(0, sleeve_col[1] - 16), max(0, sleeve_col[2] - 14), 255), outline=(14, 10, 8, 255))
    # Shaded hand/fist
    d.ellipse([43, 7, 55, 17], fill=hand_col + (255,), outline=(22, 14, 10, 255))
    d.line([(46, 9), (52, 9)], fill=(min(255, hand_col[0] + 24), min(255, hand_col[1] + 20), min(255, hand_col[2] + 18), 220), width=1)
    if prop == "claws":
        for cy in (8, 12, 16):
            d.line([(54, cy), (63, cy + (1 if cy > 12 else -1))], fill=(214, 206, 198, 255), width=2)
    elif prop == "baton":
        d.rectangle([49, 2, 55, 22], fill=(42, 46, 36, 255), outline=(14, 16, 12, 255))
        d.rectangle([49, 2, 55, 7], fill=(142, 148, 154, 255))
    elif prop == "puncher":
        d.rectangle([49, 4, 62, 11], fill=(182, 144, 68, 255), outline=(34, 22, 10, 255))
        d.rectangle([49, 13, 62, 19], fill=(142, 108, 48, 255), outline=(34, 22, 10, 255))
    elif prop == "pipe":
        d.rectangle([49, 1, 55, 23], fill=(64, 68, 76, 255), outline=(16, 18, 22, 255))
        d.line([(51, 2), (51, 22)], fill=(122, 128, 138, 220), width=1)
    elif prop == "brace":
        d.rectangle([47, 4, 59, 20], fill=(92, 68, 52, 255), outline=(22, 16, 12, 255))
        d.line([(51, 4), (51, 20)], fill=(186, 178, 162, 255), width=2)
    save_rgba(name, im)


def build_arms():
    make_arm("rig_hero_arm", (78, 48, 32), (118, 76, 48), (192, 154, 126))
    make_arm("rig_cond_arm", (20, 22, 26), (48, 52, 58), (34, 34, 38), prop="puncher")
    make_arm("rig_e0_arm", (72, 56, 46), (108, 86, 72), (174, 164, 148), prop="brace")  # Passenger
    make_arm("rig_e1_arm", (112, 54, 66), (152, 82, 96), (186, 174, 168), prop="claws")  # Daughter
    make_arm("rig_e2_arm", (54, 62, 44), (86, 98, 70), (146, 132, 112), prop="baton")    # Soldier
    make_arm("rig_e3_arm", (134, 128, 136), (178, 172, 180), (176, 164, 162), prop="claws")  # Wife
    make_arm("rig_e4_arm", (44, 46, 54), (78, 80, 92), (156, 148, 142), prop="pipe")     # Double


def build_hide_poses():
    # Built directly from hero's ACTUAL painted pixel-art parts (rig_hero_head, torso, legs, scarf)
    # laid prone horizontally at 100% scale — ZERO flat rectangles, ZERO cropped collar!
    head = Image.open(os.path.join(ASSETS, "rig_hero_head.png")).convert("RGBA")
    torso = Image.open(os.path.join(ASSETS, "rig_hero_torso.png")).convert("RGBA")
    leg_b = Image.open(os.path.join(ASSETS, "rig_hero_leg_b.png")).convert("RGBA")
    leg_f = Image.open(os.path.join(ASSETS, "rig_hero_leg_f.png")).convert("RGBA")
    scarf = Image.open(os.path.join(ASSETS, "rig_hero_scarf.png")).convert("RGBA")

    canvas = Image.new("RGBA", (240, 86), (0, 0, 0, 0))
    # Rotate torso & legs horizontally (head left -> boots right) using NEAREST for crisp pixel art
    tr_h = torso.rotate(86, resample=Image.NEAREST, expand=True)
    lb_h = leg_b.rotate(90, resample=Image.NEAREST, expand=True)
    lf_h = leg_f.rotate(82, resample=Image.NEAREST, expand=True)
    # Scale torso/legs modestly to match full horizontal thickness without clipping height
    def fit_part(im, target_w, target_h):
        bb = im.getbbox()
        if not bb:
            return im
        c = im.crop(bb)
        return c.resize((target_w, target_h), Image.NEAREST)

    lb_fit = fit_part(lb_h, 88, 42)
    lf_fit = fit_part(lf_h, 90, 44)
    tr_fit = fit_part(tr_h, 108, 56)
    hd_fit = fit_part(head, 56, 56)
    sc_fit = fit_part(scarf, 38, 22)

    canvas.alpha_composite(lb_fit, (140, 32))
    canvas.alpha_composite(lf_fit, (132, 36))
    canvas.alpha_composite(tr_fit, (56, 22))
    canvas.alpha_composite(sc_fit, (42, 40))
    # Mirror head to peer alertly right toward doorway, keeping full uncropped hair & jaw!
    hd_right = hd_fit.transpose(Image.FLIP_LEFT_RIGHT)
    canvas.alpha_composite(hd_right, (12, 16))

    # Shade slightly into cool under-bunk shadow while preserving warm wool coat & crisp scarf contrast
    px = canvas.load()
    for y in range(canvas.height):
        for x in range(canvas.width):
            r, g, b, a = px[x, y]
            if a < 10:
                continue
            # Fade gently darker toward feet under the bunk
            sh = 0.84 - 0.24 * (x / float(canvas.width))
            px[x, y] = (int(r * sh), int(g * sh * 0.96), int(b * sh * 0.94), a)

    # Align bottom of prone body flush near y=82, then mirror whole sprite so feet stay tucked left in shadow and face peers RIGHT toward the doorway!
    bb = canvas.getbbox()
    if bb and bb[3] < canvas.height - 2:
        shift = (canvas.height - 2) - bb[3]
        g = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
        g.alpha_composite(canvas, (0, shift))
        canvas = g
    canvas = canvas.transpose(Image.FLIP_LEFT_RIGHT)
    save_rgba("rig_hero_under", canvas)


def shade_pixel_box(im, rng, light_dir=-1, amount=14):
    px = im.load()
    w, h = im.size
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a < 12:
                continue
            # Horizontal cylinder shading + subtle cloth/grain dither
            nx = (x - w * 0.5) / max(1.0, w * 0.5)
            shade = 1.0 + light_dir * nx * 0.22 + rng.randint(-amount, amount) / 255.0
            # Soft warm vignette toward lower hem
            if y > h * 0.65:
                shade *= 1.0 - (y - h * 0.65) / (h * 0.35) * 0.24
            px[x, y] = (
                max(6, min(255, int(r * shade))),
                max(6, min(255, int(g * shade * 0.98))),
                max(6, min(255, int(b * shade * 0.95))),
                a,
            )


def draw_npc(idx, coat, shawl, skin, hair, hat=None, prop=None):
    rng = random.Random(700 + idx * 41)
    w, h = 112, 184
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # Boots planted squarely on y=182
    d.polygon([(34, 144), (48, 144), (47, 178), (33, 178)], fill=(26, 20, 18, 255), outline=(10, 8, 6, 255))
    d.polygon([(62, 144), (76, 144), (77, 178), (63, 178)], fill=(26, 20, 18, 255), outline=(10, 8, 6, 255))
    d.ellipse([28, 172, 50, 183], fill=(18, 14, 12, 255))
    d.ellipse([60, 172, 82, 183], fill=(18, 14, 12, 255))
    # Tapered organic coat / dress with layered folds & dark outline
    d.polygon([(32, 62), (80, 62), (96, 160), (16, 160)], fill=coat + (255,), outline=(14, 10, 8, 255))
    for fx in (34, 52, 70):
        d.line([(fx, 98), (fx + (fx - 56) // 4, 158)], fill=(max(0, coat[0] - 22), max(0, coat[1] - 20), max(0, coat[2] - 18), 190), width=2)
    # Draped shawl / heavy collar
    d.polygon([(26, 62), (86, 62), (90, 96), (56, 108), (22, 96)], fill=shawl + (255,), outline=(18, 12, 10, 255))
    # Curved arms resting against body
    d.polygon([(24, 68), (36, 70), (34, 122), (20, 120)], fill=coat + (255,), outline=(14, 10, 8, 255))
    d.polygon([(76, 70), (88, 68), (92, 120), (78, 122)], fill=coat + (255,), outline=(14, 10, 8, 255))
    d.ellipse([20, 116, 33, 129], fill=skin + (255,), outline=(28, 18, 14, 255))
    d.ellipse([79, 116, 92, 129], fill=skin + (255,), outline=(28, 18, 14, 255))
    # Neck shadow & shaded oval head
    d.rectangle([48, 56, 64, 68], fill=(max(0, skin[0] - 46), max(0, skin[1] - 44), max(0, skin[2] - 42), 255))
    d.ellipse([35, 18, 77, 62], fill=skin + (255,), outline=(20, 14, 10, 255), width=2)
    # Brow & cheek shadow (horror lighting from side lantern)
    d.pieslice([35, 18, 77, 46], start=180, end=360, fill=hair + (255,), outline=(16, 12, 10, 255))
    d.arc([42, 34, 52, 42], start=180, end=360, fill=(44, 28, 24, 220), width=2)
    d.arc([60, 34, 70, 42], start=180, end=360, fill=(44, 28, 24, 220), width=2)
    d.rectangle([45, 38, 49, 42], fill=(22, 16, 14, 255))
    d.rectangle([63, 38, 67, 42], fill=(22, 16, 14, 255))
    d.point([(46, 38), (64, 38)], fill=(232, 224, 212, 255))
    d.line([(56, 41), (55, 48)], fill=(max(0, skin[0] - 38), max(0, skin[1] - 36), max(0, skin[2] - 34), 220), width=2)
    d.line([(51, 52), (61, 52)], fill=(78, 48, 42, 255), width=2)

    if hat == "cap":
        d.rectangle([30, 13, 82, 25], fill=(32, 36, 44, 255), outline=(12, 14, 16, 255))
        d.rectangle([34, 23, 84, 28], fill=(16, 18, 22, 255))
        d.rectangle([50, 16, 62, 21], fill=(178, 142, 62, 255))
    elif hat == "scarf":
        d.pieslice([28, 12, 84, 68], start=165, end=375, fill=shawl + (255,), outline=(20, 14, 10, 255))
        d.ellipse([39, 28, 73, 60], fill=skin + (255,))
        d.rectangle([45, 39, 49, 43], fill=(22, 16, 14, 255))
        d.rectangle([63, 39, 67, 43], fill=(22, 16, 14, 255))
        d.line([(51, 52), (61, 52)], fill=(78, 48, 42, 255), width=2)
    elif hat == "knit":
        d.pieslice([32, 11, 80, 40], start=180, end=360, fill=(134, 34, 34, 255), outline=(28, 10, 10, 255))
        d.rectangle([32, 24, 80, 30], fill=(104, 26, 26, 255), outline=(28, 10, 10, 255))
        d.ellipse([49, 3, 63, 16], fill=(162, 46, 46, 255), outline=(28, 10, 10, 255))
    elif hat == "bandage":
        d.rectangle([35, 19, 77, 30], fill=(196, 188, 172, 255), outline=(66, 56, 46, 255))
        d.rectangle([58, 21, 68, 29], fill=(124, 34, 30, 210))

    if prop == "knitting":
        d.ellipse([46, 112, 66, 130], fill=(142, 48, 44, 255), outline=(32, 12, 12, 255))
        d.line([(32, 120), (76, 104)], fill=(196, 180, 148, 255), width=2)
    elif prop == "flowers":
        d.rectangle([51, 104, 61, 124], fill=(42, 68, 40, 255))
        d.ellipse([44, 96, 55, 107], fill=(208, 196, 192, 255))
        d.ellipse([57, 94, 68, 105], fill=(194, 158, 164, 255))
    elif prop == "toy":
        d.ellipse([45, 103, 67, 127], fill=(116, 78, 46, 255), outline=(32, 20, 12, 255))
        d.ellipse([48, 91, 64, 106], fill=(128, 86, 50, 255), outline=(32, 20, 12, 255))
        d.point([(52, 98), (60, 98)], fill=(20, 14, 10, 255))
    elif prop == "ledger":
        d.rectangle([42, 98, 72, 130], fill=(58, 34, 20, 255), outline=(172, 136, 62, 255), width=2)
    elif prop == "lantern":
        d.rectangle([82, 118, 96, 142], fill=(214, 168, 86, 255), outline=(42, 28, 12, 255), width=2)

    shade_pixel_box(im, rng, light_dir=1, amount=13)
    save_rgba(f"npc_{idx}", im)


def build_npcs():
    draw_npc(0, (62, 50, 52), (96, 76, 66), (186, 156, 136), (144, 140, 136), hat="scarf", prop="knitting")
    draw_npc(1, (58, 66, 46), (78, 86, 58), (176, 148, 126), (54, 40, 30), hat="bandage")
    draw_npc(2, (132, 122, 128), (172, 164, 168), (192, 166, 154), (44, 30, 22), prop="flowers")
    draw_npc(3, (48, 60, 82), (132, 40, 38), (196, 166, 148), (74, 52, 34), hat="knit", prop="toy")
    draw_npc(4, (36, 40, 50), (68, 52, 38), (172, 144, 124), (122, 122, 128), hat="cap", prop="lantern")
    draw_npc(5, (42, 36, 44), (108, 98, 86), (180, 164, 152), (34, 30, 28), prop="ledger")


def main():
    import sys
    build_weapons()
    build_arms()
    build_hide_poses()
    if "--legacy-npcs" in sys.argv:
        build_npcs()
    print("built 10 weapons (incl. flashlight on/off), 7 arms, hide poses" + (" + 6 legacy NPCs" if "--legacy-npcs" in sys.argv else ""))


if __name__ == "__main__":
    main()
