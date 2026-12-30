"""Draws the made-up channel logos and the scenery video that the store pictures show. Nothing here
belongs to anyone else. Usage: python3 tools/build_store_media.py OUTDIR (needs Pillow, numpy, ffmpeg),
then python3 -I tools/devserver/server.py --channels 128 --media OUTDIR --size 1280x720 --rate 10
"""
import os, subprocess, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True); FONT = "app/src/main/res/font/"
BRANDS = [("NORTH", "#6FB7FF"), ("HARBOUR", "#5FD3BE"), ("COPPER", "#F0915A"), ("MERIDIAN", "#C7A6FF"), ("LANTERN", "#FFD166"), ("SUMMIT", "#9BD770")]
KINDS = ["One", "News", "Sport", "Cinema", "Kids", "Explorer", "Hits", "Local"]
def glyph(d, b, x, y, s, c):
    if b == 0: d.polygon([(x + s / 2, y), (x + s, y + s), (x + s / 2, y + s * .72), (x, y + s)], c)
    if b == 1: d.pieslice([x, y - s * .5, x + s, y + s * .5], 0, 180, c); d.rectangle([x, y + s * .66, x + s, y + s * .8], c); d.rectangle([x + s * .18, y + s * .9, x + s * .82, y + s * 1.02], c)
    if b == 2: d.ellipse([x, y, x + s, y + s], c); d.ellipse([x + s * .3, y + s * .3, x + s * .7, y + s * .7], (0, 0, 0, 0))
    if b == 3: d.ellipse([x, y, x + s, y + s], None, c, round(s * .13)); d.rectangle([x + s * .44, y, x + s * .56, y + s], c)
    if b == 4: d.polygon([(x + s * .5, y), (x + s * .9, y + s * .5), (x + s * .5, y + s), (x + s * .1, y + s * .5)], c)
    if b == 5: d.polygon([(x, y + s), (x + s * .38, y + s * .1), (x + s * .62, y + s * .62), (x + s * .74, y + s * .4), (x + s, y + s)], c)
for i in range(48):
    b, k = divmod(i, 8); name, color = BRANDS[b]; im = Image.new("RGBA", (640, 400), (0, 0, 0, 0)); d = ImageDraw.Draw(im); s = 150; glyph(d, b, 245, 30, s, color)
    big = ImageFont.truetype(FONT + "archivo_expanded_bold.ttf", 200)
    size = min(96, 200 * 560 / d.textlength(KINDS[k], big)); d.text((320, 262), KINDS[k], "#F1F3F6", ImageFont.truetype(FONT + "archivo_expanded_bold.ttf", int(size)), anchor="mm"); d.text((320, 350), " ".join(name), color, ImageFont.truetype(FONT + "archivo_semibold.ttf", 38), anchor="mm")
    im.save(f"{OUT}/logo-{(i + 1) % 48}.png")
# Ridges at dusk over a lake, wide enough to pan across.
W, H = 1700, 720; rng = np.random.default_rng(12); y = np.linspace(0, 1, H)[:, None, None]
stops = [(0, (28, 36, 74)), (.28, (92, 72, 118)), (.47, (226, 128, 104)), (.6, (255, 200, 132)), (1, (255, 214, 150))]
sky = np.stack([np.interp(np.linspace(0, 1, H), [a for a, _ in stops], [c[j] for _, c in stops]) for j in range(3)], 1)[:, None, :].repeat(W, 1)
gx, gy = np.meshgrid(np.arange(W), np.arange(H)); sun = np.exp(-(((gx - 980) / 190) ** 2 + ((gy - 395) / 150) ** 2)); sky += sun[..., None] * np.array([60, 60, 40]); im = Image.fromarray(np.clip(sky, 0, 255).astype("uint8")); d = ImageDraw.Draw(im); d.ellipse([940, 352, 1020, 432], (255, 240, 205))
def ridge(base, amp, rough, color):
    x = np.arange(W); h = np.zeros(W)
    for o in range(7): f = rough * 2 ** o; h += amp / 1.9 ** o * np.interp(x / W * f, np.arange(int(f) + 2), rng.uniform(-1, 1, int(f) + 2))
    ImageDraw.Draw(im).polygon([(0, H)] + [(int(a), int(base - b)) for a, b in zip(x, h)] + [(W, H)], color)
for base, amp, rough, color in [(400, 60, 4, (176, 112, 124)), (440, 62, 5, (124, 84, 112)), (480, 48, 6, (78, 60, 92)), (520, 34, 7, (44, 40, 68))]: ridge(base, amp, rough, color)
L = 535; water = im.crop((0, 2 * L - H, W, L)).transpose(Image.FLIP_TOP_BOTTOM).filter(ImageFilter.GaussianBlur(3)); wa = np.asarray(water).astype(float) * .72 + np.array([10, 14, 30])
for r in range(wa.shape[0]): wa[r] = np.roll(wa[r], int(3 * np.sin(r / 2.3) + 2 * np.sin(r / .9)), 0)
im.paste(Image.fromarray(np.clip(wa, 0, 255).astype("uint8")), (0, L)); d = ImageDraw.Draw(im)
for x in range(-10, W, 15):
    h = rng.uniform(26, 74) * (1.25 if x < 520 or x > 1350 else .45); b = L + 6
    for t in range(4): w = 5 + t * 4; top = b - h + t * h * .2; d.polygon([(x, top), (x - w, top + h * .4), (x + w, top + h * .4)], (18, 20, 34))
    d.rectangle([x - 2, b - h * .3, x + 2, b], (18, 20, 34))
im.save(OUT + "/scene.png"); im.crop((210, 0, 1490, 720)).resize((640, 360), Image.LANCZOS).convert("RGB").save(OUT + "/art.jpg")
subprocess.run(["ffmpeg", "-v", "error", "-y", "-loop", "1", "-i", OUT + "/scene.png", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-map", "0", "-map", "1", "-map", "2", "-t", "60", "-vf", "crop=1280:720:x='210+200*sin(t*2*PI/60)':y=0", "-r", "10", "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p", "-preset", "veryfast", "-g", "10", "-b:v", "1500k", "-c:a", "aac", "-b:a", "64k", "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=spa", OUT + "/clip-1280x720-10.ts"], check=True)
