#!/usr/bin/env python3
"""Визуальный аудит 6 ключевых экранов SoundAura build 260 (1220×2712, POCO X8 Pro)."""
import math
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
FONTS = ROOT / "app/src/main/res/font"
OUT_DIR = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/renders_audit"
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
NAV_CONTENT_H = dp(60)
MINI_H = dp(64)


def new_canvas(cover_c1=ACCENT, cover_c2=ACCENT2, film_alpha=122):
    base = Image.new("RGBA", (W, H), (*BG_DEEP, 255))
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(overlay)
    cx, cy = int(W * 0.52), int(H * 0.24)
    # Фирменная спираль (не дым): чёткие светящиеся дуги в цветах обложки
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
    # RGB + Draw(mode='RGBA') даёт корректное alpha-смешивание как в Android Canvas!
    rgb = Image.alpha_composite(base, film).convert("RGB")
    return rgb, ImageDraw.Draw(rgb, "RGBA")


def glass_rect(d, box, radius_dp=20, fill=SURFACE_GLASS, stroke=STROKE_SUBTLE):
    d.rounded_rectangle(box, radius=dp(radius_dp), fill=fill, outline=stroke, width=dp(1))


def draw_chrome(d, active_tab=None, with_mini=False):
    if with_mini:
        m = dp(10)
        y_bottom = H - NAV_CONTENT_H - GESTURE_H
        top = y_bottom - MINI_H - dp(6)
        d.rounded_rectangle([m, top, W - m, top + MINI_H], radius=dp(18), fill=(22, 18, 38, 240), outline=STROKE_SUBTLE, width=dp(1))
        d.rectangle([m + dp(16), top + MINI_H - dp(3), W - m - dp(16), top + MINI_H - dp(1)], fill=(255, 255, 255, 30))
        d.rectangle([m + dp(16), top + MINI_H - dp(3), m + int((W - 2 * m) * 0.42), top + MINI_H - dp(1)], fill=ACCENT)
        d.rounded_rectangle([m + dp(10), top + dp(8), m + dp(58), top + dp(56)], radius=dp(11), fill=ACCENT)
        d.ellipse([m + dp(22), top + dp(20), m + dp(46), top + dp(44)], fill=ACCENT2)
        d.text((m + dp(70), top + dp(21)), "I Got Love", font=F_SB(15), fill=TEXT_PRIMARY, anchor="lm")
        d.text((m + dp(70), top + dp(42)), "Miyagi & Эндшпиль · Lmusic 320", font=F_R(12.5), fill=TEXT_SECONDARY, anchor="lm")
        d.ellipse([W - m - dp(54), top + dp(12), W - m - dp(14), top + dp(52)], outline=LAVENDER, width=dp(2.5))
        d.polygon([(W - m - dp(38), top + dp(24)), (W - m - dp(38), top + dp(40)), (W - m - dp(26), top + dp(32))], fill=TEXT_PRIMARY)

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
            col = LAVENDER if active else (175, 166, 191, 255)
            iy = top + dp(19)
            d.ellipse([cx - dp(9), iy - dp(9), cx + dp(9), iy + dp(9)], outline=col, width=dp(2))
            if active:
                d.text((cx, top + dp(42)), label, font=F_SB(11), fill=col, anchor="mm")

    d.text((dp(24), dp(10)), "23:42", font=F_SB(14), fill=TEXT_PRIMARY)
    d.rounded_rectangle([W - dp(86), dp(14), W - dp(24), dp(28)], radius=dp(4), outline=TEXT_PRIMARY, width=dp(1.5))
    d.rounded_rectangle([W - dp(82), dp(17), W - dp(40), dp(25)], radius=dp(2), fill=(110, 231, 183, 255))
    r = dp(9)
    d.ellipse([W // 2 - r, dp(12), W // 2 + r, dp(12) + 2 * r], fill=(0, 0, 0, 255))
    bw, bh = dp(136), dp(4.5)
    gy = H - dp(10) - bh
    d.rounded_rectangle([W // 2 - bw // 2, gy, W // 2 + bw // 2, gy + bh], radius=bh, fill=(248, 247, 252, 185))


def render_01_home():
    img, d = new_canvas((139, 92, 246, 255), (255, 79, 154, 255), 110)
    y = STATUS_H + dp(16)
    d.text((dp(18), y), "SoundAura", font=F_B(26), fill=TEXT_PRIMARY)
    for idx in range(3):
        cx = W - dp(40 + idx * 56)
        r = dp(22)
        d.ellipse([cx - r, y + dp(16) - r, cx + r, y + dp(16) + r], fill=SURFACE_GLASS, outline=STROKE_SUBTLE, width=dp(1))
        d.ellipse([cx - dp(6), y + dp(10), cx + dp(6), y + dp(22)], outline=TEXT_PRIMARY if idx != 2 else (255, 209, 132, 255), width=dp(2))
    y += dp(76)

    hero_h = dp(164)
    glass_rect(d, [dp(16), y, W - dp(16), y + hero_h], 26, (28, 18, 52, 206), (196, 181, 253, 88))
    d.text((dp(36), y + dp(24)), "МОЯ AURA · ГОТОВА", font=F_SB(12), fill=READABLE_ACCENT)
    d.text((dp(36), y + dp(50)), "Слушать сразу", font=F_B(26), fill=TEXT_PRIMARY)
    d.text((dp(36), y + dp(94)), "Полные треки без превью · РФ без VPN", font=F_R(13.5), fill=TEXT_SECONDARY)
    bx1, by1 = W - dp(104), y + hero_h // 2 - dp(34)
    d.ellipse([bx1, by1, bx1 + dp(68), by1 + dp(68)], fill=ACCENT)
    d.polygon([(bx1 + dp(27), by1 + dp(20)), (bx1 + dp(27), by1 + dp(48)), (bx1 + dp(49), by1 + dp(34))], fill=(255, 255, 255, 255))
    y += hero_h + dp(16)

    gw = (W - dp(44)) // 2
    for i, (title, sub, col) in enumerate([
        ("Новинки", "Следим за 5 · чарт РФ: 18", (255, 209, 132, 255)),
        ("Карта вкуса", "Ночной искатель · 124 BPM", LAVENDER),
    ]):
        x0 = dp(16) + i * (gw + dp(12))
        glass_rect(d, [x0, y, x0 + gw, y + dp(102)], 20)
        d.text((x0 + dp(16), y + dp(22)), title, font=F_SB(17), fill=TEXT_PRIMARY)
        d.text((x0 + dp(16), y + dp(54)), sub, font=F_R(12.5), fill=TEXT_SECONDARY)
        d.rounded_rectangle([x0 + dp(16), y + dp(80), x0 + dp(64), y + dp(85)], radius=dp(3), fill=col)
    y += dp(128)

    d.text((dp(20), y), "Недавно звучало", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(38)
    tracks = [
        ("Кукушка", "Кино · Lossless FLAC"),
        ("Тамада", "Скриптонит · Muzmo 320"),
        ("Звезда по имени Солнце", "Кино · Память телефона"),
        ("I Got Love", "Miyagi & Эндшпиль · Zaycev 320"),
        ("Северная страна", "Би-2 · Hitmotop 320"),
    ]
    glass_rect(d, [dp(16), y, W - dp(16), y + len(tracks) * dp(66)], 20)
    for idx, (t, a) in enumerate(tracks):
        ry = y + idx * dp(66)
        c = ACCENT if idx % 2 == 0 else ACCENT2
        d.rounded_rectangle([dp(30), ry + dp(10), dp(76), ry + dp(56)], radius=dp(11), fill=(c[0], c[1], c[2], 140))
        d.text((dp(90), ry + dp(22)), t, font=F_SB(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(90), ry + dp(44)), a, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        if idx < len(tracks) - 1:
            d.line([dp(90), ry + dp(66), W - dp(30), ry + dp(66)], fill=DIVIDER, width=dp(1))

    draw_chrome(d, active_tab=0, with_mini=True)
    img.save(OUT_DIR / "01_home_nav.png")


def render_02_settings():
    img, d = new_canvas((139, 92, 246, 255), (255, 79, 154, 255), 122)
    y = STATUS_H + dp(16)
    d.text((dp(18), y), "Настройки", font=F_B(26), fill=TEXT_PRIMARY)
    y += dp(56)
    groups = [
        ("ЗВУК И ВОСПРОИЗВЕДЕНИЕ", [
            ("ИИ-апскейл LavaSR", "Включён · 75% · авто-обход lossless", ACCENT),
            ("Эквалайзер и эффекты", "Пресет: Студия · +2.5 дБ бас", ACCENT),
            ("Качество и старт", "Только полные треки, без превью", ACCENT),
        ]),
        ("ИСТОЧНИКИ БЕЗ VPN", [
            ("Российские каталоги", "8 живых источников: Hitmotop, Lmusic, Muzmo…", LAVENDER),
            ("ВКонтакте и Telegram", "Токены зашифрованы в Android Keystore", LAVENDER),
            ("Состояние источников", "Без VPN · автоподбор под сеть", LAVENDER),
        ]),
        ("ИНТЕРФЕЙС И МЕДИАТЕКА", [
            ("Внешний вид", "Спираль из обложки · контраст AAA", ACCENT2),
            ("Новинки и подписки", "Следим за 5 артистами", ACCENT2),
        ]),
    ]
    for gname, rows in groups:
        d.text((dp(22), y), gname, font=F_SB(13), fill=TEXT_GROUP)
        y += dp(26)
        gh = len(rows) * dp(66) + dp(8)
        glass_rect(d, [dp(16), y, W - dp(16), y + gh], 20)
        for i, (t, v, badge_c) in enumerate(rows):
            ry = y + dp(4) + i * dp(66)
            d.rounded_rectangle([dp(30), ry + dp(13), dp(70), ry + dp(53)], radius=dp(12),
                                fill=(badge_c[0], badge_c[1], badge_c[2], 56),
                                outline=(badge_c[0], badge_c[1], badge_c[2], 102), width=dp(1))
            d.text((dp(84), ry + dp(23)), t, font=F_SB(16), fill=TEXT_PRIMARY, anchor="lm")
            d.text((dp(84), ry + dp(45)), v, font=F_R(13.5), fill=TEXT_SECONDARY, anchor="lm")
            d.text((W - dp(38), ry + dp(33)), "›", font=F_M(22), fill=TEXT_TERTIARY, anchor="mm")
            if i < len(rows) - 1:
                d.line([dp(84), ry + dp(66), W - dp(30), ry + dp(66)], fill=DIVIDER, width=dp(1))
        y += gh + dp(20)
    draw_chrome(d, active_tab=4, with_mini=True)
    img.save(OUT_DIR / "02_settings.png")


def render_03_library():
    img, d = new_canvas((56, 189, 248, 255), (139, 92, 246, 255), 118)
    y = STATUS_H + dp(16)
    d.text((dp(18), y), "Медиатека", font=F_B(26), fill=TEXT_PRIMARY)
    y += dp(52)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(52)], 22, (19, 16, 34, 235), (196, 181, 253, 102))
    d.text((dp(36), y + dp(26)), "Поиск в медиатеке", font=F_R(15), fill=TEXT_TERTIARY, anchor="lm")
    y += dp(68)
    cx = dp(16)
    for i, label in enumerate(["Любимое", "Плейлисты", "Скачано", "История"]):
        cw = dp(102)
        glass_rect(d, [cx, y, cx + cw, y + dp(40)], 20, (139, 92, 246, 95) if i == 0 else SURFACE_GLASS,
                   (196, 181, 253, 180) if i == 0 else STROKE_SUBTLE)
        d.text((cx + cw // 2, y + dp(20)), label, font=F_SB(13), fill=TEXT_PRIMARY, anchor="mm")
        cx += cw + dp(8)
    y += dp(60)
    rows = [
        ("Тамада", "Скриптонит · 4:00"),
        ("Кукушка", "Кино · 6:40 · FLAC"),
        ("I Got Love", "Miyagi & Эндшпиль · 4:32"),
        ("Летний дождь", "Би-2 · 4:58"),
        ("Улица Роз", "Ария · 5:55"),
        ("Группа крови", "Кино · 4:45"),
        ("Kosandra", "Miyagi & Andy Panda · 3:40"),
    ]
    glass_rect(d, [dp(16), y, W - dp(16), y + len(rows) * dp(68)], 20)
    for i, (t, s) in enumerate(rows):
        ry = y + i * dp(68)
        c = (56, 189, 248, 120) if i % 2 == 0 else (139, 92, 246, 130)
        d.rounded_rectangle([dp(30), ry + dp(10), dp(78), ry + dp(58)], radius=dp(12), fill=c)
        d.text((dp(94), ry + dp(24)), t, font=F_SB(16), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(94), ry + dp(46)), s, font=F_R(13.5), fill=TEXT_SECONDARY, anchor="lm")
        if i < len(rows) - 1:
            d.line([dp(94), ry + dp(68), W - dp(30), ry + dp(68)], fill=DIVIDER, width=dp(1))
    draw_chrome(d, active_tab=1, with_mini=True)
    img.save(OUT_DIR / "03_library.png")


def render_04_player_menu():
    img, d = new_canvas((255, 79, 154, 255), (139, 92, 246, 255), 110)
    cx, cy, r = W // 2, STATUS_H + dp(120), dp(82)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=ACCENT2, width=dp(6))
    d.ellipse([cx - r + dp(12), cy - r + dp(12), cx + r - dp(12), cy + r - dp(12)], fill=(70, 34, 96, 230))
    d.rectangle([0, 0, W, H], fill=(0, 0, 0, 125))
    sheet_top = dp(228)
    d.rounded_rectangle([0, sheet_top, W, H], radius=dp(28), fill=SURFACE_SHEET, outline=STROKE_SOFT, width=dp(1))
    d.rounded_rectangle([W // 2 - dp(20), sheet_top + dp(10), W // 2 + dp(20), sheet_top + dp(14)], radius=dp(2), fill=(255, 255, 255, 80))
    y = sheet_top + dp(28)
    d.text((dp(20), y), "I Got Love", font=F_B(22), fill=TEXT_PRIMARY)
    y += dp(38)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(76)], 20, SURFACE_ELEVATED)
    d.rounded_rectangle([dp(28), y + dp(12), dp(80), y + dp(64)], radius=dp(12), fill=ACCENT)
    d.text((dp(94), y + dp(27)), "Miyagi  ·  Эндшпиль", font=F_SB(14.5), fill=READABLE_ACCENT, anchor="lm")
    d.text((dp(94), y + dp(50)), "Lmusic · MP3 320 kbps", font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
    y += dp(90)
    qw = (W - dp(56)) // 4
    for i, label in enumerate(["Очередь", "Источник", "Звук", "Текст"]):
        x0 = dp(16) + i * (qw + dp(8))
        glass_rect(d, [x0, y, x0 + qw, y + dp(62)], 16, (139, 92, 246, 72) if i == 2 else SURFACE_GLASS,
                   (196, 181, 253, 155) if i == 2 else STROKE_SUBTLE)
        d.ellipse([x0 + qw // 2 - dp(8), y + dp(16), x0 + qw // 2 + dp(8), y + dp(32)], outline=TEXT_PRIMARY if i == 2 else TEXT_SECONDARY, width=dp(2))
        d.text((x0 + qw // 2, y + dp(46)), label, font=F_M(12.5), fill=TEXT_PRIMARY if i == 2 else TEXT_SECONDARY, anchor="mm")
    y += dp(78)
    d.text((dp(22), y), "ЗВУК И ПОТОК", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(26)
    gh = dp(116) + 3 * dp(56)
    glass_rect(d, [dp(16), y, W - dp(16), y + gh], 20)
    d.text((dp(32), y + dp(24)), "ИИ-апскейл LavaSR", font=F_SB(15.5), fill=TEXT_PRIMARY, anchor="lm")
    d.text((dp(32), y + dp(46)), "Активен · 44.1 / 48 кГц · авто-обход lossless", font=F_R(12.5), fill=TEXT_SECONDARY, anchor="lm")
    seg_y = y + dp(64)
    glass_rect(d, [dp(30), seg_y, W - dp(30), seg_y + dp(40)], 14, (255, 255, 255, 26), STROKE_SOFT)
    sw = (W - dp(68)) // 2
    glass_rect(d, [dp(34) + sw, seg_y + dp(3), W - dp(34), seg_y + dp(37)], 11, (139, 92, 246, 118), (196, 181, 253, 185))
    d.text((dp(34) + sw // 2, seg_y + dp(20)), "Выкл", font=F_SB(13.5), fill=TEXT_SECONDARY, anchor="mm")
    d.text((dp(34) + sw + sw // 2, seg_y + dp(20)), "LavaSR · 75%", font=F_SB(13.5), fill=TEXT_PRIMARY, anchor="mm")
    d.line([dp(30), y + dp(116), W - dp(30), y + dp(116)], fill=DIVIDER, width=dp(1))
    for i, (t, v) in enumerate([("Эквалайзер", "Студия"), ("Перемешать", "Выключено"), ("Таймер сна", "Выключен")]):
        ry = y + dp(116) + i * dp(56)
        d.rounded_rectangle([dp(30), ry + dp(12), dp(62), ry + dp(44)], radius=dp(10), fill=(139, 92, 246, 48))
        d.text((dp(76), ry + dp(20)), t, font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(76), ry + dp(40)), v, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        if i < 2:
            d.line([dp(76), ry + dp(56), W - dp(30), ry + dp(56)], fill=DIVIDER, width=dp(1))
    y += gh + dp(16)
    d.text((dp(22), y), "ТРЕК И ПОХОЖЕЕ", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(26)
    glass_rect(d, [dp(16), y, W - dp(16), y + 2 * dp(56)], 20)
    for i, t in enumerate(["Радио трека", "Добавить в плейлист"]):
        ry = y + i * dp(56)
        d.rounded_rectangle([dp(30), ry + dp(12), dp(62), ry + dp(44)], radius=dp(10), fill=(255, 79, 154, 48))
        d.text((dp(76), ry + dp(28)), t, font=F_M(15.5), fill=TEXT_PRIMARY, anchor="lm")
        if i == 0:
            d.line([dp(76), ry + dp(56), W - dp(30), ry + dp(56)], fill=DIVIDER, width=dp(1))
    draw_chrome(d)
    img.save(OUT_DIR / "04_player_menu.png")


def render_05_new_releases():
    img, d = new_canvas((255, 209, 132, 255), (139, 92, 246, 255), 118)
    sheet_top = dp(128)
    d.rounded_rectangle([0, sheet_top, W, H], radius=dp(28), fill=SURFACE_SHEET, outline=STROKE_SOFT, width=dp(1))
    d.rounded_rectangle([W // 2 - dp(20), sheet_top + dp(10), W // 2 + dp(20), sheet_top + dp(14)], radius=dp(2), fill=(255, 255, 255, 80))
    y = sheet_top + dp(28)
    d.text((dp(20), y), "Новинки", font=F_B(22), fill=TEXT_PRIMARY)
    d.text((dp(20), y + dp(32)), "Видно, за кем мы следим и почему появился каждый релиз", font=F_R(13.5), fill=TEXT_SECONDARY)
    y += dp(70)
    d.text((dp(20), y), "КОГО ОТСЛЕЖИВАЕМ (2)", font=F_SB(13), fill=TEXT_GROUP)
    y += dp(28)
    cx = dp(16)
    for label, active, wdp in [("Miyagi · Подписка  ×", True, 160), ("Кино · Любимое", False, 130), ("+ Добавить", False, 108)]:
        cw = dp(wdp)
        glass_rect(d, [cx, y, cx + cw, y + dp(40)], 20, (139, 92, 246, 72) if active else SURFACE_GLASS,
                   (196, 181, 253, 150) if active else STROKE_SUBTLE)
        d.text((cx + cw // 2, y + dp(20)), label, font=F_M(12.5), fill=TEXT_PRIMARY, anchor="mm")
        cx += cw + dp(8)
    y += dp(64)
    d.text((dp(20), y), "От ваших исполнителей", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(36)
    glass_rect(d, [dp(16), y, W - dp(16), y + dp(122)], 20)
    d.text((dp(32), y + dp(26)), "За последние 60 дней у отслеживаемых", font=F_R(14), fill=TEXT_SECONDARY)
    d.text((dp(32), y + dp(46)), "артистов новых релизов нет.", font=F_R(14), fill=TEXT_SECONDARY)
    bw = (W - dp(72)) // 2
    glass_rect(d, [dp(32), y + dp(72), dp(32) + bw, y + dp(112)], 20, (255, 255, 255, 38), STROKE_SUBTLE)
    d.text((dp(32) + bw // 2, y + dp(92)), "Добавить артиста", font=F_SB(13.5), fill=TEXT_PRIMARY, anchor="mm")
    glass_rect(d, [dp(40) + bw, y + dp(72), W - dp(32), y + dp(112)], 20, (255, 255, 255, 28), STROKE_SUBTLE)
    d.text((dp(40) + bw + bw // 2, y + dp(92)), "Последние релизы", font=F_SB(13.5), fill=TEXT_PRIMARY, anchor="mm")
    y += dp(144)

    d.text((dp(20), y), "Свежее в чарте РФ и по вкусу", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(36)
    chart_rows = [
        ("Небо на ладони", "Новый Артист · 2026-12-20", "Новинка чарта РФ", (255, 255, 255, 38)),
        ("Тёплый ветер", "Артист · 2026-12-18", "Похоже на ваш вкус", (56, 189, 248, 56)),
        ("Огни ночи", "Исполнитель · 2026-12-15", "Новинка чарта РФ", (255, 255, 255, 38)),
        ("Миражи", "Группа · 2026-12-12", "Новинка чарта РФ", (255, 255, 255, 38)),
    ]
    glass_rect(d, [dp(16), y, W - dp(16), y + len(chart_rows) * dp(78)], 20)
    for i, (t, s, badge, bf) in enumerate(chart_rows):
        ry = y + i * dp(78)
        d.rounded_rectangle([dp(30), ry + dp(14), dp(80), ry + dp(64)], radius=dp(11), fill=(139, 92, 246, 125))
        d.text((dp(94), ry + dp(20)), t, font=F_SB(15.5), fill=TEXT_PRIMARY, anchor="lm")
        d.text((dp(94), ry + dp(40)), s, font=F_R(13), fill=TEXT_SECONDARY, anchor="lm")
        glass_rect(d, [dp(94), ry + dp(51), dp(240), ry + dp(70)], 10, bf, STROKE_SOFT)
        d.text((dp(167), ry + dp(60.5)), badge, font=F_M(11.5), fill=TEXT_PRIMARY, anchor="mm")
        if i < len(chart_rows) - 1:
            d.line([dp(94), ry + dp(78), W - dp(30), ry + dp(78)], fill=DIVIDER, width=dp(1))

    btn_y = H - GESTURE_H - dp(72)
    d.rounded_rectangle([dp(16), btn_y, W - dp(16), btn_y + dp(52)], radius=dp(26), fill=ACCENT)
    d.text((W // 2, btn_y + dp(26)), "Обновить новинки", font=F_B(15.5), fill=(255, 255, 255, 255), anchor="mm")
    draw_chrome(d)
    img.save(OUT_DIR / "05_new_releases.png")


def render_06_taste_map():
    img, d = new_canvas((139, 92, 246, 255), (56, 189, 248, 255), 118)
    sheet_top = dp(104)
    d.rounded_rectangle([0, sheet_top, W, H], radius=dp(28), fill=SURFACE_SHEET, outline=STROKE_SOFT, width=dp(1))
    d.rounded_rectangle([W // 2 - dp(20), sheet_top + dp(10), W // 2 + dp(20), sheet_top + dp(14)], radius=dp(2), fill=(255, 255, 255, 80))
    y = sheet_top + dp(26)
    d.text((dp(20), y), "Карта вкуса", font=F_B(22), fill=TEXT_PRIMARY)
    d.text((dp(20), y + dp(32)), "Живая музыкальная ДНК по истории и лайкам", font=F_R(13.5), fill=TEXT_SECONDARY)
    y += dp(64)

    glass_rect(d, [dp(16), y, W - dp(16), y + dp(46)], 23, SURFACE_GLASS)
    pw = (W - dp(40)) // 3
    for i, label in enumerate(["7 дней", "30 дней", "Всё время"]):
        if i == 0:
            glass_rect(d, [dp(20), y + dp(3), dp(20) + pw, y + dp(43)], 20, (139, 92, 246, 118), (196, 181, 253, 170))
        d.text((dp(20) + i * pw + pw // 2, y + dp(23)), label, font=F_SB(13.5), fill=TEXT_PRIMARY if i == 0 else TEXT_SECONDARY, anchor="mm")
    y += dp(58)

    # Обновлённое кольцо TasteRadarView: 248dp, stroke 14dp, 2 строки внутри круга (без наложения!)
    radar_h = dp(264)
    glass_rect(d, [dp(16), y, W - dp(16), y + radar_h], 20, SURFACE_ELEVATED)
    rcx, rcy, rr = W // 2, y + dp(116), dp(92)
    segs = [
        (0, 152, (139, 92, 246, 255)),
        (158, 252, (255, 79, 154, 255)),
        (258, 314, (56, 189, 248, 255)),
        (320, 353, (16, 185, 129, 255)),
    ]
    for a0, a1, col in segs:
        d.arc([rcx - rr, rcy - rr, rcx + rr, rcy + rr], a0 - 90, a1 - 90, fill=(col[0], col[1], col[2], 52), width=dp(24))
        d.arc([rcx - rr, rcy - rr, rcx + rr, rcy + rr], a0 - 90, a1 - 90, fill=col, width=dp(13))
    d.text((rcx, rcy - dp(24)), "АРХЕТИП", font=F_M(11.5), fill=TEXT_SECONDARY, anchor="mm")
    d.text((rcx, rcy + dp(1)), "Ночной", font=F_B(15.5), fill=TEXT_PRIMARY, anchor="mm")
    d.text((rcx, rcy + dp(21)), "искатель", font=F_B(15.5), fill=TEXT_PRIMARY, anchor="mm")
    d.text((rcx, y + dp(232)), "Любите глубокий бас, свежие релизы и смелый микс жанров", font=F_R(12.5), fill=TEXT_SECONDARY, anchor="mm")
    y += radar_h + dp(12)

    bw = (W - dp(48)) // 3
    for i, (val, lab, col) in enumerate([("6.4 ч", "Прослушано", READABLE_ACCENT), ("124", "Средний BPM", (255, 158, 200, 255)), ("78%", "Разнообразие", (125, 211, 252, 255))]):
        x0 = dp(16) + i * (bw + dp(8))
        glass_rect(d, [x0, y, x0 + bw, y + dp(82)], 18)
        d.text((x0 + bw // 2, y + dp(30)), val, font=F_B(22), fill=col, anchor="mm")
        d.text((x0 + bw // 2, y + dp(60)), lab, font=F_M(13), fill=TEXT_SECONDARY, anchor="mm")
    y += dp(96)

    d.text((dp(20), y), "Пульс недели", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(32)
    ch = dp(132)
    glass_rect(d, [dp(16), y, W - dp(16), y + ch], 20)
    vals = [4, 7, 3, 9, 6, 12, 8]
    days = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"]
    pts = []
    slot = (W - dp(56)) / 7
    for i, v in enumerate(vals):
        cx = int(dp(28) + slot * (i + 0.5))
        bh = int(dp(74) * v / 12)
        bt = y + dp(96) - bh
        d.rounded_rectangle([cx - dp(12), bt, cx + dp(12), y + dp(96)], radius=dp(12), fill=ACCENT2 if i == 6 else ACCENT)
        d.text((cx, y + dp(112)), days[i], font=F_M(12), fill=TEXT_SECONDARY, anchor="mm")
        d.text((cx, bt - dp(10)), str(v), font=F_SB(11.5), fill=TEXT_PRIMARY, anchor="mm")
        pts.append((cx, bt))
    d.line(pts, fill=LAVENDER, width=dp(2))
    y += ch + dp(14)

    d.text((dp(20), y), "Топ-5 исполнителей", font=F_B(18), fill=TEXT_PRIMARY)
    y += dp(28)
    # Реальный ScrollView в TasteMapSheet.kt заканчивается СТРОГО над кнопками действий (y_bottom = btn1_y - 12dp).
    btn2_y = H - GESTURE_H - dp(58)
    btn1_y = btn2_y - dp(58)
    d.rounded_rectangle([dp(16), y, W - dp(16), btn1_y - dp(12)], radius=dp(20), fill=SURFACE_GLASS, outline=STROKE_SUBTLE, width=dp(1))
    d.text((dp(32), y + dp(20)), "1. Miyagi & Эндшпиль", font=F_SB(15), fill=TEXT_PRIMARY, anchor="lm")
    d.text((W - dp(32), y + dp(20)), "34% · 12 тр. ›", font=F_M(12.5), fill=TEXT_SECONDARY, anchor="rm")
    d.rounded_rectangle([dp(32), y + dp(34), W - dp(32), y + dp(40)], radius=dp(3), fill=(255, 255, 255, 32))
    d.rounded_rectangle([dp(32), y + dp(34), dp(32) + int((W - dp(64)) * 0.92), y + dp(40)], radius=dp(3), fill=ACCENT)
    d.rounded_rectangle([dp(16), btn1_y, W - dp(16), btn1_y + dp(50)], radius=dp(25), fill=ACCENT)
    d.text((W // 2, btn1_y + dp(25)), "Слушать микс по моей ДНК", font=F_B(15.5), fill=(255, 255, 255, 255), anchor="mm")
    glass_rect(d, [dp(16), btn2_y, W - dp(16), btn2_y + dp(48)], 24, (255, 255, 255, 38), STROKE_SUBTLE)
    d.text((W // 2, btn2_y + dp(24)), "Поделиться карточкой", font=F_SB(14.5), fill=TEXT_PRIMARY, anchor="mm")
    draw_chrome(d)
    img.save(OUT_DIR / "06_taste_map.png")


if __name__ == "__main__":
    render_01_home()
    render_02_settings()
    render_03_library()
    render_04_player_menu()
    render_05_new_releases()
    render_06_taste_map()
    print(f"Rendered 6 screens to {OUT_DIR}")
