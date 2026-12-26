# VYRA MOTION – Roadmap and honest status

Rule of this file: **a feature is marked "Works" only after it was implemented AND tested.** Nothing
appears in the app's menus before it works. "Planned" means it is not built yet.

## Where the app is now: Phase 4B-2 (build 0.5.0)

Phase 4 is the new editor look, merging the owner's two reference apps (Alight Motion + Node Video);
see `docs/UI_REFERENCE.md`. Phase 4A is the first half: the bottom tile panel, Move & Transform with
touch tools, Opacity, the keypad, undo/redo in the transport row and the "+" button.

| Area | Status |
|---|---|
| **Null objects and linking (4B-2)**: "+" → Null object; any layer can follow another (Link tile; chain of up to 8, no loops, a camera cannot be followed); the child inherits position, scale, rotation and 3D of its parents; a selected Null is marked in the preview (rose square with a cross) | Works in tests: layer maths (position, scale, rotation, pivot, 3D, chains, loops, 43 native tests), the marker on real pixels (39 GPU checks), Kotlin model rules. Never seen on a phone yet |
| **3D layers and 3D camera (4B-2)**: "+" → Camera; 3D tile per layer; Z position, X/Y tilt for layers; pan, dolly, tilt, turn, roll, zoom for the camera (orbit camera, 50 mm lens); a camera may follow a Null | Works in tests (projection maths against hand-computed values, 3D far-to-near ordering on real pixels). Never seen on a phone yet |
| **Motion Blur (4B-2)**: Blur tile per layer; real sub-frame sampling of the whole transform (parents, 3D, camera included), shutter angle, quality Fast / Balanced / Best in Settings | Works in tests (blur streak length and symmetry on real pixels, sampled path equals the plain path when nothing moves). Needs the owner's check for speed on the phone |
| **Curve editor (4B-2)**: tap the curve icon on a key → two-handle cubic-bezier pad + presets (Linear, Ease, Slow start, Slow end, Snap, Overshoot); curves can overshoot for position / rotation, opacity is held between 0 and 100 %, scale at 0 or more, lens in range | Works in tests (Kotlin and C++ give the same value for 1210 sampled points, all key types) |
| **Layer eye, timeline lanes (4B-2)**: show / hide a layer; the timeline scrolls up and down when there are more lanes than fit; Null bars rose, camera bars blue, link dot on linked layers | Logic tested; touch feel not seen on a phone |
| **Export check (fix)**: encoders that only take sizes in steps of 16 (1080 → 1088) are now recognised, so New Project no longer warns for 1080p30 on such phones | Logic tested (encoder maths); the device report lists every encoder with its answer |
| **Calm-night theme (4B-1)**: new palette on every screen, gold keyframe controls, frost-teal video clips; V logo unchanged | Colours only. Compiles; resource checker passes; contrast of text on filled buttons calculated (≥ 4.5:1 for white on `vyra_violet_deep`). Not yet seen on a phone |
| Native engine, GPU preview, playback clock | Works (Phase 1, built in CI, GPU test on software OpenGL ES) |
| Import **photos** from the gallery (several at once), EXIF rotation, up to 2048 px | Works (decoding runs on the phone; picture upload and drawing are tested on software OpenGL ES) |
| Several layers (up to 6 tracks), bottom to top | Works (tested: order, opacity blending) |
| Per-clip opacity, position X/Y, scale (Width / Height), rotation (Turns + Degrees), Pivot X/Y | Works (pixel-tested on software OpenGL ES, also for a 4K project) |
| Keyframes: stopwatch, diamond, previous/next key, easing per segment, diamonds drawn on the clip, keys follow split / trim / duplicate / undo | Works in tests (engine maths, 1280 random Kotlin ↔ C++ comparisons, 94 pixel checks, real model → real engine through JNI) |
| Select clip, move (also between layers), trim, split at playhead, duplicate, delete | Works (editing rules unit-tested) |
| Undo / redo (one gesture = one step) | Works (unit-tested) |
| **New editor layout (4A)**: contextual top bar, tile panel, **Move & Transform** (pad, ruler, dial, link toggle, keyframe column), **Opacity**, numeric **keypad**, **Properties** tile (the old slider list), floating **+** button, back-button chain | **Logic tested** (121 JUnit tests: gesture maths, tool table, keypad rules, navigation, tile rules; the whole app compiles; resource / JNI checkers pass). **The touch feel and the real layout on a phone have not been seen yet** – the owner's first run is that test |
| Timeline: ruler, pinch zoom, pan, snapping, thumbnails | Written; touch behaviour must be checked on a real phone |
| **Video import and playback** | **Planned – Phase 2B** (needs a real phone to test the decoder) |
| Saving / reopening projects | Planned – Phase 2B |
| Speed change | Planned – with video |
| Preview gizmo (drag directly in the picture), timeline track headers (lock, colour label), expandable property rows | Planned – Phase 4B-3 |
| **Effects, Shake** (Motion Blur is built, see above) | **Not built yet** – Phase 4.5 / later |

