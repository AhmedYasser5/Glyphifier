# Glyphifier

Play your own GIFs, photos and short videos on the **Nothing Glyph Matrix** — the Phone (3)'s
25 × 25 panel, and the Phone (4a) Pro's 13 × 13 one — triggered by notification rules you write.

The Matrix is good at telling you *something* happened. Glyphifier makes it tell you *what*: a call
from one person shows one thing, a keyword from certain apps shows another, and anything matching no
rule gets a generated pattern of its own.

<p align="center">
  <img src="docs/media.png" width="30%" alt="The Media screen: a live dot preview pinned above the render controls">
  <img src="docs/rules.png" width="30%" alt="The Rules screen: three rules with their trigger and playback lines">
  <img src="docs/rule-editor.png" width="30%" alt="The rule editor: choosing what a rule shows and for how long">
</p>

## Requirements

| | |
|---|---|
| Phone | Nothing Phone (3) or Phone (4a) Pro |
| Android | 13 (API 33) or newer |
| Access | Notification access, plus three *normal* permissions |

The base **Phone (4a) has no matrix at all** — it has Glyph strips, despite the name reading like a
smaller Phone (4a) Pro. The app says so plainly rather than appearing broken. On any other phone it
still runs as a previewer, falling back to a 25 × 25 preview.

It declares `com.nothing.ketchum.permission.ENABLE`, `WAKE_LOCK` and
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` — all granted at install, which is why the app never shows a
permission prompt and its Permissions page looks empty. No `READ_CONTACTS`, no `READ_PHONE_STATE`,
no storage, no `QUERY_ALL_PACKAGES`, and no network access at all. Picking a caller from your
contacts goes through the system picker, which returns a one-shot read grant for the single contact
you chose.

**Notification access** is a special access rather than a permission: it cannot be requested from a
dialog, only granted in Settings, and nothing works without it.

## What it does

- **A rule binds a notification to a piece of media** — an incoming call from named callers, a
  keyword or regex, a set of apps, or a catch-all for everything else.
- **Matching is by specificity, not list order**: caller-specific call → any call → text and apps →
  text → apps → anything. There is no drag-to-reorder list because there is nothing to reorder — the
  most specific rule that fits always wins, whenever you created it.
- **Import GIFs, photos or short videos.** The format is read from the file's own magic bytes, never
  its extension or the type the picker claims. Videos keep their first 10 seconds at 15 fps.
- **Generated glyphs for everything else.** Anything no rule caught gets an abstract pattern —
  ripples, sweeps, orbits, pulses, bars, spirals — generated per app *and* per sender, and stable
  forever, so you learn to read the panel without picking the phone up. Point it at one of your own
  pictures instead and every app gets its own variation of it.
- **Tune the look per item**: speed, auto-contrast, brightness, gamma, threshold, dithering and
  invert, either for one item or as the default everything else inherits.
- **Playback length** is per rule: a number of seconds, a number of loops, or for as long as the
  notification lasts — so a call rule can hold the panel for a whole ring.
- **Works as a Glyph Toy**, under *Settings → Glyph Interface → Glyph Toys*.

Overlapping notifications **queue** rather than interrupt each other. Calls jump ahead of queued
messages but never cut what is already playing, entries expire so a glyph never arrives after it
stopped meaning anything, and the queue is bounded so a burst cannot hold the panel for minutes.

## Build

The Nothing Glyph SDK is a **submodule**, not vendored into this repository — it is Nothing's
binary, not ours to redistribute. Clone with it, or the build will not find the AAR:

```bash
git clone --recurse-submodules <this repo>
git submodule update --init      # if you already cloned without it
```

```bash
./gradlew assembleDebug        # APK at app/build/outputs/apk/debug/glyphifier.apk
./gradlew testDebugUnitTest    # the whole unit suite, no device needed
./gradlew lint
```

Toolchain: AGP 9.3.1 · Gradle 9.6.1 · JDK 17 · Kotlin 2.4.10 · `compileSdk` 37 · `minSdk` 33 (the
SDK AAR's own floor).

**AGP 9 has built-in Kotlin support** — applying `org.jetbrains.kotlin.android` is a hard error. The
Kotlin version is pinned on the buildscript classpath in the root `build.gradle.kts` so the Compose
and serialization plugins match it.

## Running it

```bash
adb install -r app/build/outputs/apk/debug/glyphifier.apk

# grant notification access without tapping through Settings
adb shell cmd notification allow_listener \
  dev.glyphifier.app/dev.glyphifier.app.notify.GlyphNotificationListener

# post a test notification — quote the WHOLE command, or adb re-tokenises the
# arguments and the title and body land in the wrong fields
adb shell "cmd notification post -t 'CI alert' tagB 'the deploy failed on main'"

# rules only fire with the screen off by default
adb shell input keyevent KEYCODE_SLEEP

