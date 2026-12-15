# Changelog

## 0.2.27 — 2026-12-14

- **Fast typing no longer turns taps into swipes.** A thumb tapping fast
  slides as it lifts; a slide of more than about half a key was read as a
  swiped word, which typed a guessed word and a space in the middle of the
  word being tapped, and ignored the next finger. On the emulator, sliding
  taps at ~7 keys/s gave `Ty ER Io cc KKK BB re…` for `the quick brown fox…`;
  now they give the sentence. As AOSP's keyboard does: within 350 ms of the
  last tap a stroke must travel 1.5 keys to start a swipe; a stroke under
  180 ms and 1.5 keys is a tap; a second finger landing on a short stroke makes
  it a tap. Deliberate swipes still decode (`the quick brown`).
- **A quick space tap that slides is a space.** It was read as a
  language flick, and with one language typed nothing at all. Under 180 ms and
  1.5 keys it is now a space; a longer flick still switches language.

## 0.2.26 — 2026-12-03

- **Caps lock on a double-tap, every time.** At the start of a sentence,
  auto-caps had shift on, so a double-tap turned it off and on again: one
  capital, then lowercase. Mid-word, a double-tap cycled the word to ALL CAPS
  and straight on to lowercase. Now a double-tap locks caps from any state,
  and mid-word it capitalizes the letters already typed (`h` ⇧⇧ `ello` ->
  `HELLO`). Slow single taps still cycle a typed word's case.

## 0.2.25 — 2026-11-26

- **Space slips fixed on a square hit:** b, n, v, c or m hit for the space bar
  between two everyday words is now read as a space wherever on the key it was
  touched, not only low: `wantbto` -> `want to`. Before, it was only offered in
  the strip and space kept the joined word. Of 2,043 such slips, 1,773 are now
  corrected on space (was 0); most of the rest have a one-letter half (`ibam`),
  which still needs a low touch and is offered.
- **Rarer words offered:** a split into a listed but less common word is
  suggested, first in the strip (`inbboston` -> `in Boston`), not forced.
- Cost: 156 of 33,814 real words missing from the list (`catcall`, `bemused`)
  are split, was 68. Backspace right after puts the word back.

## 0.2.24 — 2026-11-26

- **Emoji search:** 🔍 in the emoji panel. The letters type the query and the
  strip shows what matches, by name and by the prediction words: `pizz` -> 🍕,
  `lol` -> 😂, `red heart` -> ❤️. Every word has to match; whole words and
  short names rank first. Empty, it shows the recents. Tapping one inserts it
  (replacing a word being typed, as from the panel) and the search stays open;
  ‹, the query box or enter go back to the panel.

## 0.2.23 — 2026-11-22

- **Learns your aim:** the letter keys shift to where your fingers really land,
  per half of each row. Only averages are kept, sealed and reset with the words;
  never from password or incognito fields. Settings: *Learn my aim*.
- **Stray spaces:** "hav e" -> "have"; a space touched high fills in the letter
  above it ("belie e" -> "believe"). Backspace splits it again ("have e").
- **Context from the start:** 40,000 bundled word pairs each for English, German
  and Russian (Tatoeba, CC BY 2.0) help pick between likely words.
- **Fixed:** in 0.2.22 the first word after the keyboard started stuttered (about
  50 ms on a desktop); the word ranking is built with the dictionary now.
- Simulated sloppy typing on held-out sentences, 1,479 words: 28.5% wrong going by keys
  alone, 22.2% with touch, 15.5% with aim and pairs (a thumb missing right and
  low). Clean typing unchanged; no false joins in 16,858 real word pairs.

## 0.2.22 — 2026-11-22

- **Where you touch a key counts:** taps near the edge of a key count toward the
  neighbor, so a short word with two near misses ("rge") still comes out "the".
- **Letters over the space bar:** c v b n m touched low read as a space
  ("thisnis" -> "this is"). Very common words run together come apart
  ("ofthe" -> "of the"; not in German). Only the space bar does it, never in a
  #tag, @handle or before punctuation, and backspace undoes it.
- **Space bar edges:** the nearest 12% of the comma and period keys is space.
- **Rare listed words** ("ks") are corrected to a word at least 4000 times
  commoner when the finger landed near the edge toward it.

## Unreleased — 2026-11-13

- No app changes. 0.2.21 copied to the NAS (`_Transfer_/KeyX-0.2.21.apk`);
  the NAS copy is now part of every release. It was missing from App Manager's
  Updates because of an App Manager caching bug, fixed in App Manager 1.7.4.

## 0.2.21 — 2026-11-12

- **Missing apostrophes come back on more words:** "hows" now corrects to
  "how's", and the same for "whats", "wheres", "hes", "shes", "cant" and
  "wont" — the word list held those bare spellings, so they counted as real
  words and were left alone. Added how's, where's, who's, here's, when's,
  why's, that'll, who'll, who'd, that'd, how'd, would've, could've,
  should've, might've, must've and more to the English lists. Real words
  ("its", "lets", "ill", "well", "were") are still never forced.

