# VYRA MOTION – Editor UI reference (Phase 4)

This file records what the owner's two reference apps look like (from the owner's screen recordings,
Alight Motion "Gold Motion" and Node Video 8.9.2) and how the Vyra editor merges them. It is the
checklist for Phase 4: every screen below is either **built**, **planned (4B)** or **planned later**.
Nothing is listed as built unless the code exists AND its logic is tested; what has not been seen on a
real phone is marked.

## 1. What was taken from each app

| From | Idea | Vyra version |
|---|---|---|
| Alight Motion | Top bar changes when a layer is selected (layer name, duplicate, delete) | Built (4A) |
| Alight Motion | Bottom **tile panel** for the selected layer (Move & Transform, Opacity, …) | Built (4A) – tiles: Split, Trim start, Trim end, Move & Transform, Opacity, Properties |
| Alight Motion | **Move & Transform** screen: left column (back, keyframe stopwatch, diamond, easing curve), centre tool area, right column of tools (Move, Scale, Rotate, Pivot) | Built (4A) |
| Alight Motion | Move = X / Y numbers + "swipe here" touchpad | Built (4A) – `PadView` |
| Alight Motion | Scale = Width / Height with a link toggle + ruler | Built (4A) – `RulerView`, link toggle remembered in settings |
| Alight Motion | Rotate = dial with the angle in the middle | Built (4A) – `DialView` (turns × degrees, several full turns) |
| Alight Motion | Tap a number → numeric keypad replaces the panel | Built (4A) – `KeypadPanel` |
| Alight Motion | Floating **+** button on the timeline to add media | Built (4A) – photos only for now |
| Alight Motion | Eye toggle per layer | **Built in 4B-2** (eye button in the top bar, `vis=` in the protocol, hidden layers drawn dim on the timeline). Thumbnails in the track header: planned |
| Alight Motion | Direct gizmo in the preview (drag, pinch, rotate the picture) | **Planned 4B** |
| Alight Motion | Effects browser (search + categories), presets screen, Add sheet | **Planned 4.5** (needs the effect engine first) |
| Node Video | Keyframe stopwatch / diamond / previous-next buttons next to each property | Built (3A, now also inside Move & Transform) |
| Node Video | Property list with sliders (Position, Scale, Pivot, Rotation, Opacity) | Kept as the **Properties** tile (the Phase 3A panel) |
| Node Video | Asset-store style effect grid with tabs (Lighten, Blur, Distort, Nature, Displacement, Glitch, Stylize, 3D, RGB) | **Planned 4.5** – see `docs/NODE_VIDEO_REFERENCE.md` |

