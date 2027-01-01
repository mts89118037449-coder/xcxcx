#!/usr/bin/env python3
# Превью сцены v2: та же композиция, что будет в игре (1280x720).
import os, random
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
A = os.path.join(ROOT, "app/src/main/assets")
OUT = os.path.expanduser("~/workspace/your_files/train-horror/renders")
os.makedirs(OUT, exist_ok=True)
W, H = 1280, 720
FB = "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf"
FR = "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf"

def font(p, s):
    try:
        return ImageFont.truetype(p, s)
    except Exception:
        return ImageFont.truetype(FB, s)

def bg(name):
    im = Image.open(os.path.join(A, name)).convert("RGB")
    return im.resize((W, H), Image.NEAREST)

def sprite(name, h, flip=False):
    im = Image.open(os.path.join(A, name)).convert("RGBA")
    im = im.resize((int(im.width * h / im.height), h), Image.NEAREST)
    return im.transpose(Image.FLIP_LEFT_RIGHT) if flip else im

def shadow(base, cx, floor_y, w):
    sh = Image.new("RGBA", (w, 26), (0, 0, 0, 0))
    d = ImageDraw.Draw(sh)
    d.ellipse([0, 0, w, 26], fill=(0, 0, 0, 150))
    sh = sh.filter(ImageFilter.GaussianBlur(6))
    base.alpha_composite(sh, (int(cx - w / 2), int(floor_y - 14)))

