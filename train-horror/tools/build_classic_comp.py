#!/usr/bin/env python3
"""Builds a distinct, 100% orthographic classic Russian sleeper compartment
(app/src/main/assets/bg_compartment.png, 768x432 RGB) from existing painted assets:
- Architecture, left wooden bunks + ladder, warm sconce, and REAL right mahogany
  sliding exit door from bg_comp_kid.png.
- Kid props (teddy bear, drawing, knit hat) cleanly removed & replaced with a clean
  wood tabletop + authentic brass thermos/samovar, tea glass in podstakannik, and
  vintage book extracted from build/orig_bg_compartment.png.
- Differentiated palette: burgundy/amber plaid blankets, deep emerald-teal velvet
  curtains, crimson-and-gold woven floor runner sampled from bg_corridor.png, and
  a small vintage suitcase tucked under the bunk (keeping left hiding shadow open).
"""
import math
import os
import random
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
BUILD = os.path.join(ROOT, "build")

W, H = 768, 432


def shift_blue_to_burgundy(rgb, strength=1.0):
    r, g, b = rgb
    # Detect cool steel-blue / teal fabric pixels (b noticeably higher than r)
    if b > r + 10 and b > g * 0.92 and r < 140 and g < 155:
        lum = 0.30 * r + 0.59 * g + 0.11 * b
        nr = min(255, int(lum * 1.38 + 14))
        ng = min(255, int(lum * 0.56))
        nb = min(255, int(lum * 0.52))
        return (
            int(r + (nr - r) * strength),
            int(g + (ng - g) * strength),
            int(b + (nb - b) * strength),
        )
    return rgb


def shift_blue_to_emerald(rgb, strength=1.0):
    r, g, b = rgb
    if b > r + 10 and b > 40 and r < 130:
        lum = 0.30 * r + 0.59 * g + 0.11 * b
        nr = min(255, int(lum * 0.42))
        ng = min(255, int(lum * 1.02 + 8))
        nb = min(255, int(lum * 0.88))
        return (
            int(r + (nr - r) * strength),
            int(g + (ng - g) * strength),
            int(b + (nb - b) * strength),
        )
    return rgb


def find_bounds(im):
    # Locate exact folding table & lower window snow band visually via color scan
    return (304, 118, 464, 256)  # window glass interior on bg_comp_kid (768x432)


def extract_orig_table_props(orig):
    """Crops the painted brass thermos/samovar, tea glass, biscuits & book on lace cloth
    directly from orig_bg_compartment.png using clean foreground segmentation against the
    blue snowy window."""
    # In orig_bg_compartment.png (768x432):
    # Window glass blue ends around y=240; thermos stands x=282..324, y=200..268
    # tea glass x=326..372, y=218..264; biscuits/plate x=366..395, y=236..260; book x=390..438, y=236..258
    x0, y0, x1, y1 = 278, 198, 442, 268
    crop = orig.crop((x0, y0, x1, y1)).convert("RGBA")
    px = crop.load()
    cw, ch = crop.size
    for y in range(ch):
        for x in range(cw):
            r, g, b, a = px[x, y]
            # Background is deep teal/blue snowy window (b > r + 14 and y < 44)
            is_win = (b > r + 12 and g > r + 6 and y < 50)
            is_dark_win = (r < 28 and g < 46 and b < 58 and y < 44)
            # Strip curved brown window-sill corner behind the thermos & book (y=0..46 on orig crop!)
            is_orig_sill = (y < 44 and x > 86 and r < 145 and g < 100 and b < 72) or (y < 46 and x < 18 and r < 130 and b < 70)
            is_orig_sill_bar = (y >= 30 and y <= 46 and x >= 34 and x <= 145 and r > 55 and g < 88 and b < 60 and not (x >= 46 and x <= 82))
            if is_win or is_dark_win or is_orig_sill or is_orig_sill_bar or (y > 60 and r + g + b < 90):
                px[x, y] = (0, 0, 0, 0)
            elif y > 54 and x < 16 or (y > 54 and x > cw - 14):
                px[x, y] = (0, 0, 0, 0)
    # Feather bottom/side edges slightly? Keep crisp pixel art! Remove isolated 1-2px noise
    clean = crop.copy()
    cpx = clean.load()
    for y in range(1, ch - 1):
        for x in range(1, cw - 1):
            if px[x, y][3] == 0:
                continue
            nb = sum(1 for dx, dy in ((-1,0),(1,0),(0,-1),(0,1)) if px[x+dx, y+dy][3] > 0)
            if nb <= 1:
                cpx[x, y] = (0, 0, 0, 0)
    # Crop tightly to non-transparent bounding box
    bb = clean.getbbox()
    if bb:
        clean = clean.crop(bb)
    return clean


