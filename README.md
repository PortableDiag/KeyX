# KeyX

An offline Android keyboard to replace SwiftKey, with its feature set and its
**Material Phosphor Green** look — and **no `INTERNET` permission**. The only
permission is `VIBRATE`; nothing typed here can leave the phone through it.

## What it does

| | |
|---|---|
| Autocorrect | on space and punctuation; neighboring-key slips, doubled letters, missing apostrophes and accents are cheap edits. Backspace straight after a correction puts the typed word back and teaches it. Chat words (`lol`, `idk`, `hmm`, `btw`) are words. Only names are capitalized on their own (`joe` → `Joe`, `i` → `I`, `mr` → `Mr`); symbols and acronyms in the word lists (`Th`, `ER`, `SAM`, `OK`) are offered in the strip, never forced |
| Touch | where the finger lands on a key counts, not only which key: a tap on the edge of `g` toward `h` is nearly an `h`. A rare listed word one such near miss from a far commoner one is corrected (`ks` → `is`); hit squarely, it stays |
| Aim | KeyX learns where your fingers really land, separately for each half of each letter row, and shifts the letter keys to match (up to a quarter key, after 40 letters; portrait). Only averages are kept, sealed with the words; Settings shows them and *Learn my aim* turns it off |
| Stray spaces | `hav e` → `have`; a space touched high, where a letter above it was meant, fills it in (`belie e` → `believe`). Backspace splits it again, with the left part as it was corrected (`have e`) |
| Space slips | `c v b n m` between two everyday words read as a space, wherever on the key it was hit (`wantbto` → `want to`); with a one-letter half (`ibam`) only when touched low, toward the space bar; into a rarer word it is offered in the strip (`inbboston` → `in Boston`); very common words run together come apart (`ofthe` → `of the`, not in German). Never in tags, handles, or before punctuation. The space bar also takes the nearest 12% of the comma and period keys |
| Predictions | completions while typing, next-word predictions after; the strip is SwiftKey's shape — center is what space commits, left shows the word as typed when a correction is pending. Long-press a suggestion to remove it (asks first). Optional second row: six words in the same height |
| Word grid | optional button at the strip's right: the keys become a grid of whole words to tap, with comma, space, period, backspace and enter below |
| Emoji | dedicated emoji key and panel (Emoji ≤14, recents); **search** (🔍 in the panel: the letters type the query, matches by name and keyword fill the strip — `pizz` → 🍕, `lol` → 😂, `red heart` → ❤️; it stays open for another, ‹ goes back); emoji predictions ("pizz" → 🍕); tapping one while typing replaces the word, as SwiftKey does |
| Swipe typing | shape-matching decoder over the dictionary; swiped words get spaces automatically, backspace removes one whole. Fast tapping is never read as a swipe: within 350 ms of the last tap a stroke must travel 1.5 keys to start one, and a quick short slide, or one a second finger lands on, is a tap |
| Space bar | flick left/right = switch language; long-press then drag = cursor control; shows the language name |
| Shift | double-tap is caps lock, always — at a sentence start too, and mid-word it capitalizes the word so far (`h` ⇧⇧ `ello` → `HELLO`); a single tap on a word being typed cycles its case: ALL CAPS → lowercase → Capitalized; autocorrect keeps the case picked. Shift then a letter mid-word is camelCase (`my` ⇧ `var` → `myVar`); words with an inner capital are never autocorrected |
| Rows | number row; **arrow-key row** below the keyboard in SwiftKey's order: ↑ ↓ ← → |
| Backspace | hold: three letters, then a whole word every quarter second, as SwiftKey; swipe left deletes a word |
| Long-press | the symbol hint on each key, plus every accent; the symbol opens under the finger, even on edge keys |
| Period | SwiftKey's quick punctuation: slide right for `?`, left for `!`; long-press opens on `.` with `?` to its right |
| Voice | long-press comma (or toolbar) hands over to the system voice keyboard (e.g. Google voice typing, which must be turned on under Manage keyboards; if none is on, the key opens that list) — KeyX has no microphone |
| Clipboard | a fresh copy is offered in the strip; the panel holds this session's clips in memory only — **ClipX** keeps the history (open / save-to buttons) |
| Themes | **Phosphor Green** (default), plus the Trellis Android themes — Ocean, Terminal, Trellis, Sticky Notes, Futuristic, SynthWave, Turbohaul, Zoro, Nebula, Blueprint, Silkscreen, Phosphor P31 — Amber Terminal, Graphite, and SwiftKey's glowing outlines as **Neon** (cyan and violet) and **White Glow**, and **Material You**, which takes the wallpaper's colors and follows light/dark (Android 12+). The settings app wears whichever theme the keyboard does |
| Faces | `:)` `;)` `:(` `:/` keep their space from the word: `lol :) `, not `lol:)` |
| Settings | About shows the version (`KeyX 0.2.27`), read from the build |
| Also | auto-caps, double-space period, a space after `. , ! ? ; :` (digits close it back up: `3.14`, `1,000`, `10:30`; domains close up too: `dry.ai`, `https://`, `www.`; off in URL and email fields), smart punctuation, key-press popup, keyboard height, vibration strength |

