# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Android app that plays GIFs, photos and short videos on the **Nothing Glyph Matrix** — the
Phone (3)'s 25x25 panel and the Phone (4a) Pro's 13x13 one — triggered by notification rules.
Kotlin + Compose, single `:app` module.

## Commands

The Glyph SDK is a **git submodule** under `third_party/`, not a checked-in AAR — it is Nothing's
binary and this repo is public. A fresh clone must `git submodule update --init` or the build fails
on a missing file path, which reads as a Gradle error rather than a missing dependency.

```bash
git submodule update --init             # once per clone
./gradlew assembleDebug                 # APK -> app/build/outputs/apk/debug/glyphifier.apk
                                        # every variant's APK is named glyphifier.apk; see
                                        # the androidComponents block in app/build.gradle.kts
./gradlew testDebugUnitTest             # full unit suite
./gradlew testDebugUnitTest --tests '*RuleMatcherTest'                     # one class
./gradlew testDebugUnitTest --tests '*RuleMatcherTest.a blank keyword*'    # one test
./gradlew lint
```

`adb` is not on PATH: use `~/Android/Sdk/platform-tools/adb`.

```bash
adb install -r app/build/outputs/apk/debug/glyphifier.apk
adb logcat -s GlyphNotify:D Glyphifier:D GlyphifierToy:D GlyphMatrixManager:D
```

**Release builds are minified; `app/proguard-rules.pro` is load-bearing.** R8 takes the APK from
31 MB to 2.6 MB and obfuscates class names, and an incomplete keep rule fails at *runtime*, not at
build time. Three things are kept deliberately: the whole `com.nothing.ketchum` package (a vendor AAR
with no consumer rules, whose surface was only ever mapped by `javap` — a wrong guess there presents
as "the panel just does not light"), the generated `$$serializer` classes, and `ViewModel`
constructors, which `AndroidViewModelFactory` calls reflectively. The on-disk JSON is safe from
obfuscation by construction: the sealed hierarchies name their discriminators with `@SerialName`,
and property names are compiled into the generated descriptors as literals. Verify a release build
by running it, not by reading the build log — `assembleRelease` succeeding proves nothing about
whether `rules.json` still deserializes.

## Toolchain gotchas

- **AGP 9 has built-in Kotlin support** — applying `org.jetbrains.kotlin.android` is a hard
  error. The Kotlin version is pinned on the buildscript classpath in the root
  `build.gradle.kts` so the Compose and serialization plugins match it.
- `compileSdk`/`buildToolsVersion` are 37; only some SDK levels are installed locally. Bumping
  them may require `~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager`.
- Robolectric tests are pinned to `@Config(sdk = [36])` — `compileSdk` tracks the newest AndroidX
  requirement, which runs ahead of the Android images Robolectric ships.

## Things that fail silently — check these first

- **Device constant, and there are two matrices.** `javap` over the AAR gives ten devices, of which
  exactly **two** have a matrix — and `Common.getDeviceMatrixLength()` returns `25`, `13` or `0`.
  Only `DEVICE_23112` and `DEVICE_25111p` carry a `_MATRIX_LENGTH`; every other device has a
  channel `_SIZE` and nothing else, which is the cheapest way to tell the two groups apart:

  | Constant | Model | Panel |
  |---|---|---|
  | `DEVICE_23112` | `A024` — Phone (3) | 25x25 |
  | `DEVICE_25111p` | `A069P` — Phone (4a) Pro | 13x13 |
  | `DEVICE_25111` | `A069` — Phone (4a) | 6-channel strip, **no matrix** |
  | `DEVICE_25131` | Phone (4b) | strip, **no matrix** |
  | `DEVICE_20111/22111/23111/23113/24111` | A063/A065/A142/A142P/A059 | strips, 15–36 channels |

  The trap is the naming: **the base Phone (4a) is not a smaller Phone (4a) Pro**, it has no matrix
  at all. `GlyphDevice` owns this and must be asked rather than assuming a constant — registering
  the wrong one throws nothing and makes every frame push a no-op. Order matters in its `when`:
  `is25111p()` is checked before `is25111()`, or a Pro would be classified strip-only. Confirm with
  `adb shell getprop ro.product.model`.
- **There is no brightness API.** The entire SDK surface is `setMatrixFrame`/`setAppMatrixFrame`,
  `closeAppMatrix`, `setGlyphMatrixTimeout`, `turnOff` — verified by `javap` over the AAR. The
  system scales the 0..255 values we send by the user's own Glyph brightness, so an app can only
  ever dim *relative to* it. Do not add a control that claims to exceed it.
- **Prefer the rear light sensor.** The Phone (3) has `qti.sensor.light_back` alongside the normal
  front-facing one; it is a vendor type with no framework constant, so it has to be found via
  `getSensorList(TYPE_ALL)` matching `stringType`. Reading the front sensor for anything about the
  matrix is backwards — the panel is most visible when the phone is face down, which is exactly
  when the front sensor is against the desk reading ~0 lux.
- **App logs prove nothing about the panel.** To verify frames reached the hardware, look at the
  system side: `adb logcat -d | grep -E 'NtGlyphServiceImpl: setLightFrame|GlyphService: finalColors'`.
- **Reaching the hardware is not the same as being seen, and it is not a race.** The panel is
  arbitrated: `NtGlyphServiceImpl.invalidateLightStates` keeps a *map* of light states and selects
  the live one with the highest **`ordinal`** — a fixed number per light, printable with
  `adb shell dumpsys lights`. App frames land on light **123, ordinal 10016**. The ringtone light
  is **103 at 10023** and the notification light **102 at 10018**, so both outrank us permanently,
  and the SDK exposes no way to pick a light. Do not try to out-write them: a re-assert timer
  cannot beat a comparison. The log line `invalidateLightStates selected id:` alongside
  `All states:{…}` names the winner outright and is the fastest way to settle "who owns the panel
  right now". Measured: during a ringing call `selected id:103` 99×, and `123` only once the
  ringtone stopped — which is exactly the "our GIF appears after I hang up" symptom.
