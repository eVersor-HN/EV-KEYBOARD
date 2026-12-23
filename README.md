# EV-KEYBOARD

Keyboard for Android. Swipe typing, offline word suggestions and autocorrect in German and English at once, emoji suggestions, clipboard history, autofill chips. Offline, no account, no telemetry. GPL-3.0.

Version 0.2.0 · Android 8.0+ · GPL-3.0 · active

![](docs/screenshot.png)

## Download

[Latest release](https://github.com/eVersor-HN/EV-KEYBOARD/releases/latest)

1. Download `EV-KEYBOARD-0.2.0.apk` and install it. Installation from the browser must be allowed once.
2. Open EV-KEYBOARD. Tap 1 ENABLE EV-KEYBOARD, switch EV-KEYBOARD on with the switch on the right and confirm both notes with OK.
3. Tap 2 SELECT AS INPUT METHOD and pick EV-KEYBOARD (entries EV-KEYBOARD Deutsch or EV-KEYBOARD English; both switch languages with LANG).
4. Updating: install the new APK over the old one. Learned words and settings are kept.

## Verify

```
5aa825ac06b36b30622a201ec725c9b644b00ce35b141925bc0a7699ac734caf  EV-KEYBOARD-0.2.0.apk
```

```
Windows: Get-FileHash .\EV-KEYBOARD-0.2.0.apk -Algorithm SHA256
Linux:   sha256sum EV-KEYBOARD-0.2.0.apk
macOS:   shasum -a 256 EV-KEYBOARD-0.2.0.apk
```

The hash must match. Reference: release notes and SHA256SUMS.txt.

## Features

### Typing
- German QWERTZ (umlaut keys optional) and English QWERTY; switch the layout with LANG or Android's input method list.
- German and English at once: suggestions, autocorrect and swipe typing use both languages; a word of either language is never corrected.
- Symbol pages, number pad and phone pad depending on the field. E-mail fields get an @ key, web address fields a / key.
- Long press for alternatives (é, ß, €, digits, „ “ ‚ ‘ « »); a small dot marks such keys. Caps lock by double tap on SHIFT.
- Auto capitalisation, double space types a period, punctuation moves in front of an automatic space.
- Drag on the space bar to move the cursor; swipe left from DELETE to delete a word; hold DELETE to repeat.

### Suggestions
- Offline word lists: 205 820 German and 159 295 English words, with keyboard-aware correction of typos and accent slips.
- Autocorrect on space only for about one wrong key. DELETE right after a correction restores the typed word.
- Next-word suggestions after a space. A list with up to 40 suggestions behind the arrow in the bar.
- Emoji suggestions while typing, for example herz → ❤️, pizza → 🍕.
- Tap at the end of a written word to see suggestions for it and replace it.
- No autocorrect in single-line fields that do not request it (search boxes, filters).

### Learning
- A new word is learned after two uses; the bar confirms with LEARNED.
- Tap the typed word in quotes to save it at once; long press a learned suggestion to remove it.
- Word pairs are learned for next-word suggestions.
- MY WORDS in settings: view, add and remove words per language. Text shortcuts, for example mfg → Mit freundlichen Grüßen.
- Backup: export learned words, MY WORDS, word pairs and shortcuts to a file of choice; import merges a backup.

### Swipe typing
- Swipe across the letters; the bar shows the recognised word while the finger moves.
- Alternatives in the bar; DELETE removes a swiped word as a whole.

### Editing
- EDIT panel: arrows, line start and end, SELECT mode (arrows extend the selection), select all, copy, cut, paste, undo.

### Autofill
- Logins, addresses and cards from the password manager as chips in the suggestion bar (Android 11+). The system draws the chips; the keyboard does not see their content.

### Clipboard and emoji
- Clipboard history with the last 30 copies; long press pins an entry.
- Text copied in the last 3 minutes is offered in the bar for one-tap pasting.
- Emoji page by category with recently used emoji; long press for five skin tones.

### Voice input
- MIC in the toolbar hands over to the installed voice input (for example Google Voice Typing). EV-KEYBOARD itself has no microphone or network access.

### Layout and look
- Keyboard height 70–140 %, in settings or by dragging (SIZE in the toolbar). Number row, one-hand mode left or right.
- Lower keyboard in landscape; all layers have the same height.
- Dark and light theme. Vibration off, light, medium, strong. Key sound, key preview.
- Settings change the open keyboard at once.

## Requirements

- Android 8.0 (API 26) or newer.
- About 175 MB of memory while the keyboard is in use with both languages (about 105 MB with one).

## Privacy

- Network: no `INTERNET` permission. The app cannot open network connections.
- Permissions: `VIBRATE` — key vibration.
- Password fields and fields marked incognito: no suggestions, nothing learned. Clips marked sensitive by the source app (Android 13+) are never recorded.
- Storage, in the app's private storage only: learned and added words, word pairs, shortcuts, pinned clipboard entries, settings. Unpinned clipboard entries stay in memory for one hour and are not stored.
- CLEAR LEARNED WORDS and DELETE PINNED ENTRIES in settings remove the stored data.
- Backup files are written only where the user chooses, through Android's file picker.

## Limitations

- Languages: German and English only.
- Swipe typing works on letters only, not on symbols or digits.
- Next-word suggestions start with frequent words and improve only from the user's own writing; there is no built-in language model.
- No own voice recognition (MIC uses another installed voice input), no handwriting, no cloud backup; backups are files the user moves.
- Emoji the system font cannot draw are hidden.
- Clipboard history records copies only while the keyboard runs; a copy made while it is stopped is picked up the next time a field opens.
- Autofill chips appear only for apps that ask Android's autofill service; browsers that fill logins themselves show their own menu.

## Build

- JDK 17, Android SDK 36, Gradle wrapper included.

```
./gradlew assembleRelease
```

- Without `../keys/keystore.properties` the release build stays unsigned.
- Word lists: `python tools/build_dicts.py de <de_wordlist.combined>` (AOSP LatinIME word lists).
- Emoji: `python tools/build_emoji.py <emoji-test.txt>`, `python tools/build_emoji_keywords.py de <annotations.json> <annotationsDerived.json>`.

## Architecture

- `EvKeyboardService` — input method service: fields, composing, autocorrect, learning, panels.
- `KeyboardView` — keys and suggestion bar drawn on a Canvas; multi-touch, swipe trace, long press.
- `engine/` — word list lookup, suggestions with keyboard-aware edit distance, swipe decoder (path shape against key centres), user words and word pairs, emoji keywords.
- `settings/SettingsActivity` — setup and settings (Jetpack Compose).

## License

GPL-3.0. See LICENSE. Third-party components: THIRD_PARTY_NOTICES.md.

Support: Ko-fi ko-fi.com/eversorhn · PayPal paypal.me/FAMarco · Bitcoin bc1qv92c3eyeqvhgfnez7spfd7v2aytkhpshsl65yv
