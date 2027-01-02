#!/usr/bin/env python3
"""Painted pixel-art asset expansion builder for VAGON 0 (1.0+16).

Generates cohesive, textured, palette-graded assets directly over the repo's
existing hand-painted pixel-art bases (ZERO flat schematic rectangles):
  - 18 new corridor backgrounds (1600x432) + 18 matching door leaves (90x210)
    so all 24 carriage themes have distinct painted environments.
  - 6 new compartment interiors (768x432): hospital, prison, chapel, library,
    morgue, luxury.
  - Exterior coupling scene (bg_coupling.png, 768x432) for V18.
  - 4 new weapons (wpn_crowbar, wpn_poker, wpn_scalpel, wpn_hook) -> 26 total.
  - 2-frame painted railway dog passenger (npc_dog_0, npc_dog_1, 112x76).
  - 4 painted world props (prop_mirror, prop_radio, prop_suitcase, prop_samovar).
"""
import math
import os
import random
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

# Midpoint pillars between the 8 doors in 1600x432 corridor coordinates (WORLD_W=3200 -> *0.5)
PILLAR_XS = [255, 425, 595, 765, 935, 1105, 1275, 1445]


def load(name):
    return Image.open(os.path.join(ASSETS, f"{name}.png")).convert("RGBA")


def save_quant(name, im, colors=128):
    p = os.path.join(ASSETS, f"{name}.png")
    if im.mode != "RGBA":
        im = im.convert("RGBA")
    rgb = im.convert("RGB").quantize(colors=colors, method=Image.MEDIANCUT, dither=Image.NONE)
    rgb.save(p, optimize=True)
    return os.path.getsize(p)


def save_rgba(name, im):
    p = os.path.join(ASSETS, f"{name}.png")
    im.save(p, optimize=True)
    return os.path.getsize(p)


def grade(im, mul_rgb, sat=1.0, bri=1.0, con=1.0, tint_rgb=None, tint_a=0.0):
    base = im.convert("RGB")
    if sat != 1.0:
        base = ImageEnhance.Color(base).enhance(sat)
    if bri != 1.0:
        base = ImageEnhance.Brightness(base).enhance(bri)
    if con != 1.0:
        base = ImageEnhance.Contrast(base).enhance(con)
    r, g, b = base.split()
    mr, mg, mb = mul_rgb
    r = r.point(lambda v: max(0, min(255, int(v * mr))))
    g = g.point(lambda v: max(0, min(255, int(v * mg))))
    b = b.point(lambda v: max(0, min(255, int(v * mb))))
    out = Image.merge("RGB", (r, g, b))
    if tint_rgb is not None and tint_a > 0.0:
        ov = Image.new("RGB", out.size, tint_rgb)
        out = Image.blend(out, ov, tint_a)
    return out.convert("RGBA")


def add_noise_grime(im, seed, strength=10, y0=0, y1=None):
    rng = random.Random(seed)
    w, h = im.size
    if y1 is None:
        y1 = h
    px = im.load()
    for y in range(y0, y1, 2):
        for x in range(0, w, 2):
            d = rng.randint(-strength, strength)
            r, g, b, a = px[x, y]
            if a < 20:
                continue
            nr = max(0, min(255, r + d))
            ng = max(0, min(255, g + d))
            nb = max(0, min(255, b + d))
            for dy in (0, 1):
                for dx in (0, 1):
                    if x + dx < w and y + dy < h:
                        px[x + dx, y + dy] = (nr, ng, nb, a)


def draw_sconce(d, cx, cy, col=(255, 210, 128), glow_r=26):
    for i in range(3, 0, -1):
        rr = glow_r * i // 3
        a = int(52 / i)
        d.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=col + (a,))
    d.rectangle([cx - 4, cy + 2, cx + 4, cy + 11], fill=(116, 84, 34, 255), outline=(34, 22, 10, 255))
    d.ellipse([cx - 5, cy - 6, cx + 5, cy + 4], fill=col + (255,), outline=(86, 58, 22, 255))