def main():
    kid = Image.open(os.path.join(ASSETS, "bg_comp_kid.png")).convert("RGB")
    orig_path = os.path.join(BUILD, "orig_bg_compartment.png")
    orig = Image.open(orig_path if os.path.exists(orig_path) else os.path.join(ASSETS, "bg_compartment.png")).convert("RGB")
    corr = Image.open(os.path.join(ASSETS, "bg_corridor.png")).convert("RGB")

    out = kid.copy()
    px = out.load()

    # 1) Recolor left bunk blankets (x=0..248, y=120..330) to classic warm burgundy plaid
    for y in range(118, 336):
        for x in range(0, 248):
            px[x, y] = shift_blue_to_burgundy(px[x, y], 0.92)

    # 2) Recolor center curtains (left x=270..324, right x=444..496, y=104..285) to deep emerald velvet
    for y in range(104, 286):
        for x in list(range(270, 326)) + list(range(442, 498)):
            px[x, y] = shift_blue_to_emerald(px[x, y], 0.85)

    # 3) Cleanly replace center window glass & tabletop props (pure sky/forest crop — NO sill or duplicate thermos!)
    orig_win = orig.crop((250, 68, 404, 194)).resize((164, 138), Image.LANCZOS)
    out.paste(orig_win, (302, 118))

    # Restore kid's painted curtain borders smoothly over left/right window edges
    for y in range(114, 260):
        for x in range(288, 324):
            r, g, b = kid.getpixel((x, y))
            if x < 316 or (r < 68 and g < 88 and b < 110 and x < 322):
                px[x, y] = shift_blue_to_emerald((r, g, b), 0.88)
        for x in range(444, 480):
            r, g, b = kid.getpixel((x, y))
            if x > 452 or (r < 68 and g < 88 and b < 110 and x > 446):
                px[x, y] = shift_blue_to_emerald((r, g, b), 0.88)

    # 4) Paint clean mahogany folding tabletop (x=312..456, y=268..296) over teddy bear/drawing base
    dr = ImageDraw.Draw(out)
    # Warm mahogany top bezel & front lip matching kid wood tone
    rng = random.Random(101)
    for y in range(266, 294):
        shade = 1.0 - abs(y - 275) / 26.0 * 0.25
        for x in range(310, 458):
            # Rounded front corners
            if (y > 286 and (x < 314 or x > 454)) or (y < 269 and (x < 314 or x > 454)):
                continue
            grain = int(math.sin(x * 0.08 + y * 0.5) * 6) + rng.randint(-3, 3)
            if y >= 285:
                # Front beveled edge of table
                r, g, b = int((112 + grain) * shade), int((68 + grain * 0.6) * shade), int((38 + grain * 0.4) * shade)
            else:
                r, g, b = int((128 + grain) * shade), int((82 + grain * 0.65) * shade), int((46 + grain * 0.45) * shade)
            px[x, y] = (max(10, min(255, r)), max(8, min(255, g)), max(6, min(255, b)))
    dr.line([(312, 266), (456, 266)], fill=(54, 30, 16), width=2)
    dr.line([(314, 285), (454, 285)], fill=(176, 122, 68), width=1)
    dr.line([(312, 293), (456, 293)], fill=(28, 15, 9), width=2)
    # Clean dark wood wall shadow under table (removes any leftover hat/paper rim below y=294)
    dr.rectangle([310, 294, 458, 304], fill=(24, 13, 8))

    # 5) Restore clean wooden window sill (x=306..462, y=256..266)
    dr.rectangle([306, 255, 462, 266], fill=(82, 48, 28), outline=(28, 16, 10))
    dr.line([(308, 257), (460, 257)], fill=(142, 92, 52), width=1)

    # 6) Place authentic painted brass samovar/thermos + tea glass + lace cloth + book onto tabletop
    props = extract_orig_table_props(orig)
    pw = 136
    ph = max(24, int(round(props.height * (pw / float(props.width)))))
    props_rs = props.resize((pw, ph), Image.LANCZOS)
    # Align bottom of lace cloth / book right onto tabletop front edge y=288
    px_pos = 384 - pw // 2
    py_pos = 289 - ph
    # Subtle contact shadow under table props
    sh_ov = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(sh_ov).ellipse([px_pos + 6, 276, px_pos + pw - 6, 290], fill=(16, 8, 4, 110))
    out = Image.alpha_composite(out.convert("RGBA"), sh_ov)
    out.alpha_composite(props_rs, (px_pos, py_pos))
    out = out.convert("RGB")
    dr = ImageDraw.Draw(out)

    # 7) Authentic painted vintage leather trunk from orig_bg_compartment.png tucked under right of lower bunk!
    trunk = orig.crop((590, 344, 676, 412)).convert("RGBA")
    trunk_rs = trunk.resize((68, 46), Image.LANCZOS)
    out = out.convert("RGBA")
    tsh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(tsh).ellipse([162, 368, 240, 380], fill=(8, 4, 2, 145))
    out = Image.alpha_composite(out, tsh)
    out.alpha_composite(trunk_rs, (166, 330))
    out = out.convert("RGB")
    dr = ImageDraw.Draw(out)

    # 8) Classic burgundy & gold woven runner rug sampled from bg_corridor.png seamlessly covering old rug
    rug = corr.crop((60, 386, 708, 422)).resize((W, 40), Image.NEAREST)
    rug = ImageEnhance.Brightness(rug).enhance(0.76)
    rug = ImageEnhance.Contrast(rug).enhance(1.06)
    out.paste(rug, (0, 388))
    dr = ImageDraw.Draw(out)
    dr.line([(0, 388), (W, 388)], fill=(48, 28, 16), width=2)
    dr.line([(0, 390), (W, 390)], fill=(128, 92, 42), width=1)
    dr.line([(0, 428), (W, 428)], fill=(38, 22, 14), width=2)

    # 9) Gentle warm-dark ambient polish matching existing compartments
    out = ImageEnhance.Contrast(out).enhance(1.05)
    out = out.quantize(colors=192, method=Image.MEDIANCUT, dither=Image.FLOYDSTEINBERG).convert("RGB")
    dest = os.path.join(ASSETS, "bg_compartment.png")
    out.save(dest, optimize=True)
    print(f"bg_compartment.png -> {out.size} RGB bytes={os.path.getsize(dest)}")


if __name__ == "__main__":
    main()
