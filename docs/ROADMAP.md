# VYRA MOTION – Roadmap and honest status

Rule of this file: **a feature is marked "Works" only after it was implemented AND tested.** Nothing
appears in the app's menus before it works. "Planned" means it is not built yet.

## Where the app is now: Phase 3A (build 0.3.0)

| Area | Status |
|---|---|
| Native engine, GPU preview, playback clock | Works (Phase 1, built in CI, GPU test on software OpenGL ES) |
| Import **photos** from the gallery (several at once), EXIF rotation, up to 2048 px | Works (decoding code runs on the phone; the picture upload and drawing are tested on software OpenGL ES) |
| Several layers (up to 6 tracks), bottom to top | Works (tested: order, opacity blending) |
| Per-clip opacity, position X/Y, scale (also Width / Height separately), rotation (Turns + Degrees), Pivot X/Y: live sliders, Reset | Works (pixel-tested on software OpenGL ES, also for a 4K project) |
| **Keyframes (Phase 3A)**: stopwatch on/off per property, diamond = key at the playhead, previous/next key, slider auto-keys while animated, easing per segment (Linear, Ease, Ease in, Ease out, Hold), key diamonds drawn on the selected clip, keys follow split / trim / duplicate / undo | Works in tests: engine maths (native tests), editing rules (43 unit tests), Kotlin ↔ C++ identical values (1280 random cases), 94 pixel checks on software OpenGL ES, real model → real engine through JNI. **The touch screens (panel, diamonds) have not been tried on a real phone yet** |
| **Pivot** (centre of rotation and scale, 0..1 across the picture) | Works (pixel-tested: a picture rotated 90° around its top-left corner swings exactly as expected) |
| Select clip, move (also between layers), trim both ends, split at playhead, duplicate, delete | Works (editing rules unit-tested, 27 tests) |
| Undo / redo (one slider drag = one step) | Works (unit-tested) |
| Timeline: ruler, pinch zoom, pan, snapping, thumbnails | Written; touch behaviour must be checked on a real phone |
| **Video import and playback** | **Planned – Phase 2B** (needs a real phone to test the decoder) |
| Saving / reopening projects | Planned – Phase 2B |
| Speed change | Planned – with video |

Not verified on a real phone yet: everything that needs a real GPU driver or real touch input. The
app prints a device report (Settings → Copy device report) so problems can be diagnosed from text.

## Phases

| Phase | Content | Status |
|---|---|---|
| 1 | Engine, preview, clock, app shell | Done |
| 2A | Photos, layers, clip transform, editing tools, undo/redo | Done (confirmed on the owner's phone) |
| 2B | Video decoding (MediaCodec → GPU texture), project saving, speed | Planned |
| 3A | **Node-Video-style properties**: Position, Scale, Pivot, Rotation (turns × degrees), Opacity, each with a stopwatch (keyframes) and easing | This build (needs a check on a real phone) |
| 3B | Scale link toggle, graph editor for easing curves, More…: Link To, Border (Clamp/Extend/Mirror); transitions between clips | Planned |
| 4 | Effect engine: stack per layer, ping-pong render targets, data-driven shaders with auto-generated controls, enable/disable/reorder/remove, effect keyframes, **Asset Store grid with live thumbnails** (tabs Lighten, Blur, Distort, Nature, Displacement, Glitch, Stylize, RGB), first batch of class A effects | Planned |
| 5 | Per-layer **Motion Blur** section (Enable / Dispersion / Amount, one tap, samples the real transform at sub-frame times) and Shake (New/Old) | Planned |
| 6 | Remaining effect batches (CC colour tools, masks, time effects, class B/C), text, audio, export (MediaCodec encoder) | Planned |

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

## S_Shake and Motion Blur (Phases 3 and 5)

- **S_Shake**: X/Y random shake (amplitude, frequency), X/Y wave (amplitude, frequency), Z zoom shake,
  rotation/tilt shake, random seed, edge wrapping options, quick and high-quality blur modes, blur
  length, motion blur integration. The shake is a deterministic function of (time, seed), so it is
  identical in preview and export.
- **One-tap Motion Blur**: the engine evaluates the clip's transform (position, scale, rotation,
  shake) at several sub-frame times inside the shutter interval and averages the renders, so the
  blur follows the real movement and cannot ghost. Shutter angle and sample count are adjustable;
  the one-tap button picks both automatically from how fast the clip moves. `Timeline::evaluate`
  already accepts fractional frames for this purpose.
- Both depend on keyframes (Phase 3) and the effect stack (Phase 4).
