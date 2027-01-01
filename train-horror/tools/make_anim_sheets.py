#!/usr/bin/env python3
"""Renders build/render_anim_json/*.json frames and stitches 3 labeled contact sheets
into build/renders/: anim_hero.png, anim_monsters.png, anim_conductor.png.
"""
import json
import os
import sys
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import render_preview as rp

ANIM_DIR = os.path.join(ROOT, "build", "render_anim_json")
OUT_DIR = os.path.join(ROOT, "build", "renders")
FONT = ImageFont.truetype("/system/fonts/DroidSans-Bold.ttf", 18)


def render_crop(json_name, crop_box, tile_size):
    with open(os.path.join(ANIM_DIR, json_name), "r", encoding="utf-8") as f:
        data = json.load(f)
    full = rp.render_cmds(data)
    sub = full.crop(crop_box).resize(tile_size, Image.LANCZOS)
    return sub


def make_sheet(title, items, cols, crop_box, tile_size, out_name):
    rows = (len(items) + cols - 1) // cols
    tw, th = tile_size
    pad = 12
    header = 44
    lbl_h = 28
    W = pad + cols * (tw + pad)
    H = header + pad + rows * (th + lbl_h + pad)
    sheet = Image.new("RGB", (W, H), (12, 16, 24))
    dr = ImageDraw.Draw(sheet)
    dr.text((pad + 6, 12), title, font=FONT, fill=(255, 201, 92))
    for i, (label, jname, custom_crop) in enumerate(items):
        r = i // cols
        c = i % cols
        x = pad + c * (tw + pad)
        y = header + pad + r * (th + lbl_h + pad)
        im = render_crop(jname, custom_crop or crop_box, tile_size)
        sheet.paste(im, (x, y))
        dr.rectangle([x - 1, y - 1, x + tw, y + th], outline=(217, 164, 74), width=1)
        dr.text((x + 6, y + th + 4), label, font=FONT, fill=(242, 237, 228))
    out_p = os.path.join(OUT_DIR, out_name)
    sheet.save(out_p, optimize=True)
    print(f"sheet -> {out_p} ({sheet.size})")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    files = sorted(f for f in os.listdir(ANIM_DIR) if f.endswith(".json"))

    hero_files = [f for f in files if f.startswith("hero_")]
    hero_items = []
    for f in hero_files:
        lbl = f[len("hero_"):-5]
        cbox = (40, 390, 440, 665) if "hide" in lbl else (440, 290, 860, 655)
        hero_items.append((lbl, f, cbox))
    make_sheet("HERO RIG ANIMATIONS (16 poses)", hero_items, 4, (440, 290, 860, 655), (260, 220), "anim_hero.png")

    mon_files = [f for f in files if f.startswith("mon_")]
    mon_items = [(f[len("mon_"):-5], f, None) for f in mon_files]
    make_sheet("5 MONSTERS x 5 STATES (Soldier, Wife, Daughter, Passenger, Double)", mon_items, 5, (530, 245, 910, 655), (230, 240), "anim_monsters.png")

    cond_files = [f for f in files if f.startswith("cond_")]
    cond_items = []
    for f in cond_files:
        lbl = f[len("cond_"):-5]
        cbox = (330, 230, 760, 655) if "search" in lbl else (510, 230, 940, 655)
        cond_items.append((lbl, f, cbox))
    make_sheet("CONDUCTOR RIG ANIMATIONS (7 poses)", cond_items, 4, (510, 230, 940, 655), (260, 250), "anim_conductor.png")

    idle_files = [f for f in files if f.startswith("idle_")]
    if idle_files:
        idle_items = []
        for f in idle_files:
            lbl = f[len("idle_"):-5]
            cbox = (520, 240, 900, 655) if lbl.startswith(("c", "m")) else (480, 300, 800, 655)
            idle_items.append((lbl, f, cbox))
        make_sheet("ALL CHARACTERS AT REST (IDLE CHECK — Hero, Controller, 5 Monsters)", idle_items, 4, (480, 260, 860, 655), (240, 240), "anim_idle_all.png")

    tr_files = [f for f in files if f.startswith("tr_")]
    if tr_files:
        tr_items = []
        for f in tr_files:
            lbl = f[len("tr_"):-5]
            if lbl.startswith("hide"):
                cbox = (40, 380, 460, 665)
            elif lbl.startswith("door"):
                cbox = (365, 225, 745, 655)
            elif lbl.startswith("pick"):
                cbox = (460, 310, 820, 655)
            else:
                cbox = (290, 245, 760, 655)
            tr_items.append((lbl, f, cbox))
        make_sheet("PHYSICAL TRANSITIONS (Full-Scale Hide Climb, Door 4-Phase, Pickup, Combat)", tr_items, 6, (290, 245, 760, 655), (200, 195), "anim_transitions.png")

    atk_files = [f for f in files if f.startswith("atk_")]
    if atk_files:
        atk_items = [(f[len("atk_"):-5], f, (340, 250, 820, 655)) for f in atk_files]
        make_sheet("HERO ATTACK CONTACT SHEET (Pipe, Axe, Knife, Fist — Ready / Windup / Arc / Contact)", atk_items, 4, (340, 250, 820, 655), (260, 215), "anim_attack_hero.png")

    hide_files = [f for f in files if f.startswith("tr_hide_")]
    if hide_files:
        h_items = [(f[len("tr_"):-5], f, (30, 360, 470, 665)) for f in hide_files]
        make_sheet("FULL-SCALE HIDE UNDER BUNK (#35 — ZERO SHRINKING + OCCLUSION)", h_items, 3, (30, 360, 470, 665), (340, 235), "anim_hide_fullscale.png")


if __name__ == "__main__":
    main()
