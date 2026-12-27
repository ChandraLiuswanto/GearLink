#!/usr/bin/env python3
"""Side-by-side PNG strip: compare.py out.png before.png after.png [mockup.png] (needs Pillow)."""
import sys
from PIL import Image
out, ims = sys.argv[1], [Image.open(p).convert("RGB") for p in sys.argv[2:]]
h = 1200
ims = [i.resize((round(i.width * h / i.height), h)) for i in ims]
sheet = Image.new("RGB", (sum(i.width for i in ims) + 20 * (len(ims) - 1), h), (40, 40, 40))
x = 0
for i in ims:
    sheet.paste(i, (x, 0)); x += i.width + 20
sheet.save(out)
