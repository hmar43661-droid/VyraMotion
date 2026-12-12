# VYRA MOTION

Professional video editing and motion graphics for Android. The picture is produced by a native
**C++ engine (OpenGL ES 3)**; Kotlin only provides the Android screens around it.

**Current state: Phase 3A – photo editing with keyframe animation.** The full list of what works, what is planned, and the
requested effect catalogue with honest status is in [docs/ROADMAP.md](docs/ROADMAP.md).

---

## What works today

| Part | What it really does |
|---|---|
| Native engine | Own render thread, EGL + OpenGL ES 3.0, frame-accurate play / pause / seek / step / loop |
| Preview | Draws a built-in **diagnostic scene** (animated gradient, pulsing disc, sweeping playhead line) so you can see the whole chain working on your phone |
| Home | Branding, *New Project*, *Settings*, a live status card with the GPU and video encoders found on the phone, and a roadmap card (information only) |
| New Project | Name, resolution (720p / 1080p / 1440p / 4K), aspect (16:9, 9:16, 1:1, 4:5), frame rate (24 / 30 / 60), length. It **warns** if this phone's encoder or GPU probably cannot export the chosen format later |
| Editor | Live preview, timecode, play / pause, ±1 frame, loop toggle, frame-rate overlay |
| Photo import | Several photos at once from the gallery, EXIF rotation applied, stored on the GPU (max 2048 px) |
| Timeline | Up to 6 layers, select / move / trim, split at the playhead, duplicate, delete, undo / redo, pinch zoom, snapping |
| Clip properties | Opacity, position X/Y, scale / width / height, rotation (turns × degrees), pivot X/Y: live sliders, Reset |
| Keyframes | Stopwatch, diamond, previous / next key, easing per segment, keys shown on the timeline, undo-able |
| Settings | Two real switches (show stats, loop playback) and a copyable device report |

## What is NOT built yet (on purpose)

These screens from the specification are **not built yet**, because without the engine features
behind them they would be buttons that do nothing:

Project Management, Effects, Graph Editor, Masking, Color Grading, Export.

There is also **no video import, no saving of projects, no keyframes, no effects and no export** yet.
Each of these arrives in the phase listed in the table below.

| Phase | Content |
|---|---|
| 1 Foundation | Engine core, render loop, JNI bridge, app shell, build + CI |
| 2 Editing | 2A (this build): photos, layers, transform, trim / split / duplicate, undo. 2B: video decode, project save + Project Management screen |
| 3 Animation | Transforms, keyframes, Keyframe Editor, Graph Editor (curves), Properties panel |
| 4 Effects | GPU effect passes (glow, blur, shake, colour correction…), Effects panel, Color Grading |
| 5 Advanced tools | Masking, text, audio, transitions |
| 6 Finalization | Export (MediaCodec), optimisation, release build |

---

## Getting the APK (no programming tools needed)

You need a free GitHub account. Everything is built on GitHub's servers.

1. **Create a repository.** On github.com click **+ → New repository**, name it e.g. `VyraMotion`, leave it empty (no README), create it.
2. **Upload the project.** Unzip `VyraMotion.zip` on your computer. In the new repository click **uploading an existing file**, drag in the **contents** of the unzipped `VyraMotion` folder (the folders `app`, `gradle`, `.github`, … and the loose files), and press **Commit changes**.
   * Important: the hidden folder **`.github`** must be uploaded too. If your file manager hides it, turn on "show hidden files". Without it GitHub will not build anything.
   * If the web upload refuses folders, use **GitHub Desktop** or the `git` commands in the section below.
3. **Run the build.** Open the **Actions** tab. A workflow called **Build Android APK** starts by itself after the upload. You can also start it by hand: *Build Android APK → Run workflow*.
4. **Download.** When the run turns green, open it and scroll to **Artifacts**. Download **VyraMotion-debug-apk**, unzip it, copy `app-debug.apk` to your phone and open it. Android will ask you to allow installing from this source.

The first build takes roughly 6–12 minutes (it downloads the Android SDK/NDK). Later builds are faster.

### If the build turns red

