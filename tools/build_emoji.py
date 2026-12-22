"""Builds app/src/main/assets/emoji.txt from Unicode emoji-test.txt (Unicode License v3).

Usage: python tools/build_emoji.py path/to/emoji-test.txt
Output: "#<GROUP>" lines followed by one line of space-separated emoji per group. Fully-qualified
emoji only, without skin-tone variants and without the "Component" group. The keyboard hides
emoji the device font cannot draw.
"""
import re, sys

groups, cur = [], None
for line in open(sys.argv[1], encoding="utf-8"):
    m = re.match(r"# group: (.+)", line)
    if m:
        name = m.group(1).strip()
        cur = None if name == "Component" else [name, []]
        if cur: groups.append(cur)
        continue
    if cur is None or line.startswith("#") or "; fully-qualified" not in line:
        continue
    cps = [int(c, 16) for c in line.split(";")[0].split()]
    if any(0x1F3FB <= c <= 0x1F3FF for c in cps):
        continue
    cur[1].append("".join(map(chr, cps)))
with open("app/src/main/assets/emoji.txt", "w", encoding="utf-8", newline="\n") as fh:
    for name, items in groups:
        fh.write("#" + name.upper() + "\n" + " ".join(items) + "\n")
print([(n, len(i)) for n, i in groups])
