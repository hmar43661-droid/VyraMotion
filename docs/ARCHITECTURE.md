# VYRA MOTION – Architecture (Phases 1 – 4A)

This document explains how the app is put together, how Kotlin and C++ talk to each other, how a
frame gets onto the screen, and how the next phases plug in without rewriting what exists.

## 1. Requirements in one paragraph

A professional Android video editor / motion-graphics app with a **native C++ engine** (NDK, JNI,
OpenGL ES 3+; Vulkan later only where it pays off), a Kotlin Android shell, a Gradle build, and a
GitHub Actions workflow that produces a downloadable APK. 13 screens are specified; they are built
phase by phase, each only when the engine can really back it.

## 2. Big picture

```
┌────────────────────────── Android process ───────────────────────────┐
│                                                                      │
│  UI thread (Kotlin)                      Render thread (C++)         │
│  ┌──────────────────────┐   commands    ┌─────────────────────────┐  │
│  │ Activities + Views   │ ────────────▶ │ Engine                  │  │
│  │ HomeActivity         │  play/pause/  │  ├ FrameClock           │  │
│  │ NewProjectActivity   │  seek/step/   │  ├ EglContext (GLES 3)  │  │
│  │ EditorActivity       │  loop/surface │  ├ Compositor ─ Layers  │  │
│  │ SettingsActivity     │               │  └ Presenter            │  │
│  │ TimelineView, ...    │ ◀──────────── │                         │  │
│  └──────────┬───────────┘  state array  └───────────┬─────────────┘  │
│             │ NativeEngine (Kotlin)                 │ draws into      │
│             │  ⇅ JNI (jni_bridge.cpp)               ▼                 │
│             └──────────────────────────────▶ Android Surface          │
└──────────────────────────────────────────────────────────────────────┘
```

Rules that follow from this picture:

1. **All OpenGL work happens on the render thread.** The UI thread never touches GL.
2. **The UI thread never waits for rendering.** Commands are tiny and return immediately. The one
   exception is `clearSurface()`, which waits (max 2 s) until the render thread has released the
   Android Surface, because Android requires that before a Surface is destroyed.
3. **The engine is the single source of truth** for the playhead. The UI asks it for its state once
   per screen refresh and shows it; it never keeps its own copy of "current frame" (except while a
   finger is dragging the timeline).
4. **Preview and (later) export share one code path:** the Compositor renders to an off-screen
   target at composition size; the Presenter only copies that to the screen. The Phase 6 exporter
   will read the same target, so what you see is what you export.

## 3. Dependencies

| Layer | Version | Why |
|---|---|---|
| Android Gradle Plugin | 8.5.2 | builds the app |
| Gradle | 8.7 (wrapper) | build tool |
| Kotlin | 1.9.24 | app code |
| Java | 17 | required by AGP 8.x |
| compileSdk / targetSdk / minSdk | 34 / 34 / 26 | minSdk 26 for adaptive icons and a sane GLES 3 baseline |
| NDK | 26.1.10909125 (pinned) | C++17 toolchain, same on every machine |
| CMake | 3.22.1 (pinned) | native build |
| ABI | arm64-v8a | all current phones; add others in `app/build.gradle.kts` if needed |
| AndroidX core-ktx 1.13.1, appcompat 1.7.0, recyclerview 1.3.2 | | basics |
| Material Components 1.12.0 | | dark theme base, switches |
| System libs (NDK) | android, log, EGL, GLESv3 | window, logging, OpenGL ES 3.x |

No third-party C++ libraries yet. Phase 2 adds only Android system APIs (MediaCodec/MediaExtractor
through the NDK `AMedia*` API); Phase 5 audio will use Android's AAudio/Oboe-style low-latency path.

## 4. How Kotlin and C++ communicate

### 4.1 The bridge

`app/src/main/cpp/jni/jni_bridge.cpp` is the **only** C++ file that includes `<jni.h>`. Everything
else in the engine is plain C++ and can be unit-tested on a normal computer.

* Kotlin side: `NativeEngine` (one instance per open project) and `NativeInfo` (process-wide
  queries). They declare `external fun`s and call `System.loadLibrary("vyra_engine")`.
* C++ side: functions named `Java_com_vyra_motion_engine_<Class>_<method>`. The name is how the
  JVM finds them; **renaming either side without the other = crash at first call**
  (`UnsatisfiedLinkError`). `tools/check_jni.py` compares both lists and runs in CI.

### 4.2 Ownership: the handle