- **The only fix is to stop the competing light opening at all**, which is where the three ringtone
  paths differ — and they differ by *caller*, not by setting:
  - **Dialer (cellular).** `com.nt.server.telecom.glyphs.LedController.startLedRing` computes
    `isLedEffectEnabled() && !isSoundOnly(uri)` and emits `light_state=off` when false. So
    `soundOnly=1` **works here and keeps the audio** — light 103 never opens. Note `getRingtoneUri`
    resolves the **per-contact** ringtone, so one contact's custom sound can re-enable the glyph
    while the global setting looks correct.
  - **Third-party callers (WhatsApp, Telegram, Signal).** They play their own ringtone, and the
    audio framework spots the track on the ring stream and calls `addAudioLightRequest` directly
    (`audioType:2`, `addby:2`). That path has **no `soundOnly` check, no per-type gate and no
    per-app allowlist** — nothing gates it but `led_effect_enable`. It resolves the sound's *title*
    against a static 51-name table (`crossing` → CSV 22) and, on a miss, **falls back to CSV 0
    rather than to nothing** — so switching to a downloaded ringtone only changes *which* pattern
    plays. Silencing that app's ringtone is the only thing that works; vibration is unaffected.
  - **Notifications.** `NtNotificationManagerServiceImpl.playGlyphEffect`, gated by
    `mGlyphNotificationEnable` plus `!isInCall`, `!isScreenOn`, `!isSoundOnly` and importance. This
    is the *only* reader of the literal `soundOnly=1` besides Telecom — grep the framework and there
    are exactly two.
- **`led_effect_call_enalbe` is dead on the Phone (3).** It exists only in `framework.jar` (the
  `Settings.Global` constant) and `SettingsProvider.apk` (its default). Nothing reads it. It is a
  Phone (1)/(2) leftover; `PanelConflicts` used to report it and sent the user to a switch that
  changes nothing.
- **`led_effect_enable` is not a usable lever either.** It gates every Nothing path *and* ours:
  `invalidateLightStates` skips all lights except the set `{105, 106, 114, 120, 122}` when it is
  off, and **123 is not in that set**.
- **Nothing lights the panel from two independent places.** `NtNotificationManagerService.playGlyphEffect`
  is the "Glyph Notifications" feature and prints its whole gate list on every skip. `playGenerativeNotificationGlyph`
  → `NtAudioGlyphServiceImpl` is *generative sounds*, plays a per-sound CSV from
  `/storage/emulated/0/NTGenerateNotification/GenerateGlyph/`, and is **not gated by the Glyph
  Notifications switch**. Turning that switch off and concluding the system is quiet is wrong.
- **The system framework is readable, and reading it beats guessing.** `nt-services.jar` holds
  `NtGlyphServiceImpl`, `NtAudioGlyphServiceImpl` and `NtNotificationManagerServiceImpl`; Telecom's
  glyph gate is in `Telecom.apk` under `com.nt.server.telecom.glyphs`. `adb pull` the jar, `unzip`
  `classes.dex`, then `~/Android/Sdk/build-tools/37.0.0/dexdump -d` it — the class and method names
  survive obfuscation even though fields do not, and the log strings map straight onto the branches.
  Several days of guesswork here were settled in minutes this way.
- **Other Glyph apps are invisible in the logs.** Anything with notification access can drive the
  matrix through `setAppMatrixFrame`, the same call we make, so its writes look exactly like ours.
  Check `settings get secure enabled_notification_listeners` before blaming the system — four
  rival apps were competing on the developer's phone and none of them ever appeared as a
  distinguishable writer.
- The system also suppresses the panel via `mPocketMode` and `mScreenUpward` — a pocketed or
  face-up phone will not light even when everything else is correct.
- **A `Dialog` is its own window, so `LocalContentColor` resets to black.** Everything else in the
  app is drawn inside the Activity's `Surface`, which sets the content colour; a dialog is not, so
  any `Text` in one that does not name a colour renders black on a near-black panel and is
  effectively invisible. `GlyphDialog` therefore wraps its content in a `Surface` with an explicit
  `contentColor` rather than colouring each `Text`, so anything added later inherits correctly.
  `Panel` gets away with a plain `Column` only because it is always inside that outer surface.
- **`windowSoftInputMode` must be `adjustResize`, and unset does not mean that.** Left out, it
  resolved to `adjust=pan` (visible as `sim={adjust=pan}` in `dumpsys window windows`), where the
  system slides the whole window up to reveal a focused field *and* Compose applies the IME inset on
  top — a focused text field then sits a keyboard's height above the keyboard, with a band of empty
  screen between. With edge-to-edge, `adjustResize` resizes nothing; it stops the panning and lets
  the IME arrive as an inset. The bottom inset is then applied **once**, at the bottom-most element,
  as `WindowInsets.ime.union(WindowInsets.navigationBars)` — `imePadding()` on a container plus
  `navigationBarsPadding()` on a pinned bar inside it counts the navigation bar twice.
- **`adb shell` re-tokenises arguments.** Quote the whole command or title/body land in the wrong
  fields: `adb shell "cmd notification post -t 'CI alert' tag 'the deploy failed'"`.
- Grant notification access without the Settings UI:
  `adb shell cmd notification allow_listener dev.glyphifier.app/dev.glyphifier.app.notify.GlyphNotificationListener`

## Architecture

Flow: notification → gate → rule match → baked frames → matrix.

