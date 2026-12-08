#pragma once

#include <cstddef>
#include <memory>
#include <vector>

#include "gl/gl_utils.h"
#include "render/clip_renderer.h"
#include "render/layer.h"
#include "render/texture_store.h"
#include "timeline/timeline.h"

namespace vyra {

// Draws everything visible at one frame, bottom to top, into an off-screen render target the size
// of the composition. The Presenter then shows that target on screen; in Phase 6 the exporter will
// read the same target, so preview and export always look identical.
//
// * With a timeline that contains clips: black background, then every active clip in layer order
//   (track 0 first), each placed by its position / scale / rotation / opacity.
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

    std::vector<std::unique_ptr<Layer>> m_layers;   // diagnostic layers
    gl::RenderTarget m_target;
    TextureStore m_textures;
    ClipRenderer m_clipRenderer;
    std::vector<ActiveClip> m_active;               // reused every frame (no allocation per frame)
    int m_projectWidth = 0;                         // the project's real size; m_target may be smaller
    int m_projectHeight = 0;
};

}  // namespace vyra
