# Reference: what the Node Video 8.9.2 screen recording shows

Source: a 2 min 41 s screen recording (portrait phone, 384×880) of Node Video 8.9.2 that the project
owner supplied on 2026-12-08 ("I like the program in this version"). This file records **only what
was visible on screen**. Where something is a guess it is marked *(inferred)*. Things the video does
not show are listed at the end – they are not invented here.

The goal is the same *system* inside VYRA MOTION (own code, own shaders, own look – not a copy of
the other app's assets or branding).

## 1. App structure seen in the video

| Screen | What it shows |
|---|---|
| Project list | "Projects" / "MINI Mode" tabs, **New** and **Import** buttons, list with thumbnail, name, date, size, "⋯" menu, sort by Time, Manage |
| Editor | Top: preview (the layer has a dashed box with 8 handles + a rotate handle). Pink bar: layer-tree icon, ◉ visibility, ○ , ☰ menu, layer name, undo / redo. Under it: **breadcrumb of layers** `Root › Video › [+]` (+ = add layer) |
| Properties area | A scrolling panel of **property groups**, each with a title bar. Under the groups: "Audio" bar and a "+" bar that adds a new property |
| Bottom | Time ruler (0:00:00:00 … 0:00:10:00) with a clip bar, then transport: Home, Export, Previous, Play/Pause, Next, Bookmark, Help |
| Project Settings | **Ratio** (16:9), **FPS** (30), **Preview Resolution** (50 %), **Preview Render Mode** (Current Layer), **3D Settings**, **Export** |

**New Layer** menu: Media ›, Group, Text, Text 3D, Shape ›, Adjustment Layer, Fill ›, 3D ›, Import ›.

## 2. The Transform property group (the core idea)

Every row has a **stopwatch** (keyframe on/off) on the left and a **gear** (per-property settings)
next to it. Values are small normalised numbers shown in pink; dragging a value changes it and a
toast shows the exact value (e.g. `PivotX:0.43`).

| Property | Shown as | Notes |
|---|---|---|
| Position | `0.50  0.50` | X, Y normalised to the canvas, 0.50/0.50 = centre |
| Scale | `1.00 🔗 1.00` | X, Y with a **link** toggle for uniform scale |
| Pivot | `0.50  0.50` | centre of scale/rotation, normalised to the layer. Moving the pivot moves the rotation/scale origin |
| Rotation | `3 x 15` | **turns × degrees** (toast `Rotation:1080` = 3 turns, 0°; `1058` = 2 turns + 338°) |
| Opacity | `1.00` | 0 … 1 |
| **More…** (expands) | | **Link To** (None / a parent layer), **Border** (Clamp / Extend / Mirror = what is drawn outside the layer edge), and the **Motion Blur** section |

### Motion Blur section (inside Transform → More…)
* The section header has a **checkbox**: `Motion Blur (Off)` / `Motion Blur (On)`.
* Rows when open: **Enable** (On/Off, itself keyframeable), **Dispersion** `0.00`, **Amount** `3.00`.
  The list continues below the visible area – further rows may exist. *Not verified.*
* Turning it on makes the layer's movement (position/scale/rotation animation) produce blur along
  the motion. This is the "one tap, automatic" behaviour the owner called extremely important.
* What *Dispersion* and *Amount* do numerically is not shown. *(inferred: Amount ≈ shutter length /
  strength, Dispersion ≈ spread of the samples.)* VYRA defines its own and documents it.

## 3. "New Property" menu (adds a property to the selected layer)

```
Recently Used | Effect ›
Asset Store ›  | Fill ›
Mask ›         | Time ›
Tracker ›      | 2D Animation ›
CC ›           | AI ›
Audio Effect ›
```

### Effect ›
Blending · Layer Styles · **Shake ›** (Shake(New), Shake(Old)) · Audio Spectrum · Blob Tracer ·
**Time ›** (Echo, TimeWarpRGB, Time Slice, Time Displacement, Posterize Time) ·
**3D ›** (Fracture, Fracture Pro, Extruder, Shatter, Particulate, Ball Action, Page Turn)

### Time ›
Time Remap · Speed Ramp

### Mask ›
Smart Matting · Clipping Mask · Shape Mask · Chroma Key · Luma Key · Color Mask · Layer Mask

### Tracker ›
Motion Tracker · Stabilizer · 3D Camera Tracker

### CC › (colour correction)
Color Grading · Basic Correction · RGB Curves · Hue Saturation Curve · Unsharp Mask ·
Contrast Adaptive Sharpening · LUT · Tritone · Film Print · 2-Strip Process ·
**Other ›** Filters · Soften · Tint · Shift Channels

### 2D Animation ›
Puppet Pin · Liquify · Flow · Polygon Deform · Mesh Warp · Move Along Path

### Asset Store ›  (grid of **thumbnails**, one tab per category)
Each tile = a live preview of the effect applied to the current layer, name underneath.

| Tab | Effects |
|---|---|
| **Lighten** | Glow, Light Streak, Glow Scan, Saber (New), Saber(Old), Soft Glow, Flare, Bling, Rays, Light Rays, LightSweep, Light Trail |
| **Blur** | Bubble Blur, Spot Blur, Glass Blur, Lens Blur(Fast), Lens Blur, Shape Blur, Minimax, Gaussian Blur, Cross Blur, Directional Blur, Ray Blur, Spin Blur |
| **Distort** | Lens Distortion, Tunnel, Split, Path Mirror, Mirror, Perspective Transform, Twirl, Polar Coordinates, Bend, Skew, Pinch&Bulge, Squeeze, Jiggle, Turbulent Distortion, Voronoi Distortion, Stretch Segment, Scale Wipe, Smear, Wave Warp |
| **Nature** | Mercury, Snow, Snowflake, Fire Flies, Rain Drops, Rainy, Water Reflection(New), Water Reflection(Old), Frost, Cracked Glass, Droplets, Ripple, Ripple(Simple), Random Ripples, Water, River, Heat Wave, Star Chain, Fire, SaberEdge |
| **Displacement** | PolyTrace, Displacement Map, Mosaic, Hexagon, Circulate, Brick, LED, Halftone, Random Shift, Tile Shift, Tile Rotate, Luma Fade, Dissolve |
| **Glitch** | Pixel Sort, Wave Glitch, Block Glitch, Line Glitch, Jump Glitch, Wind Glitch, Prism Glitch |
| **Stylize** | Glass, Plastic, Blobbylize, Liquid Glass, RepeTile, Motion Tile, Bump Map, Page Curl, Old Film, Old TV, Flicker, Grain, 8 bit, Find Edges, Emboss, Vignette, Invert, Sketch, Manga, Toon, Film Cutting, Film Cutting BW, Fill Color |
| **3D** | Phone, Coin, Ocean, Sphere, Cube, Cylinder, Ring, Heart, Octahedron, Star, Glass Sphere, Glass Cube, Diamond |
| **RGB** | RGB Displacement, RGB Blur, RGB Shift, RGB Radial, Prism |

The owner's words "tiles / frames": the tile family is **Motion Tile, RepeTile, Tile Shift, Tile Rotate,
Mosaic, Hexagon, Brick, LED**; the frame/time family is **Echo, Time Slice, Time Displacement, TimeWarpRGB,
Posterize Time, Time Remap, Speed Ramp**.

## 4. What is NOT in the video (so it is not planned as known)

* The **parameters of each individual effect** (the video only opens the menus; no effect's own
  controls are shown). They will be designed per effect, and the owner can send more recordings.
* Contents of **AI ›**, **Fill ›**, **Audio Effect ›**, **Blending**, **Layer Styles**.
* What the timeline's green/blue strip above the ruler means *(inferred: render-cache indicator)*.
* Anything audible. The narration was not analysed.

## 5. Difficulty classes used for planning
These classes are planning estimates made from the effect names and thumbnails, not facts from the
video; counts marked "~" are approximate.

**A** one shader pass · **B** several passes (blur, glow) · **C** needs something extra: a second layer
as input, particles, 3D meshes, time buffers of previous frames, tracking, AI, a mesh editor.

| Group | A | B | C |
|---|---|---|---|
| Asset Store – Lighten | – | 12 | – |
| Asset Store – Blur | 1 (Minimax) | 11 | – |
| Asset Store – Distort | 19 | – | – |
| Asset Store – Nature | ~8 | ~8 | ~4 (Snow, Snowflake, Fire Flies, Star Chain: particle-like) |
| Asset Store – Displacement | 11 | – | 2 (Displacement Map, PolyTrace) |
| Asset Store – Glitch | 6 | – | 1 (Pixel Sort) |
| Asset Store – Stylize | ~18 | ~5 | – |
| Asset Store – RGB | 3 | 2 | – |
| Asset Store – 3D | – | – | 13 (needs a 3D renderer) |
| CC | 14 | – | – |
| Mask | 5 | 1 | 1 (Smart Matting = AI) |
| Time / Time effects | 2 | 3 | 2 |
| 2D Animation, Effect › 3D, Tracker, Blob Tracer, Audio Spectrum | – | – | all |

Class C items are scheduled last and each one is only shipped when it really works; the ones that
cannot be done properly on a phone are reported, not faked.

## 6. How this changes the VYRA plan
See `docs/ROADMAP.md`. In short: the clip properties become **keyframeable Node-Video-style
properties** (Position, Scale + link, Pivot, Rotation as turns×degrees, Opacity, Border, Link To,
Motion Blur with Enable/Dispersion/Amount); effects are added from an **Asset Store grid with live
thumbnails** grouped in the same tabs; Motion Blur samples the layer's real transform at sub-frame
times (already supported by `Timeline::evaluate`).
