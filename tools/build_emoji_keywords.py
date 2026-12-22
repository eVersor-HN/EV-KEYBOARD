"""Builds app/src/main/assets/emoji_kw_<lang>.txt from Unicode CLDR emoji annotations (Unicode License v3).

Source: github.com/unicode-org/cldr-json, cldr-annotations-full/annotations/<lang>/annotations.json
and cldr-annotations-derived-full/annotationsDerived/<lang>/annotations.json.
Usage: python tools/build_emoji_keywords.py de ann_de.json der_de.json

Output: "word<TAB>emoji emoji emoji" — up to 3 emoji per lowercase word, best first: the word as an
emoji's whole short name, then inside a two-word short name, then as a keyword; ties go to the
emoji listed first by Unicode (the common ones).
Only emoji listed in assets/emoji.txt are used (skin-tone variants and components are left out).
"""
import json, sys, collections

lang, files = sys.argv[1], sys.argv[2:]
known = set()
for line in open("app/src/main/assets/emoji.txt", encoding="utf-8"):
    if not line.startswith("#"):
        known.update(e.replace("\ufe0f", "") for e in line.split())
full, order = {}, {}
for line in open("app/src/main/assets/emoji.txt", encoding="utf-8"):
    if not line.startswith("#"):
        for e in line.split():
            full[e.replace("\ufe0f", "")] = e
            order.setdefault(e.replace("\ufe0f", ""), len(order))

# The emoji people mean most often for very common words, always first.
PIN = {
    "herz": "❤️", "heart": "❤️", "liebe": "❤️", "love": "❤️", "lieb": "❤️",
    "lachen": "😂", "laugh": "😂", "lol": "😂", "haha": "😂", "lustig": "😂", "funny": "😂",
    "danke": "🙏", "thanks": "🙏", "bitte": "🙏", "please": "🙏",
    "party": "🎉", "feier": "🎉", "glückwunsch": "🎉", "congrats": "🎉",
    "kuss": "😘", "kiss": "😘", "daumen": "👍", "super": "👍", "great": "👍",
    "traurig": "😢", "sad": "😢", "weinen": "😭", "cry": "😭",
    "lächeln": "😊", "smile": "😊", "freude": "😊", "happy": "😊",
    "kaffee": "☕", "coffee": "☕", "bier": "🍺", "beer": "🍺", "wein": "🍷", "wine": "🍷",
    "regen": "🌧️", "rain": "🌧️", "schnee": "❄️", "snow": "❄️", "sonne": "☀️", "sun": "☀️",
    "nacht": "🌙", "night": "🌙", "schlafen": "😴", "sleep": "😴", "müde": "😴", "tired": "😴",
    "geld": "💰", "money": "💰", "auto": "🚗", "car": "🚗", "haus": "🏠", "home": "🏠",
    "baum": "🌳", "tree": "🌳", "blume": "🌸", "flower": "🌸", "kuchen": "🎂", "cake": "🎂",
    "geburtstag": "🎂", "birthday": "🎂", "weihnachten": "🎄", "christmas": "🎄",
    "ostern": "🐣", "easter": "🐣", "urlaub": "🏖️", "holiday": "🏖️", "musik": "🎵", "music": "🎵",
    "essen": "🍽️", "food": "🍽️", "kalt": "🥶", "cold": "🥶", "krank": "🤒", "sick": "🤒",
}
# Everyday words (the language's 15000 most frequent) only get an emoji when they are its name;
# a bare keyword match there is noise (CLDR lists "Morgen" for 💖).
COMMON = set()
for i, line in enumerate(open(f"app/src/main/assets/dict_{lang}.txt", encoding="utf-8")):
    if i >= 15000: break
    COMMON.add(line.split("\t")[0].lower())
STOP = {"und", "der", "die", "das", "mit", "von", "the", "and", "with", "for", "von", "zum", "zur", "auf", "aus", "ein", "eine", "einem", "einer"}
scores = collections.defaultdict(dict)
for f in files:
    data = json.load(open(f, encoding="utf-8"))
    ann = data.get("annotations", data.get("annotationsDerived", {}))
    ann = ann.get("annotations", ann)
    for emoji, v in ann.items():
        key = emoji.replace("\ufe0f", "")
        if key not in known:
            continue
        tts = [t.lower() for t in v.get("tts", [])]
        for kw in v.get("default", []) + v.get("tts", []):
            kwl = kw.lower()
            words = [w.strip("()„“\"'.,:") for w in kwl.replace("-", " ").split()]
            for w in words:
                if len(w) < 3 or w in STOP or not w.isalpha():
                    continue
                # Short name is the word > word inside a short name of 2 words ("red heart") >
                # keyword is the word > word inside a 2-word keyword.
                s = 4 if kwl in tts and kwl == w else 3 if kwl in tts and len(words) <= 2 else 2 if kwl == w else 1 if len(words) <= 2 else 0
                if s > scores[w].get(key, -1):
                    scores[w][key] = s
out = f"app/src/main/assets/emoji_kw_{lang}.txt"
with open(out, "w", encoding="utf-8", newline="\n") as fh:
    for w in sorted(scores):
        best = sorted(scores[w].items(), key=lambda kv: (-kv[1], order.get(kv[0], 1 << 20)))
        if best[0][1] < (3 if w in COMMON else 2) and w not in PIN:
            continue
        # Only clear matches: the word is the emoji's short name, part of a two-word short name, or a
        # whole keyword. A word merely inside a longer keyword ("morgen" in "Morgen…") is left out.
        need = 3 if w in COMMON else 2
        picks = [full[k] for k, s in best if s >= need]
        if w in PIN:
            picks = [PIN[w]] + [e for e in picks if e != PIN[w]]
        fh.write(w + "\t" + " ".join(picks[:3]) + "\n")
    for w, e in PIN.items():
        if w not in scores:
            fh.write(w + "\t" + e + "\n")
print(out, len(scores))
