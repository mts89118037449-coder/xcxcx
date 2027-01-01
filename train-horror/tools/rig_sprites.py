#!/usr/bin/env python3
"""Slices all 7 real pixel-art character sprites (hero, conductor, enemy0..4) into
seamless overlapping articulated parts (head, torso, arms, legs, scarf/keys) so
Render.java can drive true multi-joint skeletal animation with unique silhouettes
and zero foot-sliding.

Saves flat PNGs in app/src/main/assets/rig_<char>_<part>.png and prints exact
normalized layout geometry constants for Render.java.
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")


def crop_mask(im, box, poly=None):
    """Extracts a cropped RGBA region cleanly (optional polygon mask in full-image coords)."""
    w, h = im.size
    x0, y0, x1, y1 = [max(0, min(m, int(round(v)))) for v, m in zip(box, (w, h, w, h))]
    if x1 <= x0 or y1 <= y0:
        return Image.new("RGBA", (2, 2), (0, 0, 0, 0)), (x0, y0)
    sub = im.crop((x0, y0, x1, y1)).convert("RGBA")
    if poly is not None:
        mask = Image.new("L", (w, h), 0)
        ImageDraw.Draw(mask).polygon(poly, fill=255)
        cm = mask.crop((x0, y0, x1, y1))
        r, g, b, a = sub.split()
        # Multiply alpha with polygon mask
        na = Image.eval(Image.blend(cm, a, 0.5), lambda v: v)
        m_px = cm.load()
        a_px = a.load()
        mw, mh = sub.size
        for py in range(mh):
            for px in range(mw):
                a_px[px, py] = min(a_px[px, py], m_px[px, py])
        sub.putalpha(a)
    return sub, (x0, y0)


def save_part(name, im):
    p = os.path.join(ASSETS, f"{name}.png")
    im.save(p, optimize=True)
    return im.size


def rig_character(src_name, prefix, cuts):
    """Splits a cleaned character sprite into head, torso, front_leg, back_leg, arm, extra."""
    im = Image.open(os.path.join(ASSETS, src_name)).convert("RGBA")
    w, h = im.size
    ny = int(h * cuts["neck"])
    hy = int(h * cuts["hip"])
    ov = int(cuts.get("overlap", 6))

    # Head (+ overlapping collar stub so head tilts leave zero gap)
    head, hpos = crop_mask(im, (0, 0, w, ny + ov))
    save_part(f"rig_{prefix}_head", head)

    # Torso (full width between neck and hip with generous overlap top & bottom)
    torso_box = (cuts.get("torso_x0", 0), ny - ov, cuts.get("torso_x1", w), hy + ov)
    torso, tpos = crop_mask(im, torso_box)
    save_part(f"rig_{prefix}_torso", torso)

    # Legs: split at mid-x so back leg and front leg can stride cleanly in opposite phase!
    mid_x = int(w * cuts.get("leg_split", 0.50))
    leg_ov = int(cuts.get("leg_overlap", 10))
    leg_b, lbpos = crop_mask(im, (0, hy - ov, mid_x + leg_ov, h))
    leg_f, lfpos = crop_mask(im, (mid_x - leg_ov, hy - ov, w, h))
    save_part(f"rig_{prefix}_leg_b", leg_b)
    save_part(f"rig_{prefix}_leg_f", leg_f)

    # Optional dedicated prop/arm crops (lantern/keys/scarf)
    extras = {}
    for ex_name, ex_box in cuts.get("extras", {}).items():
        part, epos = crop_mask(im, (int(w * ex_box[0]), int(h * ex_box[1]),
                                    int(w * ex_box[2]), int(h * ex_box[3])))
        save_part(f"rig_{prefix}_{ex_name}", part)
        extras[ex_name] = (epos[0], epos[1], part.width, part.height)

    print(f"rig_{prefix}: src={w}x{h} neck={ny} hip={hy} split={mid_x} "
          f"head={head.size} torso={torso.size} legB={leg_b.size} legF={leg_f.size} extras={extras}")


def main():
    # Hero (136x211): head top ~0..52, scarf trails left, coat torso ~44..136, legs ~128..211
    rig_character("hero0.png", "hero", {
        "neck": 0.24, "hip": 0.62, "overlap": 6, "leg_split": 0.46, "leg_overlap": 10,
        "extras": {
            "scarf": (0.04, 0.19, 0.44, 0.34),
        }
    })
    # Erase the flying horizontal scarf tail from rig_hero_head.png and rig_hero_torso.png
    # so ONLY rig_hero_scarf.png renders it (zero double scarf; droops naturally at idle).
    hero_src = Image.open(os.path.join(ASSETS, "hero0.png")).convert("RGBA")
    def is_scarf_red(r, g, b):
        return r > 70 and r > g * 1.75 and (r - g) > 30 and r > b * 1.85
    def is_scarf_tail(sx, sy):
        if sx >= 54 or sy < 36 or sy > 76:
            return False
        r, g, b, a = hero_src.getpixel((sx, sy))
        if a <= 10:
            return False
        # Completely detached flying tail is left of x=44 (sy<72), no coat exists there!
        if sx < 44 and sy < 72:
            return True
        # At the shoulder edge (44..53, y<=56), erase ONLY bright crimson scarf pixels & thin dark edge above shoulder
        if sx < 50 and sy <= 51 and (is_scarf_red(r, g, b) or (r < 55 and g < 40 and b < 40)):
            return True
        return False

    hpath = os.path.join(ASSETS, "rig_hero_head.png")
    him = Image.open(hpath).convert("RGBA")
    hpx = him.load()
    for py in range(him.height):
        for px in range(him.width):
            if is_scarf_tail(px, py):
                hpx[px, py] = (0, 0, 0, 0)
    him.save(hpath, optimize=True)

    htpath = os.path.join(ASSETS, "rig_hero_torso.png")
    htim = Image.open(htpath).convert("RGBA")
    htpx = htim.load()
    torso_y0 = int(211 * 0.24) - 6  # 44
    for py in range(htim.height):
        sy = py + torso_y0
        for px in range(htim.width):
            if is_scarf_tail(px, sy):
                htpx[px, py] = (0, 0, 0, 0)
    htim.save(htpath, optimize=True)

    # Also remove brown coat shoulder pixels from rig_hero_scarf.png so scarf rotates cleanly
    scpath = os.path.join(ASSETS, "rig_hero_scarf.png")
    scim = Image.open(scpath).convert("RGBA")
    scpx = scim.load()
    sc_x0, sc_y0 = int(136 * 0.04), int(211 * 0.19)  # 5, 40
    for py in range(scim.height):
        for px in range(scim.width):
            r, g, b, a = scpx[px, py]
            if a <= 10:
                continue
            sx, sy = px + sc_x0, py + sc_y0
            if sx >= 43 and sy >= 50 and not is_scarf_red(r, g, b):
                scpx[px, py] = (0, 0, 0, 0)
            elif sx >= 48 and not is_scarf_red(r, g, b):
                scpx[px, py] = (0, 0, 0, 0)
    # Remove any isolated 1-2px speck left over
    sc_copy = scim.copy().load()
    for py in range(scim.height):
        for px in range(scim.width):
            if sc_copy[px, py][3] <= 10:
                continue
            nbrs = 0
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    if dx == 0 and dy == 0:
                        continue
                    nx, ny = px + dx, py + dy
                    if 0 <= nx < scim.width and 0 <= ny < scim.height and sc_copy[nx, ny][3] > 10:
                        nbrs += 1
            if nbrs <= 1:
                scpx[px, py] = (0, 0, 0, 0)
    scim.save(scpath, optimize=True)

    # Dedicated truly upright, flat-footed idle legs (136x87) built by counter-rotating
    # hero0's back & front legs inward around the hip so BOTH boots stand planted flat on y=86,
    # blended cleanly under hero1's lower coat hem (zero heel-up passing-step illusion!).
    leg_b_im = Image.open(os.path.join(ASSETS, "rig_hero_leg_b.png")).convert("RGBA")
    leg_f_im = Image.open(os.path.join(ASSETS, "rig_hero_leg_f.png")).convert("RGBA")
    def paste_rotated_leg(canvas, leg_im, src_x0, piv_src_x, piv_src_y, angle_ccw_deg, dx=0):
        # Pad leg image centered on pivot, rotate CCW in PIL, paste back at target hip pivot.
        pw, ph = leg_im.size
        pad = 96
        tmp = Image.new("RGBA", (pad * 2, pad * 2), (0, 0, 0, 0))
        lx = int(round(pad - (piv_src_x - src_x0)))
        ly = int(round(pad - piv_src_y))
        tmp.alpha_composite(leg_im, (lx, ly))
        rot = tmp.rotate(angle_ccw_deg, resample=Image.NEAREST, expand=False)
        dest_x = int(round(piv_src_x + dx - pad))
        dest_y = int(round(piv_src_y - pad))
        # Alpha-composite clipped to canvas bounds
        ox, oy = max(0, -dest_x), max(0, -dest_y)
        cx0, cy0 = max(0, dest_x), max(0, dest_y)
        cw = min(rot.width - ox, canvas.width - cx0)
        ch = min(rot.height - oy, canvas.height - cy0)
        if cw > 0 and ch > 0:
            canvas.alpha_composite(rot.crop((ox, oy, ox + cw, oy + ch)), (cx0, cy0))

    idle_legs = Image.new("RGBA", (136, 87), (0, 0, 0, 0))
    # Rotate leg_b +20° CCW (forward/right toward center), leg_f -18° CCW (back/left toward center)
    paste_rotated_leg(idle_legs, leg_b_im, 0, 62 * 0.55, 6, +20.0, dx=+16)
    paste_rotated_leg(idle_legs, leg_f_im, 62 - 10, 62 + (136 - 62) * 0.45, 6, -18.0, dx=-18)
    # Stamp lower hip/coat overlap from hero1 so hip joint is 100% seamless
    hero1 = Image.open(os.path.join(ASSETS, "hero1.png")).convert("RGBA")
    hip_cap, _ = crop_mask(hero1, (0, 124, 136, 152))
    idle_legs.alpha_composite(hip_cap, (0, 0))
    # Ensure lowest opaque boot row sits cleanly at y=86 (floor line)
    bbox = idle_legs.getbbox()
    if bbox and bbox[3] < idle_legs.height:
        shift_y = idle_legs.height - bbox[3]
        grounded = Image.new("RGBA", idle_legs.size, (0, 0, 0, 0))
        grounded.alpha_composite(idle_legs, (0, shift_y))
        idle_legs = grounded
    save_part("rig_hero_idle_legs", idle_legs)
    print(f"rig_hero_idle_legs: size={idle_legs.size} bbox={idle_legs.getbbox()}")
    # Conductor (162x292): tall stern figure, lantern extended right (erase hanging lantern from torso!)
    rig_character("conductor0.png", "cond", {
        "neck": 0.18, "hip": 0.56, "overlap": 7, "leg_split": 0.48, "leg_overlap": 12,
        "extras": {
            "lantern": (126 / 162.0, 86 / 292.0, 1.00, 146 / 292.0),
        }
    })
    # Erase hanging lantern pixels from rig_cond_torso.png so there is NEVER a ghost second lantern
    tpath = os.path.join(ASSETS, "rig_cond_torso.png")
    tim = Image.open(tpath).convert("RGBA")
    tpx = tim.load()
    # torso_y0 = int(292*0.18) - 7 = 52 - 7 = 45
    for ty in range(tim.height):
        src_y = ty + 45
        for tx in range(tim.width):
            if (src_y >= 91 and tx >= 126) or (src_y >= 103 and tx >= 120):
                tpx[tx, ty] = (0, 0, 0, 0)
    tim.save(tpath, optimize=True)
    # Enemy 0 — Crash Passenger (164x248, bandaged limping figure)
    rig_character("enemy0_0.png", "e0", {
        "neck": 0.21, "hip": 0.58, "overlap": 6, "leg_split": 0.48, "leg_overlap": 12,
    })
    # Enemy 1 — Daughter in Red Hat (102x196, floating/skipping doll-girl)
    rig_character("enemy1_0.png", "e1", {
        "neck": 0.28, "hip": 0.62, "overlap": 6, "leg_split": 0.50, "leg_overlap": 10,
    })
    # Enemy 2 — Faceless Soldier (156x256, stiff military stomp)
    rig_character("enemy2_0.png", "e2", {
        "neck": 0.19, "hip": 0.57, "overlap": 6, "leg_split": 0.47, "leg_overlap": 12,
    })
    # Enemy 3 — Bride / Wife (176x268, tattered gown & floating veil)
    rig_character("enemy3_0.png", "e3", {
        "neck": 0.19, "hip": 0.54, "overlap": 7, "leg_split": 0.52, "leg_overlap": 16,
    })
    # Enemy 4 — Older Self (132x252, calm faceless mirror double)
    rig_character("enemy4_0.png", "e4", {
        "neck": 0.19, "hip": 0.57, "overlap": 6, "leg_split": 0.48, "leg_overlap": 12,
    })


if __name__ == "__main__":
    main()