## 0.2.20 — 2026-11-08

- **Every ProjectForge house palette is now a theme:** added **Zoro** (green
  on charcoal, violet popups), **Nebula** (deep-space navy, cyan and pink) and
  **Material You**, which takes the wallpaper's colors and follows the system
  light/dark setting on Android 12+ (older phones get a fixed blue-grey).

## 0.2.19 — 2026-11-08

- **Turbohaul redone to match the artwork:** near-black night city instead of
  navy, chrome letter keys, neon-blue frames on the strip, function keys and
  arrows, neon-red labels and a red pressed glow.

## 0.2.18 — 2026-11-08

- **New theme, Turbohaul:** midnight navy keys with neon-red function keys and
  a blue HUD outline, taken from the Turbohaul-Manager artwork. It is also a
  ProjectForge house palette.

## 0.2.17 — 2026-11-07

- **Mic key no longer looks dead:** with no voice keyboard turned on, holding
  comma used to show only a toast, which some phones hide. It now opens the
  keyboard list and names the one to turn on (e.g. "Google voice typing").

## 0.2.16 — 2026-10-24

- **Lowercase words stay lowercase:** space no longer turns `th`, `er`,
  `sam`, `mia`, `ok`, `le` into `Th`, `ER`, `SAM`, `MIA`, `OK`, `Le`. The
  system word lists keep those only as symbols or acronyms, and any word with
  no lowercase form used to be "case-fixed". Now only names are capitalized on
  their own (`joe` → `Joe`, three letters or more), plus `I` and `mr`, `mrs`,
  `ms`, `dr`, `jr`, `sr`, `st`. An acronym (`OK`, `TV`) is still offered in the
  strip, after the top completion.
- This also fixes "th" showing twice in the strip (typed, and the "Th"
  correction in the center).

## 0.2.15 — 2026-10-20

- **Settings → About shows the version** (`KeyX 0.2.15`), read from the
  build so it can't fall behind.

## 0.2.14 — 2026-10-20

- **Chat words are words:** `lol`, `haha`, `hmm`, `idk`, `btw`, `omg`, `lmao`,
  `brb`, `tbh`, `imo`, `lmk`, `smh`, `omw`, `ttyl` and the like are in the
  English dictionaries, so they are no longer corrected (`lol` used to become
  `look`) and they complete and predict. No system word list has them, so
  `tools/build_dicts.py` adds them, and since subtitles barely use them each
  counts at least as much as `kinda`. `asap`, `fyi` and `btw` now come
  lowercase; shift still makes them capitals. Two-letter ones (`np`, `ty`,
  `jk`) are left out: they sit too close to real words.

## 0.2.13 — 2026-10-20

- **`:)` and `;)` come out as faces.** `lol :)` used to become `lol:)`: the
  colon pulled the space back against the word, as it does for a sentence.
  A face typed straight after `:` or `;` (`)` `(` `/` `|` `\`) now gets
  the space back: `lol :) `. Typed against the word (`lol:)`) it stays
  there. `note: (see above)` and `https://` are unchanged.
- **Long-press `l` for `)` no longer gives `ł`.** On a key near the right
  edge the popup was pushed left, so the next entry (`ł`) sat under the
  finger. There the popup now runs leftward, keeping the symbol over the key.

## 0.2.12 — 2026-10-19

- **Hold backspace to delete whole words**, as SwiftKey does. After the
  hold registers it takes three letters, then a whole word every quarter
  second. It used to run through fifteen letters first (most of a
  sentence), so it read as letter repeat.

## 0.2.11 — 2026-10-19

- **An emoji replaces the word it was offered for**, as in SwiftKey: type
  `piz`, tap 🍕, and the text is `🍕 `, not `piz 🍕 `. After a space the
  predicted emoji still follows the word (`pizza 🍕`). A part word offers
  its top completion's emoji too: `pizz` shows 🍕.
- **camelCase in one motion:** shift then a letter, mid-word, capitalizes
  that letter — `camel` ⇧ `case` is `camelCase`. A word with a capital
  inside it (`camelCase`, `iPhone`) is never autocorrected. Shift with no
  letter after it still re-cases the word.

## 0.2.10 — 2026-10-16

- **Word grid** (Settings → *Word grid button*, off by default). A button at
  the strip's right end swaps the keys for a grid of whole words — up to 24,
  as many as fit — and back. The first word is the one space would commit;
  the rest are the next completions or predictions. Tap a word to type it
  with its space; the grid refills for the next word. A control row keeps
  `ABC`, comma, space, period, backspace and enter at hand.

## 0.2.9 — 2026-10-16

- **Two rows of suggestions** (Settings, off by default). A second row of
  three words stacks above the usual three, and the strip keeps its height:
  each row takes half and the words shrink to fit. The bottom row is the
  familiar left / center / right; the top row holds the next three
  completions, predictions or swipe alternatives. Tap or long-press either
  row as before.

## 0.2.8 — 2026-10-16

