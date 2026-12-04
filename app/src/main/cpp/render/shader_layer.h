#pragma once

#include <GLES3/gl3.h>

#include <string>

#include "render/layer.h"

namespace vyra {

// A layer drawn entirely by a fragment shader.
//
// The caller supplies only the body: a function `vec4 shade(vec2 uv)` that returns a
// NON-premultiplied RGBA colour for a pixel at uv (0..1, origin bottom-left). Available uniforms:
//   uTime (seconds), uProgress (0..1), uResolution (pixels), uOpacity (layer opacity).
// This class wraps the body with the shared header/footer, converts to premultiplied alpha and
// draws a full-screen quad. It is also the model for the effect passes added in Phase 4.
class ShaderLayer : public Layer {
public:
    ShaderLayer(std::string name, std::string shadeFunctionSource);

    bool init() override;
    void render(const FrameContext& ctx) override;
    void release() override;

private:
    std::string m_shadeSource;
    GLuint m_program = 0;
    GLint m_uTime = -1;
    GLint m_uProgress = -1;
    GLint m_uResolution = -1;
    GLint m_uOpacity = -1;
};

}  // namespace vyra
