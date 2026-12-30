"""Renders launcher, banner and Play Store bitmaps. Usage: python3 tools/build_brand.py (needs Pillow)."""
import os
from PIL import Image, ImageDraw, ImageFont
RES = "app/src/main/res/"; FONT = RES + "font/archivo_expanded_bold.ttf"; BODY = RES + "font/archivo_medium.ttf"
AMBER, INK, TOP, BOTTOM = "#FFB547", "#F1F3F6", (42, 48, 58), (20, 23, 28)
def ground(w, h):
    im = Image.new("RGB", (w, h)); px = ImageDraw.Draw(im)
    for y in range(h): t = y / h; px.line([(0, y), (w, y)], tuple(round(a + (b - a) * t) for a, b in zip(TOP, BOTTOM)))
    return im
def mark(d, x, y, s):
    u = s / 40
    d.rounded_rectangle([x + 4 * u, y + 2 * u, x + 12 * u, y + 38 * u], 2 * u, AMBER)
    d.polygon([(x + a * u, y + b * u) for a, b in [(35, 2), (24.5, 2), (14.5, 20), (24.5, 38), (35, 38), (25, 20)]], INK)
def save(im, path, size):
    os.makedirs(os.path.dirname(path), exist_ok=True); im.resize(size, Image.LANCZOS).save(path, optimize=True)
for name, px in dict(mdpi=48, hdpi=72, xhdpi=96, xxhdpi=144, xxxhdpi=192).items():
    S = 768; im = ground(S, S).convert("RGBA"); m = Image.new("L", (S, S)); ImageDraw.Draw(m).rounded_rectangle([32, 32, S - 32, S - 32], 150, 255)
    mark(ImageDraw.Draw(im), S * .24, S * .24, S * .52); im.putalpha(m); save(im, f"{RES}mipmap-{name}/ic_launcher.png", (px, px))
def lockup(w, h, size, sub=None, k=2):
    """The mark stands in for the K, so the name reads as one word."""
    im = ground(w * k, h * k); d = ImageDraw.Draw(im); s = size * k
    f = ImageFont.truetype(FONT, round(s * .9 / .686)); tw = d.textlength("LIQ TV", f); gap = s * .98
    x = (w * k - gap - tw) / 2; y = h * k / 2 - s / 2 - (s * .4 if sub else 0)
    mark(d, x, y, s); d.text((x + gap, y + s * .95), "LIQ TV", INK, f, anchor="ls")
    if sub:
        b = ImageFont.truetype(BODY, round(s * .3)); d.text((x + s * .1, y + s * 1.5), sub, "#A6AEBB", b, anchor="lm")
    return im
save(lockup(320, 180, 50), RES + "drawable-xhdpi/tv_banner.png", (320, 180))
os.makedirs("store", exist_ok=True)
S = 1024; im = ground(S, S); mark(ImageDraw.Draw(im), S * .22, S * .22, S * .56); save(im, "store/icon-512.png", (512, 512))
save(lockup(1024, 500, 110, "Your channels and your guide, in one place"), "store/feature-graphic-1024x500.png", (1024, 500))
save(lockup(1280, 720, 150, "Your channels and your guide, in one place"), "store/tv-banner-1280x720.png", (1280, 720))
