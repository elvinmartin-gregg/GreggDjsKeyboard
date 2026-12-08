# Gregg DJS Handwriting Keyboard for Android

An Android `InputMethodService` keyboard modeled directly after the **Gboard Handwriting Keyboard**, built specifically for **Gregg Shorthand — Diamond Jubilee Series (DJS)**.

## Key Features

1. **Gboard-Modeled Handwriting Pad & Keyboard UI**
   - Full-width, low-latency quadratic Bézier shorthand canvas with a ruled **Gregg DJS baseline** and **1U proportional reference guide** (for distinguishing short/medium/long strokes and above-the-line positional brief forms).
   - Multi-stroke grouping with live `InputConnection` composing previews and configurable auto-commit dwell timer (allowing pen lifts for initial/final `h`/`-ing` dots, `w` under-dashes, `/` disjoined prefixes & suffixes, and `-/-` intersections).
   - Scrollable Gboard-style top suggestion strip with `[DJS Brief]`, `[DJS Dict]`, `[DJS Phrase]`, and `[Analytical]` badges, plus a tap-to-inspect live GST stroke breakdown pill.
   - Full Gboard bottom row: `?123` symbols/numbers panel, `🌐` system IME switcher, `⇧ / ⇪` Shift & Caps-Lock, trackpad-scrubbing Spacebar (with double-space period), `.` quick punctuation, repeatable `⌫` Backspace (clearing uncommitted ink first), and dynamic `↵` Enter/Search/Send/Go action key.
   - Automatic Light & Dark Material 3 Gboard themes.

2. **Complete In-Memory Diamond Jubilee Dictionary (35,828 Outlines)**
   - Pre-compiled `app/src/main/assets/djs_dictionary.tsv` holding **35,828** Diamond Jubilee Series word outlines, brief forms, 1,550 phrases, and 2,820 disjoined/intersected outlines in memory.
   - Instant `O(1)` exact outline lookup + baseline/chirality disambiguation (`^o` *over* vs `o` *of*, `^u` *under* vs `u` *you*, `s1`/`s2`, `th1`/`th2`) + Gregg-proportion-weighted fuzzy stroke edit-distance search.

3. **Analytical Diamond Jubilee Manual Rules Decoder**
   - Decodes outlines analytically from principles taught in the *Gregg Shorthand: Diamond Jubilee Series* student's manual:
     - **Brief-Form & Root Inflections**: e.g. `g-v` (*govern*) + `-r` → *governor*, `o-d` (*order*) + `-d` → *ordered*.
     - **Disjoined Word Beginnings (`/`)**: `e-l/` (*electr-*), `n/` (*inter-/enter-*), `t/` (*trans-*), `s/` (*super-/circum-/self-*), `sh/` (*short-/ship-*), `p/` (*post-*), `o/` (*over-*), `u/` (*under-*), `k/` (*centr-/contr-/counter-*), `m/` (*magn-/Mc-*), `m-l/` (*multi-*), `g/` (*grand-*).
     - **Disjoined Word Endings (`/`)**: `/l` (*-bility/-ility/-logical*), `/f` (*-fication*), `/k` (*-ical/-cle*), `/k-e` (*-ically*), `/e` (*-ingly*), `/s` (*-ings*), `/g` (*-gram*), `/d` (*-hood/-ward*), `/sh` (*-ship*), `/m` (*-mental*), `/u` (*-ulate*).
     - **Intersection Principles (`-/-`)**: `k-/-t` (*quantity*), `a-/-m` (*a.m.*), `v-/-v` (*vice versa*), commercial intersections.
     - **Phonetic Consonant-Skeleton & Vowel-Omission Synthesis**: Resolves omitted unaccented vowels and synthesizes clean phonetic spellings even for out-of-vocabulary words and proper nouns.
     - **Viterbi Analytical Phrasing**: Segments novel joined multi-word shorthand phrases (e.g. `a-d-l-i-k` → *"I would like"*, `u-sh-d-v` → *"you should have"*).

4. **Companion Setup, Sandbox, Dictionary & Visual Manual App**
   - **Setup & Pad**: 2-step system IME activation + live in-app Gboard shorthand pad and rule inspector.
   - **DJS Dictionary**: Search all 35,828 outlines by English word or GST strokes with vector shorthand previews and one-tap **Ghost Trace** practice.
   - **DJS Manual**: Illustrated vector reference guide for straight proportions, elliptical curves, circles/hooks, blends, and disjoiners.

## Building & Installing

Open `GreggDjsKeyboard` in **Android Studio** (or build via CLI with JDK 17 + Android SDK API 34):

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