**The panel size is resolved at startup, not compiled in.** `Matrix.WIDTH/HEIGHT/SIZE` were `const`
until the Phone (4a) Pro turned up with a 13x13 panel against the Phone (3)'s 25x25. They are now
computed properties over one process-wide length, set once by `GlyphifierApp.onCreate` from
`GlyphDevice` — the one place guaranteed to run before the Activity, the listener or the Toy, any of
which the system may start first. A mutable global is the right shape here and not laziness: a phone
has one panel, it cannot change under a running process, and the alternative is threading an
identical value through `GifToMatrix`, `FrameCache`, `LevelStats`, `ToneMap`, `GlyphPatterns`,
`GlyphVariations` and the player. **Unknown devices fall back to 25**, so emulators and non-Nothing
phones behave exactly as before and the app stays usable as a previewer.

Two things make this cheaper than it looks. **Sidecars need no migration**: the header already
records the width and height it was baked at and `FrameCache.isCurrent` rejects a mismatch, so a
different phone reports every sidecar stale and `bakeMissingSidecars` rebakes from the retained
original media while idle. And **`PatternField` needed no change at all** — it is defined in
normalised coordinates and never mentions `Matrix`, so only `GlyphPatterns.rasterise` maps it onto
the grid. Its `Params` ranges are already coarse enough to survive the smaller panel: `bands` is
1..3 across the whole width, so even at 13 cells the tightest case is ~4.3 cells per band, above the
~3-cell floor where features alias into shimmer. That the file is untouched is also what proves
Phone (3) output is unchanged; `GlyphPatternsGoldenTest` is the check, and it must pass without
edits.

**The 13x13 path is unverified on hardware.** It was written with only a Phone (3) to hand.
`MatrixSizeTest` pins that the pipeline is genuinely size-driven rather than accidentally working
because every number was 25, but nothing here proves a pattern *reads well* at 13.

**`gif/` — decode once, render cheaply.** Images are decoded **only at import**
(`GifToMatrix.bake`) into raw 25×25 luminance and persisted by `FrameCache` as a versioned
`<id>.frames` sidecar (a 3.5 MB GIF becomes ~99 KB). Nothing on the notification path may decode
a GIF. Look is deliberately *not* baked: it is a lookup table built by `ToneMap` at render time,
so changing options costs a table rebuild rather than a re-decode. `GlyphAnimation` stores one
byte per cell (4× less RAM than `Int`s) and renders into a caller-supplied buffer; `FrameCache`'s
LRU evicts against a byte budget, not an entry count.

**GIFs, stills and video share one pipeline.** `GifToMatrix.bake` dispatches on the *bytes* via
`SourceFormat` — never on a file extension or the picker's MIME type, both of which are just
assertions someone else made. **MP4 and HEIC both begin with `ftyp`**, so ISO-BMFF is split by the
brand that follows it; treating every `ftyp` file as an image sends a video to the image decoder,
which rejects it, and the video then refuses to import for no visible reason.
A still becomes a one-frame `GlyphAnimation` with a real 1000 ms delay rather than zero, so
nothing downstream needs to know it is not a GIF: loop-counted durations still mean something,
and `GlyphPlayer`'s duplicate-frame check collapses it to one SDK call. Stills go through
`ImageDecoder`, not `BitmapFactory`, because it applies EXIF rotation (portrait photos otherwise
land sideways) and reads HEIF; `setTargetSampleSize` bounds memory, since a 50 MP phone photo is
~200 MB decoded whole. Validity is an **allowlist of magic numbers**, not "whatever the platform
declines to decode" — that varies by OS version and codec, and under Robolectric the
`BitmapFactory` shadow returns a fake bitmap for arbitrary bytes, so a decoder-based check passes
tests while rejecting nothing.

**Video is decoded once, at import, and capped.** `VideoToMatrix` samples at
`SAMPLE_FPS` (15, deliberately under `GlyphPlayer`'s ~25fps ceiling — sampling faster decodes
frames the player then coalesces away, paid for twice in import time and sidecar size) and keeps
`MAX_DURATION_MS` (10s). Three minutes would otherwise be 2700 frames and a 1.7 MB sidecar; the UI
states the limit rather than truncating quietly. Seeking uses `OPTION_CLOSEST`, **not**
`OPTION_CLOSEST_SYNC` — sync frames can be seconds apart, so the sync variant returns the same
keyframe repeatedly and bakes what looks like a still. Frames come from
`MediaMetadataRetriever` fed by a `MediaDataSource` over the byte array, since it has no
byte-array entry point and a temp file would mean a second copy of a video already in memory.

Note the storage names stay GIF-flavoured — `GifLibrary`, `GifEntry`, `<id>.gif`, `Rule.gifId`.
`gifId` is a serialized field in `rules.json`, so renaming it would break every existing rule for
cosmetics.

**The conversion is done in linear light, and that is load-bearing.** A GIF byte is roughly
light^(1/2.2), so averaging those bytes when downscaling is the classic gamma error — a
black-and-white checkerboard averages to 128 when the correct answer is 188, which is why the
first version looked muddy. `GifToMatrix.toLuminance` therefore decodes sRGB → linear, box-filters
**every** source pixel into its destination cell (not a bilinear sample, which at a 19× reduction
reads ~4 of the ~370 pixels behind a cell and aliases badly), weights with Rec. **709** — not 601,
whose coefficients are for SDTV primaries — and re-encodes to sRGB for storage. `LinearLightConversionTest`
pins all of this on synthetic images with analytically known answers.

**Auto-levels and dithering.** `LevelStats` measures where content actually sits in 0..255, by
**percentile** rather than min/max (one stray bright pixel would otherwise pin the white point and
cancel the stretch). Per-frame endpoints are smoothed with a zero-phase circular EMA: normalising
frames in isolation flickers, and seeding the filter from zero would leave a visible ramp at frame
0 every time a loop wrapped. `AutoLevels.GLOBAL` (the default) maps every frame identically so
fades survive; `ADAPTIVE` re-measures per frame. Dithering is **ordered Bayer, never error
diffusion** — Floyd–Steinberg reroutes its error across the image when one frame differs slightly
from the last, so static regions *boil*; a position-fixed Bayer map renders them identically every
frame. It only applies with a threshold set, since each cell is already 8-bit.

