# VYRA MOTION – Hybrid editor UI: study of AbsentMotion and the plan

Written 2026-12-15 after reading the source of the open-source project **AbsentMotion**
(github.com/Comett1225/AbsentMotion, Apache-2.0) that the owner named as a design reference. The owner's brief:
an *original* editor UI that mixes the strengths of After Effects, Premiere Pro, Alight Motion, AbsentMotion
and Node Video, designed for phones, with a calm Frieren-inspired identity, and **no fake buttons**.

## 1. What AbsentMotion really is

| Topic | AbsentMotion (as read in its source) | VYRA MOTION today |
|---|---|---|
| UI toolkit | Jetpack Compose (shared Kotlin code for phone and desktop, ~1400 Kotlin files) | Android Views, plain Kotlin |
| Engine | C++ on Skia (SkSL shaders), audio DSP, AI models (depth, cut-out, denoise) | C++ on our own OpenGL ES 3 renderer (compositor, presenter, clock) |
| Phone layout | Top bar → preview → play bar → timeline; editing panels swap in over the lower area. Almost the same structure as Alight Motion | Top bar → preview → transport → timeline → bottom tile panel |
| Wide layout | Separate "desk" workspace: media library, inspector, timeline; divider positions remembered | Not built |
| Effects | **273 effects described in JSON files** (id, label, parameters with min / max / step / default / options, and a `when` condition that shows a parameter only for a chosen option) | Not built (Phase 4.5) |
| Easing | Panel with bezier handles, preset families, speed-curve panel | 5 fixed easings per segment (Linear, Ease, Ease in, Ease out, Hold) |
| Timeline | Canvas-drawn: eye, lock, colour label, keyframe diamonds on the bar, bookmarks | Canvas-drawn: ruler, clips, key diamonds of the selected clip |
| Panels | Move & Transform, Opacity/Blending, Border & Shadow, Colour fill, Crop, Effects, Speed, Camera, Text, Shapes … | Move & Transform, Opacity, Properties, Split/Trim |

Take-aways:

* On a phone it looks like Alight Motion. Copying it would make VYRA "a copy of an existing app", which the
  owner does not want. What is worth learning from it is the **structure**: data-driven effects, a real bezier
  easing editor, a richer timeline header and a remembered multi-panel workspace for wide screens.
* **Licence**: Apache-2.0 allows study and reuse with notices. Because the stack is different (Compose + Skia
  vs Views + OpenGL ES), almost nothing could be copied anyway. VYRA's code, effect definitions and designs
  are written for VYRA; ideas are credited here, nothing is copied.

## 2. Decisions (explained, as requested)

1. **Keep Views and our own OpenGL ES engine.** What exists is tested and runs on the owner's phone.
   Switching to Compose + Skia would be a rewrite with a heavier build and more failure modes, in a workflow
   where everything is built by GitHub Actions and checked from a phone. The professional feel comes from
   layout, density, motion and consistency, not from the UI library. Revisit only if a concrete feature needs it.
2. **No tab or button before its feature works.** The concept images show *Effects* and *Media* tabs; they
   appear only when the effect engine (4.5) and a media list exist.
3. **Identity**: calm-night palette in `colors.xml` (colours and mood only; no artwork from the show).

## 3. What each program contributes

| From | Taken as an idea | VYRA form | When |
|---|---|---|---|
| After Effects | Twirl-down property rows under a layer with keyframe diamonds | Layer header ▸ expands to Position / Rotation / Opacity … rows | 4B-2 |
| After Effects | Graph editor, value and speed | Value graph with bezier handles; speed graph after | 4B-4 |
| After Effects | Effect Controls (stack of effects, each with parameters + stopwatch) | Effect Controls panel | 4.5 |
| After Effects | Layer eye / lock / label colour | Same three controls in the layer header | 4B-2 |
| Premiere Pro | Workspaces and a media bin | Bottom-panel tabs; Media tab when media items exist; wide-screen 3-pane workspace | 4B-4 / later |
| Alight Motion | Tile panel, keypad, ruler / dial / pad | Already built (4A) | done |
| AbsentMotion | JSON-described effects with conditional parameters; remembered panel sizes; easing presets | Our own schema in 4.5; workspace sizes saved in `AppPrefs` | 4.5 / later |
| Node Video | Stopwatch + diamond next to each value; effect tabs | Built (3A); effect tabs in 4.5 | done / 4.5 |

## 4. Honest gap list (things the brief assumes exist but do not yet)

Not built: video and audio import, saving projects, export, effects, masks, blend modes, text, a media
browser. Built: photos, layers, transform + keyframes + easing, undo/redo, timeline, touch tools.
These are in the roadmap; no screen is added for them until they work.

## 5. Phases

| Step | Content | Engine change? | Tests |
|---|---|---|---|
| 4B-1 (done) | Calm-night theme | no | resource checker, compile |
| 4B-2 (done, see `docs/ROADMAP.md`) | Delivered: eye, Null objects + linking, 3D camera, Motion Blur, bezier curve pad, scrolling lanes. Still open from the original plan: lock, colour label, expandable property rows (moved to 4B-3). Original plan: layer header (eye / lock / colour / name), expandable property rows with key diamonds | **eye**: model flag `hidden` per track → new protocol line → compositor skip. Lock and colour: model only | JUnit (model, protocol text), native protocol parse + compositor test, GL pixel test for hidden layer |
| 4B-3 | Preview gizmo | no (pure Kotlin box maths) | parity test: gizmo corners = engine quad corners |
| 4B-4 | Graph Editor, bottom-panel tabs | The cubic-bezier key (`bz=x1,y1,x2,y2`) and both evaluators already exist since 4B-2; what is left is the graph view | random parity Kotlin ↔ C++ (as for the existing easings), pixel test |
| 4.5 | Effect engine: render targets, JSON-described effects, Effect Controls, browser, presets, Motion Blur, Shake | **yes** | per-effect pixel tests, parameter keyframe parity |
| 5 | AI (first steps) – scope agreed with the owner first (AbsentMotion ships depth, cut-out and denoise models; evaluate what is feasible on mid-range phones) | yes | to be defined |
| 6 | 2B video / audio / saving, wide-screen workspace, masks, blend modes, text, export | yes | per feature |

Files expected to change in 4B-2: `ui/views/TimelineView.kt`, `data/TimelineModel.kt` (+ tests),
`ui/EditorActivity.kt` (commit protocol), `src/main/cpp` (timeline parser, compositor), layouts and strings.

## 6. Concept images

Four concept images (edit screen, Effect Controls, Graph Editor, tablet workspace) were produced as a
discussion aid. They are **not built**; they show the direction (layout, density, palette), not features that exist.
