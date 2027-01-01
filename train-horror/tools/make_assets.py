#!/usr/bin/env python3
# Готовит игровые ассеты из сгенерированных исходников в art-src/:
# фоны ужимаются и квантуются в pixel-art, спрайты вырезаются по хромакею.
import os
from PIL import Image, ImageEnhance

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "art-src")
OUT = os.path.join(ROOT, "app/src/main/assets")
os.makedirs(OUT, exist_ok=True)

BG = {
    "bg_corridor.png": "media-generation-flat-orthographic-2d-side-scro-0-d43acf89-38e3-4a0f-a25a-ec5dc3843055.webp",
    "bg_compartment.png": "media-generation-detailed-2d-pixel-art-game-bac-0-e001313a-44f4-41f5-a0b3-66c9991e2f82.webp",
    "bg_menu.png": "media-generation-detailed-2d-pixel-art-key-art-0-c4dae802-608a-47a8-b60d-980996204155.webp",
    "bg_corridor_persp.png": "media-generation-detailed-2d-pixel-art-game-bac-0-cfecea8a-a28c-4669-a75d-361f6ea3bfce.webp",
}

def pixelize(img, w, h, colors=96):
    img = img.convert("RGB").resize((w, h), Image.LANCZOS)
    img = ImageEnhance.Contrast(img).enhance(1.06)
    img = ImageEnhance.Color(img).enhance(1.05)
    img = img.quantize(colors=colors, method=Image.MEDIANCUT, dither=Image.FLOYDSTEINBERG)
    return img.convert("RGB")

for out, src in BG.items():
    im = Image.open(os.path.join(SRC, src))
    pixelize(im, 768, 432).save(os.path.join(OUT, out), optimize=True)
    print(out)

def chroma(img):
    from PIL import ImageFilter
    img = img.convert("RGBA")
    px = img.load()
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = px[x, y]
            # Маджента и её розовый ореол: жёсткий ключ + despill.
            if r > 110 and b > 110 and r - g > 55 and b - g > 55:
                px[x, y] = (g, g, g, 0)
            elif r - g > 35 and b - g > 35:
                px[x, y] = (min(r, g + 25), g, min(b, g + 25), a)
    # Эрозия альфы на пиксель убирает оставшуюся кайму.
    alpha = img.getchannel("A").filter(ImageFilter.MinFilter(3))
    img.putalpha(alpha)
    return img

def slice_sheet(src, cols, rows, names, target_h):
    im = chroma(Image.open(os.path.join(SRC, src)))
    cw, ch = im.width // cols, im.height // rows
    cells = []
    for row in range(rows):
        for col in range(cols):
            cell = im.crop((col * cw, row * ch, (col + 1) * cw, (row + 1) * ch))
            bbox = cell.getchannel("A").getbbox()
            if bbox:
                cell = cell.crop(bbox)
            cells.append(cell)
    # Единый размер кадра на персонажа: ноги на одной линии.
    for i, cell in enumerate(cells):
        scale = target_h / cell.height
        cells[i] = cell.resize((max(1, int(cell.width * scale)), target_h), Image.LANCZOS)
    # Группируем по персонажу для выравнивания ширины.
    per = len(cells) // len(names) if names else 1
    for gi, name in enumerate(names):
        group = cells[gi * per:(gi + 1) * per]
        w = max(c.width for c in group)
        for fi, c in enumerate(group):
            canvas = Image.new("RGBA", (w, target_h), (0, 0, 0, 0))
            canvas.alpha_composite(c, ((w - c.width) // 2, target_h - c.height))
            # Лёгкая квантизация сохраняет пиксельный характер.
            canvas.save(os.path.join(OUT, f"{name}{fi}.png"), optimize=True)
            print(f"{name}{fi}.png", canvas.size)

# Лист 1: герой (верх) и Контролёр (низ), по 4 кадра ходьбы.
# Нарезаем построчно отдельными вызовами, чтобы рост отличался.
def slice_row(src, cols, row, rows, name, target_h):
    im = chroma(Image.open(os.path.join(SRC, src)))
    cw, ch = im.width // cols, im.height // rows
    cells = []
    for col in range(cols):
        cell = im.crop((col * cw, row * ch, (col + 1) * cw, (row + 1) * ch))
        bbox = cell.getchannel("A").getbbox()
        if bbox:
            cell = cell.crop(bbox)
        scale = target_h / cell.height
        cells.append(cell.resize((max(1, int(cell.width * scale)), target_h), Image.LANCZOS))
    w = max(c.width for c in cells)
    for fi, c in enumerate(cells):
        canvas = Image.new("RGBA", (w, target_h), (0, 0, 0, 0))
        canvas.alpha_composite(c, ((w - c.width) // 2, 0))
        canvas.save(os.path.join(OUT, f"{name}{fi}.png"), optimize=True)
        print(f"{name}{fi}.png", canvas.size)

S1 = "media-generation-pixel-art-sprite-sheet-for-a-2-0-175e36f6-d80a-4217-9c3a-572dbb340398.webp"
S2 = "media-generation-pixel-art-sprite-sheet-for-a-2-0-5b64e3a0-841c-4943-8a97-8bb5eac53053.webp"
slice_row(S1, 4, 0, 2, "hero", 240)
slice_row(S1, 4, 1, 2, "conductor", 292)
# Лист 2: 5 врагов, 2 позы; девочка ниже остальных.
heights = [248, 196, 256, 268, 252]
im = chroma(Image.open(os.path.join(SRC, S2)))
cw, ch = im.width // 5, im.height // 2
for col in range(5):
    cells = []
    for row in range(2):
        cell = im.crop((col * cw, row * ch, (col + 1) * cw, (row + 1) * ch))
        bbox = cell.getchannel("A").getbbox()
        if bbox:
            cell = cell.crop(bbox)
        scale = heights[col] / cell.height
        cells.append(cell.resize((max(1, int(cell.width * scale)), heights[col]), Image.LANCZOS))
    w = max(c.width for c in cells)
    for fi, c in enumerate(cells):
        canvas = Image.new("RGBA", (w, heights[col]), (0, 0, 0, 0))
        canvas.alpha_composite(c, ((w - c.width) // 2, 0))
        canvas.save(os.path.join(OUT, f"enemy{col}_{fi}.png"), optimize=True)
        print(f"enemy{col}_{fi}.png", canvas.size)
print("OK", OUT)
