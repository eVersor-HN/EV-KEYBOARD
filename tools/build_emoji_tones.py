"""Builds app/src/main/assets/emoji_tones.txt from Unicode emoji-test.txt (Unicode License v3).

Usage: python tools/build_emoji_tones.py path/to/emoji-test.txt
Output: one line per emoji that has skin-tone variants: "base v1 v2 v3 v4 v5" (light to dark).
Only single-tone variants are listed (no mixed tones in two-person emoji).
"""
import re, sys

TONES = [0x1F3FB, 0x1F3FC, 0x1F3FD, 0x1F3FE, 0x1F3FF]
variants = {}
for line in open(sys.argv[1], encoding="utf-8"):
    if line.startswith("#") or "; fully-qualified" not in line:
        continue
    cps = [int(c, 16) for c in line.split(";")[0].split()]
    tones = [c for c in cps if c in TONES]
    if len(tones) != 1:
        continue
    base = [c for c in cps if c not in TONES]
    key = "".join(map(chr, base)).replace("\ufe0f", "")
    variants.setdefault(key, {})[tones[0]] = "".join(map(chr, cps))
with open("app/src/main/assets/emoji_tones.txt", "w", encoding="utf-8", newline="\n") as fh:
    for key, v in variants.items():
        if len(v) == 5:
            fh.write(key + " " + " ".join(v[t] for t in TONES) + "\n")
print(len(variants))