`nativeCreate()` allocates a C++ `Engine` and returns its address as a Kotlin `Long`. Every other
call passes that `Long` back. `NativeEngine.destroy()` is idempotent and zeroes its handle first,
so a second call or a call after destroy does nothing (this is tested).

### 4.3 Commands (Kotlin → C++)

`setSurface`, `clearSurface`, `setComposition(w, h, fpsNum, fpsDen, durationFrames)`,
`setLooping`, `play`, `pause`, `seek`, `step`, `redraw`.
Each takes the engine mutex briefly, changes state, and wakes the render thread.

### 4.4 State (C++ → Kotlin)

No callbacks into Kotlin: the UI **polls** once per screen refresh (`Choreographer`) with
`readState()`, which fills a reusable `LongArray(5)` (no allocation per frame):

| index | meaning |
|---|---|
| 0 | current frame |
| 1 | playing (0/1) |
| 2 | duration in frames |
| 3 | measured presentation rate × 100 |
| 4 | failed (0/1): OpenGL could not start |

Polling avoids calling the JVM from the render thread (attach/detach, exceptions, lifetime bugs)
and costs one tiny JNI call per refresh.

### 4.5 The Surface

`EditorActivity` has a `SurfaceView`. In `surfaceCreated` the Kotlin `Surface` object is passed to
C++, which turns it into an `ANativeWindow` (`ANativeWindow_fromSurface`) and hands it to the render
thread. In `surfaceDestroyed` the engine drops it and waits for the render thread to confirm.
The engine's GL context survives: a 1×1 off-screen pbuffer keeps it alive while there is no window
(app in background), so no GPU objects have to be rebuilt.

## 5. The rendering engine

Per frame, on the render thread:

1. `FrameClock.update(now)` → frame number. It is pure logic: position is computed from a reference
   point (`baseFrame` at `baseNs`), never by adding increments, so it cannot drift. Frame rate is a
   fraction (30/1, 30000/1001…), so 29.97 is exact. Looping and end-of-clip stop are handled here.
2. `Compositor.render(frame)` draws every `Layer`, bottom to top, into an off-screen render target
   the size of the composition (preview is capped at 1920 px on the long side so a 4K project
   previews smoothly; export will use full size).
3. `Presenter.present(target, surfaceW, surfaceH)` draws that target onto the screen surface with
   letterboxing, so 16:9, 9:16, 1:1 and 4:5 are never stretched.
4. `eglSwapBuffers`, with swap interval 1 (wait for the display refresh).

While paused the thread sleeps and wakes only on a command; while playing it sleeps exactly until the
next frame is due. A render-rate meter feeds the "30.0 fps" overlay.

**Layers.** `Layer` is the extension point (`init`, `render`, `release`). Phase 1 ships three
`ShaderLayer`s: an animated gradient, a translucent pulsing disc and a tick strip with a sweeping
playhead. They are *diagnostics*, labelled as such in the timeline ("Diagnostic scene"); they prove
JNI → thread → GPU → screen, alpha blending and the clock on the real phone. `ShaderLayer` takes a
`vec4 shade(vec2 uv)` function body and wraps it with uniforms (`uTime`, `uProgress`,
`uResolution`, `uOpacity`) and premultiplied-alpha output; it is also the model for effect passes.

## 6. UI architecture

* View-based UI (XML + Kotlin), Material 3 dark base theme, brand colours in `colors.xml`.
* Screens are `AppCompatActivity`s; the editor is portrait-locked.
* Custom views: `TimelineView` (ruler, composition bar, draggable playhead) and `ChipRow`
  (single-choice chips used by New Project).
* Buttons are styled `TextView`s with drawable backgrounds, because Material re-tints `Button`.
* `DeviceInfo` probes the GPU (a throw-away GL context on a background thread) and the MediaCodec
  encoders once, caches the result, and feeds Home, New Project and Settings with **real** data.
* `ProjectSpec` is the project description passed from New Project to the Editor via Intent extras.

## 7. Implementation plan

| Phase | Engine work | UI work | Done when |
|---|---|---|---|
| **1 Foundation** (this) | Clock, EGL, shaders, compositor, presenter, render thread, JNI, device probe | Home, New Project, Editor shell, Settings, branding | APK builds in CI, preview plays on a phone |
| 2 Video editing | Media import, hardware decode (MediaCodec → GL texture), `VideoLayer`/`ImageLayer`, layer stack with time ranges, project (de)serialisation | Media picker, multi-track timeline (trim, split, move, zoom), Project Management, undo/redo | A real clip can be imported, trimmed, played in sync |
| 3 Animation | Property model with keyframes + easing, evaluator at frame time | Properties panel, Keyframe Editor, Graph Editor | A property animates between keyframes with an editable curve |
| 4 Effects | Effect passes (ping-pong render targets), blur, glow, shake, colour correction, LUT | Effects panel, Color Grading | Effects stack renders identically in preview and export |
| 5 Advanced | Masks (path → alpha), text rendering, audio mix, transitions | Masking, text, audio UI | Mask / text / audio demonstrably work |
| 6 Finalization | MediaCodec encoder reading the Compositor target, muxer, progress, cancel | Export screen, settings, optimisation | Export only offers what `DeviceInfo.checkExport` says the phone supports |