**Brightness is a gain, not a ceiling.** `BrightnessMode` is SYSTEM (send the image untouched),
AUTO, or FIXED. AUTO multiplies two independent terms: a *content* term that normalises the
animation's **mean** output to `Brightness.TARGET_MEAN`, and an *ambient* term from a one-shot
rear-light-sensor read taken per playback. Mean, not peak, because auto-levels already stretches
the peak to full drive — peak-normalising would be a no-op whenever it is on. And a gain that may
exceed 1 (clipping highlights), not a ceiling, because a ceiling can only ever *dim*: it pulls a
blown-out image down but leaves a dark one exactly as dark, which is the opposite of evening out
intensity. A null sensor reading means "do not adapt", never "dark".

**`glyph/` — one binding, two write paths.** `GlyphMatrixManager.getInstance()` is a process-wide
singleton storing a *single* callback, so a second consumer calling `init()` silently replaces
the first one's callback and it never learns it connected. All access therefore goes through the
reference-counted `GlyphConnection`, which the notification listener keeps bound for its lifetime.
`MatrixSink` isolates the two mutually exclusive writes: `setMatrixFrame` (from inside a Glyph
Toy) versus `setAppMatrixFrame` (app-driven; needs system build 20250801+).
`GlyphMatrixService` is Nothing's official Toy base class, reused near-verbatim.

**The binding is held for the app's lifetime, and the linger that preceded it was a mistake.**
`GlyphConnection.keepWarm` takes one baseline reference in `onListenerConnected`, so the reference
count never reaches zero and the binding never tears down. The linger it replaces assumed a live
binding kept Nothing's system service resident for an app that is idle almost all the time.
Measured, that is simply not true: `com.nothing.thirdparty`, which hosts `IGlyphService`, had been
up **over six hours while this app held no binding at all**. It is resident regardless — binding
costs about 2 MB of its RSS and keeps nothing alive that was not already alive — and our own
process is `BFGS` either way, because the system binds the notification listener. That also means
a foreground service would buy nothing: check `dumpsys activity processes` for `BFGS` and
`am get-standby-bucket` (5 = EXEMPTED) before adding one.

What the linger *did* cost was real. Five seconds after a playback the binding went, and the next
notification paid a cold bind. On a measured incoming call that bind did not complete inside the
3s timeout and the playback was dropped outright, with only a `glyph service did not connect in
time` line to show for it — while a warm bind takes **5 ms**. That gap says the failure was not
slowness but `init()` on the SDK's process-wide singleton after an `unInit()`; staying bound avoids
the state entirely. The timeout is 8s now as a backstop, but nothing should reach it.

`teardown()` must also **release anyone still waiting**. It clears `manager`/`sink`/`isConnected`,
but a callback queued in `listeners` will never be invoked by `onServiceConnected` once the binding
is gone — the caller burns its entire connect timeout for an answer already known, and the stale
callback survives to fire on some later, unrelated connection. They are invoked rather than
dropped, because every caller acts on `isConnected`, which is false by then.

**A kill switch has to kill what is already playing.** Both switches stop *starting* playbacks by
gating the entry points, which is not the same as stopping the one on the panel — and cancelling a
playback is not enough either, since the last frame it pushed stays lit until the panel is cleared.
The switches are flipped in the Activity while the thing that must react lives in the notification
listener, a different object the UI holds no reference to, so `GlyphifierSettings.watchKillSwitches`
rides the preference change instead of wiring the two together. `SharedPreferences` keeps only a
weak reference to that listener, so `PlaybackCoordinator` holds it in a field; one left to the
garbage collector stops firing at an unpredictable point. `glyphEnabled` off calls `stop` (queue
cleared, playback cancelled, panel cleared); `rulesEnabled` off calls `stopRules`, which spares a
Test-button preview, because "stop reacting to notifications" should not yank the panel from
someone editing a rule.

**Two different kill switches.** `glyphEnabled` ("Use the Glyph Matrix") means *the app may not
light the panel at all* — it gates rules, the Test button, manual playback **and the Glyph Toy**,
and drops the binding immediately rather than waiting for the reference count. `rulesEnabled`
("Play media for notifications") only silences notification rules. The persisted setting is the
authority and is re-read at every entry point; `GlyphConnection.isEnabled` is a backstop, because
that object is process-wide and resets to true whenever the process is recreated. The toy needs its
own check — it never goes through `GlyphConnection`, since Nothing's base class hands it a manager
directly.

**A generated glyph for a call runs `WhileOngoing`, like a call rule does.** A fixed few seconds
said a call had started but not that it was still ringing, so the panel went dark while the phone
did not. It is one argument in `playDefaultGlyph` because everything it needs already exists: the
listener calls `endOngoing` for every non-ringing call notification, the coordinator tracks
`ongoingKey`, and `MAX_PLAYBACK_MS` bounds a dialer that never posts the end. Notifications keep the
short window — nothing about them is ongoing. The 20s `DEFAULT_MIN_INTERVAL_MS` floor stays despite
looking redundant now: it is the only thing bounding a *second* call arriving mid-ring.

**Generated default glyphs.** Anything that matches no rule gets a pattern from `GlyphPatterns`,
keyed per app *and* per sender. **Deterministic despite looking random** — the same key must give
the identical animation forever, or there is nothing to learn. Two traps already hit: the sender
title is normalised first (messengers turn "Mum" into "Mum (3 messages)", which would hand one
person two glyphs mid-conversation), and the FNV-1a seed is run through SplitMix's finaliser,
because real package names differ only in their tail and the un-mixed low bits made the family draw
cluster — five of eight sampled apps came out as stripes. Patterns are kept coarse on purpose:
below ~3 cells per feature a 25x25 grid (489 real LEDs) aliases into shimmer rather than showing a
shape.