adb logcat -s Glyphifier:D GlyphifierToy:D GlyphNotify:D GlyphMatrixManager:D
```

Each rule also has a **Test** button that plays it immediately, bypassing every gate.

**App logs prove nothing about the panel.** To confirm frames reached the hardware rather than
merely leaving our code, look at the system side of the handoff:

```bash
adb logcat -d | grep -E 'NtGlyphServiceImpl: setLightFrame|GlyphService: finalColors'
```

The system also suppresses the panel outright when the phone is pocketed or lying face up, so a
correct setup can still look dead on a desk.

## Why a rule sometimes does nothing

The panel is **arbitrated, not raced**. Nothing's `invalidateLightStates` keeps a map of light
states and displays the live one with the highest fixed `ordinal`. App frames land on light 123 at
ordinal 10016; the ringtone light is 103 at 10023 and the notification light 102 at 10018. Both
outrank every app permanently, and the SDK exposes no way to pick a light — so re-asserting frames
on a timer cannot help, because there is no race to win.

In practice a call rule's media often appears only once the ringing stops. The only fix is to stop
the competing light opening at all:

- **The phone's own ringtone** — *Glyph Interface → Ringtones → Sound only*. The audio is
  unaffected; only the lights stop. Check any per-contact ringtone too, since a contact's own
  ringtone is used instead of the global one.
- **The notification sound** — the same idea, but a separate switch on a separate screen
  (*Notifications → Default sound engine → Sound only*). Changing the ringtone's setting does
  nothing here.
- **Apps that play their own ringtone** (WhatsApp, Telegram, Signal, Teams) — the audio framework
  opens the light straight from the sound, and that path has no *Sound only* check, no per-app
  allowlist and no per-type gate. Nothing in this app can reach it. Silencing the ringtone inside
  that app is the only thing that works; vibration is unaffected.

Generative sounds are **not** themselves a conflict. Generative mode *substitutes* the sound, so the
stored URI's `soundOnly` parameter stops being read and the global mode flag takes over — which is
why setting *Sound only* can look like it does nothing. The app reads the mode first and reports
whichever switch actually applies.

Anything else with notification access can also drive the matrix through the same call this app
uses, so its writes are indistinguishable from ours. The Setup screen lists what it finds, reading
only settings that need no permission. It never writes any of them — that would mean editing your
sound configuration.

## How it works

Notification → gate → rule match → baked frames → matrix.

**Nothing is decoded while a notification is arriving.** Media is converted once, at import, into
raw luminance frames and persisted as a versioned sidecar — a 3.5 MB GIF becomes about 99 KB. The
*look* is deliberately not baked: it is a lookup table built at render time, so changing contrast or
gamma costs a table rebuild rather than a re-decode. Speed is applied at playback for the same
reason, so the sidecar keeps the media's real timing.

**The conversion runs in linear light.** An image byte is not proportional to light — it is roughly
`light^(1/2.2)` — so averaging those bytes when downscaling is the classic gamma error: a
black-and-white checkerboard averages to 128 when the honest answer is 188. Every source pixel is
box-filtered into its destination cell rather than bilinearly sampled (at a 19× reduction that reads
about 4 of the ~370 pixels behind a cell), weighted with Rec. **709** rather than 601, and
re-encoded for storage.

**Auto-levels measure by percentile**, not min/max, so one stray bright pixel cannot pin the white
point and cancel the stretch. Per-frame endpoints are smoothed across neighbouring frames, because
normalising frames in isolation flickers. Dithering is ordered Bayer, never error diffusion:
Floyd–Steinberg reroutes its error when one frame differs slightly from the last, so static regions
visibly boil.

**Brightness is a gain, not a ceiling.** A ceiling can only ever dim — it pulls a blown-out image
down and leaves a dark one exactly as dark, which is the opposite of evening out intensity. There is
no brightness call anywhere in the SDK; the system scales whatever values we send by your own Glyph
brightness, so no app can exceed it. *Auto* combines a content term with an ambient reading taken
from the Phone (3)'s **rear** light sensor — reading the front one would dim the panel exactly when
it is most visible, since a face-down phone puts that sensor against the desk.

**The panel size is resolved at startup, not compiled in**, from the device the app finds itself on.
Sidecars record the size they were baked at and are rebuilt when it does not match, so the same
library works on either phone.

### Layout

```
app/src/main/java/dev/glyphifier/app/
├── gif/      decode, cache, tone-map, pace frames, generate patterns  (no Android UI types)
├── glyph/    the SDK binding, the player, the panel-conflict reader
├── rules/    matching and gating                                      (pure, Android-free)
├── notify/   the notification listener and the playback queue
└── ui/       Compose screens, and ui/design/ — a design system with no domain imports
```

`ui/design/` must keep compiling with no knowledge of Glyphifier — which is why its preview takes
`columns`/`rows` instead of reading the panel geometry, and why `ui/PanelStage.kt` exists as the one
seam that binds it back. The domain packages hold the other end of the same rule: no Compose, no
`ui` imports. Both directions are checkable in one command each:

```bash
grep -r dev.glyphifier.app app/src/main/java/dev/glyphifier/app/ui/design/   # package lines only
grep -rE 'androidx.compose|glyphifier.app.ui' app/src/main/java/dev/glyphifier/app/{gif,glyph,rules,notify}/
```

Everything on screen is drawn from one primitive — round-capped points on a fixed pitch, the same
call the panel's own output is built from — which is why the app ships no icon dependency at all.
The palette is the panel's own eight luminance steps, so a control at rest and a cell at rest are
the same colour, and a switch that is on is *lit* rather than coloured.

**[CLAUDE.md](CLAUDE.md) is the long-form engineering record**: which device constants actually have
a matrix, what the SDK does and does not expose, why the previews are a performance hotspot, and the
things that fail silently rather than loudly. Read it before changing anything under `gif/` or
`glyph/`.

## Tests

```bash
./gradlew testDebugUnitTest
```

Pure logic is plain JUnit; anything touching `Bitmap`, assets or files uses Robolectric. Tests
deliberately favour what fails *silently* on a device — schema migrations, truncated sidecars, gate
ordering, the linear-light maths on images with analytically known answers, and a golden test that
pins generated glyphs byte-for-byte so a shifted constant cannot quietly re-roll everyone's
patterns.

## Licence

[Apache License 2.0](LICENSE).

The Glyph SDK under `third_party/` is **Nothing's**, included as a submodule and covered by their
terms rather than by this licence.