**Languages:** en_US, en_GB (British spelling; both Englishes share one learned vocabulary), de_DE (QWERTZ, Ü Ö Ä), ru_RU (ЙЦУКЕН). Each is a
layout (`assets/layouts/<id>.json`) plus a dictionary pack (`assets/dicts/`).
Layouts and themes are **data**: Settings edits a layout's JSON (validated
before it is saved) and makes a custom theme from the current one. Three optional theme keys draw
the glowing look: `glow` (0–1, a halo in each outline's color), `keyEdge` (a lip
under each key) and `functionBorder` (outlines function keys, the number row,
the arrow row and the suggestion slots).

**Learning** is a per-language word and word-pair model, sealed with AES-GCM
under an Android Keystore key (`learned.sealed`). Settings → *Import words*
(plain word list, optional counts), *Export*, *Reset learning* — reset deletes
the model (aim included), the file, the key and the emoji recents. Password fields and
`IME_FLAG_NO_PERSONALIZED_LEARNING` fields are never learned from; password
fields get no suggestions. Backup and device transfer are excluded.

## Known gaps

- **SwiftKey import via root** is not built — its learned-model format was not
  available to test against. *Import words* takes a plain word list.
- **German noun case** is partly data-limited: the source text is lowercase and
  hunspell's flags cannot always tell a noun from a nominalized adjective, so a
  few words (`mädchen` before `Mädchen`) rank in the wrong case until typing
  teaches them.
- **Space after punctuation** recognizes web addresses by their top-level
  domain (`dry.ai`, `trelliscards.com`), `https://`, `www.` and `@`. A domain
  whose ending is an everyday word (`.is`, `.it`, `.me`, `.to`, `.us`) or isn't
  on the list (`.news`, `.page`) still comes out `example. me`; URL and email
  fields are exempt, and the setting turns it off.
- **Removed suggestions** have no list in Settings yet: a removed word comes
  back by tapping it as typed, by *Import words*, or with *Reset learning*.
- **No license yet:** the repo is public, but until a LICENSE is chosen the code
  is all rights reserved. The dictionary packs are CC BY-SA 4.0 (see below).
- **Space slips:** an unlisted word made of two everyday ones around `c v b n m` (`catcall`, `bemused`) or of two very common ones (`onetime`) is split: 156 of 33,814 unlisted dictionary words, up from 68 before 0.2.25. Backspace undoes it. About half of the 1,000 commonest words cut by a stray space are rejoined — not where the left part is a common word itself (`to day`).
- **Unlisted names** one letter from a listed word are corrected even when typed cleanly (`sami` → `same`), as before 0.2.22: about 3% of words in a name-heavy test set. Backspace keeps and teaches the name.
- **Not verified on a real device yet:** fast slid taps read as taps, and quick slid space taps typing a space (0.2.27; emulator, injected touches), double-tap caps lock (0.2.26), square-hit space slips (0.2.25), emoji search (0.2.24; both checked on the emulator), learned aim, stray spaces and word-pair context (0.2.23), the touch model, space slips and wider space bar (0.2.22), "hows" → "how's" and the other restored apostrophes (0.2.21), the Turbohaul, Zoro, Nebula and Material You themes (0.2.18–0.2.20; Material You following wallpaper and dark-mode changes), the mic key opening the keyboard list when no voice keyboard is on (0.2.17), the About version (0.2.15), chat words (0.2.14), faces and the edge-key popup (0.2.13), emoji replacing the word and camelCase (0.2.11), the word grid (0.2.10), two rows of suggestions and the `<` `>` keys (0.2.9, 0.2.8), long-press removal and domain spacing (0.2.6), space after punctuation (0.2.5), the 0.2.3 erase-and-retype fix, voice hand-off, SMS one-time codes
  surfacing with a third-party IME, the ClipX buttons, and whether the fast-typing
  fixes cure the jam seen on the phone (the emulator could not reproduce it).