`PatternField` holds the seed and the six families; `GlyphPatterns` rasterises it and
`GlyphVariations` modulates a picture with it. **Nothing in `PatternField` may change** — the draw
order off the seed, the `Params` ranges, `FRAMES`/`FRAME_MS` and the family maths all feed it, so a
shifted constant silently re-rolls every glyph on every phone and there is no migration for "yours
are different now". `GlyphPatternsTest` cannot catch that: it compares two *fresh* generations, so
it passes just as happily after a total re-roll. **`GlyphPatternsGoldenTest` is what catches it**,
pinning the exact bytes for six keys — including two that share a family and must still differ,
since a bug collapsing `Params` to defaults would leave the family assertions green while handing
every SPIRAL app one pattern. If it fails, work out which constant moved; updating the numbers is
almost never the answer.

**Glyphs made from your own picture.** With a `defaultGlyphSourceId` set, `GlyphVariations` builds a
per-key variation of that imported media instead. The seeded modulation is **load-bearing, not
decoration**: at 25x25 monochrome, four rotations and a mirror of one photo read as "the same photo,
tilted", so geometry alone does not give an app an identity you can pick out. Multiplying the
picture by the field — rippling versus sweeping versus pulsing — does. A `FLOOR` keeps it from
dimming to nothing, or the result would be the synthetic pattern with extra steps. Two details that
look arbitrary and are not: the variation is at least `GlyphPatterns.FRAMES` long because a *still*
is the likeliest source and brings no motion of its own, and a still's delays are replaced because
`GifToMatrix` bakes it at 1000 ms, which across 24 frames would be a 24-second near-freeze. The
seed is `"$sourceId|$key"`, so swapping the picture re-rolls the whole set rather than dressing the
old one.

**Scope, and the SIM that cannot be read.** `DefaultGlyphScope` splits the old single boolean into
calls and notifications, with a per-app skip list; `GlyphifierSettings.readScope` migrates the
legacy key by applying it to both, the way `GifSettings.readBrightnessMode` does. **The skip list
covers calls as well as notifications**, and the reasoning for the version that did not is worth
keeping: a call's generated glyph was said to be losing the panel to the ringtone light anyway, so
excluding an app's calls would exclude something invisible. That premise dies the moment **Sound
only** is on — which is precisely what the Setup screen tells people to do, and what
`led_default_ringtone_sound_mode=1` on the developer's own phone already did. The app was reasoning
from a phone that had ignored its own advice. The check is hoisted out of the notification branch,
so exclusion still only ever subtracts: it cannot switch a scope on. Per-SIM scoping was
asked for and is **not possible**: `SubscriptionManager`/`TelephonyManager` need `READ_PHONE_STATE`
and still describe the device's SIMs rather than the call in hand, and the per-call
`PhoneAccountHandle` reaches only an `InCallService`, i.e. the default dialer. The one
permission-free signal is text the dialer happens to write — dialer-specific and localised, the
same objection `CallState` records about "Answer"/"Decline". Do not trade the app's
three-normal-permissions posture for it.

`defaultGlyphsRandom` is the deliberate opposite of all of the above and is off by default: a fresh
seed per playback, nothing cached, no identity to learn.

**`PanelConflicts` — why a rule can do nothing at all.** Everything competing for the panel is
readable with **no permission** (`Settings.System` ringtone/notification URIs, `Settings.Secure`
`nt_generative_*_enable`, and `enabled_notification_listeners` for rival glyph apps), so the app
detects and explains rather than leaving the user to conclude it is broken. It never *writes* any of
them — that would need `WRITE_SETTINGS` and would mean editing the user's sound configuration. The
decision is Android-free and unit-tested; `PanelConflictReader` does the reading. One trap the tests
pin: on a sound URI an **absent** `soundOnly` parameter means the glyph plays, because a generated
sound carries no parameter at all — reading absence as "no glyph" is exactly how the Sound-only
switch appears to do nothing while generative mode is on.

**Generative mode is not itself a conflict**, and reporting it as one told users to turn off a
feature for nothing. Which switch decides depends on the mode, because generative *substitutes the
sound*: the stored `Settings.System` URI stops being what plays, so its `soundOnly` parameter stops
mattering and the global flag (`led_default_ringtone_sound_mode` / `led_notification_mode`) takes
over — which is exactly what `NtAudioGlyphServiceImpl` reads as `RingSoundOnly`/`NotiSoundOnly`.
So `playsGlyph` is `if (generative) !soundOnlyMode else carriesGlyph(uri)`. Verified end to end on
a real call with generative *on* and both global flags set: light 123 held the panel for the whole
ring. `PanelConflictsTest` pins both modes.

Scope it honestly, because two of its limits are permanent. `soundOnly` is read by exactly two
components — Telecom and `NtNotificationManagerServiceImpl` — so the two URIs this checks are
genuinely the ones it can speak for, and **nothing else**. A messenger's own call ringtone reaches
neither reader and is not stored anywhere we can see, so it is not a detected conflict at all; the
Setup screen carries a standing note about it *outside* the conflict panel, which only renders when
something is detectably wrong. And a per-contact ringtone overrides the global one inside `getRingtoneUri`, so a
clean `Settings.System.RINGTONE` does not prove every caller is clean.

