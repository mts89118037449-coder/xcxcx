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
    # Also prepare hero upper-back pose (hero1 has legs closer together — great neutral standing torso/legs!)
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
