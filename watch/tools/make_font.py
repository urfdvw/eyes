"""Builds resources/fonts/eyes-cjk.ttf.

The watch has no Chinese system font, so the app carries its own: WenQuanYi Micro Hei
(Apache License 2.0), cut down to the characters that src/c/main.c uses, plus digits.

Usage, from the watch/ directory:
    uvx --from fonttools python tools/make_font.py /usr/share/fonts/truetype/wqy/wqy-microhei.ttc
(the font file comes from the Debian/Ubuntu package fonts-wqy-microhei).
"""
import sys

from fontTools import subset
from fontTools.ttLib import TTCollection

source = sys.argv[1]
with open("src/c/main.c", encoding="utf-8") as f:
    code = f.read()
# Digits and the app name are the only ASCII text the app draws in this font.
characters = {c for c in code if ord(c) > 127} | set("0123456789. Eyes")

font = TTCollection(source).fonts[0]
options = subset.Options()
options.name_IDs = ["*"]  # keep the copyright and license records
subsetter = subset.Subsetter(options)
subsetter.populate(text="".join(sorted(characters)))
subsetter.subset(font)
font.save("resources/fonts/eyes-cjk.ttf")
print("".join(sorted(characters)))
