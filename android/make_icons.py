"""Draw the launcher and notification icons (run once; the PNGs are committed)."""
import os, sys
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.abspath(__file__))
YELLOW, INK, WHITE = (242, 183, 5, 255), (29, 42, 38, 255), (255, 255, 255, 255)

def house(d, s, fill, check, check_w):
    # roof + body on a 1.0 unit grid scaled by s
    p = lambda x, y: (x * s, y * s)
    d.polygon([p(.50, .18), p(.86, .48), p(.78, .48), p(.78, .82), p(.22, .82), p(.22, .48), p(.14, .48)], fill=fill)
    d.line([p(.36, .61), p(.47, .71), p(.66, .52)], fill=check, width=max(1, int(check_w * s)), joint="curve")

def launcher(size):
    scale = 4
    S = size * scale
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * .22), fill=YELLOW)
    house(d, S, INK, YELLOW, .075)
    return im.resize((size, size), Image.LANCZOS)

def notify(size):
    scale = 4
    S = size * scale
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    house(d, S, WHITE, (0, 0, 0, 0), .09)
    return im.resize((size, size), Image.LANCZOS)

for dpi, f in {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}.items():
    os.makedirs(f"{ROOT}/res/mipmap-{dpi}", exist_ok=True)
    os.makedirs(f"{ROOT}/res/drawable-{dpi}", exist_ok=True)
    launcher(int(48 * f)).save(f"{ROOT}/res/mipmap-{dpi}/ic_launcher.png")
    notify(int(24 * f)).save(f"{ROOT}/res/drawable-{dpi}/ic_notify.png")
print("icons written")