Principles: one phase at a time; the APK stays buildable after every change; a screen is added only
when real behaviour exists behind every control on it; nothing is described as working until it
has been implemented **and** tested.

## 8. Testing strategy

| Level | What | Where it runs |
|---|---|---|
| Unit | `FrameClock` | CI (`native-tests`) and locally |
| Static consistency | Kotlin ↔ C++ JNI signatures; resource references | CI (`tools/*.py`) |
| Build | Gradle + NDK + CMake produce the APK | CI (`build-apk`) |
| Device | Preview, touch, GPU behaviour | Your phone (manual; see README) |

During development in an environment without the Android SDK, extra host-side checks were run
(real shaders on a software GL driver, the engine thread under ThreadSanitizer, the Kotlin classes
driving the real C++ library through JNI). Those harnesses are not part of the repository; the
README lists what they did and did not prove.

## 9. Known limits and risks (Phase 1)

* Preview content is a diagnostic scene, not user media.
* Not implemented yet: import, project saving, undo/redo, export, audio.
* EGL config: one config for both window and pbuffer is requested; if a GPU does not offer it, the
  editor shows an error instead of a picture. A fallback (window-only config + surfaceless context)
  can be added if a real device needs it.
* Export capability is only *estimated* from MediaCodec / GL limits on New Project (as a warning);
  real export validation arrives in Phase 6.

## 10. Phase 2A additions: the editing model

```
 Kotlin (UI thread)                                    C++ (render thread)
 ┌──────────────────────────┐   text "VYRA-TL 1"      ┌───────────────────────────┐
 │ TimelineModel (pure)     │ ─────────────────────▶  │ Timeline::parse           │
 │  media + clips + undo    │  NativeEngine.setTimeline│  (validates, keeps the   │
 │ EditorActivity.commit()  │                         │   old one if invalid)     │
 │ TimelineView, ClipPanel  │   decoded Bitmap        │ TextureStore (queue →     │
 │ ImageLoader (background) │ ─────────────────────▶  │   GL textures per frame)  │
 └──────────────────────────┘  NativeEngine.setImage  │ Compositor.drawClips      │
                                                      │  Timeline::evaluate(frame)│
                                                      │  buildQuad → ClipRenderer │
                                                      └───────────────────────────┘
```

* **One source of truth.** `TimelineModel` (Kotlin, no Android classes, unit-tested on a plain JVM)
  holds every media item and clip. After each change `EditorActivity.commit()` serialises it and sends
  the whole text to the engine. The engine parses it with the same rules and swaps it in atomically;
  invalid text is refused with a message and the old timeline keeps playing.
* **Text protocol** (`timeline/timeline.h`): header `VYRA-TL 1`, then `M` lines (media: id, type, w, h,
  dur) and `C` lines (clips: id, media, track, start, len, in, speed, opacity, x, y, sx, sy, rot) as
  `key=value`. Unknown keys and records are ignored, so later phases add keys without breaking older code.
* **Units.** Positions are in *project pixels* from the picture centre (+y down); scale in percent of the
  "fit inside the composition" size; rotation in degrees clockwise. The compositor scales positions to the
  (at most 1920 px) preview target, so a 4K project looks identical in preview and export.
* **Pictures** are decoded off the UI thread (`ImageLoader`), uploaded as premultiplied RGBA with mipmaps
  by the render thread (`TextureStore`), and drawn as a transformed quad with a one-pixel anti-aliased edge.
* **Layers** are tracks; higher tracks draw on top. Clips on one track never overlap (the model refuses).
* **Sub-frame evaluation.** `Timeline::evaluate` takes a fractional frame, which is what Motion Blur and
  S_Shake sampling will use.
* **Gates in CI:** native tests (timeline parser, transform maths), JNI name check, resource check, then
  the JUnit tests of the editing model run before the APK is assembled.

## 11. Phase 3A additions: keyframes and pivot