Not verified on a real phone yet: everything that needs a real GPU driver or real touch input. The
app prints a device report (Settings → Copy device report) so problems can be diagnosed from text.

## Phases

| Phase | Content | Status |
|---|---|---|
| 1 | Engine, preview, clock, app shell | Done |
| 2A | Photos, layers, clip transform, editing tools, undo/redo | Done (confirmed on the owner's phone) |
| 2B | Video decoding (MediaCodec → GPU texture), project saving, speed | Planned |
| 3A | Node-Video-style properties with keyframes and easing | Done (confirmed running on the owner's phone) |
| 3B | Graph editor for easing curves, Link To, Border (Clamp/Extend/Mirror), transitions between clips | Planned |
| **4A** | **New editor UI, part 1**: tile panel, Move & Transform, Opacity, keypad, top bar, transport, "+" | **This build** (logic tested; needs the owner's check on a phone) |
| 4B-1 | Calm-night theme (see `docs/HYBRID_UI_PLAN.md`) | **This build** |
| 4B-2 | Null objects + linking, 3D layers + 3D camera, Motion Blur, curve editor, layer eye, scrolling lanes | **This build** (logic and GPU-pixel tested; needs the owner's check on a phone) |
| 4B-3 | Preview gizmo (drag / scale / rotate directly in the picture); box maths parity-tested against the engine | Planned |
| 4B-4 | Graph Editor: value graph on top of the cubic-bezier keys that exist since 4B-2 (the curve pad is the first half), then a speed graph; bottom-panel tabs appear here (Tools / Props / Graph) | Planned |
| 4.5 | **Effect engine**: ping-pong render targets, data-driven shaders with auto-generated controls, per-layer stack (enable / reorder / remove), keyframed effect parameters, presets, **Effects tile + searchable, categorised browser with live thumbnails** (tabs Lighten, Blur, Distort, Nature, Displacement, Glitch, Stylize, 3D, RGB). First batch: Gaussian / Directional / Radial blur, Glow, Chromatic Aberration, RGB Split, Glitch, colour tools, then **Shake** (Motion Blur already exists since 4B-2, per layer) | Planned |
| 5 | **AI (first steps)** – scope to be agreed with the owner before it is built | Planned |
| 6 | The rest: CC colour tools, masks, time effects (Echo, Time Displacement, Twixtor-style interpolation), text, audio, export (MediaCodec encoder), release polish | Planned |

The detailed catalogue seen in the owner's Node Video 8.9.2 recording is in
`docs/NODE_VIDEO_REFERENCE.md`; it replaces the earlier guess list below wherever they differ.

## Effects requested (from the Node Video screenshots) – none implemented yet

Difficulty class: **A** = one shader pass, **B** = several passes (blurs, glows), **C** = needs
something extra (audio data, particles, a mesh/puppet editor, a second image, geometry editing).
Class C effects are scheduled last and each one is only added when it can really work; the ones
that cannot be done properly on a phone will be reported, not faked.

**Tools → Color Correction**: Colorista (A), Clarity (B), 4 Way Color (A), Hue & Saturation (A),
Mojo II (A), LUT (A, needs a .cube/.png LUT file), Huenity (A), Color Remap (A), Channel Mixer (A),
Color Blend (A), Duotone (A), S-Curve (A).

**Tools → Film**: Film Negative (A), Halation (B), Film Print (A), Renoiser (A), Print Bleach Bypass (A),
2 Strip Process (A), Telecine Net (A).

**Tools → Camera**: Optical Diffusion (B), Star Filter (B), Chromatic Aberration (A), Lens Vignette (A),
Lens Distortion (A), Edge Softness (B), Swing/Tilt (B), Haze Flare (B), Anamorphic Flare (B),
Shutter Streak (B).

**Tools → Selective**: Exposure (A), Contrast (A), Black & White (A), Gradient (A), Grad Exposure (A),
Spot Exposure (A), Fill Light (A), Spot Fill (A), Shadow & Highlight (A).

**Effects → Blur**: Blur Mo Curves (B), Bokeh (B), Camera Lens Blur (B), Compound Blur (C, second layer as
map), Cross Blur (B), Directional Blur 2 (B), Fast Box Blur (B), Gaussian Blur (B), Lens Blur (B),
Radial Blur 2 (B), Radial Fast Blur (B), Sharpen (A), Sharpen 2 (A), Unsharp Mask (B), Vector Blur (C).

**Effects → Distort**: Cylinder (A), Displacement Map (C), Distort RGB (A), Heatwave (A), Lens (A),
Mesh Warp (C), Mirror (A), Offset (A), Optics Compensation (A), Page Turn (A), Polar Coordinates (A),
Puppet (C), Slant (A), Smear (A), Transform (A), Turbulent Displace (A), Twirl (A), Warp (A),
Warp Chroma (A), Warp Puddle (A), Warp Waves 2 (A), Wave Warp (A).

**Effects → Stylize**: Bevel Alpha (B), Blobbylize (B), Cartoon (B), Drop Shadow / 2 / 3 (B), Emboss Shiny (A),
Find Edges / 2 (A), Glass (A), Grow Bounds (A), Halftone / 2 (A), Layer Styles (B), Mosaic (A),
Motion Tile (A), Pixel Sort (C, sorting pass), RepeTile (A), Roughen Edges (A), Threshold (A), Vignette 2 (A).

**Effects → Generate**: 4-Color Gradient (A), Audio Spectrum (C, needs audio), Audio Waveform (C, needs audio),
Ball Action (C), Checkerboard (A), Fill (A), Gradient (A), Gradient Ramp (A), Grid (A), Grid 2 (A),
Numbers (A), Particular (C, particle system), Scribble (C), Shatter (C), Stroke (C), Vegas (C).

**Effects → Shake**: Shake (A), Twitch (A).

**Not seen in the screenshots, contents unknown**: Color, Light, Texture, Channel, Transition, Time,
Controls. These tabs belong to the other app version in the first screenshots. The recording of
Node Video 8.9.2 (see `docs/NODE_VIDEO_REFERENCE.md`) uses different tabs (Lighten, Blur, Distort,
Nature, Displacement, Glitch, Stylize, 3D, RGB) and is now the reference for the effect menu. Not
shown in the recording: the controls of each single effect, and the AI / Fill / Audio Effect menus.

## S_Shake (Phase 4.5) and Motion Blur (built in 4B-2)

- **S_Shake**: X/Y random shake (amplitude, frequency), X/Y wave (amplitude, frequency), Z zoom shake,
  rotation/tilt shake, random seed, edge wrapping options, quick and high-quality blur modes, blur
  length, motion blur integration. The shake is a deterministic function of (time, seed), so it is
  identical in preview and export.
- **One-tap Motion Blur (built, 4B-2)**: the engine evaluates the clip's transform (position, scale, rotation,
  shake) at several sub-frame times inside the shutter interval and averages the renders, so the
  blur follows the real movement and cannot ghost. Shutter angle and sample count are adjustable;
  the one-tap button picks both automatically from how fast the clip moves. `Timeline::evaluate`
  already accepts fractional frames for this purpose.
- Motion Blur needs only keyframes and the layer maths, so it did not wait for the effect stack; Shake will be an effect (Phase 4.5).
- How Motion Blur works today: one box-filter average of the layer drawn at sub-frame times inside the shutter window (default 180°, per layer 0–720°); the number of samples follows how many pixels the layer travels, capped at 32 (12 while playing; Settings → Fast / Balanced / Best). It uses the real transform including parents, 3D and the camera, so camera moves blur the picture too.
