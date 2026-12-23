# Changelog

## 0.3.0 — 2026-12-23

### Added
- MIC in the toolbar switches to the installed voice input (for example Google Voice Typing); its back key returns to EV-KEYBOARD.
- Skin tones: long press an emoji on the emoji page to pick one of five variants.
- German and other quotation marks on long press: „ “ ” « » and ‚ ‘ ’ ‹ ›, also on the comma key; ¡ and ¿ on ! and ?.
- A small dot marks keys that offer more characters on long press.

### Changed
- HIDE left the toolbar for MIC; the back gesture or Android's arrow below the keyboard hides it.

### Fixed
- Setup step 2: Android's input method list now shows the entries as EV-KEYBOARD Deutsch and EV-KEYBOARD English, both enabled whatever the system language. Before, some lists showed only a language name and the German entry was missing on English systems, so another keyboard was easily picked.
- Toolbar labels shrink to fit on narrower screens.

## 0.2.0 — 2026-12-23

### Added
- Typing in German and English at once: suggestions, autocorrect and swipe typing use both languages; a word of either language is never corrected. Setting TYPE IN BOTH LANGUAGES, on by default.
- Passwords and other autofill data from the password manager as chips in the suggestion bar (Android 11+). Setting PASSWORDS AND AUTOFILL IN THE BAR.
- Text editing panel (EDIT in the toolbar): arrows, line start and end, SELECT mode, select all, copy, cut, paste, undo.
- Backup: export of learned words, MY WORDS, word pairs and shortcuts to a file of choice, and import that merges a backup.

### Fixed
- The keyboard no longer closes with an error when an app moves the cursor before the keyboard is shown (seen in Firefox).
- An open panel such as EDIT stays open when the app restarts the field, for example after pasting.

## 0.1.1 — 2026-12-23

### Fixed
- Setup step 2 now shows DONE as soon as EV-KEYBOARD is picked in Android's input method list; before, it stayed on OPEN until the app was reopened.
- Setup step 1 explains that the switch on the right enables the keyboard and that Android asks twice.

## 0.1.0 — 2026-12-22

### Added
- Keyboard layouts German QWERTZ (with or without umlaut keys) and English QWERTY, symbol pages, number and phone pads.
- Word suggestions and autocorrect from offline word lists: 205 820 German and 159 295 English words.
- Autocorrect only for about one wrong key; DELETE right after a correction restores the typed word.
- Swipe typing with live preview of the recognised word.
- Next-word suggestions after a space, from the user's own word pairs and frequent words.
- Learning: a new word is suggested after two uses; tapping the typed word saves it at once; long press removes a learned word.
- MY WORDS in settings: view, add and remove words per language.
- Text shortcuts: a typed shortcut offers its full text in the suggestion bar.
- Emoji suggestions while typing (German, English) and an emoji page with recently used emoji.
- Suggestion list with up to 40 entries.
- Tap at the end of a written word to see suggestions for it and replace it.
- Clipboard history (30 entries, one hour in memory, pinned entries stored) and a one-tap paste suggestion for text copied in the last 3 minutes.
- Cursor control by dragging on the space bar, word delete by swiping left from DELETE, long-press alternatives, caps lock by double tap.
- One-hand mode, keyboard height 70–140 % (settings or SIZE in the toolbar), number row, landscape layout.
- Dark and light theme, vibration in four levels, key sound, key preview.
- No suggestions, learning or autocorrect in password, e-mail and web address fields; no autocorrect in single-line fields that do not request it.