def glow(base, cx, cy, r, color=(255, 190, 90), alpha=90):
    g = Image.new("RGBA", (r * 2, r * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(g)
    for i in range(r, 0, -4):
        a = int(alpha * (1 - i / r) ** 2)
        d.ellipse([r - i, r - i, r + i, r + i], fill=color + (a,))
    base.alpha_composite(g, (int(cx - r), int(cy - r)))

def vignette(base, strength=170):
    v = Image.new("L", (W, H), 0)
    d = ImageDraw.Draw(v)
    d.ellipse([-W * 0.25, -H * 0.35, W * 1.25, H * 1.35], fill=255)
    v = v.filter(ImageFilter.GaussianBlur(120))
    black = Image.new("RGBA", (W, H), (0, 0, 0, strength))
    base.alpha_composite(Image.composite(Image.new("RGBA", (W, H), (0, 0, 0, 0)), black, v))

def hud(base, title, warn):
    d = ImageDraw.Draw(base, "RGBA")
    d.rectangle([0, 0, W, 86], fill=(5, 8, 12, 215))
    d.line([0, 86, W, 86], fill=(200, 160, 90, 255), width=2)
    d.text((24, 12), title, font=font(FB, 25), fill=(242, 237, 228, 255))
    bars = [("ЗДОР. 78", 0.78, (224, 82, 82)), ("РАСС. 54", 0.54, (155, 123, 212)),
            ("ФОНАРЬ 63", 0.63, (232, 179, 75)), ("ВЫНОС. 90", 0.9, (123, 196, 127))]
    x = 24
    for label, frac, c in bars:
        d.rounded_rectangle([x, 48, x + 190, 72], 5, fill=(24, 28, 38, 255), outline=(90, 80, 60, 255))
        d.rounded_rectangle([x, 48, x + int(190 * frac), 72], 5, fill=c + (255,))
        d.text((x + 10, 50), label, font=font(FB, 17), fill=(255, 255, 255, 255))
        x += 200
    tw = d.textlength(warn, font=font(FB, 23))
    d.text((W - tw - 24, 10), warn, font=font(FB, 23), fill=(255, 110, 100, 255))
    # Кнопки как в игре.
    btns = [(24, 556, 130, 130, "<"), (170, 556, 130, 130, ">"),
            (690, 556, 190, 130, "ДЕЙСТВИЕ"), (894, 556, 170, 130, "АТАКА"),
            (1078, 556, 178, 130, "ВЫСТРЕЛ 2"), (690, 452, 190, 88, "ФОНАРЬ: ВКЛ"),
            (894, 452, 170, 88, "ПРЯТАТЬСЯ")]
    for x, y, w, h, label in btns:
        d.rounded_rectangle([x, y, x + w, y + h], 14, fill=(16, 20, 30, 175),
                            outline=(200, 160, 90, 220), width=2)
        f = font(FB, 30 if len(label) < 3 else 21)
        tw = d.textlength(label, font=f)
        d.text((x + (w - tw) / 2, y + h / 2 - 14), label, font=f, fill=(242, 237, 228, 255))

# --- Коридор: герой с фонарём, Контролёр навстречу, враг слева ---
base = bg("bg_corridor.png").convert("RGBA")
floor = 648
# Затемнение краёв + свет ламп уже в фоне; добавляем холодный мрак справа.
dark = Image.new("RGBA", (W, H), (0, 0, 10, 60))
base.alpha_composite(dark)
enemy = sprite("enemy0_0.png", 300)
shadow(base, 215, floor, 170)
base.alpha_composite(enemy, (215 - enemy.width // 2, floor - enemy.height))
hero = sprite("hero0.png", 310)
shadow(base, 560, floor, 180)
base.alpha_composite(hero, (560 - hero.width // 2, floor - hero.height))
cond = sprite("conductor0.png", 380, flip=True)
shadow(base, 1010, floor, 210)
base.alpha_composite(cond, (1010 - cond.width // 2, floor - cond.height))
# Конус фонаря героя вправо и свечение фонаря Контролёра.
cone = Image.new("RGBA", (W, H), (0, 0, 0, 0))
cd = ImageDraw.Draw(cone)
cd.polygon([(640, 470), (980, 380), (980, 620)], fill=(255, 220, 150, 46))
cone = cone.filter(ImageFilter.GaussianBlur(18))
base.alpha_composite(cone)
glow(base, 905, 470, 120, alpha=110)
glow(base, 640, 470, 70, alpha=80)
# Пыль/снежинки в свете.
rnd = random.Random(7)
d = ImageDraw.Draw(base, "RGBA")
for _ in range(130):
    x, y = rnd.randrange(W), rnd.randrange(90, 640)
    d.rectangle([x, y, x + 2, y + 2], fill=(255, 240, 210, rnd.randrange(30, 110)))
vignette(base, 150)
hud(base, "ВАГОН 14/30 · КОРИДОР - ЛОКОМОТИВ", "ОН В ЭТОМ ВАГОНЕ!")
base.convert("RGB").save(os.path.join(OUT, "preview-v2-corridor.png"))
print("preview-v2-corridor.png")

# --- Купе: герой прячется, Контролёр внутри, невеста у окна ---
base = bg("bg_compartment.png").convert("RGBA")
base.alpha_composite(Image.new("RGBA", (W, H), (0, 0, 10, 45)))
floor = 660
bride = sprite("enemy3_0.png", 330, flip=True)
shadow(base, 330, floor, 180)
base.alpha_composite(bride, (330 - bride.width // 2, floor - bride.height))
cond = sprite("conductor1.png", 390, flip=True)
shadow(base, 900, floor, 220)
base.alpha_composite(cond, (900 - cond.width // 2, floor - cond.height))
glow(base, 795, 480, 130, alpha=120)
# Глаза героя под нижней полкой слева.
d = ImageDraw.Draw(base, "RGBA")
d.ellipse([120, 612, 132, 624], fill=(255, 255, 255, 255))
d.ellipse([148, 612, 160, 624], fill=(255, 255, 255, 255))
d.text((90, 545), "ты под полкой. дыши тихо", font=font(FR, 21), fill=(220, 215, 200, 255))
for _ in range(90):
    x, y = rnd.randrange(W), rnd.randrange(90, 640)
    d.rectangle([x, y, x + 2, y + 2], fill=(255, 240, 210, rnd.randrange(25, 90)))
vignette(base, 165)
hud(base, "ВАГОН 9/30 · КУПЕ 2 - ЛОКОМОТИВ", "ОН В ЭТОМ ВАГОНЕ!")
base.convert("RGB").save(os.path.join(OUT, "preview-v2-compartment.png"))
print("preview-v2-compartment.png")