Open the failed run, open the red step and copy the **last 40 lines** of its log. Send them to me
together with the step name. Compile errors are expected to be possible on a first run (see
[Verification status](#verification-status)); fixing them is the first job before any new feature.

### With git instead of the web upload

```bash
cd VyraMotion
git init
git add .
git commit -m "VYRA MOTION phase 1"
git branch -M main
git remote add origin https://github.com/<your-name>/VyraMotion.git
git push -u origin main
```

---

## Project layout

```
VyraMotion/
├─ .github/workflows/android-build.yml   CI: host tests + checkers, then builds the APK
├─ app/
│  ├─ build.gradle.kts                   Android module: SDK 34, minSdk 26, NDK 26.1, arm64-v8a
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ cpp/                            THE ENGINE (C++17)
│     │  ├─ CMakeLists.txt               add new .cpp files to the list here
│     │  ├─ core/                        frame_clock (pure logic), log
│     │  ├─ gl/                          egl_context, gl_utils (shaders, render targets)
│     │  ├─ render/                      layer, shader_layer, compositor, presenter
│     │  ├─ engine/                      engine (render thread, commands, state)
│     │  └─ jni/jni_bridge.cpp           the ONLY file that knows about Java/Kotlin
│     ├─ java/com/vyra/motion/
│     │  ├─ engine/                      NativeEngine, NativeInfo (JNI), DeviceInfo
│     │  ├─ data/                        ProjectSpec, AppPrefs
│     │  └─ ui/                          Home, NewProject, Editor, Settings + views/ (ChipRow, TimelineView)
│     └─ res/                            layouts, colours, theme, vector icons, logo
├─ native-tests/                         C++ unit tests that run on a normal computer
├─ tools/                                check_jni.py, check_resources.py
└─ docs/ARCHITECTURE.md                  how it all fits together
```

## Rules to keep it buildable

* **Renaming a native method:** a Kotlin `external fun` and its C++ function in `jni_bridge.cpp`
  must change together (name, arguments and return type). `python3 tools/check_jni.py` tells you
  if they disagree. CI runs it automatically.
* **Adding a C++ file:** add it to the list in `app/src/main/cpp/CMakeLists.txt`.
* **Adding a string, colour or icon:** define it in `res/values` or `res/drawable` first, then use
  it. `python3 tools/check_resources.py` finds missing or misspelled references.
* **Change one thing at a time** and let the Actions run go green before the next change.

## Verification status

Honest list of what has and has not been checked. The environment this was written in has no
Android SDK and no network, so the real Android build could not be run there.

**Checked (on a Linux computer, by running it):**

* `FrameClock` unit tests pass (play / pause / seek / loop / end-of-clip behaviour).
* The engine's real GLSL shaders, compositor and presenter compile and render on a software OpenGL ES 3.2 driver (Mesa llvmpipe); the output frame was inspected.
* The engine thread (play, pause, seek, step, loop, surface lost/regained, shutdown) passes scenario tests on that driver; ThreadSanitizer reported only two warnings, both inside the Mesa software driver's own internal locking (a known false-positive pattern for that driver), none in project code.
* The Kotlin code **compiled** against hand-written stand-ins for the Android classes, and was then **run through the real JNI layer** against the C++ library: create, set composition, play (measured ≈30 fps), pause, seek/step/clamp, loop, surface loss and re-attach, destroy (6 ms), use-after-destroy.
* Kotlin `external fun` ↔ C++ JNI functions match (14 / 14). All 38 XML files are well-formed and every `@string`, `@color`, `@drawable`, `@id`, `@style` reference resolves.

**NOT checked (the first GitHub Actions run is the real test):**

* The real Gradle / Android Gradle Plugin build (versions, dependency resolution, NDK/CMake on the runner).
* The stand-ins for Android classes were written from my knowledge of the API, not from the real SDK, so a signature could still be off.
* XML attribute validity as `aapt2` sees it, and how the screens look.
* Everything on a real phone: EGL on Adreno / Mali / PowerVR GPUs, real `SurfaceView` behaviour, touch, timing.
* One known device risk: `EglContext` asks for **one** EGL configuration that supports both a window and an off-screen buffer (standard practice, but not guaranteed on every GPU). If the editor shows "graphics could not start" on your phone, send me the Settings → *Copy device report* text.