def draw_corridor_details(theme, im):
    w, h = im.size
    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    rng = random.Random(hash(theme) & 0xFFFF)

    if theme == "hospital":
        # Ceramic pale-jade lower tile wainscoting with subtle grout lines & grime + red cross decals
        for y in range(250, 382, 16):
            for x in range(0, w, 24):
                shade = rng.randint(-10, 10)
                col = (118 + shade, 146 + shade, 142 + shade, 118)
                d.rectangle([x, y, x + 22, y + 14], fill=col, outline=(52, 74, 72, 130))
        for px in PILLAR_XS:
            d.rectangle([px - 10, 132, px + 10, 158], fill=(214, 224, 220, 185), outline=(42, 62, 60, 200))
            d.rectangle([px - 3, 137, px + 3, 153], fill=(176, 46, 46, 220))
            d.rectangle([px - 7, 142, px + 7, 148], fill=(176, 46, 46, 220))
            # IV hook / brass bar
            d.line([(px + 18, 120), (px + 18, 220)], fill=(154, 166, 170, 200), width=2)
            d.arc([px + 10, 116, px + 26, 130], 180, 360, fill=(176, 186, 190, 210), width=2)
            draw_sconce(d, px, 96, (186, 242, 236), 24)
        # Rust/iodine drip streaks on floor edge
        for x in range(40, w, 170):
            d.ellipse([x, 388, x + 46, 404], fill=(92, 28, 28, 70))

    elif theme == "prison":
        # Riveted iron wainscoting + steel bar grilles + stenciled cell plates
        for px in PILLAR_XS:
            d.rectangle([px - 22, 92, px + 22, 376], fill=(38, 42, 48, 125))
            for bx in range(px - 16, px + 20, 8):
                d.line([(bx, 94), (bx, 374)], fill=(22, 26, 30, 210), width=3)
                d.line([(bx + 1, 94), (bx + 1, 374)], fill=(96, 104, 114, 140), width=1)
            for ry in (148, 246, 340):
                d.rectangle([px - 20, ry - 3, px + 20, ry + 3], fill=(48, 52, 60, 225), outline=(14, 16, 20, 230))
                d.ellipse([px - 17, ry - 2, px - 13, ry + 2], fill=(124, 132, 140, 210))
                d.ellipse([px + 13, ry - 2, px + 17, ry + 2], fill=(124, 132, 140, 210))
            draw_sconce(d, px, 76, (255, 172, 112), 20)

    elif theme == "circus":
        # Faded crimson & ochre awning stripes along upper wall + pennant bunting
        for x in range(0, w, 32):
            c = (138, 34, 42, 115) if (x // 32) % 2 == 0 else (194, 162, 104, 92)
            d.rectangle([x, 58, x + 31, 148], fill=c)
        for i in range(0, w - 40, 28):
            sag = int(16 * math.sin((i % 168) / 168.0 * math.pi))
            col = [(196, 46, 46, 210), (222, 184, 78, 210), (62, 112, 128, 205)][(i // 28) % 3]
            d.polygon([(i, 82 + sag), (i + 22, 82 + sag), (i + 11, 108 + sag)], fill=col, outline=(28, 16, 12, 180))
        for px in PILLAR_XS:
            draw_sconce(d, px, 114, (255, 198, 118), 26)

    elif theme == "kids":
        # Soft faded sky-blue / warm-cream nursery frieze + chalk handprints/stars + small bunting
        d.rectangle([0, 62, w, 124], fill=(82, 114, 148, 86))
        for x in range(28, w, 64):
            y = 84 + rng.randint(-12, 12)
            d.polygon([(x, y - 6), (x + 3, y), (x + 9, y + 1), (x + 4, y + 5), (x + 5, y + 11),
                       (x, y + 7), (x - 5, y + 11), (x - 4, y + 5), (x - 9, y + 1), (x - 3, y)],
                      fill=(238, 214, 132, 175))
        for px in PILLAR_XS:
            # Wooden toy blocks stacked at base
            for (bx, by, bc) in [(px - 14, 368, (168, 62, 58)), (px + 2, 368, (72, 118, 154)), (px - 6, 354, (204, 166, 72))]:
                d.rectangle([bx, by, bx + 14, by + 14], fill=bc + (215,), outline=(36, 22, 14, 210))
            draw_sconce(d, px, 102, (255, 222, 168), 24)

    elif theme == "chapel":
        # Gothic dark-oak lancet arches & stained glass between doors + brass candle sconces
        for px in PILLAR_XS:
            d.polygon([(px - 20, 270), (px - 20, 142), (px, 106), (px + 20, 142), (px + 20, 270)],
                      fill=(24, 16, 28, 175), outline=(92, 66, 32, 220))
            # Stained glass diamond mosaic
            for gy in range(132, 260, 18):
                for gx in range(px - 14, px + 14, 14):
                    col = [(164, 48, 52), (56, 86, 158), (196, 158, 64), (82, 46, 118)][(gx + gy) % 4]
                    d.polygon([(gx + 7, gy), (gx + 14, gy + 9), (gx + 7, gy + 18), (gx, gy + 9)], fill=col + (165,))
            d.line([(px, 112), (px, 268)], fill=(38, 28, 18, 215), width=2)
            d.line([(px - 16, 172), (px + 16, 172)], fill=(38, 28, 18, 215), width=2)
            draw_sconce(d, px, 294, (255, 198, 102), 28)

    elif theme == "library":
        # Floor-to-ceiling packed walnut bookcases with varied colored spines between every door
        book_cols = [(118, 42, 36), (48, 72, 62), (62, 52, 92), (146, 112, 52), (82, 48, 34), (58, 68, 86)]
        for px in PILLAR_XS:
            d.rectangle([px - 24, 96, px + 24, 376], fill=(34, 22, 14, 220), outline=(88, 58, 32, 225))
            for sy in range(106, 368, 26):
                d.rectangle([px - 22, sy + 20, px + 22, sy + 24], fill=(64, 40, 24, 235))
                bx = px - 20
                while bx < px + 18:
                    bw = rng.randint(4, 7)
                    bh = rng.randint(15, 20)
                    bc = rng.choice(book_cols)
                    d.rectangle([bx, sy + 20 - bh, min(px + 20, bx + bw - 1), sy + 20],
                                fill=bc + (225,), outline=(18, 12, 8, 200))
                    if rng.random() < 0.45:
                        d.line([(bx + 1, sy + 20 - bh + 5), (min(px + 19, bx + bw - 2), sy + 20 - bh + 5)],
                               fill=(212, 184, 112, 190), width=1)
                    bx += bw
            draw_sconce(d, px, 84, (255, 204, 122), 24)

    elif theme == "greenhouse":
        # Arched glass ceiling tint + hanging ivy vines & terracotta pots
        for x in range(0, w, 44):
            d.line([(x, 54), (x, 152)], fill=(72, 98, 78, 140), width=2)
        for px in PILLAR_XS:
            # Hanging vine fronds
            for vx in (px - 18, px - 6, px + 8, px + 18):
                vlen = rng.randint(85, 195)
                for y in range(58, 58 + vlen, 9):
                    ox = vx + int(math.sin(y * 0.08 + vx) * 4)
                    lc = (54 + rng.randint(-12, 18), 108 + rng.randint(-18, 22), 58 + rng.randint(-10, 12), 215)
                    d.ellipse([ox - 5, y - 3, ox + 5, y + 4], fill=lc, outline=(22, 46, 26, 200))
            # Terracotta pot
            d.polygon([(px - 12, 356), (px + 12, 356), (px + 8, 378), (px - 8, 378)],
                      fill=(136, 74, 48, 230), outline=(44, 22, 14, 220))
            d.ellipse([px - 14, 342, px + 14, 360], fill=(48, 98, 52, 220))
            draw_sconce(d, px, 100, (192, 238, 168), 22)

    elif theme == "morgue":
        # Cold brushed steel mortuary drawers with brass handles & toe tags
        for px in PILLAR_XS:
            d.rectangle([px - 26, 136, px + 26, 374], fill=(82, 94, 102, 205), outline=(28, 34, 40, 230))
            for dy in range(144, 360, 44):
                d.rectangle([px - 22, dy, px + 22, dy + 38], fill=(104, 118, 128, 215), outline=(36, 44, 52, 230))
                d.rectangle([px - 8, dy + 17, px + 8, dy + 21], fill=(176, 186, 194, 230))
                d.rectangle([px + 11, dy + 12, px + 18, dy + 22], fill=(224, 214, 186, 210))
            draw_sconce(d, px, 96, (168, 218, 238), 22)

    elif theme == "barracks":
        # Olive metal lockers with louver vents + stenciled numbers
        for px in PILLAR_XS:
            d.rectangle([px - 20, 126, px + 20, 376], fill=(64, 74, 54, 220), outline=(24, 30, 20, 235))
            d.line([(px, 128), (px, 374)], fill=(28, 34, 22, 225), width=2)
            for vy in range(142, 168, 6):
                d.line([(px - 15, vy), (px - 5, vy)], fill=(28, 34, 22, 210), width=2)
                d.line([(px + 5, vy), (px + 15, vy)], fill=(28, 34, 22, 210), width=2)
            draw_sconce(d, px, 92, (238, 198, 124), 22)

    elif theme == "theatre":
        # Crimson velvet swags & gilt trim + theatre mask plaques
        for x in range(0, w, 128):
            d.polygon([(x, 56), (x + 128, 56), (x + 112, 118), (x + 64, 92), (x + 16, 118)],
                      fill=(128, 22, 32, 190), outline=(186, 146, 62, 180))
        for px in PILLAR_XS:
            d.rectangle([px - 14, 128, px + 14, 376], fill=(98, 18, 26, 175))
            d.line([(px - 14, 128), (px - 14, 376)], fill=(196, 158, 68, 185), width=2)
            d.ellipse([px - 10, 146, px + 10, 172], fill=(228, 218, 196, 215), outline=(42, 26, 18, 220))
            d.ellipse([px - 6, 154, px - 2, 159], fill=(22, 12, 12, 235))
            d.ellipse([px + 2, 154, px + 6, 159], fill=(22, 12, 12, 235))
            draw_sconce(d, px, 108, (255, 196, 108), 28)

    elif theme == "bathhouse":
        # Wet blue-white mosaic tile + horizontal copper steam pipes
        for y in range(138, 378, 14):
            for x in range(0, w, 18):
                sh = rng.randint(-12, 12)
                d.rectangle([x, y, x + 16, y + 12], fill=(122 + sh, 156 + sh, 168 + sh, 110),
                            outline=(54, 78, 88, 120))
        for py in (98, 112):
            d.line([(0, py), (w, py)], fill=(156, 98, 62, 225), width=6)
            d.line([(0, py - 1), (w, py - 1)], fill=(214, 156, 106, 165), width=2)
        for px in PILLAR_XS:
            d.ellipse([px - 12, 152, px + 12, 176], fill=(176, 122, 72, 215), outline=(56, 36, 18, 220))
            draw_sconce(d, px, 128, (224, 240, 244), 24)

    elif theme == "lab":
        # Dark slate laboratory pipes & glowing emerald/amber reagent shelves
        for px in PILLAR_XS:
            d.rectangle([px - 22, 134, px + 22, 242], fill=(28, 36, 38, 200), outline=(88, 112, 106, 200))
            for sy in (164, 200, 236):
                d.line([(px - 20, sy), (px + 20, sy)], fill=(96, 116, 112, 220), width=3)
                for jx in (px - 12, px, px + 12):
                    jc = rng.choice([(82, 198, 154), (218, 168, 72), (168, 72, 92)])
                    d.rectangle([jx - 4, sy - 16, jx + 4, sy - 2], fill=jc + (205,), outline=(22, 28, 28, 220))
            draw_sconce(d, px, 96, (152, 236, 198), 24)

    elif theme == "wedding":
        # Ivory silk swags + dried gold/rose garlands
        for x in range(0, w, 140):
            d.polygon([(x, 58), (x + 140, 58), (x + 70, 106)], fill=(238, 230, 216, 125),
                      outline=(198, 168, 116, 165))
        for px in PILLAR_XS:
            d.line([(px, 98), (px, 280)], fill=(226, 214, 198, 145), width=8)
            for fy in (118, 162, 206):
                d.ellipse([px - 7, fy - 5, px + 7, fy + 5], fill=(186, 112, 124, 185))
            draw_sconce(d, px, 92, (255, 224, 178), 26)

    elif theme == "boiler":
        # Riveted charcoal steel plates + glowing orange furnace vents
        for y in (128, 260):
            d.line([(0, y), (w, y)], fill=(48, 42, 40, 225), width=5)
            for x in range(10, w, 28):
                d.ellipse([x - 2, y - 2, x + 2, y + 2], fill=(124, 106, 94, 215))
        for px in PILLAR_XS:
            d.rectangle([px - 18, 284, px + 18, 366], fill=(24, 16, 14, 230), outline=(88, 62, 46, 225))
            for gy in range(292, 358, 12):
                d.rectangle([px - 14, gy, px + 14, gy + 6], fill=(236, 104, 34, 205))
                d.rectangle([px - 10, gy + 1, px + 10, gy + 4], fill=(255, 196, 86, 205))
            draw_sconce(d, px, 96, (255, 152, 74), 30)

    elif theme == "luxury":
        # Burgundy damask stripes + ornate gilded wall sconces + plush crimson carpet runner
        for x in range(0, w, 20):
            d.line([(x, 60), (x, 260)], fill=(124, 28, 42, 58), width=4)
        d.rectangle([0, 384, w, h], fill=(128, 24, 34, 120))
        d.line([(0, 386), (w, 386)], fill=(214, 176, 82, 185), width=3)
        for px in PILLAR_XS:
            d.rectangle([px - 10, 126, px + 10, 250], fill=(176, 142, 62, 78), outline=(218, 184, 88, 190))
            draw_sconce(d, px, 106, (255, 222, 134), 30)

    elif theme == "platzkart":
        # Open-bay green/ochre steel dividers + overhead luggage grating
        d.rectangle([0, 88, w, 106], fill=(58, 66, 62, 190), outline=(24, 28, 24, 210))
        for x in range(0, w, 18):
            d.line([(x, 88), (x, 106)], fill=(104, 114, 108, 170), width=1)
        for px in PILLAR_XS:
            d.rectangle([px - 6, 106, px + 6, 376], fill=(66, 82, 68, 205), outline=(22, 28, 22, 220))
            draw_sconce(d, px, 76, (255, 214, 152), 20)

    elif theme == "silence":
        # Desaturated ash-slate acoustic foam baffles + stark white hush stripes
        for px in PILLAR_XS:
            d.rectangle([px - 22, 98, px + 22, 368], fill=(52, 56, 62, 185), outline=(28, 30, 34, 220))
            for sy in range(106, 362, 20):
                for sx in range(px - 18, px + 16, 18):
                    d.polygon([(sx, sy + 18), (sx + 9, sy), (sx + 18, sy + 18)],
                              fill=(72, 76, 84, 180), outline=(34, 36, 42, 200))
            draw_sconce(d, px, 84, (206, 214, 226), 18)

    elif theme == "dream":
        # Floating sepia/indigo memory frames & soft twilight mist
        for px in PILLAR_XS:
            fx = px + rng.randint(-6, 6)
            fy = 132 + rng.randint(-18, 26)
            d.rectangle([fx - 18, fy, fx + 18, fy + 48], fill=(42, 36, 78, 145), outline=(186, 168, 232, 180))
            d.line([(fx - 10, fy + 10), (fx + 10, fy + 38)], fill=(124, 104, 186, 110), width=2)
            draw_sconce(d, px, 90, (176, 152, 255), 32)
        d.rectangle([0, 336, w, h], fill=(48, 34, 92, 68))

    return Image.alpha_composite(im, ov)


def build_corridors_and_doors():
    specs = [
        # (key, base_corr, base_door, mul_rgb, sat, bri, con, tint_rgb, tint_a)
        ("hospital", "frozen", "frozen", (0.90, 1.06, 1.04), 0.72, 1.06, 1.08, (176, 224, 218), 0.16),
        ("prison", "mail", "mail", (0.76, 0.80, 0.86), 0.42, 0.82, 1.18, (48, 56, 68), 0.24),
        ("circus", "dining", "dining", (1.16, 0.90, 0.76), 1.24, 0.98, 1.10, (158, 62, 48), 0.14),
        ("kids", "sleeper", "sleeper", (1.02, 1.04, 1.12), 0.85, 1.08, 0.95, (142, 174, 214), 0.14),
        ("chapel", "burnt", "burnt", (0.96, 0.82, 1.02), 0.78, 0.88, 1.16, (58, 32, 74), 0.20),
        ("library", "sleeper", "sleeper", (1.04, 0.88, 0.72), 0.92, 0.88, 1.12, (74, 42, 22), 0.18),
        ("greenhouse", "flooded", "flooded", (0.82, 1.14, 0.82), 1.10, 0.96, 1.04, (56, 118, 62), 0.18),
        ("morgue", "frozen", "frozen", (0.78, 0.90, 1.00), 0.32, 0.88, 1.16, (62, 88, 108), 0.24),
        ("barracks", "mail", "mail", (0.86, 0.94, 0.74), 0.68, 0.90, 1.10, (66, 76, 48), 0.20),
        ("theatre", "dining", "dining", (1.18, 0.72, 0.74), 1.18, 0.90, 1.18, (118, 22, 32), 0.22),
        ("bathhouse", "flooded", "flooded", (0.92, 1.06, 1.12), 0.70, 1.08, 1.00, (148, 188, 198), 0.18),
        ("lab", "frozen", "mail", (0.80, 1.04, 0.94), 0.78, 0.92, 1.12, (46, 98, 86), 0.20),
        ("wedding", "dining", "sleeper", (1.12, 1.08, 1.02), 0.58, 1.14, 0.98, (228, 214, 198), 0.22),
        ("boiler", "burnt", "burnt", (1.22, 0.80, 0.62), 1.18, 0.92, 1.18, (148, 52, 22), 0.18),
        ("luxury", "dining", "dining", (1.14, 0.96, 0.74), 1.16, 1.02, 1.12, (124, 58, 28), 0.14),
        ("platzkart", "sleeper", "mail", (0.88, 0.96, 0.86), 0.72, 0.94, 1.04, (64, 82, 68), 0.16),
        ("silence", "frozen", "frozen", (0.76, 0.78, 0.82), 0.10, 0.86, 1.22, (88, 92, 100), 0.22),
        ("dream", "burnt", "sleeper", (0.86, 0.76, 1.18), 0.92, 0.92, 1.12, (74, 48, 128), 0.26),
    ]
    total = 0
    for (key, bc, bd, mul, sat, bri, con, tint, ta) in specs:
        base = load(f"bg_corr_{bc}")
        c_im = grade(base, mul, sat, bri, con, tint, ta)
        c_im = draw_corridor_details(key, c_im)
        add_noise_grime(c_im, hash(key) & 0xFFFF, 6, 48, 420)
        total += save_quant(f"bg_corr_{key}", c_im, colors=96)

        dbase = load(f"door_leaf_{bd}")
        d_im = grade(dbase, mul, sat, bri, con, tint, ta)
        ov = Image.new("RGBA", d_im.size, (0, 0, 0, 0))
        dd = ImageDraw.Draw(ov)
        if key == "prison":
            for bx in (20, 36, 52, 68):
                dd.line([(bx, 18), (bx, 98)], fill=(20, 24, 28, 225), width=4)
        elif key == "hospital":
            dd.rectangle([34, 48, 56, 70], fill=(224, 232, 228, 195))
            dd.rectangle([42, 51, 48, 67], fill=(182, 42, 42, 225))
            dd.rectangle([37, 56, 53, 62], fill=(182, 42, 42, 225))
        elif key == "chapel":
            dd.rectangle([18, 20, 72, 98], fill=(38, 24, 34, 235), outline=(112, 82, 36, 220))
            dd.rectangle([22, 24, 68, 94], outline=(74, 48, 56, 220))
            dd.rectangle([42, 42, 48, 86], fill=(204, 166, 72, 220))
            dd.rectangle([32, 54, 58, 60], fill=(204, 166, 72, 220))
        elif key == "boiler":
            for gy in range(120, 176, 12):
                dd.rectangle([20, gy, 70, gy + 5], fill=(238, 108, 34, 190))
        elif key == "silence":
            dd.ellipse([30, 44, 60, 74], outline=(214, 220, 228, 175), width=2)
            dd.line([(32, 72), (58, 46)], fill=(198, 206, 214, 185), width=2)
        d_im = Image.alpha_composite(d_im, ov)
        total += save_quant(f"door_leaf_{key}", d_im, colors=64)
    print(f"Built 18 corridors + 18 doors: {total / 1024:.1f} KB")


def build_compartments():
    specs = [
        ("hospital", "bg_comp_military", (0.88, 1.06, 1.04), 0.56, 1.08, 1.06, (176, 222, 218), 0.18),
        ("prison", "bg_comp_burnt", (0.76, 0.80, 0.88), 0.34, 0.84, 1.20, (48, 56, 70), 0.24),
        ("chapel", "bg_comp_wedding", (0.94, 0.82, 1.00), 0.78, 0.88, 1.16, (62, 34, 78), 0.20),
        ("library", "bg_compartment", (1.06, 0.88, 0.72), 0.90, 0.90, 1.12, (74, 42, 22), 0.18),
        ("morgue", "bg_comp_military", (0.74, 0.88, 1.02), 0.26, 0.86, 1.18, (64, 92, 112), 0.26),
        ("luxury", "bg_comp_wedding", (1.14, 0.94, 0.72), 1.18, 0.98, 1.12, (124, 52, 28), 0.16),
    ]
    total = 0
    for (key, base_n, mul, sat, bri, con, tint, ta) in specs:
        im = grade(load(base_n), mul, sat, bri, con, tint, ta)
        ov = Image.new("RGBA", im.size, (0, 0, 0, 0))
        d = ImageDraw.Draw(ov)
        rng = random.Random(hash("comp_" + key) & 0xFFFF)
        if key == "hospital":
            # Tile band & medical drip pole + cross cabinet
            for y in range(210, 355, 16):
                for x in range(0, 768, 22):
                    sh = rng.randint(-8, 8)
                    d.rectangle([x, y, x + 20, y + 14], fill=(124 + sh, 154 + sh, 150 + sh, 85),
                                outline=(52, 74, 74, 95))
            d.rectangle([258, 130, 294, 178], fill=(214, 226, 222, 215), outline=(42, 58, 56, 225))
            d.rectangle([273, 140, 279, 168], fill=(176, 44, 44, 230))
            d.rectangle([264, 151, 288, 157], fill=(176, 44, 44, 230))
        elif key == "prison":
            # Bars over window opening (exact military/burnt window area 316..452, 123..250 -> safe outer rim)
            for bx in range(324, 448, 18):
                d.line([(bx, 122), (bx, 240)], fill=(20, 22, 28, 220), width=4)
                d.line([(bx + 1, 122), (bx + 1, 240)], fill=(96, 102, 112, 130), width=1)
        elif key == "chapel":
            # Gothic stained-glass header over window + gold candle stand
            d.polygon([(298, 120), (380, 76), (464, 120)], fill=(48, 28, 62, 180), outline=(186, 146, 62, 215))
            d.ellipse([364, 92, 396, 118], fill=(168, 48, 56, 180), outline=(218, 182, 82, 210))
            d.line([(240, 260), (240, 355)], fill=(178, 142, 58, 230), width=4)
            d.ellipse([234, 246, 246, 262], fill=(255, 224, 128, 235))
        elif key == "library":
            # Left tall bookshelf loaded with dithered colored books
            d.rectangle([16, 86, 158, 356], fill=(34, 22, 14, 225), outline=(88, 58, 32, 225))
            bcols = [(118, 42, 36), (48, 72, 62), (62, 52, 92), (146, 112, 52), (82, 48, 34)]
            for sy in range(96, 344, 28):
                d.rectangle([20, sy + 21, 154, sy + 26], fill=(64, 40, 24, 240))
                bx = 24
                while bx < 146:
                    bw = rng.randint(6, 11)
                    bh = rng.randint(15, 21)
                    d.rectangle([bx, sy + 21 - bh, min(150, bx + bw - 1), sy + 21],
                                fill=rng.choice(bcols) + (235,), outline=(18, 12, 8, 220))
                    bx += bw
        elif key == "morgue":
            # Steel refrigeration lockers on left wall
            d.rectangle([22, 112, 168, 358], fill=(78, 92, 102, 225), outline=(26, 34, 40, 235))
            for ly in range(122, 344, 46):
                d.rectangle([30, ly, 160, ly + 40], fill=(104, 118, 128, 225), outline=(36, 44, 52, 235))
                d.rectangle([82, ly + 17, 108, ly + 22], fill=(186, 196, 204, 235))
                d.rectangle([128, ly + 12, 142, ly + 24], fill=(224, 214, 184, 220))
        elif key == "luxury":
            # Rich crimson damask accent + gilt mirror frame
            d.rectangle([24, 342, 744, 420], fill=(124, 24, 34, 96))
            d.line([(24, 344), (744, 344)], fill=(214, 178, 84, 190), width=2)
            d.rectangle([196, 128, 258, 228], fill=(82, 92, 104, 190), outline=(214, 176, 82, 240))
            d.line([(204, 136), (222, 218)], fill=(238, 244, 255, 85), width=3)
        im = Image.alpha_composite(im, ov)
        add_noise_grime(im, hash("cg_" + key) & 0xFFFF, 4, 20, 420)
        total += save_quant(f"bg_comp_{key}", im, colors=112)
    print(f"Built 6 new compartments: {total / 1024:.1f} KB")


def build_coupling():
    # Exterior gangway coupling scene (768x432) for V18 — textured from painted repo assets!
    w, h = 768, 432
    im = Image.new("RGBA", (w, h), (10, 14, 24, 255))
    d = ImageDraw.Draw(im)
    rng = random.Random(1818)

    # Night storm sky gradient with dithered horizontal cloud bands
    for y in range(0, 316):
        t = y / 316.0
        col = (int(9 + 20 * t), int(13 + 24 * t), int(24 + 34 * t), 255)
        d.line([(0, y), (w, y)], fill=col)
    for _ in range(58):
        cx = rng.randint(150, 620)
        cy = rng.randint(16, 248)
        cw = rng.randint(36, 118)
        ch = rng.randint(5, 13)
        shade = rng.randint(28, 56)
        d.ellipse([cx - cw, cy - ch, cx + cw, cy + ch], fill=(shade, shade + 10, shade + 28, 42))
    # Subtle stippled cloud texture across sky opening
    for y in range(20, 236, 4):
        for x in range(180, 588, 6):
            if rng.random() < 0.16 + 0.14 * math.sin(y * 0.06 + x * 0.025):
                d.rectangle([x, y, x + 3, y + 1], fill=(74, 88, 116, 48))
    # Distant moonlit horizon haze
    for y in range(220, 304):
        a = int(52 * ((y - 220) / 84.0))
        d.line([(160, y), (608, y)], fill=(86, 108, 138, a))

    # Two-depth ragged pine treeline silhouettes rushing past
    for x in range(158, 612, 16):
        th = rng.randint(38, 72)
        d.polygon([(x, 302), (x + 8, 302 - th), (x + 16, 302)], fill=(20, 28, 42, 230))
        d.polygon([(x + 3, 302 - th + 14), (x + 8, 302 - th), (x + 13, 302 - th + 14)], fill=(38, 48, 68, 180))
    for x in range(158, 612, 11):
        th = rng.randint(26, 68)
        d.polygon([(x, 314), (x + 5, 314 - th), (x + 11, 314)], fill=(8, 12, 18, 250))

    # Rushing snowbank ballast ground below tracks
    ballast_src = load("bg_corr_frozen").crop((200, 376, 688, 432)).resize((w, 134), Image.NEAREST)
    ballast_src = grade(ballast_src, (0.62, 0.72, 0.90), 0.35, 0.72, 1.15, (42, 56, 78), 0.40)
    im.paste(ballast_src, (0, 298))
    for y in range(304, h, 5):
        ln = rng.randint(24, 96)
        sx = rng.randint(140, 560)
        d.line([(sx, y), (sx + ln, y)], fill=(154, 174, 204, 115), width=2)

    # Textured left/right steel carriage bulkheads from bg_corr_mail.png
    mail_bg = load("bg_corr_mail")
    left_wall = mail_bg.crop((0, 30, 186, 410))
    left_wall = grade(left_wall, (0.58, 0.62, 0.70), 0.35, 0.68, 1.24, (28, 34, 44), 0.35)
    right_wall = mail_bg.crop((1414, 30, 1600, 410))
    right_wall = grade(right_wall, (0.58, 0.62, 0.70), 0.35, 0.68, 1.24, (28, 34, 44), 0.35)
    im.paste(left_wall, (0, 22))
    im.paste(right_wall, (582, 22))

    # Dark top/bottom riveted steel frame flanges on bulkheads
    for (x0, x1) in [(0, 186), (582, w)]:
        d.rectangle([x0, 22, x1, 42], fill=(28, 32, 38, 235), outline=(10, 12, 16, 255))
        d.rectangle([x0, 384, x1, 404], fill=(26, 28, 34, 235), outline=(10, 12, 16, 255))
        for rx in range(x0 + 10, x1 - 6, 22):
            for ry in (30, 392):
                d.ellipse([rx - 2, ry - 2, rx + 2, ry + 2], fill=(16, 18, 22, 255))
                d.ellipse([rx - 1, ry - 2, rx + 1, ry], fill=(104, 112, 124, 220))
        edge_x = x1 - 12 if x0 == 0 else x0 + 12
        for ry in range(52, 382, 26):
            d.ellipse([edge_x - 2, ry - 2, edge_x + 2, ry + 2], fill=(14, 16, 20, 255))
            d.point((edge_x - 1, ry - 1), fill=(116, 124, 136, 220))

    # Textured painted end doors from door_leaf_mail.png with warm glowing amber panes
    end_door = grade(load("door_leaf_mail"), (0.64, 0.68, 0.76), 0.40, 0.76, 1.22, (26, 30, 38), 0.28)
    for (dx, dy) in [(52, 132), (626, 132)]:
        door_copy = end_door.copy()
        dd = ImageDraw.Draw(door_copy)
        # Warm interior lantern glow in upper window pane (avoiding flat look with gradient & mullion)
        for gy in range(32, 102):
            t = (gy - 32) / 70.0
            gc = (int(238 - 68 * t), int(172 - 64 * t), int(84 - 44 * t), 210)
            dd.line([(24, gy), (66, gy)], fill=gc)
        dd.rectangle([23, 31, 67, 103], outline=(24, 18, 14, 240), width=2)
        dd.line([(45, 32), (45, 102)], fill=(30, 22, 16, 235), width=2)
        dd.line([(24, 67), (66, 67)], fill=(30, 22, 16, 235), width=2)
        dd.line([(27, 36), (38, 92)], fill=(255, 232, 178, 95), width=2)
        im.alpha_composite(door_copy, (dx, dy))

    # Shaded vertical accordion rubber bellows strips
    for bx0 in (164, 574):
        for i in range(4):
            rx = bx0 + i * 7
            d.rectangle([rx, 30, rx + 2, 392], fill=(16, 16, 20, 255))
            d.rectangle([rx + 2, 30, rx + 5, 392], fill=(42 + i * 4, 42 + i * 4, 48 + i * 4, 255))
            d.rectangle([rx + 5, 30, rx + 7, 392], fill=(22, 22, 26, 255))
        d.line([(bx0, 30), (bx0, 392)], fill=(8, 8, 10, 255), width=2)
        d.line([(bx0 + 29, 30), (bx0 + 29, 392)], fill=(8, 8, 10, 255), width=2)

    # Swaying iron treadplate footbridge masked with graded bg_corr_frozen floor strip
    plate_poly = [(156, 342), (612, 342), (628, 398), (140, 398)]
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).polygon(plate_poly, fill=255)
    tread_src = load("bg_corr_frozen").crop((200, 376, 688, 432))
    tread_src = grade(tread_src, (0.58, 0.62, 0.68), 0.18, 0.72, 1.32, (46, 52, 60), 0.36)
    plate_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    plate_layer.paste(tread_src, (140, 342))
    im.paste(plate_layer, (0, 0), mask)
    d.polygon(plate_poly, outline=(14, 16, 20, 255))
    d.line([(156, 343), (612, 343)], fill=(128, 136, 148, 220), width=2)
    for tx in range(170, 602, 24):
        d.line([(tx, 346), (tx - 6, 395)], fill=(26, 30, 36, 195), width=2)
        d.line([(tx + 2, 346), (tx - 4, 395)], fill=(104, 112, 124, 135), width=1)
        for ty in (356, 372, 386):
            d.rectangle([tx - 4, ty, tx + 2, ty + 2], fill=(122, 130, 142, 120))
    # Coupling iron hook & screw below footplate
    d.rectangle([340, 394, 428, 416], fill=(38, 40, 46, 255), outline=(12, 12, 16, 255))
    d.line([(344, 396), (424, 396)], fill=(106, 112, 122, 200), width=2)
    d.ellipse([372, 398, 396, 414], fill=(22, 24, 28, 255), outline=(92, 98, 108, 220), width=2)

    # Thicker 2px-shaded pixel iron safety chains across the gangway
    for cy in (208, 260):
        for i, x in enumerate(range(192, 578, 14)):
            sag = int(18 * math.sin((x - 192) / 386.0 * math.pi))
            yy = cy + sag
            if i % 2 == 0:
                d.rounded_rectangle([x - 7, yy - 5, x + 7, yy + 5], 3, outline=(12, 14, 18, 255), width=4)
                d.rounded_rectangle([x - 7, yy - 4, x + 7, yy + 4], 3, outline=(112, 120, 132, 255), width=2)
                d.line([(x - 4, yy - 3), (x + 3, yy - 3)], fill=(176, 186, 202, 230), width=1)
            else:
                d.rectangle([x - 5, yy - 3, x + 5, yy + 3], fill=(16, 18, 22, 255))
                d.rectangle([x - 4, yy - 2, x + 4, yy + 2], fill=(92, 100, 112, 255))
                d.line([(x - 3, yy - 2), (x + 3, yy - 2)], fill=(168, 178, 194, 230), width=1)

    # Emergency crimson brake lever on left bulkhead with shadow/highlight shading
    d.rectangle([140, 182, 158, 230], fill=(20, 12, 12, 255))
    d.rectangle([142, 184, 156, 228], fill=(148, 32, 28, 255), outline=(38, 12, 10, 255))
    d.rectangle([143, 186, 146, 224], fill=(214, 72, 62, 255))
    d.rectangle([152, 186, 155, 224], fill=(92, 18, 16, 255))
    d.line([(149, 222), (171, 255)], fill=(26, 10, 8, 255), width=7)
    d.line([(149, 222), (171, 255)], fill=(192, 46, 38, 255), width=4)
    d.line([(149, 221), (170, 253)], fill=(242, 106, 88, 210), width=1)
    d.ellipse([166, 249, 176, 259], fill=(196, 46, 38, 255), outline=(32, 10, 10, 255))

    # Blowing snow streaks
    for _ in range(110):
        sx = rng.randint(0, w)
        sy = rng.randint(0, 396)
        ln = rng.randint(10, 26)
        d.line([(sx, sy), (sx - ln, sy + ln // 3)], fill=(218, 232, 250, 165), width=1)
    add_noise_grime(im, 9912, 6, 0, h)
    sz = save_quant("bg_coupling", im, colors=112)
    print(f"Built bg_coupling.png: {sz / 1024:.1f} KB")


def build_new_weapons():
    # 1) Crowbar (84x24)
    im = Image.new("RGBA", (84, 24), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([4, 9, 68, 15], fill=(138, 46, 38, 255), outline=(28, 14, 12, 255))
    d.line([(6, 11), (66, 11)], fill=(194, 84, 68, 255), width=2)
    d.polygon([(66, 9), (80, 4), (82, 9), (72, 15)], fill=(168, 174, 182, 255), outline=(24, 24, 28, 255))
    d.polygon([(0, 15), (12, 15), (8, 22), (2, 20)], fill=(142, 148, 156, 255), outline=(24, 24, 28, 255))
    save_rgba("wpn_crowbar", im)

    # 2) Iron Coal Poker (88x20)
    im = Image.new("RGBA", (88, 20), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 6, 22, 14], fill=(82, 48, 28, 255), outline=(26, 16, 10, 255))
    d.rectangle([22, 8, 74, 12], fill=(64, 60, 62, 255), outline=(20, 18, 18, 255))
    d.polygon([(72, 8), (86, 4), (86, 10), (78, 16), (72, 12)], fill=(118, 92, 74, 255), outline=(22, 18, 16, 255))
    d.line([(76, 8), (84, 6)], fill=(255, 134, 52, 255), width=2)  # hot glowing tip
    save_rgba("wpn_poker", im)

    # 3) Surgical Scalpel (56x16)
    im = Image.new("RGBA", (56, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 6, 36, 10], fill=(176, 188, 198, 255), outline=(42, 50, 58, 255))
    d.line([(6, 7), (34, 7)], fill=(236, 244, 252, 255), width=1)
    d.polygon([(36, 6), (54, 4), (48, 12), (36, 10)], fill=(214, 228, 240, 255), outline=(46, 56, 66, 255))
    save_rgba("wpn_scalpel", im)

    # 4) Brass Lantern Hook (78x26)
    im = Image.new("RGBA", (78, 26), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 10, 58, 16], fill=(138, 102, 46, 255), outline=(36, 24, 10, 255))
    d.line([(4, 12), (56, 12)], fill=(224, 184, 96, 255), width=2)
    d.arc([52, 3, 76, 23], 250, 120, fill=(186, 146, 62, 255), width=4)
    d.polygon([(66, 2), (76, 6), (68, 9)], fill=(224, 230, 236, 255), outline=(36, 28, 18, 255))
    save_rgba("wpn_hook", im)
    print("Built 4 new weapons (crowbar, poker, scalpel, hook)")


def build_dog():
    # Two-frame painted scruffy railway dog at hero's 2x pixel density (56x38 -> 112x76 NEAREST)
    OUT = (24, 16, 10, 255)
    FUR_DK = (82, 52, 30, 255)
    FUR_MD = (122, 82, 48, 255)
    FUR_LT = (158, 114, 68, 255)
    FUR_HI = (188, 144, 94, 255)
    SHADOW = (58, 38, 22, 255)
    for frame in (0, 1):
        sm = Image.new("RGBA", (56, 38), (0, 0, 0, 0))
        d = ImageDraw.Draw(sm)
        ls = 2 if frame == 0 else -2
        ty = 13 if frame == 0 else 10
        # Tail with shaggy tip
        d.line([(10, 17), (4, ty), (6, ty - 2)], fill=OUT, width=4)
        d.line([(10, 17), (5, ty)], fill=FUR_DK, width=2)
        d.point((5, ty - 1), fill=FUR_LT)
        # Back legs (darker for depth)
        d.rectangle([14 - ls, 23, 17 - ls, 35], fill=SHADOW, outline=OUT)
        d.rectangle([32 + ls, 23, 35 + ls, 35], fill=SHADOW, outline=OUT)
        d.rectangle([14 - ls, 34, 19 - ls, 36], fill=SHADOW, outline=OUT)
        d.rectangle([32 + ls, 34, 37 + ls, 36], fill=SHADOW, outline=OUT)
        # Body, shaded underbelly & lighter ruff/chest
        d.ellipse([10, 14, 39, 28], fill=FUR_MD, outline=OUT)
        d.arc([12, 20, 38, 27], 10, 170, fill=FUR_DK, width=2)
        d.ellipse([26, 15, 41, 26], fill=FUR_LT, outline=OUT)
        # Fur pixel tufts along back & chest
        for (fx, fy, fc) in [(16, 15, FUR_LT), (21, 15, FUR_HI), (26, 16, FUR_HI), (34, 22, FUR_HI), (18, 19, FUR_DK), (23, 21, FUR_DK)]:
            d.point((fx, fy), fill=fc)
        # Front legs & paws
        d.rectangle([17 + ls, 24, 20 + ls, 36], fill=FUR_MD, outline=OUT)
        d.rectangle([34 - ls, 24, 37 - ls, 36], fill=FUR_LT, outline=OUT)
        d.rectangle([17 + ls, 35, 22 + ls, 37], fill=FUR_DK, outline=OUT)
        d.rectangle([34 - ls, 35, 39 - ls, 37], fill=FUR_MD, outline=OUT)
        # Red railway collar with brass tag
        d.line([(36, 14), (39, 22)], fill=(156, 38, 34, 255), width=3)
        d.point((37, 16), fill=(214, 72, 62, 255))
        d.rectangle([39, 21, 41, 23], fill=(228, 186, 84, 255), outline=OUT)
        # Head, ears, shaded muzzle, nose & amber eye glint
        d.ellipse([35, 7, 50, 19], fill=FUR_MD, outline=OUT)
        d.ellipse([44, 11, 54, 18], fill=FUR_HI, outline=OUT)
        d.line([(45, 16), (52, 16)], fill=SHADOW, width=1)
        d.rectangle([52, 12, 54, 14], fill=(20, 16, 14, 255))  # nose
        d.polygon([(37, 9), (34, 2), (41, 7)], fill=FUR_DK, outline=OUT)
        d.polygon([(42, 8), (43, 1), (47, 8)], fill=FUR_MD, outline=OUT)
        d.point((44, 4), fill=FUR_LT)
        d.rectangle([43, 10, 45, 12], fill=(22, 16, 10, 255))  # eye
        d.point((44, 10), fill=(255, 224, 148, 255))  # warm amber glint
        d.point((39, 10), fill=FUR_HI)
        im = sm.resize((112, 76), Image.NEAREST)
        save_rgba(f"npc_dog_{frame}", im)
    print("Built npc_dog_0.png and npc_dog_1.png (2x pixel density)")


def build_props():
    # 1) Brass Corridor Mirror (56x108)
    im = Image.new("RGBA", (56, 108), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([4, 4, 52, 104], fill=(142, 106, 42, 255), outline=(36, 24, 10, 255))
    d.rectangle([10, 10, 46, 98], fill=(64, 78, 92, 255), outline=(218, 182, 86, 255))
    d.polygon([(12, 12), (28, 12), (16, 86), (12, 86)], fill=(168, 196, 218, 125))
    d.line([(18, 92), (44, 24)], fill=(214, 228, 242, 95), width=2)
    save_rgba("prop_mirror", im)

    # 2) Vintage Bakelite Radio (76x54)
    im = Image.new("RGBA", (76, 54), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([4, 8, 72, 50], 8, fill=(84, 48, 28, 255), outline=(26, 14, 8, 255))
    d.rectangle([10, 14, 44, 44], fill=(176, 148, 98, 255), outline=(42, 28, 14, 255))
    for gy in range(18, 42, 5):
        d.line([(14, gy), (40, gy)], fill=(64, 42, 22, 255), width=2)
    d.rectangle([48, 16, 66, 28], fill=(224, 206, 152, 255), outline=(36, 24, 12, 255))
    d.line([(56, 17), (56, 27)], fill=(186, 46, 38, 255), width=2)  # tuning needle
    d.ellipse([48, 32, 58, 42], fill=(42, 32, 24, 255), outline=(196, 158, 76, 255))
    d.ellipse([60, 32, 70, 42], fill=(42, 32, 24, 255), outline=(196, 158, 76, 255))
    save_rgba("prop_radio", im)

    # 3) Leather Suitcase (84x58)
    im = Image.new("RGBA", (84, 58), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.arc([28, 2, 56, 20], 180, 360, fill=(64, 38, 20, 255), width=4)
    d.rounded_rectangle([4, 14, 80, 54], 6, fill=(112, 64, 36, 255), outline=(28, 16, 8, 255))
    d.rectangle([18, 14, 24, 54], fill=(74, 42, 22, 255))
    d.rectangle([60, 14, 66, 54], fill=(74, 42, 22, 255))
    d.rectangle([18, 26, 24, 34], fill=(212, 176, 82, 255))
    d.rectangle([60, 26, 66, 34], fill=(212, 176, 82, 255))
    d.rectangle([38, 18, 46, 24], fill=(212, 176, 82, 255))
    save_rgba("prop_suitcase", im)

    # 4) Brass Samovar (60x96)
    im = Image.new("RGBA", (60, 96), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rectangle([16, 78, 44, 92], fill=(142, 102, 42, 255), outline=(36, 24, 10, 255))
    d.ellipse([10, 22, 50, 78], fill=(194, 148, 58, 255), outline=(42, 28, 12, 255))
    d.ellipse([18, 30, 30, 62], fill=(244, 214, 126, 175))
    d.rectangle([22, 8, 38, 26], fill=(168, 124, 48, 255), outline=(42, 28, 12, 255))
    d.rectangle([48, 52, 58, 58], fill=(196, 152, 62, 255), outline=(36, 24, 10, 255))
    d.arc([2, 34, 14, 62], 90, 270, fill=(142, 102, 42, 255), width=3)
    d.arc([46, 34, 58, 62], 270, 90, fill=(142, 102, 42, 255), width=3)
    save_rgba("prop_samovar", im)
    print("Built 4 world props (mirror, radio, suitcase, samovar)")


if __name__ == "__main__":
    build_corridors_and_doors()
    build_compartments()
    build_coupling()
    build_new_weapons()
    build_dog()
    build_props()