**`rules/` — pure, testable logic.** `RuleMatcher` and `NotificationGate` take an Android-free
`NotificationEvent` so they unit-test on the JVM. Matching is by **specificity, not list order**:
caller-specific call → any call → text+apps → text → apps → anything. That is why there is no
drag-to-reorder UI. Gate order: own package → group summary → **glyph disabled** → master
toggle → battery saver → screen-off, and **calls are exempt from the screen-off rule** (a ringing
call turns the screen on before the listener runs, so applying it would silence them). The glyph
switch sits ahead of the call exemption on purpose: there is nothing a more specific rule could
override when the answer is "not at all".

**`notify/` — the background path.** `GlyphNotificationListener` does cheap checks against the
raw `StatusBarNotification` *before* building a `NotificationEvent`, and de-dupes re-posts with a
per-key cooldown (apps re-post on every update). `PlaybackCoordinator` serialises playback and
holds a `PARTIAL_WAKE_LOCK` for exactly one playback.

**Overlapping notifications queue; nothing is preempted.** This used to resolve collisions by
cancelling: a new notification replaced whatever was playing, *except* during a ringing call, when
it was discarded instead. Both halves lose information — a message during a call was never shown at
all, and two messages a second apart produced one truncated glyph. `PlaybackQueue` holds them
instead and the coordinator drains it one at a time, so "a ringing call is never interrupted" now
falls out of the design rather than needing a rule. It is generic over its payload and takes its
clock as a parameter, so ordering, de-duplication and expiry unit-test with no Android types and no
real time passing.

Four rules are load-bearing, and each exists because the naive version misbehaves. **Calls jump
ahead of queued messages** but never cut what is already playing — a call is worthless once missed,
a message reads the same a moment later. **A re-post replaces its entry in place** rather than
re-queueing, because a `WhileOngoing` rule deliberately bypasses the listener's cooldown, so those
re-posts reach the queue and would otherwise let one chatty notification starve everything behind
it. **Entries expire** — 30s, and only 10s for calls, since a call glyph appearing after the caller
gave up looks like a live call. **The queue is bounded** at 6, dropping the oldest *message* rather
than a call, so a burst cannot hold the panel for minutes.

**The one exception is a rule arriving late for a notification the fallback already claimed**, and
it is not a hole in "nothing is preempted" — that rule governs *different* events competing for the
panel, and this is one event decided twice. Dialers post an incoming call more than once under a
single key, and the first post can be missing the field a rule matches on: measured on
`com.hb.dialer.free`, post one carried `title='+971 56 346 9983'`, the contact lookup landed **57
ms** later, and post two carried `title='Ahmed Ezzat'`. No rule matched the first, so the generated
glyph played and took the key; the rule matched the second and was discarded as a re-post of
something already on the panel. It reads exactly like the fallback outranking rules. So a playback
carries a `PlaybackSource`, and `RULE.supersedes(GENERATED)` — **only** that, and **only** within
one key. `play` cancels the single item and leaves the queued replacement for the drain loop, so it
is a swap rather than a restart and nothing behind it is touched. `PlaybackQueue.offer` takes the
same veto as a predicate, catching the race one step earlier while the fallback is still waiting its
turn; note the argument order there is *reversed* (`!existing.supersedes(incoming)`), since the
question is whether to refuse the newer payload. The direction is the entire content of the type and
an inverted one would compile, so `PlaybackSourceTest` states it outright.

Two cancellation paths that must stay distinct: `endOngoing`/`onNotificationRemoved` cancel the
single playback (`current`) and leave the drain loop running, so whatever queued behind a call
still gets shown; `stop`/`release` cancel the loop *and* clear the queue. The loop `join()`s each
playback rather than running it inline, because `join` returns normally when its job is cancelled —
that is what lets one item be killed without unwinding the loop. `endOngoing` also removes the key
from the queue, and the listener calls it for *every* non-ringing call notification rather than
only when that call is on the panel, or a call that ended while still waiting its turn would
surface afterwards looking live.

**Call lifecycle is not "notification removed".** Answering a call does *not* remove its
notification; the dialer updates it in place and it survives the whole conversation. The listener
therefore also treats *stopped ringing* as the end signal, with a 60-second cap as a backstop.

**"Ringing" cannot be inferred from `fullScreenIntent` alone.** The framework **strips** that field
when the posting app lacks `USE_FULL_SCREEN_INTENT` — restricted since Android 14 and revocable per
app — so a listener reads null on a call that is audibly ringing. This silently disabled *every*
call rule for WhatsApp, and it is invisible from our logs: the not-ringing guard returns before
matching, so there is not even a "no rule matched" line. The tell is on the system side,
`cmd appops get <pkg> USE_FULL_SCREEN_INTENT` reporting a `rejectTime`. `CallState.isRinging`
therefore also accepts `CallStyle`'s `EXTRA_CALL_TYPE == CALL_TYPE_INCOMING`, which states it
outright. Ongoing and ended calls report `CALL_TYPE_ONGOING`, so the guard above still holds.

**Some dialers give neither signal, and the audio mode is the only thing left.** `com.hb.dialer.free`
— a third-party app, and the *default* dialer on the developer's phone — was measured posting
`category=call`, `fullscreenIntent=null`, no `CallStyle`, and one `ongoing_call` channel reused for
ringing *and* answered. The only in-notification difference between the two states is its action
titles, "Answer" and "Decline", which are localised and therefore useless. So `isRinging` takes a
third signal: `AudioManager.getMode() == MODE_RINGTONE`, which the platform sets for exactly the
interval a call rings, needs no permission, and does not care which dialer is installed. Confirmed
on a real call: `ringing=true audioMode=1 fsi=false callType=-9`, then `audioMode=0` on "Call ended".

It is deliberately the **last** signal, with a `CALL_TYPE_ONGOING` short-circuit ahead of it. The
mode describes the phone, not the notification, so on its own it would call every `category=call`
post ringing while any call rings — including the "Call ended" update that lands moments later,
which is the exact notification the not-ringing guard exists to catch. An app that says its call is
ongoing is believed over the ambient mode. `CallStateTest` pins that, and the non-call case.

