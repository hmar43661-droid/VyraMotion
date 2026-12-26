#pragma once

#include <cstddef>
#include <memory>
#include <vector>

#include "gl/gl_utils.h"
#include "render/clip_renderer.h"
#include "render/layer.h"
#include "render/layer_math.h"
#include "render/texture_store.h"
#include "timeline/timeline.h"

namespace vyra {

// Draws everything visible at one frame, bottom to top, into an off-screen render target the size
// of the composition. The Presenter then shows that target on screen; in Phase 6 the exporter will
// read the same target, so preview and export always look identical.
//
// * With a timeline that contains clips: black background, then every active picture layer in layer
//   order (track 0 first), each placed by its position / scale / rotation / opacity. Layers that follow
//   a parent (Null), are 3D (seen by the camera) or have motion blur take the "sampled" path in
//   ClipRenderer::drawSampled(); plain layers keep the original, proven quad path. Runs of consecutive
//   3D layers are drawn far to near.
// * On top of everything: a small rose marker (square with a cross) at the selected Null object, because a
//   Null draws nothing itself. FrameContext::guideClipId names it (0 = none).
// * With an EMPTY timeline: the three built-in DIAGNOSTIC layers from Phase 1 (animated gradient,
//   pulsing circle, sweeping playhead line). They prove JNI -> render thread -> GPU -> screen work
//   on the device and tell the user the project has no media yet.
class Compositor {
public:
    bool init();                                   // OpenGL context must be current
    void release();
    void setComposition(int width, int height);    // (re)creates the render target

    // `timeline` may be null (treated as empty). frame.fpsNum/fpsDen/progress are filled in by the caller.
    void render(const FrameContext& frame, const Timeline* timeline);

    // Pictures for the clips. queueImage() may be called from any thread; everything else from the
    // render thread.
    TextureStore& textures() { return m_textures; }

    const gl::RenderTarget& target() const { return m_target; }
    size_t layerCount() const { return m_layers.size(); }

private:
    void buildDiagnosticScene();
    void drawClips(const FrameContext& frame, const Timeline& timeline);
    void drawPlain(const ActiveClip& a, const TextureStore::Entry& tex, const FrameContext& ctx);
    void drawSampled(const ActiveClip& a, const TextureStore::Entry& tex, const FrameContext& ctx,
                     const RenderSetup& setup, const Timeline& timeline);
    void drawGuide(const FrameContext& ctx, const RenderSetup& setup, const Timeline& timeline);

    std::vector<std::unique_ptr<Layer>> m_layers;   // diagnostic layers
    gl::RenderTarget m_target;
    TextureStore m_textures;
    ClipRenderer m_clipRenderer;
    std::vector<ActiveClip> m_active;               // reused every frame (no allocation per frame)
    std::vector<size_t> m_order;                    // draw order of m_active (3D runs sorted by depth)
    std::vector<double> m_depth;                    // camera distance of each active layer
    std::vector<ClipRenderer::Sample> m_samples;    // motion blur samples of the layer being drawn
    int m_projectWidth = 0;                         // the project's real size; m_target may be smaller
    int m_projectHeight = 0;
};

}  // namespace vyra
