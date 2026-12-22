"""Builds app/src/main/assets/dict_<lang>.txt from the AOSP LatinIME word lists.

Source (Apache-2.0): android.googlesource.com/platform/packages/inputmethods/LatinIME,
dictionaries/<locale>_wordlist.combined.gz. Usage:

    python tools/build_dicts.py de path/to/de_wordlist.combined
    python tools/build_dicts.py en path/to/en_US_wordlist.combined

Output: one word per line, "word<TAB>frequency" (0..255), most frequent first. Entries flagged
offensive / possibly_offensive, frequency 0, shortcuts and words with spaces are left out.
"""
import sys

lang, src = sys.argv[1], sys.argv[2]
words = {}
for line in open(src, encoding="utf-8"):
    if not line.startswith(" word="):
        continue
    fields = dict(f.split("=", 1) for f in line.strip().split(",") if "=" in f)
    w = fields.get("word", "")
    f = int(fields.get("f", "0") or 0)
    if not w or " " in w or f <= 0:
        continue
    if "offensive" in fields.get("flags", "") or fields.get("possibly_offensive") == "true":
        continue
    if w not in words or words[w] < f:
        words[w] = f
out = f"app/src/main/assets/dict_{lang}.txt"
with open(out, "w", encoding="utf-8", newline="\n") as fh:
    for w, f in sorted(words.items(), key=lambda kv: (-kv[1], kv[0])):
        fh.write(f"{w}\t{f}\n")
print(out, len(words))