**Setting descriptions live behind an "i", not under the switch.** Every toggle used to carry a
paragraph, which is worth reading once and is scenery afterwards — the switches themselves were
pushed off the screen. `ToggleRow` takes the description and hides it behind a badge, expanded
state per row and deliberately not hoisted (it is `rememberSaveable` so a rotation does not close a
paragraph mid-read). The badge is drawn rather than imported: `material-icons` is a whole artifact
for one glyph, and nothing else in the app needs it.

**`ui/design/` is a design system with no domain imports, and that is enforced by hand.** It holds
the theme, the dot primitives, the controls and the containers, and it must keep compiling with no
knowledge of Glyphifier — the app is intended to become more than one product sharing this layer,
and a single import of a geometry constant or a `MatrixRenderOptions` is all it takes to stop that
being true. That is why `MatrixPreview` takes `columns`/`rows` instead of reading `Matrix.WIDTH`,
and why `ui/PanelStage.kt` exists as the one seam that binds it back. `grep -r dev.glyphifier.app
ui/design/` should return nothing but package declarations. The domain packages hold the other end
of the same rule: no Compose, no `ui` imports.

**The dot is the only mark.** Section rules, nav icons, slider tracks, status indicators and the
panel preview are all round-capped `drawPoints` on a pitch — the same call the hardware output is
built from. It is also why the app has no icon dependency: `DotGlyphs` are 5x5 patterns rendered by
`DotGlyph`. Do not introduce a hairline divider, an imported icon or a second accent hue; the
palette is `Ink.ramp`, the panel's own eight luminance steps, and red is spent only on putting
something on the panel and committing a form.

**Three destinations, split by task — and the four-way split that preceded it was wrong.**
`Destination` in `MainScaffold.kt` is `MEDIA / RULES / SETUP`. It was briefly
`PANEL / MEDIA / RULES / PLAYBACK`, which is worth recording because the mistake is easy to repeat:
picking an item, seeing it and tuning it is **one** activity, and it had been cut across three
screens — library on Media, preview on Panel, controls on Playback — so every adjustment meant
navigating away to see its effect. "Playback" was also a verb the screen did not do; it was
settings. Media now holds the whole loop with the preview **pinned** above the scrolling controls,
and that pinned block must stay small: stacked full-width it ran to over half the screen, which
leaves a porthole for the controls it exists to serve and is the same failure in a subtler form.

`showsPreview` gates the animation loop — the app's one ongoing cost — and is the only thing
deciding when it runs. The rule editor is a full screen overlaid on the scaffold, gated on
`RulesUiState.editing` rather than a route, so there is no second source of truth for "a rule is
open"; it needs its own `BackHandler`, which the `ModalBottomSheet` it replaced provided for free.

**Setup is rarely opened, so Media carries a banner when something needs attention.** A blocker that
only announces itself on a screen nobody visits is not announced. The banner takes the accent
**only** when output is genuinely impossible (no notification access); a battery restriction or a
panel conflict is advisory — both are true on healthy phones — and painting those red spends the
loudest thing in the palette on crying wolf.

**A frame-rate ceiling must drop frames, not stretch them, and `FrameSchedule` is the one place
that decides.** The panel caps at ~25fps and the previews at ~15fps, because a preview must not cost
more than the thing it previews. The obvious way to apply a cap is wrong: flooring each frame's
delay (`delay.coerceAtLeast(floor)`) does not cap the rate, it *slows the animation down*, since
every frame under the floor is stretched up to it. Both previews did that, so a 70ms GIF at 2x
rendered 35ms delays that all rounded back to 66ms and played at the original speed — the speed
slider worked on the hardware and did nothing on screen, with nothing failing anywhere. Coalescing
is the correct reading: drop the frames under the floor and hand their time to the frame that is
shown, so the loop still takes the wall-clock time the speed asked for. `GlyphPlayer` and both
previews build a `FrameSchedule` from the same function precisely so a third copy cannot drift
again; `FrameScheduleTest` pins duration rather than frame count, because a frame-count assertion
stays green through exactly this bug.

**The previews are a performance hotspot.** The Panel preview once cost 21 points of CPU. Keep the
animating frame out of the screen's state object (it recomposes everything), read it as a lambda
inside the draw block — all the way down through `PanelStage` and `MatrixStage`, neither of which
may take an `IntArray` — batch cells into brightness groups via `drawPoints`, and only run the loop
while it is visible. `DotMeter` follows the same rule for the same reason: a dragged slider must
invalidate draw, not composition. The rule editor has a second preview with one extra constraint:
`updateEditing` fires on every keystroke, so the loop must not restart unless the selected item
actually changed.

**Lifecycle goes through `LifecycleResumeEffect`, not hooks assigned from `setContent`.** On a cold
start the first `onResume` runs *before* the composable body does, so hooks assigned from inside it
are still null and the whole block is skipped — the app then never bound the Glyph service,
and logged a `closeAppMatrix` failure on the way out, until you backgrounded the app and came back.
`MainViewModel.setForeground` ties the binding to the Activity being resumed.

**Dark only, and the system bars are pinned to match.** `GlyphifierTheme` takes no `darkTheme`
parameter — the light scheme it replaced was a two-role stub nobody had designed, so following the
system meant shipping a second, undesigned app. `MainActivity` passes `SystemBarStyle.dark` for
both bars, because edge-to-edge over black needs light icons whatever the system thinks the theme
is.

**A message is a one-shot event held in persistent state, so it has to be cleared explicitly.**
Nothing in the UI calls `dismissMessage`, so a refusal from a failed Save outlived the editor and
reappeared in the rules list after Cancel — telling the user off about a rule they had abandoned.
`RulesViewModel` clears it at all four boundaries: opening a new rule, opening an existing one,
cancelling, and saving.

