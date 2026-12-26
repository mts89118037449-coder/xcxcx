#!/usr/bin/env python3
"""Визуальный аудит 9 экранов SoundAura build 265 (1220×2712, POCO X8 Pro)."""
import math
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
FONTS = ROOT / "app/src/main/res/font"
OUT_DIR = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/renders_265"
OUT_DIR.mkdir(parents=True, exist_ok=True)

W, H = 1220, 2712
DP = 2.75


def dp(v):
    return int(round(v * DP))


def font(name, sp):
    return ImageFont.truetype(str(FONTS / f"{name}.ttf"), int(round(sp * DP)))


F_B = lambda s: font("onest_bold", s)
F_SB = lambda s: font("onest_semibold", s)
F_M = lambda s: font("onest_medium", s)
F_R = lambda s: font("onest_regular", s)

BG_DEEP = (7, 6, 15)
BG_DOCK = (11, 9, 22, 238)
SURFACE_GLASS = (19, 16, 34, 204)
SURFACE_ELEVATED = (26, 22, 45, 224)
SURFACE_SHEET = (17, 14, 30, 245)
STROKE_SUBTLE = (255, 255, 255, 38)
STROKE_SOFT = (255, 255, 255, 26)
DIVIDER = (255, 255, 255, 24)
TEXT_PRIMARY = (248, 247, 252, 255)
TEXT_SECONDARY = (210, 204, 224, 255)
TEXT_TERTIARY = (176, 169, 196, 255)
TEXT_GROUP = (220, 214, 236, 255)
ACCENT = (139, 92, 246, 255)
ACCENT2 = (255, 79, 154, 255)
LAVENDER = (196, 181, 253, 255)
READABLE_ACCENT = (205, 190, 255, 255)

STATUS_H = dp(38)
GESTURE_H = dp(24)
NAV_CONTENT_H = dp(62)
MINI_H = dp(62)


def new_canvas(cover_c1=ACCENT, cover_c2=ACCENT2, film_alpha=122):
    base = Image.new("RGBA", (W, H), (*BG_DEEP, 255))
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(overlay)
    cx, cy = int(W * 0.52), int(H * 0.24)
    for arm in range(3):
        base_angle = arm * (2 * math.pi / 3)
        col = cover_c1 if arm % 2 == 0 else cover_c2
        pts = []
        for step in range(180):
            t = step / 179.0
            theta = base_angle + t * 3.8 * math.pi
            r = dp(26) + (t ** 1.25) * dp(310)
            pts.append((cx + math.cos(theta) * r, cy + math.sin(theta) * r * 0.92))
        for width_dp, alpha in ((22, 18), (11, 34), (4, 72)):
            od.line(pts, fill=(col[0], col[1], col[2], alpha), width=dp(width_dp), joint="curve")
    for rad, alpha in ((210, 20), (130, 30), (70, 40)):
        r = dp(rad)
        od.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(cover_c1[0], cover_c1[1], cover_c1[2], alpha))
    base = Image.alpha_composite(base, overlay)
    film = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    fd = ImageDraw.Draw(film)
    for y in range(0, H, 6):
        frac = y / H
        a = int(film_alpha * (0.58 + 0.42 * max(0.0, 1.0 - frac * 1.1))) if frac < 0.72 else int(min(220, film_alpha + (frac - 0.72) * 300))
        fd.rectangle([0, y, W, y + 6], fill=(7, 6, 15, min(220, a)))
    rgb = Image.alpha_composite(base, film).convert("RGB")
    return rgb, ImageDraw.Draw(rgb, "RGBA")


def glass_rect(d, box, radius_dp=20, fill=SURFACE_GLASS, stroke=STROKE_SUBTLE):
    d.rounded_rectangle(box, radius=dp(radius_dp), fill=fill, outline=stroke, width=dp(1))


