"""Compose docs/icon.png from the shipped adaptive launcher layers.

The app ships the 108dp adaptive layers as bitmaps so the soft shadows and
glows stay identical on-device. Launchers display the inner 72/108 viewport,
so this script crops that region, applies the rounded-square mask and writes
the 512px README preview. Run from the repository root or anywhere else:

    python docs/render_icon.py [output.png]
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
LAYER_DIR = "drawable-xxxhdpi"
OUTPUT = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "docs/icon.png"

# Start from the highest-density adaptive layers (432px for 108dp).
background = Image.open(RES / LAYER_DIR / "ic_launcher_background.png").convert("RGBA")
foreground = Image.open(RES / LAYER_DIR / "ic_launcher_foreground.png").convert("RGBA")
layer = Image.alpha_composite(background, foreground)

# Adaptive icons show the inner 72dp of the 108dp canvas once the mask is applied.
side = round(layer.width * 72 / 108)
left = (layer.width - side) // 2
top = (layer.height - side) // 2
icon = layer.crop((left, top, left + side, top + side)).resize((1024, 1024), Image.LANCZOS)

# Rounded-square mask matching the 24/108 corner radius of docs/icon.svg.
mask = Image.new("L", icon.size, 0)
ImageDraw.Draw(mask).rounded_rectangle(
    [0, 0, icon.width - 1, icon.height - 1],
    radius=round(icon.width * 24 / 108),
    fill=255,
)
icon.putalpha(mask)

final = icon.resize((512, 512), Image.LANCZOS)
OUTPUT.parent.mkdir(parents=True, exist_ok=True)
final.save(OUTPUT, optimize=True)
print("written", OUTPUT)