## Layout of the code

| | |
|---|---|
| `predict/` | dictionary, suggester (autocorrect/prediction), learned model, gesture decoder — pure Kotlin |
| `ime/InputEngine` | every editing decision, against an `Editor` interface — tested on the JVM with a fake editor |
| `ime/KeyXService`, `ime/KeyboardView` | the input method and its one Canvas view (strip, keys, arrow row, panels) |
| `layout/`, `theme/` | JSON → keys and colors |
| `data/` | settings, Keystore sealing, the shared per-process repository |
| `tools/` | `build_dicts.py`, `build_pairs.py`, `build_emoji.py` — rebuild the bundled data |

Dictionary data: [FrequencyWords](https://github.com/hermitdave/FrequencyWords)
(OpenSubtitles 2018, CC BY-SA 4.0), filtered against the system word lists (plus a short list of chat words they lack) and,
for German, LibreOffice's hunspell `de_DE_frami` to restore umlauts and noun case.
Word pairs (`assets/pairs/`, built by `tools/build_pairs.py`): [Tatoeba](https://tatoeba.org) sentences, CC BY 2.0.
Emoji: Unicode `emoji-test.txt` 15.1.

## Toolchain

Android + Compose, on the toolchain every Android project on this machine
already builds with: **AGP 8.2.2, Kotlin 1.9.24, Gradle 8.11.1, JDK 17**, Compose
BOM 2024.06.00, `minSdk 26 / targetSdk 34`.

## Signing

There is **no signing config in Gradle and no keystore in this repo**, by
design. Release artifacts are signed by keystore-manager, which never hands out
a key:

```
./gradlew assembleRelease
pf sign app/build/outputs/apk/release/app-release-unsigned.apk --key KeyX
```

`pf sign` sends the artifact to the vault, gets it back signed, writes it beside
the original and then **verifies the signature locally with `apksigner`** — a
signature nothing has checked is a signature taken on trust.

A release goes to two places: the signed `-signed.apk`, renamed to
`KeyX-X.Y.Z.apk`, is attached to the GitHub release, then copied to the NAS at
`smb://192.168.0.51/NAS/_Transfer_/`
(`smbclient //192.168.0.51/NAS -N -c 'cd _Transfer_; put KeyX-X.Y.Z.apk'`).
App Manager on the phone picks it up from the GitHub release. Before App Manager
1.7.4 it missed new releases: it only re-read a repo when GitHub's `updated_at`
changed, and a push or a release never changes that.

A Gradle signing config means a keystore and its passwords have to live
somewhere a build can read them, and "somewhere a build can read them" has meant
committed to the repo more than once.

## Build

```
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lintDebug
```

`local.properties` points Gradle at the SDK. It is gitignored, because it is a
path on one machine.

## Gates

`pf gate .` runs all four. The one that matters is smoke:

| gate | what it does |
|---|---|
| build | `./gradlew assembleDebug` |
| test | `./gradlew testDebugUnitTest` |
| lint | `./gradlew lintDebug` |
| smoke | installs the APK on a device, launches it, **checks the process is still alive four seconds later**, and screencaps it to `pf-smoke.png` |

`adb install` prints `Failure` and exits 0, and `monkey` exits 0 for an app that
crashed on start. Both are checked explicitly, because both have looked like
success on this machine before.

The smoke gate needs an emulator, and it must be **your own**: several agents
share this machine, and each one's emulator is somebody else's to everyone
else. KeyX has its own AVD, `keyx_api35`:

```
pf emulator keyx_api35                 # free port, read-only, waits for boot
ANDROID_SERIAL=emulator-<port> pf gate .
adb -s emulator-<port> emu kill        # when done
```

With several emulators attached and no `ANDROID_SERIAL`, `pf gate` refuses
rather than guessing. Timing bugs (late selection reports) happen only on the
phone; `InputEngineTest` replays them with `onCursorMoved()` between edits.
