#include "render/shader_layer.h"

#include "core/log.h"
#include "gl/gl_utils.h"

namespace vyra {

namespace {

const char* const kFragmentHeader = R"(#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uProgress;
uniform vec2 uResolution;
uniform float uOpacity;
)";

const char* const kFragmentFooter = R"(
void main() {
    vec4 c = shade(vUv);
    c.a *= uOpacity;
    fragColor = vec4(c.rgb * c.a, c.a);  // premultiplied alpha
}
)";

}  // namespace

ShaderLayer::ShaderLayer(std::string name, std::string shadeFunctionSource)
    : Layer(std::move(name)), m_shadeSource(std::move(shadeFunctionSource)) {}

bool ShaderLayer::init() {
    const std::string fragment =
        std::string(kFragmentHeader) + m_shadeSource + std::string(kFragmentFooter);
    m_program = gl::linkProgram(gl::kFullscreenVertexShader, fragment.c_str());
    if (m_program == 0) {
        LOGE("Layer '%s': shader failed to build", name().c_str());
        return false;
    }
    m_uTime = glGetUniformLocation(m_program, "uTime");
    m_uProgress = glGetUniformLocation(m_program, "uProgress");
    m_uResolution = glGetUniformLocation(m_program, "uResolution");
    m_uOpacity = glGetUniformLocation(m_program, "uOpacity");
    return true;
}

void ShaderLayer::render(const FrameContext& ctx) {
    if (m_program == 0) return;
    glUseProgram(m_program);
    glUniform1f(m_uTime, static_cast<GLfloat>(ctx.timeSec));
    glUniform1f(m_uProgress, static_cast<GLfloat>(ctx.progress));
    glUniform2f(m_uResolution, static_cast<GLfloat>(ctx.width), static_cast<GLfloat>(ctx.height));
    glUniform1f(m_uOpacity, opacity);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

void ShaderLayer::release() {
    if (m_program) glDeleteProgram(m_program);
    m_program = 0;
}

}  // namespace vyra
