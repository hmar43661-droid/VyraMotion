#include "render/presenter.h"

#include <algorithm>

#include "core/log.h"

namespace vyra {

namespace {
const char* const kPresentFragment = R"(#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTexture;
void main() {
    fragColor = vec4(texture(uTexture, vUv).rgb, 1.0);
}
)";
}  // namespace

bool Presenter::init() {
    m_program = gl::linkProgram(gl::kFullscreenVertexShader, kPresentFragment);
    if (m_program == 0) return false;
    m_uTexture = glGetUniformLocation(m_program, "uTexture");
    return true;
}

void Presenter::release() {
    if (m_program) glDeleteProgram(m_program);
    m_program = 0;
}

void Presenter::present(const gl::RenderTarget& source, int surfaceWidth, int surfaceHeight) {
    if (m_program == 0 || !source.valid() || surfaceWidth <= 0 || surfaceHeight <= 0) return;

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDisable(GL_BLEND);

    // Black bars around the picture.
    glViewport(0, 0, surfaceWidth, surfaceHeight);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);

    // Largest rectangle of the composition's aspect ratio that fits the surface.
    const double scale = std::min(static_cast<double>(surfaceWidth) / source.width,
                                  static_cast<double>(surfaceHeight) / source.height);
    const int w = std::max(1, static_cast<int>(source.width * scale));
    const int h = std::max(1, static_cast<int>(source.height * scale));
    glViewport((surfaceWidth - w) / 2, (surfaceHeight - h) / 2, w, h);

    glUseProgram(m_program);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, source.texture);
    glUniform1i(m_uTexture, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindTexture(GL_TEXTURE_2D, 0);
}

}  // namespace vyra
