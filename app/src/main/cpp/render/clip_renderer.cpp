#include "render/clip_renderer.h"

#include "core/log.h"
#include "gl/gl_utils.h"

namespace vyra {

namespace {

// Four corners (TL, TR, BL, BR) come in as uniforms and are picked with gl_VertexID, so no vertex
// buffers are needed. Draw with glDrawArrays(GL_TRIANGLE_STRIP, 0, 4).
const char* const kVertex = R"(#version 300 es
uniform vec2 uCorner[4];
uniform vec2 uUv[4];
out vec2 vUv;
void main() {
    vUv = uUv[gl_VertexID];
    gl_Position = vec4(uCorner[gl_VertexID], 0.0, 1.0);
}
)";

// The texture is premultiplied RGBA, so opacity and edge coverage scale all four channels.
// `d` is the distance in pixels from this pixel's centre to the nearest picture edge; the quad was
// made one pixel larger than the picture, so the edge fades over one pixel instead of stair-stepping.
const char* const kFragment = R"(#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTexture;
uniform vec2 uSize;
uniform float uOpacity;
void main() {
    vec4 c = texture(uTexture, vUv);
    vec2 d = min(vUv, 1.0 - vUv) * uSize;
    float coverage = clamp(min(d.x, d.y) + 0.5, 0.0, 1.0);
    fragColor = c * (uOpacity * coverage);
}
)";

}  // namespace

bool ClipRenderer::init() {
    m_program = gl::linkProgram(kVertex, kFragment);
    if (m_program == 0) {
        LOGE("ClipRenderer: shader failed to build");
        return false;
    }
    m_uCorner = glGetUniformLocation(m_program, "uCorner");
    m_uUv = glGetUniformLocation(m_program, "uUv");
    m_uSize = glGetUniformLocation(m_program, "uSize");
    m_uOpacity = glGetUniformLocation(m_program, "uOpacity");
    m_uTexture = glGetUniformLocation(m_program, "uTexture");
    return true;
}

void ClipRenderer::release() {
    if (m_program) glDeleteProgram(m_program);
    m_program = 0;
}

void ClipRenderer::draw(const TextureStore::Entry& texture, const QuadGeometry& quad, float opacity) {
    if (m_program == 0 || texture.texture == 0 || !quad.visible) return;

    GLfloat corners[8];
    GLfloat uvs[8];
    for (int i = 0; i < 4; ++i) {
        corners[i * 2] = quad.corner[i].x;
        corners[i * 2 + 1] = quad.corner[i].y;
        uvs[i * 2] = quad.uv[i].x;
        uvs[i * 2 + 1] = quad.uv[i].y;
    }

    glUseProgram(m_program);
    glUniform2fv(m_uCorner, 4, corners);
    glUniform2fv(m_uUv, 4, uvs);
    glUniform2f(m_uSize, quad.sizePx.x, quad.sizePx.y);
    glUniform1f(m_uOpacity, opacity);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, texture.texture);
    glUniform1i(m_uTexture, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindTexture(GL_TEXTURE_2D, 0);
}

}  // namespace vyra