* **Protocol `VYRA-TL 2`** (header 1 is still accepted). `C` lines gain `px` / `py` (pivot, 0..1 across the
  picture, 0.5 = centre). New `K` lines carry the keyframes:
  `K clip=<id> ch=<opacity|x|y|sx|sy|rot|px|py> f=<frames since the clip started> v=<value> i=<lin|hold|ease|in|out>`.
  `f` may be negative (a clip trimmed after keys were made). Duplicate frame: the later line wins. Values are
  clamped to the channel range. A key for an unknown clip is an error (the old timeline keeps playing); an
  unknown channel is ignored; an unknown easing means linear.
* **One rule for both languages.** The value between two keys uses the easing of the LEFT key (it belongs to
  the segment after the key); before the first key and after the last key the value is held. `Timeline::evaluate`
  (C++) and `Clip.propsAt` (Kotlin) give identical numbers (checked on 1280 random cases, including after split
  and trim). Fractional frames are supported on purpose: Motion Blur (Phase 5) samples between frames.
* **Pivot.** Position = where the pivot lands; scale and rotation turn around the pivot (`buildQuad`).
* **Model rules** (`TimelineModel`, unit-tested): keys are clip-local; trimming the start shifts keys by the
  trimmed amount; split writes boundary keys on both halves so the motion continues exactly (eased segments are
  re-eased, linear and hold are exact); duplicate copies keys; move and trim-end leave keys alone; undo/redo
  restore keys; a slider on an animated property writes a key at the playhead (refused outside the clip).
* **UI.** `ClipEditor` (pure Kotlin, `data/ClipProperty.kt`) holds what each button does; `ClipPanel` only shows the
  model and reports presses; `TimelineView` draws one diamond per key of the selected clip.

## 12. Phase 4A additions: the new editor UI

No C++ changed in 4A; the engine, protocol and JNI are exactly Phase 3A. The whole phase is Kotlin + resources.

* **Rule: logic in pure Kotlin, views only draw and report.** Every decision a gesture or button makes
  lives in a class without Android imports (`data/TransformTools.kt`, `data/GestureMath.kt`, `data/TileRules.kt`)
  so it runs in JUnit on a plain JVM. The views (`PadView`, `RulerView`, `DialView`) turn touch events into
  pixels and call the maths; the panels (`TilePanel`, `TransformPanel`, `KeypadPanel`) show state and report
  presses to a `Host` interface that `EditorActivity` implements.
* **One panel at a time.** `EditorNav` (pure Kotlin) holds which panel is visible (`EMPTY`, `TILES`, `TRANSFORM`,
  `OPACITY`, `PROPERTIES`) and the selected tool, and answers the back button (`CLOSED_PANEL`, `DESELECT`,
  `NOTHING`). `EditorActivity.refreshControls()` shows exactly the view the nav state names, so panels cannot
  get out of sync with the selection. Selecting nothing resets to `EMPTY`; selecting a clip opens `TILES`.
* **Tools.** `TransformTool` says which `ClipProperty` fields a tool edits and which gesture surface it uses.
  `ToolEditor` turns a gesture value into engine-channel changes and applies them through the same
  `ClipEditor` rules as the Properties panel (animated property → key at the playhead, refused outside the
  clip; ordinary property → plain value). A drag is one undo step (the step is taken lazily on the first real change).
* **Scale link.** `scaleTo(field, value, start, linked)` keeps the width : height ratio of the properties at the
  start of the gesture, so a long drag cannot drift; the link switch is stored in `AppPrefs.scaleLinked`.
* **Commit path unchanged.** Every edit ends in `EditorActivity.commit()` → `VYRA-TL 2` text → `NativeEngine.setTimeline`.
* **Tooling.** `tools/layout_preview.py` approximates an Android XML layout in a headless browser (LinearLayout,
  FrameLayout, scroll views, styles, vector drawables) so layouts can be compared with the reference
  videos without a phone. It is a guide, not Android: custom views are drawn as boxes.
* **Phase 4B-2 added the layer eye** (see section 14); the gizmo view over the preview and richer timeline track headers are still planned (4B-3).

## 13. Phase 4B-1: colour tokens

* All colours come from `res/values/colors.xml` (`docs/UI_REFERENCE.md` lists them). Layouts, drawables,
  colour selectors (`res/color/*.xml`) and the custom views (`ContextCompat.getColor(R.color.…)`) refer to the
  tokens; the only hard-coded values left are the black preview background, the white/transparent ripple
  overlays, the V logo / launcher icon artwork, the logo glow and one translucent glow paint in `TimelineView`.