- **`<` and `>` have their own keys** on the `=\<` page, where `¶` and `∆`
  were, so `<3` is two taps away instead of hidden in the long-press of `(`
  and `)`. Long-press `<` / `>` for `≤ ‹ «` / `≥ › »`; `¶` moved to `&`
  (with `§`) and `∆` to `^`.

## 0.2.7 — 2026-10-08

- **Shift re-cases the word being typed.** With a word in progress, each tap
  of shift cycles it: ALL CAPS, lowercase, Capitalized, and round again (a
  case the word already has is skipped). The suggestions follow the case, and
  autocorrect may still fix the spelling but leaves the picked case alone. With
  caps lock on, shift releases the lock as before.

## 0.2.6 — 2026-10-02

- **Long-press a suggestion to remove it.** The strip asks "Remove “word”?";
  *Remove* forgets the word and keeps it out of suggestions, predictions,
  autocorrect and swipe — dictionary words too. Typing it again doesn't bring
  it back; tapping it as typed (the quoted slot) or importing it does. Any key
  is a cancel, so typing carries on. *Reset learning* clears removals.
- **Web addresses survive space after punctuation.** `dry.ai`,
  `trelliscards.com` and `bbc.co.uk` close back up once the word after the dot
  is a top-level domain (`com`, `ai`, `io`, `co`, `uk`, …; never one that is
  also an everyday word like `is`, `it`, `me`, `to`). A capitalized `AI` or
  `UK` stays a sentence, and so does a space typed after the dot.
  `https://…`, `www.…` and `name@host…` type exactly as typed, with no
  autocorrect on the scheme.

## 0.2.5 — 2026-09-29

- A space follows `. , ! ? ; :` on its own: "hi,there" types "Hi, there".
  A digit straight after `.`, `,` or `:` takes the space back (`3.14`,
  `1,000`, `10:30`); a space typed out of habit isn't doubled; enter drops it;
  `)` closes up against the mark. Off in URL, email and password fields, and
  in Settings → *Space after punctuation*.

## 0.2.4 — 2026-09-29

- First public release: the repository is now public. No code changes since
  0.2.3; the README documents gating on KeyX's own emulator.

## 0.2.3 — 2026-09-28

- Erasing part of a word and typing on extends that word: "Boating" erased to
  "Boa" plus "ring" is "Boaring", and suggestions are for "Boaring" — not for
  "ring". Backspacing into a word used to delete and re-set it; the phone
  reported those edits late, KeyX took the late report for a cursor move and
  dropped the word. Now the word is marked in place (nothing to report), and
  letters typed onto the end of a word always join it.
- README: the smoke gate runs on KeyX's own emulator (`pf emulator keyx_api35`),
  never a shared one.

## 0.2.2 — 2026-09-28

- Two themes after SwiftKey's glowing outlines: **Neon** (cyan letter keys,
  violet function keys) and **White Glow**.
- Themes take three optional keys: `glow`, `keyEdge` and `functionBorder`.
  Existing themes don't set them and look the same as before.

## 0.2.1 — 2026-09-26

- Period key works like SwiftKey's quick punctuation: a quick slide right types
  `?`, a quick slide left types `!`.
- Long-press on period opens with `.` directly over the key, `?` one step to the
  right and `!` one step to the left. It used to open on `,` and get pushed
  left against the screen edge, which put `?` far to the left.

## 0.2.0 — 2026-09-26

First release. Signed by keystore-manager with the `KeyX` record (certificate
SHA-256 `ED:C1:80:A6:78:73:49:32:74:F4:58:69:BC:4A:AD:9E:C2:D2:F3:32:06:40:47:78:DF:B9:10:42:98:C8:D5:88`).

- An offline `InputMethodService` replacing SwiftKey. The only permission is `VIBRATE`.
- Autocorrect with undo on backspace; completions and next-word predictions in
  SwiftKey's three-slot strip; swipe typing; emoji panel and emoji predictions.
- Number row, long-press symbols and all accents, key-press popup, arrow row in
  SwiftKey's order (↑ ↓ ← →), swipe-left backspace deletes a word.
- Space bar: flick switches language, long-press then drag moves the cursor.
- Languages en_US, en_GB, de_DE, ru_RU. Layouts and themes are JSON, editable in settings.
- Themes: Phosphor Green (default), the Trellis Android themes (Ocean, Terminal,
  Trellis, Sticky Notes, Futuristic, SynthWave, Blueprint, Silkscreen,
  Phosphor P31), Amber Terminal, Graphite. The settings app follows the keyboard theme.
- Learned words sealed with AES-GCM under an Android Keystore key; import,
  export, and a reset that also deletes the key. Password and incognito fields
  are never learned from.
- App text in American English.

## 0.1.1 — 2026-09-26 (debug build, not released)

- Fast typing: per-keystroke suggestion cost cut ~15x (≤1.4 ms on a desktop
  JVM); late cursor reports no longer abandon the word being typed; a second
  finger landing on space or backspace no longer drops a key.
- English (India) replaced with English (UK); US and UK dictionaries separated
  by spelling.

## 0.1.0 — 2026-09-26 (debug build, not released)

- First working keyboard, tested on the emulator.