Identity (changed in 4B-1, owner's choice on 2026-12-15): a calm fantasy night inspired by the mood of
*Frieren: Beyond Journey's End* – **colours and atmosphere only, no characters, logos or artwork from the show**.
The V logo stays as it was. Tokens live in `res/values/colors.xml`:

| Role | Token | Value |
|---|---|---|
| Deepest / page background | `vyra_black`, `vyra_bg`, `vyra_bg_top` | `#07050F`, `#0C0A16`, `#1A1536` |
| Panels, tiles, insets | `vyra_surface`, `vyra_surface_2`, `vyra_panel`, `vyra_inset` | `#14102A`, `#1F1A38`, `#120E24`, `#0B0918` |
| Lines, pressed, selected fill | `vyra_stroke`, `vyra_stroke_dim`, `vyra_pressed`, `vyra_selected_fill` | `#2D2650`, `#221C3D`, `#352C6B`, `#2A2352` |
| Soft violet "mana" (outlines, active icons) | `vyra_violet`, `vyra_mana_soft` | `#A58FFF`, `#CFC4FF` |
| Filled buttons (white text) | `vyra_violet_deep`, `vyra_violet_mid` | `#6A55DB`, `#8570F0` |
| Frost teal (secondary, video clips) | `vyra_frost`, `vyra_frost_deep` | `#7FD6C8`, `#2A8076` |
| Gold – **keyframes only** | `vyra_gold` | `#E8C77A` |
| Text (pale silver) | `vyra_text`, `vyra_text_dim`, `vyra_text_faint` | `#EBE9F6`, `#968FB6`, `#6A6490` |

Rule: gold appears only on keyframe controls (stopwatch, diamonds, timeline key marks), so a gold mark
always means "animated".

## 2. Screen map (Phase 4A)

```
Editor
├─ Top bar ........ back · project name + size · resolution pill · [layer selected: layer name · duplicate · delete]  (no Export button yet – export is Phase 6)
├─ Preview ........ live GPU picture (SurfaceView)
├─ Info row ....... timecode · frame counter
├─ Transport ...... undo · redo · step back · PLAY · step forward · loop
├─ Timeline ....... ruler · layers · clips · key diamonds of the selected clip · floating "+" (import photos)
└─ Bottom panel (exactly one of):
   ├─ Empty ........ hint + "+" when the project has no clips; "select a layer" hint otherwise
   ├─ Tiles ........ Split · Trim start · Trim end │ Move & Transform · Opacity · Properties
   ├─ Transform .... left [back, stopwatch, diamond, easing]  header [prev key, field A, link, field B, next key, reset]
   │                 centre [Pad | Ruler | Dial]   right [Move, Scale, Rotate, Pivot]
   ├─ Opacity ...... same panel, one field + ruler
   ├─ Properties ... the Phase 3A slider list (every property, with stopwatch / diamond / easing)
   └─ Keypad ....... replaces the panel while a number is typed (OK / cancel)
```

Back button chain (system back or the panel's own back arrow): keypad → sub-panel → tiles → deselect layer
→ (nothing; the app's normal back handling).

## 3. Touch behaviour (what the code does)

* **Pad** (Move, Pivot): dragging moves by `unitsPerPixel` so the picture follows the finger 1:1 on the preview
  scale (Move); for Pivot, dragging across the whole pad width moves the pivot by 100 % of the picture. Starting a drag on an animated property
  pauses playback and writes one key at the playhead; the whole drag is **one undo step**.
* **Ruler** (Scale, Opacity): a tape with ticks; the **tape follows the finger** (drag right → value goes
  down, like sliding a tape measure). If you want the opposite direction, it is a one-line change in
  `RulerMath.valueAfterDrag` – tell me. With the link on, Width and Height keep their ratio from where
  the gesture started.
* **Dial** (Rotate): follows the finger around the circle, counts full turns (up to the property's range),
  ignores touches very near the centre.
* **Keypad**: the first digit replaces the shown number; `±` toggles the sign; maximum 9 characters.
* **Keyframe rules** are unchanged from Phase 3A: stopwatch makes a property animated, the diamond adds /
  removes a key at the playhead, an edit on an animated property writes a key (refused outside the clip with
  a message), the easing button cycles Linear → Ease → Ease in → Ease out → Hold.

## 4. Code map

| Concern | Pure Kotlin (JVM-tested) | Android view / panel |
|---|---|---|
| Which tool edits which fields | `data/TransformTools.kt` (`TransformTool`, `ToolEditor`, `FieldFormat`) | `ui/TransformPanel.kt` |
| Gesture → value maths | `data/GestureMath.kt` (`PadMath`, `RulerMath`, `DialMath`, `DialTracker`) | `ui/views/PadView.kt`, `RulerView.kt`, `DialView.kt` |
| Keypad entry rules | `data/GestureMath.kt` (`NumberEntry`) | `ui/KeypadPanel.kt` |
| Which panel is visible, back chain | `data/GestureMath.kt` (`Panel`, `EditorNav`, `BackResult`) | `ui/EditorActivity.kt` |
| When a tile is usable (split / trim) | `data/TileRules.kt` | `ui/TilePanel.kt` |
| Labels | – | `ui/EaseLabels.kt` |

## 5. Verification (4A)

* JVM tests: 121 (model, keyframes, clip editor, gesture maths, tool table, keypad, navigation, tile rules).
* The whole app compiles in the sandbox against generated Android API stubs (Kotlin 2.0 compiler in 1.9
  mode, warnings as errors); `tools/check_resources.py` and `tools/check_jni.py` pass; every layout id is unique.
* `tools/layout_preview.py` renders an approximation of a layout in a browser so proportions can be
  checked without a phone (custom views appear as plain boxes; it is a guide, not Android).
* **Not verified**: real touch feel, real rendering of the new panels on a phone, text sizes on small
  screens. The owner's first run of this build is that test.

## 6. Next (4B) – see `docs/HYBRID_UI_PLAN.md` for the full plan

0. (done in 4B-1) calm-night theme, gold keyframe controls.
1. Preview **gizmo**: bounding box around the selected clip with drag / corner scale / rotate handle. The
   box maths is pure Kotlin with a test that it matches the engine's quad.
2. (done in 4B-2) **Layer eye toggle**, **Null objects + Link**, **3D camera**, **Motion Blur**, **curve editor**. The layer tile panel is now 3×3: Split, Trim start, Trim end, Move & Transform, Opacity, Properties, Link, 3D, Blur (a Null has no Opacity or Blur tile; a camera only Split, Trims, Properties and Link).
3. Timeline track headers (thumbnail, name, eye) in the Alight Motion style.
4. Add sheet – only when there is more than one kind of media to add (it appears with video import).