* Keyframe controls use `res/color/key_toggle.xml` (gold when on). Nothing else uses gold.
* Renamed tokens: `vyra_neon` → `vyra_mana_soft`, `vyra_blue` → `vyra_frost`; unused `vyra_cyan` removed.


## 14. Phase 4B-2: Null objects, linking, 3D camera, Motion Blur, curve editor

**Protocol `VYRA-TL 3`** (headers 1 and 2 are still accepted). New keys, all optional so old text still parses:
`C … kind=media|null|cam parent=<id> vis=0|1 td=0|1 mb=0..720`; new channels `z` (depth), `rx`, `ry` (tilt),
`zoom` (cameras), on `C` and `K` lines; `K … i=bez bz=x1,y1,x2,y2` for a cubic-bezier segment (four numbers, x in 0..1).
Rules checked by the parser: the parent exists and is not a camera, no loops, a chain has at most 8 layers
(counting the layer itself); hidden (`vis=0`) cameras are ignored. Values that leave their range because a curve
overshoots are limited when they are evaluated: opacity 0..1, scale ≥ 0, lens 0.05..50 (`Clip::propsAt` in C++ and
`Clip.valueAt` in Kotlin; positions and angles may overshoot, that is what the curve is for).

**Layer maths** (`render/layer_math.{h,cpp}`, pure, unit-tested without a GPU):
local matrix = T(position, z) · Rz · Ry · Rx · S · T(−pivot point); a layer's world matrix is its local matrix after
the local matrices of all its parents (a Null draws nothing, its base size is the project size). A 2D layer
ignores z, tilt and the camera. A 3D layer is projected through the camera: an orbit camera with a 50 mm lens
(`f0 = projectWidth · 50 / 36`); `zoom` multiplies it; the camera itself may follow a Null. Layers that are behind the
camera are not drawn; 3D layers are drawn far to near.

**Motion Blur** (`Compositor::drawSampled`): the layer is drawn N times at sub-frame times inside the shutter
window (`mb` degrees of 360, centred on the frame) with weight 1/N each, and the results are added. N follows how many
pixels the layer travels (about one sample per 1.25 px), capped at 32 (12 while playing; the cap comes from
Settings → Fast 6/16, Balanced 12/32, Best 24/32). If the sampling shader cannot be built the plain path is used,
so a layer is never lost. Because the whole chain is evaluated at each sub-frame, parents, 3D and the camera blur
too. When nothing moves the sampled path gives the same pixels as the plain one (tested).

**Null marker.** A Null draws nothing, so while one is selected `Engine::setGuideClip(id)` (JNI `nativeSetGuideClip`)
tells the compositor to draw a rose square with a cross at the Null's position (`projectGuide`; 15 % of the shorter
project side, sharp, never blurred, only while the Null is on the timeline, also when it is hidden).

**Kotlin side.** `TimelineModel` knows three layer kinds (`MEDIA`, `NULL`, `CAMERA`) and the operations `addNull`,
`addCamera`, `setParent` / `possibleParents` / `hasChildren`, `setThreeD`, `setVisible`, `setShutter`, `setBezier`;
`duplicate` of a Null or camera puts the copy on another lane at the same time. Pure helpers: `LayerTools` (names,
link list, curve editor target), `TileRules` (which tiles exist per layer kind), `BezierPad` (geometry of the
curve pad), `BlurQuality`, `EncoderMath` (see below). Views only draw: `TilePanel`, `BezierView`, `TimelineView`
(vertical lane scrolling; a mostly vertical drag over a layer that was not selected scrolls the lanes, select first
to drag a layer to another lane).

**Export check.** Many phone encoders accept only sizes in steps of 16 (1080 → 1088). `EncoderMath.check` asks the
encoder for the size as given, turned on its side, and rounded up to the encoder's steps; New Project shows
"works in steps" instead of the old false warning. Settings → Copy device report lists every encoder's answer.

**How this was checked** (none of it needs a phone): 43 native layer-maths tests; 68 + 39 pixel checks on real OpenGL ES
(Mesa software renderer); 180 JUnit tests; Kotlin ↔ C++ comparison of 1210 sampled values from a model serialised by
Kotlin and parsed by the C++ engine (largest difference 5e-8); mutation checks (deliberately broken code must make a test
fail; the few survivors are equivalent code paths: the guard `findClip(0)`, a camera as parent that the parser
already refuses, the redundant lens clamp in `cameraAt`); an independent read-through of the new UI code; resource,
JNI and layout checks. **Not verified**: real touch feel, speed of Motion Blur on a real GPU, everything that needs a phone.
