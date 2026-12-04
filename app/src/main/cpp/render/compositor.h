#pragma once

#include <cstddef>
#include <memory>
#include <vector>

#include "gl/gl_utils.h"
#include "render/layer.h"

namespace vyra {

// Draws all layers, bottom to top, into an off-screen render target the size of the composition.
// The Presenter then shows that target on screen; in Phase 6 the exporter will read the same
// target, so preview and export always look identical.
//
// Phase 1 fills the stack with three built-in DIAGNOSTIC layers (animated gradient, pulsing
// circle, sweeping playhead line). They exist to prove the whole chain works on the device
// (JNI -> render thread -> GPU -> screen, alpha blending, frame clock). Phase 2 replaces them
// with real video/image/text layers.
class Compositor {
public:
    bool init();                                   // OpenGL context must be current
    void release();
    void setComposition(int width, int height);    // (re)creates the render target
    void render(const FrameContext& frame);        // frame.width/height/progress are filled in here

    const gl::RenderTarget& target() const { return m_target; }
    size_t layerCount() const { return m_layers.size(); }

private:
    void buildDiagnosticScene();

    std::vector<std::unique_ptr<Layer>> m_layers;
    gl::RenderTarget m_target;
};

}  // namespace vyra