def draw_chrome(d, active_tab=None, with_mini=False):
    if with_mini:
        m = dp(12)
        y_bottom = H - NAV_CONTENT_H - GESTURE_H
        top = y_bottom - MINI_H - dp(6)
        d.rounded_rectangle([m, top, W - m, top + MINI_H], radius=dp(18), fill=(22, 18, 38, 240), outline=STROKE_SUBTLE, width=dp(1))
        d.rectangle([m + dp(14), top + MINI_H - dp(3), W - m - dp(14), top + MINI_H - dp(1)], fill=(255, 255, 255, 30))
        d.rectangle([m + dp(14), top + MINI_H - dp(3), m + int((W - 2 * m) * 0.42), top + MINI_H - dp(1)], fill=ACCENT)
        d.rounded_rectangle([m + dp(9), top + dp(9), m + dp(53), top + dp(53)], radius=dp(12), fill=ACCENT)
        d.ellipse([m + dp(20), top + dp(20), m + dp(42), top + dp(42)], fill=ACCENT2)
        d.text((m + dp(64), top + dp(21)), "I Got Love", font=F_SB(15), fill=TEXT_PRIMARY, anchor="lm")
        d.text((m + dp(64), top + dp(42)), "Miyagi & Эндшпиль · FLAC", font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        for idx in range(3):
            bx = W - m - dp(24 + idx * 48)
            by = top + MINI_H // 2
            if idx == 1:
                d.ellipse([bx - dp(20), by - dp(20), bx + dp(20), by + dp(20)], outline=LAVENDER, width=dp(2))
                d.polygon([(bx - dp(5), by - dp(8)), (bx - dp(5), by + dp(8)), (bx + dp(8), by)], fill=TEXT_PRIMARY)
            else:
                d.ellipse([bx - dp(7), by - dp(7), bx + dp(7), by + dp(7)], outline=TEXT_PRIMARY, width=dp(2))

    if active_tab is not None:
        total_h = NAV_CONTENT_H + GESTURE_H
        top = H - total_h
        d.rectangle([0, top, W, H], fill=BG_DOCK)
        d.line([0, top, W, top], fill=(255, 255, 255, 28), width=dp(1))
        tabs = ["Музыка", "Медиатека", "Инстр.", "Загрузки", "Настройки"]
        slot = W / len(tabs)
        for i, label in enumerate(tabs):
            cx = int(slot * (i + 0.5))
            active = i == active_tab
            if active:
                bw = dp(34)
                d.rounded_rectangle([cx - bw // 2, top, cx + bw // 2, top + dp(2.5)], radius=dp(2), fill=LAVENDER)
                r = dp(28)
                d.ellipse([cx - r, top + dp(3), cx + r, top + dp(3) + int(r * 1.45)], fill=(139, 92, 246, 56))
            col = READABLE_ACCENT if active else (184, 178, 200, 255)
            iy = top + dp(19)
            d.ellipse([cx - dp(9), iy - dp(9), cx + dp(9), iy + dp(9)], outline=col, width=dp(2))
            if active:
                d.text((cx, top + dp(43)), label, font=F_SB(11.5), fill=col, anchor="mm")

    d.text((dp(24), dp(10)), "23:42", font=F_SB(14), fill=TEXT_PRIMARY)
    d.rounded_rectangle([W - dp(86), dp(14), W - dp(24), dp(28)], radius=dp(4), outline=TEXT_PRIMARY, width=dp(1.5))
    d.rounded_rectangle([W - dp(82), dp(17), W - dp(40), dp(25)], radius=dp(2), fill=(110, 231, 183, 255))
    r = dp(9)
    d.ellipse([W // 2 - r, dp(12), W // 2 + r, dp(12) + 2 * r], fill=(0, 0, 0, 255))
    bw, bh = dp(136), dp(4.5)
    gy = H - dp(10) - bh
    d.rounded_rectangle([W // 2 - bw // 2, gy, W // 2 + bw // 2, gy + bh], radius=bh, fill=(248, 247, 252, 185))


def render_01_home():
    img, d = new_canvas(ACCENT, ACCENT2, 110)
    y = STATUS_H + dp(14)
    d.text((dp(16), y + dp(10)), "SoundAura", font=F_B(26), fill=TEXT_PRIMARY)
    for idx in range(3):
        cx = W - dp(40 + idx * 56)
        r = dp(24)
        d.ellipse([cx - r, y + dp(24) - r, cx + r, y + dp(24) + r], fill=SURFACE_GLASS, outline=STROKE_SUBTLE, width=dp(1))
        d.ellipse([cx - dp(6), y + dp(18), cx + dp(6), y + dp(30)], outline=TEXT_PRIMARY if idx != 2 else (255, 209, 132, 255), width=dp(2))
        if idx == 2:
            d.ellipse([cx + dp(6), y + dp(2), cx + dp(25), y + dp(21)], fill=(255, 79, 154, 255))
            d.text((cx + dp(15.5), y + dp(11.5)), "3", font=F_B(11.5), fill=(255, 255, 255, 255), anchor="mm")
    y += dp(74)

    # Баннер «Моя AURA»
    d.text((dp(20), y), "Моя AURA", font=F_B(28), fill=TEXT_PRIMARY)
    y += dp(40)
    glass_rect(d, [dp(20), y, dp(190), y + dp(34)], 17, (255, 255, 255, 40), (255, 255, 255, 56))
    d.text((dp(34), y + dp(17)), "● Вечерний поток", font=F_M(13), fill=TEXT_PRIMARY, anchor="lm")
    y += dp(50)
    d.rounded_rectangle([dp(20), y, dp(164), y + dp(48)], radius=dp(24), fill=(255, 255, 255, 255))
    d.text((dp(92), y + dp(24)), "▶  Слушать", font=F_B(14.5), fill=(18, 14, 30, 255), anchor="mm")
    d.ellipse([dp(176), y, dp(224), y + dp(48)], fill=(255, 255, 255, 38), outline=(255, 255, 255, 66), width=dp(1))
    d.ellipse([dp(191), y + dp(15), dp(209), y + dp(33)], outline=TEXT_PRIMARY, width=dp(2))
    y += dp(68)

    # Сетка 2×2 быстрых плиток 64dp
    gw = (W - dp(42)) // 2
    tiles = [
        ("Любимое", "48 треков", ACCENT2),
        ("Недавние", "22 трека", (245, 158, 11, 255)),
        ("Чарт РФ", "18 треков", (239, 68, 68, 255)),
        ("Новинки", "Следим за 5", (251, 191, 36, 255)),
    ]
    for idx, (t, s, c) in enumerate(tiles):
        col_i = idx % 2
        row_i = idx // 2
        x0 = dp(16) + col_i * (gw + dp(10))
        y0 = y + row_i * dp(72)
        glass_rect(d, [x0, y0, x0 + gw, y0 + dp(64)], 16)
        d.ellipse([x0 + dp(10), y0 + dp(11), x0 + dp(52), y0 + dp(53)], fill=(c[0], c[1], c[2], 90))
        d.text((x0 + dp(62), y0 + dp(22)), t, font=F_B(15), fill=TEXT_PRIMARY, anchor="lm")
        d.text((x0 + dp(62), y0 + dp(44)), s, font=F_R(12.5), fill=TEXT_SECONDARY, anchor="lm")
    y += dp(160)

    # Заголовок секции с ОДНОЙ стрелкой ›
    d.text((dp(18), y + dp(14)), "Подборки дня", font=F_B(19), fill=TEXT_PRIMARY, anchor="lm")
    d.text((W - dp(20), y + dp(14)), "Все миксы ›", font=F_SB(14), fill=READABLE_ACCENT, anchor="rm")
    y += dp(38)
    mixes = [
        ("По настроению", "Под вечерний темп и бас", (192, 132, 252, 255)),
        ("Вспомнить", "Забытые любимые треки", (34, 211, 238, 255)),
        ("Открытия", "Свежие по вашему вкусу", (45, 212, 191, 255)),
        ("Из любимого", "Полные треки без превью", ACCENT2),
    ]
    glass_rect(d, [dp(16), y, W - dp(16), y + len(mixes) * dp(64) + dp(8)], 20)
    for i, (t, s, c) in enumerate(mixes):
        ry = y + dp(4) + i * dp(64)
        d.ellipse([dp(28), ry + dp(9), dp(74), ry + dp(55)], fill=(c[0], c[1], c[2], 95))
        d.text((dp(86), ry + dp(22)), t, font=F_SB(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(86), ry + dp(43)), s, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        d.ellipse([W - dp(64), ry + dp(14), W - dp(28), ry + dp(50)], fill=(255, 255, 255, 32), outline=(255, 255, 255, 50), width=dp(1))
        if i < len(mixes) - 1:
            d.line([dp(86), ry + dp(64), W - dp(30), ry + dp(64)], fill=DIVIDER, width=dp(1))

    draw_chrome(d, active_tab=0, with_mini=True)
    img.save(OUT_DIR / "01_home.png")


def render_02_library():
    img, d = new_canvas((56, 189, 248, 255), ACCENT, 118)
    y = STATUS_H + dp(14)
    d.text((dp(16), y + dp(10)), "Медиатека", font=F_B(26), fill=TEXT_PRIMARY)
    for idx in range(2):
        cx = W - dp(40 + idx * 56)
        r = dp(24)
        d.ellipse([cx - r, y + dp(24) - r, cx + r, y + dp(24) + r], fill=SURFACE_GLASS, outline=STROKE_SUBTLE, width=dp(1))
        if idx == 1:
            d.text((cx, y + dp(24)), "+", font=F_M(24), fill=TEXT_PRIMARY, anchor="mm")
        else:
            d.ellipse([cx - dp(6), y + dp(18), cx + dp(6), y + dp(30)], outline=TEXT_PRIMARY, width=dp(2))
    y += dp(66)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(52)], 22, (19, 16, 34, 235), (196, 181, 253, 102))
    d.text((dp(36), y + dp(26)), "Поиск в медиатеке", font=F_R(15), fill=TEXT_TERTIARY, anchor="lm")
    y += dp(66)
    cx = dp(16)
    for i, label in enumerate(["Песни", "Артисты", "Альбомы", "Плейлисты", "Скачано", "История"]):
        cw = dp(len(label) * 7.8 + 30)
        if cx + cw > W:
            break
        glass_rect(d, [cx, y, cx + cw, y + dp(40)], 20, (139, 92, 246, 95) if i == 0 else SURFACE_GLASS,
                   (196, 181, 253, 180) if i == 0 else STROKE_SUBTLE)
        d.text((cx + cw // 2, y + dp(20)), label, font=F_SB(13.5), fill=TEXT_PRIMARY if i == 0 else TEXT_SECONDARY, anchor="mm")
        cx += cw + dp(8)
    y += dp(56)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(68)], 20)
    d.rounded_rectangle([dp(30), y + dp(15), dp(68), y + dp(53)], radius=dp(12), fill=(255, 79, 154, 52), outline=(255, 79, 154, 88), width=dp(1))
    d.text((dp(82), y + dp(24)), "Твоя аура за месяц", font=F_M(16), fill=TEXT_PRIMARY, anchor="lm")
    d.text((dp(82), y + dp(46)), "Recap и колода вкуса", font=F_R(13.5), fill=TEXT_SECONDARY, anchor="lm")
    d.text((W - dp(34), y + dp(34)), "›", font=F_M(22), fill=TEXT_TERTIARY, anchor="mm")
    y += dp(80)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(76)], 20)
    d.text((dp(32), y + dp(27)), "Умный микс", font=F_B(18), fill=TEXT_PRIMARY, anchor="lm")
    d.text((dp(32), y + dp(51)), "48 треков", font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
    d.ellipse([W - dp(78), y + dp(14), W - dp(30), y + dp(62)], fill=(255, 255, 255, 255))
    d.polygon([(W - dp(59), y + dp(29)), (W - dp(59), y + dp(47)), (W - dp(44), y + dp(38))], fill=(18, 14, 30, 255))
    y += dp(90)
    glass_rect(d, [dp(16), y, dp(220), y + dp(42)], 21, (255, 255, 255, 38))
    d.text((dp(118), y + dp(21)), "Сортировка: Недавние ⌄", font=F_SB(13.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(56)
    rows = [("Тамада", "Скриптонит · 4:00"), ("Кукушка", "Кино · 6:40"), ("I Got Love", "Miyagi & Эндшпиль · 4:32"),
            ("Летний дождь", "Би-2 · 4:58"), ("Группа крови", "Кино · 4:45")]
    glass_rect(d, [dp(16), y, W - dp(16), y + len(rows) * dp(66)], 20)
    for i, (t, s) in enumerate(rows):
        ry = y + i * dp(66)
        d.rounded_rectangle([dp(28), ry + dp(9), dp(76), ry + dp(57)], radius=dp(12), fill=(56, 189, 248, 115) if i % 2 == 0 else (139, 92, 246, 125))
        d.text((dp(90), ry + dp(23)), t, font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(90), ry + dp(44)), s, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        if i < len(rows) - 1:
            d.line([dp(90), ry + dp(66), W - dp(30), ry + dp(66)], fill=DIVIDER, width=dp(1))
    draw_chrome(d, active_tab=1, with_mini=True)
    img.save(OUT_DIR / "02_library.png")


def render_03_tools():
    img, d = new_canvas(ACCENT, ACCENT2, 118)
    y = STATUS_H + dp(14)
    d.text((dp(16), y), "Инструменты", font=F_B(26), fill=TEXT_PRIMARY)
    d.text((dp(16), y + dp(34)), "Загрузка по ссылке и умные функции SoundAura", font=F_R(13.5), fill=TEXT_SECONDARY)
    y += dp(68)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(52)], 22, (19, 16, 34, 235), (196, 181, 253, 102))
    d.text((dp(36), y + dp(26)), "Ссылка или название песни", font=F_R(15), fill=TEXT_TERTIARY, anchor="lm")
    y += dp(64)
    glass_rect(d, [dp(16), y, dp(200), y + dp(48)], 22)
    d.text((dp(108), y + dp(24)), "Вставить из буфера", font=F_M(13), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(68)
    d.text((dp(16), y), "ФОРМАТ И КАЧЕСТВО", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(26)
    tw = (W - dp(32)) // 3
    for i, lab in enumerate(["Видео", "720p", "MP3"]):
        x0 = dp(16) + i * tw
        on = i == 2
        glass_rect(d, [x0, y, x0 + tw - dp(4), y + dp(48)], 16, (139, 92, 246, 102) if on else SURFACE_GLASS,
                   (196, 181, 253, 170) if on else STROKE_SUBTLE)
        d.text((x0 + (tw - dp(4)) // 2, y + dp(24)), lab, font=F_SB(13.5), fill=TEXT_PRIMARY if on else TEXT_SECONDARY, anchor="mm")
    y += dp(62)
    d.rounded_rectangle([dp(16), y, W - dp(16), y + dp(52)], radius=dp(26), fill=ACCENT)
    d.text((W // 2, y + dp(26)), "Скачать", font=F_SB(15.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(76)
    d.text((dp(16), y), "ФУНКЦИИ SOUNDAURA", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(26)
    cards = [
        ("Что играет?", "Распознать (Shazam)", (192, 132, 252, 255)),
        ("Радар новинок", "Свежие релизы", (34, 211, 238, 255)),
        ("Совместимость", "Микс 50/50 с другом", ACCENT2),
        ("Совместный зал", "Слушать вместе", ACCENT),
        ("Карта вкуса", "Твоя музыкальная ДНК", (244, 114, 182, 255)),
        ("Перенос по QR", "Профиль за 3 сек", (52, 211, 153, 255)),
        ("Будильник", "Под «Мою ауру»", (245, 158, 11, 255)),
        ("Запас в дорогу", "Офлайн-подборка", (56, 189, 248, 255)),
    ]
    cw = (W - dp(42)) // 2
    for idx, (t, s, c) in enumerate(cards):
        x0 = dp(16) + (idx % 2) * (cw + dp(10))
        y0 = y + (idx // 2) * dp(112)
        glass_rect(d, [x0, y0, x0 + cw, y0 + dp(102)], 20)
        d.ellipse([x0 + dp(14), y0 + dp(14), x0 + dp(54), y0 + dp(54)], fill=(c[0], c[1], c[2], 70))
        d.text((x0 + dp(14), y0 + dp(68)), t, font=F_SB(15), fill=TEXT_PRIMARY, anchor="lm")
        d.text((x0 + dp(14), y0 + dp(88)), s, font=F_R(12.5), fill=TEXT_SECONDARY, anchor="lm")
    draw_chrome(d, active_tab=2, with_mini=True)
    img.save(OUT_DIR / "03_tools.png")


def render_04_downloads():
    img, d = new_canvas(ACCENT, (56, 189, 248, 255), 118)
    y = STATUS_H + dp(14)
    d.text((dp(16), y), "Загрузки", font=F_B(26), fill=TEXT_PRIMARY)
    y += dp(44)
    glass_rect(d, [dp(16), y, dp(156), y + dp(48)], 22)
    d.text((dp(86), y + dp(24)), "Слушать всё", font=F_M(13.5), fill=TEXT_PRIMARY, anchor="mm")
    glass_rect(d, [dp(166), y, dp(276), y + dp(48)], 22)
    d.text((dp(221), y + dp(24)), "Очистить", font=F_M(13.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(62)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(52)], 22, (19, 16, 34, 235), (196, 181, 253, 102))
    d.text((dp(36), y + dp(26)), "Поиск в загрузках", font=F_R(15), fill=TEXT_TERTIARY, anchor="lm")
    y += dp(64)
    tw = (W - dp(32)) // 3
    for i, lab in enumerate(["Все", "Музыка", "Видео"]):
        x0 = dp(16) + i * tw
        on = i == 0
        glass_rect(d, [x0, y, x0 + tw - dp(4), y + dp(48)], 16, (139, 92, 246, 102) if on else SURFACE_GLASS,
                   (196, 181, 253, 170) if on else STROKE_SUBTLE)
        d.text((x0 + (tw - dp(4)) // 2, y + dp(24)), lab, font=F_SB(14), fill=TEXT_PRIMARY if on else TEXT_SECONDARY, anchor="mm")
    y += dp(66)
    jobs = [
        ("Miyagi & Эндшпиль — I Got Love", "Готово · FLAC 1411 kbps · 32 МБ", ACCENT),
        ("Кино — Группа крови", "Готово · MP3 320 · 9.4 МБ", ACCENT2),
        ("Скриптонит — Положение", "Скачивается · 64%", (56, 189, 248, 255)),
    ]
    for title, sub, col in jobs:
        glass_rect(d, [dp(16), y, W - dp(16), y + dp(112)], 18)
        d.rounded_rectangle([dp(28), y + dp(12), dp(76), y + dp(60)], radius=dp(14), fill=(col[0], col[1], col[2], 125))
        d.text((dp(88), y + dp(26)), title, font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(88), y + dp(48)), sub, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        for bi in range(4):
            bx = W - dp(44 + bi * 46)
            d.ellipse([bx - dp(12), y + dp(74), bx + dp(12), y + dp(98)], outline=TEXT_SECONDARY if bi else ACCENT2, width=dp(1.8))
        y += dp(122)
    draw_chrome(d, active_tab=3, with_mini=True)
    img.save(OUT_DIR / "04_downloads.png")


def render_05_settings():
    img, d = new_canvas(ACCENT, ACCENT2, 122)
    y = STATUS_H + dp(14)
    d.text((dp(16), y), "Настройки", font=F_B(26), fill=TEXT_PRIMARY)
    y += dp(52)
    groups = [
        ("ЗВУК И ПЛЕЕР", [
            ("Эквалайзер и эффекты", "Студия · +2.5 дБ бас", ACCENT),
            ("Воспроизведение", "LavaSR 75% · Восстановление Авто", ACCENT),
            ("Оформление", "Спираль из обложки · AAA", ACCENT2),
        ]),
        ("МЕДИАТЕКА И ОФЛАЙН", [
            ("Умные функции", "Карта вкуса · Радар новинок", ACCENT2),
            ("Офлайн и память", "240 МБ · Запас в дорогу", LAVENDER),
            ("Профиль и перенос", "QR-код · Резервная копия JSON", LAVENDER),
        ]),
        ("ИСТОЧНИКИ И СИСТЕМА", [
            ("Аккаунты и соцсети", "ВК, Telegram, cookies.txt", LAVENDER),
            ("О приложении и файлы", "14.2-build.265 · yt-dlp", ACCENT),
        ]),
    ]
    for gname, rows in groups:
        d.text((dp(22), y), gname, font=F_SB(13), fill=TEXT_GROUP)
        y += dp(26)
        gh = len(rows) * dp(64) + dp(8)
        glass_rect(d, [dp(16), y, W - dp(16), y + gh], 20)
        for i, (t, v, badge_c) in enumerate(rows):
            ry = y + dp(4) + i * dp(64)
            d.rounded_rectangle([dp(30), ry + dp(13), dp(68), ry + dp(51)], radius=dp(12),
                                fill=(badge_c[0], badge_c[1], badge_c[2], 56),
                                outline=(badge_c[0], badge_c[1], badge_c[2], 102), width=dp(1))
            d.text((dp(82), ry + dp(23)), t, font=F_SB(16), fill=TEXT_PRIMARY, anchor="lm")
            d.text((dp(82), ry + dp(44)), v, font=F_R(13.5), fill=TEXT_SECONDARY, anchor="lm")
            d.text((W - dp(36), ry + dp(32)), "›", font=F_M(20), fill=TEXT_TERTIARY, anchor="mm")
            if i < len(rows) - 1:
                d.line([dp(82), ry + dp(64), W - dp(30), ry + dp(64)], fill=DIVIDER, width=dp(1))
        y += gh + dp(18)
    draw_chrome(d, active_tab=4, with_mini=True)
    img.save(OUT_DIR / "05_settings.png")


def render_06_player_wave():
    img, d = new_canvas(ACCENT2, ACCENT, 95)
    y = STATUS_H + dp(12)
    glass_rect(d, [W // 2 - dp(105), y + dp(6), W // 2 + dp(105), y + dp(42)], 18)
    d.text((W // 2, y + dp(24)), "Сейчас играет", font=F_M(13.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(72)
    cs = dp(330)
    x0 = (W - cs) // 2
    d.rounded_rectangle([x0, y, x0 + cs, y + cs], radius=dp(32), fill=(52, 26, 86, 255), outline=(255, 255, 255, 42), width=dp(1))
    d.ellipse([x0 + dp(65), y + dp(65), x0 + cs - dp(65), y + cs - dp(65)], fill=ACCENT2)
    d.ellipse([x0 + dp(115), y + dp(115), x0 + cs - dp(115), y + cs - dp(115)], fill=ACCENT)
    y += cs + dp(34)
    d.text((dp(18), y), "I Got Love", font=F_B(24), fill=TEXT_PRIMARY)
    d.text((dp(18), y + dp(34)), "Miyagi & Эндшпиль", font=F_R(16), fill=(232, 228, 243, 255))
    y += dp(72)
    for bi in range(44):
        bx = dp(18) + bi * ((W - dp(36)) / 44)
        bh = dp(8 + 18 * abs(math.sin(bi * 0.45)))
        col = LAVENDER if bi < 19 else (255, 255, 255, 65)
        d.rounded_rectangle([bx, y + dp(24) - bh, bx + dp(4), y + dp(24) + bh], radius=dp(2), fill=col)
    y += dp(54)
    d.text((dp(18), y), "1:48", font=F_M(13.5), fill=TEXT_SECONDARY)
    d.text((W - dp(18), y), "4:32", font=F_M(13.5), fill=TEXT_SECONDARY, anchor="ra")
    y += dp(30)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(114)], 22, (19, 16, 34, 184), (255, 255, 255, 36))
    d.text((dp(34), y + dp(24)), "За горизонтом гаснут огни", font=F_M(14), fill=TEXT_SECONDARY, anchor="lm")
    d.text((dp(34), y + dp(56)), "И мы летим сквозь этот свет", font=F_B(19), fill=TEXT_PRIMARY, anchor="lm")
    d.text((dp(34), y + dp(88)), "Оставь сомнения позади", font=F_M(14), fill=TEXT_SECONDARY, anchor="lm")
    glass_rect(d, [W - dp(66), y + dp(6), W - dp(24), y + dp(34)], 14, (139, 92, 246, 120), (196, 181, 253, 200))
    d.text((W - dp(45), y + dp(20)), "文A", font=F_B(12), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(138)
    d.ellipse([W // 2 - dp(32), y, W // 2 + dp(32), y + dp(64)], fill=TEXT_PRIMARY)
    d.polygon([(W // 2 - dp(8), y + dp(20)), (W // 2 - dp(8), y + dp(44)), (W // 2 + dp(14), y + dp(32))], fill=(17, 17, 24, 255))
    for off in (-76, 76, -138, 138):
        cx = W // 2 + dp(off)
        d.ellipse([cx - dp(24), y + dp(8), cx + dp(24), y + dp(56)], fill=(255, 255, 255, 32))
    draw_chrome(d)
    img.save(OUT_DIR / "06_player_wave.png")


def render_07_track_actions():
    img, d = new_canvas(ACCENT, ACCENT2, 115)
    d.rectangle([0, 0, W, H], fill=(0, 0, 0, 130))
    top = dp(185)
    d.rounded_rectangle([0, top, W, H], radius=dp(28), fill=SURFACE_SHEET, outline=STROKE_SOFT, width=dp(1))
    d.rounded_rectangle([W // 2 - dp(20), top + dp(10), W // 2 + dp(20), top + dp(14)], radius=dp(2), fill=(255, 255, 255, 80))
    y = top + dp(28)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(78)], 20, SURFACE_ELEVATED)
    d.rounded_rectangle([dp(28), y + dp(12), dp(82), y + dp(66)], radius=dp(12), fill=ACCENT)
    d.text((dp(96), y + dp(29)), "I Got Love", font=F_B(17), fill=TEXT_PRIMARY, anchor="lm")
    d.text((dp(96), y + dp(52)), "Miyagi & Эндшпиль", font=F_R(13.5), fill=TEXT_SECONDARY, anchor="lm")
    y += dp(92)
    sections = [
        ("МЕДИАТЕКА", [("В любимое", ACCENT2), ("Играть следующим", ACCENT), ("Скачать", (56, 189, 248, 255))]),
        ("ФАЙЛЫ И ОФОРМЛЕНИЕ", [("Поставить на звонок", (245, 158, 11, 255)), ("Редактировать теги", LAVENDER), ("Цветные теги", ACCENT2)]),
        ("ИСПОЛНИТЕЛЬ И РЕКОМЕНДАЦИИ", [("Исполнитель: Miyagi", ACCENT), ("Радио по этой песне", LAVENDER), ("Настроить рекомендации", LAVENDER)]),
    ]
    for g, items in sections:
        d.text((dp(22), y), g, font=F_SB(13), fill=TEXT_GROUP)
        y += dp(26)
        gh = len(items) * dp(56) + dp(8)
        glass_rect(d, [dp(16), y, W - dp(16), y + gh], 20)
        for i, (lab, c) in enumerate(items):
            ry = y + dp(4) + i * dp(56)
            d.rounded_rectangle([dp(30), ry + dp(9), dp(68), ry + dp(47)], radius=dp(12), fill=(c[0], c[1], c[2], 56), outline=(c[0], c[1], c[2], 95), width=dp(1))
            d.text((dp(82), ry + dp(28)), lab, font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
            d.text((W - dp(34), ry + dp(28)), "›", font=F_M(21), fill=TEXT_TERTIARY, anchor="mm")
            if i < len(items) - 1:
                d.line([dp(82), ry + dp(56), W - dp(30), ry + dp(56)], fill=DIVIDER, width=dp(1))
        y += gh + dp(14)
    draw_chrome(d)
    img.save(OUT_DIR / "07_track_actions.png")


def render_08_equalizer():
    img, d = new_canvas(ACCENT, (56, 189, 248, 255), 125)
    y = STATUS_H + dp(14)
    d.ellipse([dp(16), y, dp(64), y + dp(48)], fill=SURFACE_GLASS, outline=STROKE_SUBTLE, width=dp(1))
    d.text((dp(40), y + dp(24)), "‹", font=F_B(24), fill=TEXT_PRIMARY, anchor="mm")
    d.text((dp(78), y + dp(24)), "Эквалайзер", font=F_B(24), fill=TEXT_PRIMARY, anchor="lm")
    d.rounded_rectangle([W - dp(68), y + dp(10), W - dp(16), y + dp(38)], radius=dp(14), fill=ACCENT)
    d.ellipse([W - dp(40), y + dp(13), W - dp(19), y + dp(35)], fill=TEXT_PRIMARY)
    y += dp(66)
    d.text((dp(18), y), "Пресет: Студия · Bluetooth Hi-Res", font=F_R(14), fill=TEXT_SECONDARY)
    y += dp(30)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(216)], 20)
    pts = [(dp(44), y + dp(96)), (dp(120), y + dp(72)), (dp(220), y + dp(112)), (dp(320), y + dp(84)), (W - dp(44), y + dp(68))]
    d.line(pts, fill=LAVENDER, width=dp(3.5), joint="curve")
    for px, py in pts:
        d.ellipse([px - dp(8), py - dp(8), px + dp(8), py + dp(8)], fill=TEXT_PRIMARY)
    y += dp(224)
    slot = (W - dp(40)) / 5
    for i, hz in enumerate(["60 Гц", "230 Гц", "910 Гц", "3.6 кГц", "14 кГц"]):
        d.text((dp(20) + slot * (i + 0.5), y + dp(10)), hz, font=F_M(12), fill=TEXT_SECONDARY, anchor="mm")
    y += dp(40)
    d.text((dp(18), y), "Эффекты звучания", font=F_B(19), fill=TEXT_PRIMARY)
    y += dp(34)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(54)], 16)
    d.text((dp(32), y + dp(27)), "Эффект звучания · Обычный  ›", font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
    y += dp(70)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(48)], 24, (139, 92, 246, 70), (196, 181, 253, 170))
    d.text((W // 2, y + dp(24)), "Импорт AutoEq · наушники", font=F_SB(14.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(62)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(54)], 16)
    d.text((dp(32), y + dp(27)), "Пресет эквалайзера · Студия  ›", font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
    y += dp(70)
    d.text((dp(22), y), "ДОПОЛНИТЕЛЬНО", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(26)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(136)], 20)
    glass_rect(d, [dp(30), y + dp(12), W - dp(30), y + dp(64)], 16)
    d.text((dp(46), y + dp(38)), "Параметрический EQ · AutoEq  ›", font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
    glass_rect(d, [dp(30), y + dp(72), W - dp(30), y + dp(124)], 16)
    d.text((dp(46), y + dp(98)), "Дополнительные настройки  +", font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
    draw_chrome(d, with_mini=True)
    img.save(OUT_DIR / "08_equalizer.png")


def render_09_releases_and_taste():
    img, d = new_canvas(ACCENT, (56, 189, 248, 255), 118)
    top = dp(104)
    d.rounded_rectangle([0, top, W, H], radius=dp(28), fill=SURFACE_SHEET, outline=STROKE_SOFT, width=dp(1))
    d.rounded_rectangle([W // 2 - dp(20), top + dp(10), W // 2 + dp(20), top + dp(14)], radius=dp(2), fill=(255, 255, 255, 80))
    y = top + dp(26)
    d.text((dp(20), y), "Карта вкуса", font=F_B(22), fill=TEXT_PRIMARY)
    d.text((dp(20), y + dp(32)), "Живая музыкальная ДНК и отслеживаемые релизы", font=F_R(13.5), fill=TEXT_SECONDARY)
    y += dp(64)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(50)], 25)
    pw = (W - dp(40)) // 3
    for i, label in enumerate(["7 дней", "30 дней", "Всё время"]):
        if i == 0:
            glass_rect(d, [dp(20), y + dp(3), dp(20) + pw, y + dp(47)], 22, (139, 92, 246, 118), (196, 181, 253, 170))
        d.text((dp(20) + i * pw + pw // 2, y + dp(25)), label, font=F_SB(13.5), fill=TEXT_PRIMARY if i == 0 else TEXT_SECONDARY, anchor="mm")
    y += dp(62)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(256)], 20, SURFACE_ELEVATED)
    rcx, rcy, rr = W // 2, y + dp(112), dp(88)
    for a0, a1, col in [(0, 150, ACCENT), (156, 250, ACCENT2), (256, 314, (56, 189, 248, 255)), (320, 353, (16, 185, 129, 255))]:
        d.arc([rcx - rr, rcy - rr, rcx + rr, rcy + rr], a0 - 90, a1 - 90, fill=(col[0], col[1], col[2], 52), width=dp(24))
        d.arc([rcx - rr, rcy - rr, rcx + rr, rcy + rr], a0 - 90, a1 - 90, fill=col, width=dp(13))
    d.text((rcx, rcy - dp(22)), "АРХЕТИП", font=F_M(12), fill=TEXT_SECONDARY, anchor="mm")
    d.text((rcx, rcy + dp(2)), "Ночной", font=F_B(15.5), fill=TEXT_PRIMARY, anchor="mm")
    d.text((rcx, rcy + dp(22)), "искатель", font=F_B(15.5), fill=TEXT_PRIMARY, anchor="mm")
    d.text((rcx, y + dp(228)), "Любите глубокий бас, свежие релизы и смелый микс", font=F_R(13), fill=TEXT_SECONDARY, anchor="mm")
    y += dp(268)
    bw = (W - dp(48)) // 3
    for i, (val, lab, col) in enumerate([("6.4 ч", "Прослушано", READABLE_ACCENT), ("124", "Средний BPM", (255, 158, 200, 255)), ("78%", "Разнообразие", (125, 211, 252, 255))]):
        x0 = dp(16) + i * (bw + dp(8))
        glass_rect(d, [x0, y, x0 + bw, y + dp(82)], 18)
        d.text((x0 + bw // 2, y + dp(30)), val, font=F_B(22), fill=col, anchor="mm")
        d.text((x0 + bw // 2, y + dp(60)), lab, font=F_M(13), fill=TEXT_SECONDARY, anchor="mm")
    y += dp(96)
    d.text((dp(20), y), "Пульс недели", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(32)
    ch = dp(128)
    glass_rect(d, [dp(16), y, W - dp(16), y + ch], 20)
    vals = [4, 7, 3, 9, 6, 12, 8]
    days = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"]
    slot = (W - dp(56)) / 7
    pts = []
    for i, v in enumerate(vals):
        cx = int(dp(28) + slot * (i + 0.5))
        bh = int(dp(70) * v / 12)
        bt = y + dp(94) - bh
        d.rounded_rectangle([cx - dp(12), bt, cx + dp(12), y + dp(94)], radius=dp(12), fill=ACCENT2 if i == 6 else ACCENT)
        d.text((cx, y + dp(110)), days[i], font=F_M(12), fill=TEXT_SECONDARY, anchor="mm")
        d.text((cx, bt - dp(10)), str(v), font=F_SB(12), fill=TEXT_PRIMARY, anchor="mm")
        pts.append((cx, bt))
    d.line(pts, fill=LAVENDER, width=dp(2))
    btn2_y = H - GESTURE_H - dp(62)
    btn1_y = btn2_y - dp(60)
    d.rounded_rectangle([dp(16), btn1_y, W - dp(16), btn1_y + dp(52)], radius=dp(26), fill=ACCENT)
    d.text((W // 2, btn1_y + dp(26)), "Слушать микс по моей ДНК", font=F_B(15.5), fill=TEXT_PRIMARY, anchor="mm")
    glass_rect(d, [dp(16), btn2_y, W - dp(16), btn2_y + dp(48)], 24, (255, 255, 255, 38), STROKE_SUBTLE)
    d.text((W // 2, btn2_y + dp(24)), "Поделиться карточкой", font=F_SB(14.5), fill=TEXT_PRIMARY, anchor="mm")
    draw_chrome(d)
    img.save(OUT_DIR / "09_releases_and_taste.png")


if __name__ == "__main__":
    render_01_home()
    render_02_library()
    render_03_tools()
    render_04_downloads()
    render_05_settings()
    render_06_player_wave()
    render_07_track_actions()
    render_08_equalizer()
    render_09_releases_and_taste()
    print(f"Rendered 9 screens to {OUT_DIR}")