**The Seconds and Loops fields start empty, using 0 as "not entered".** Pre-filling a value presents
a number the app chose as one the user chose. `saveEditing` refuses a zero rather than letting
`millisFor` coerce it up to one second silently.

## Persistence and schema changes

- Rules: `filesDir/rules.json` (kotlinx.serialization, `type` discriminator), cached against the
  file's mtime.
- GIFs: `filesDir/gifs/<id>.gif` + `<id>.frames` + `index.json`. Settings in SharedPreferences.
  `index.json` is cached against the file's (mtime, length) because the notification path reads it
  for the GIF's playback speed and look — but changing either alters neither stamp, so
  `writeIndex` must also drop the cache entry explicitly.
- **Two option scopes, two screens, and no mode.** Media edits the selected item and only the item;
  Setup edits `gifSettings.options`, the shared defaults. `MainViewModel.setItemOptions` /
  `setDefaultOptions` are the two entry points and the scope is in the name, so there is no
  "which am I editing" state for the screens to disagree about. This replaced a `hasCustomOptions`
  switch on one screen where the *same* controls wrote to the item or to the defaults depending on
  its position — which meant editing every GIF's look while believing you were tuning one.
  `setItemOptions` gives an item its own copy on first touch, so a slider can no longer silently
  rewrite the defaults; `resetItemOptions` is the way back and must keep existing, or the first
  drag forks an item permanently. `setDefaultOptions` also has to retone the preview when the
  selection is inheriting, or the Setup controls look inert while working correctly.
- **Every per-GIF setting resolves most-specific-first:** `rule.options ?:
  library.optionsFor(gifId) ?: gifSettings.options`. `speedPercent` lives in
  `MatrixRenderOptions` alongside the look purely so it inherits that chain — it is timing, not
  rendering, but a second mechanism scoping *almost* the same way is worse than one odd field.
  `GifEntry.speedPercent` is a legacy shim from when speed was always per-GIF; `GifLibrary.list()`
  folds it into `options`. That chain is written out at all three
  playback sites (listener, rule test, toy) rather than hidden in a helper, because `GifLibrary`
  cannot see the global settings. Getting the order wrong fails silently — the panel just renders
  with the wrong look — so `GifLibraryTest` pins the precedence.
- `FrameCache.VERSION` tracks the *meaning* of the stored luminance, not just its layout. v2 is
  the linear-light conversion: the bytes sit exactly where v1 put them, but silently mixing the
  two would leave already-imported GIFs looking muddy forever. Bump it whenever the conversion
  changes, and note `bakeMissingSidecars` checks `isCurrent` (version) rather than mere existence,
  so the rebake lands while the phone is idle instead of while it is ringing.
- Imported media is **copied** into internal storage rather than referenced by `content://` URI:
  the listener and the Toy are started by the system and hold no read grant.

When changing the rule schema, migrate in `RuleStore.load()` and keep the old shape
deserializable. Two traps, both already hit: an unknown `"type"` **throws and discards the whole
rules list**, and a removed field is dropped silently by `ignoreUnknownKeys` — which is how
`packageName` → `packageNames` would have quietly widened a one-app rule to every app.
`Trigger.App`, `Keyword.packageName` and `Keyword.text` exist purely as legacy deserialization
shims.

**A call rule holds a list of callers, and *any* of them matches.** `IncomingCall.names` replaced
the single `caller` with the same legacy shim and the same `RuleStore` fold as `text` → `texts`, and
`callers` derives the effective list so a rule built in code behaves like one read off disk.
The quantifier is the one thing not copied from `Keyword`: a notification holds many words, so
"all" is what listing two of them means, but a call has exactly one caller, so an all-of rule with
two names could never fire. `RuleMatcher.matches` therefore uses `any` in the call branch and `all`
in the keyword branch, a few lines apart, and both carry a comment saying so. Specificity reads the
*derived* list, which is what keeps an all-blank rule scoring as generic rather than outranking a
real named one.

**Callers can be picked from contacts, and that costs no permission.** `ActivityResultContracts
.PickContact()` returns a URI carrying its own one-shot read grant, so the app queries exactly one
`DISPLAY_NAME` and never holds `READ_CONTACTS` or sees the address book. The long-standing note that
contact lookup would cost that permission is true of *querying* contacts and not of letting the user
pick one — the app still declares three normal permissions and nothing else. Typing stays the
primary path: a caller may not be in the contacts at all, which is exactly when a rule matches the
number, and the picker gives the *contact's* display name while matching runs against what the
*notification* shows. Callers also take `isRegex`, the same treatment keywords get, still any-of.

**A keyword rule holds a list, and all of them must match.** `Keyword.texts` replaced the single
`text`, with the same fold-on-load as `packageName` → `packageNames`. Semantics are **AND, in any
order**: that is what someone typing two words into a filter means, and it is the reason this is a
list rather than a longer string — one field searches for the words adjacent and in sequence, so a
two-word rule misses the same notification with a name between them. Blank entries are dropped,
because `""` is a substring of everything and one stray empty keyword would silently turn a rule
into match-anything. With `isRegex`, *every* pattern must match and one unparseable pattern kills
the whole rule rather than being skipped — skipping would widen the rule to whatever the remaining
patterns happen to match.

`Keyword.keywords` derives the effective list rather than trusting the migration, so a rule built
in code behaves identically to one read from disk. A one-sided migration is exactly how the
`packageName` shim grew a bug the first time.

## Testing

Pure logic (`RuleMatcher`, `NotificationGate`, LUT maths) is plain JUnit. Anything touching
`Bitmap`, assets or files uses Robolectric with `@Config(sdk = [36])`. `GifLibrary.clearCaches()`
resets the shared frame cache between tests. Prefer asserting behaviour that would otherwise fail
silently on a device — schema migrations, corrupt/truncated sidecars, gate ordering.
