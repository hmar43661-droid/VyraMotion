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

// ---- the sampled path: parenting, 3D and motion blur ---------------------------------------------
//
// Instead of placing four corners, every pixel asks "where on the picture am I?" for each sample, using
// one 3x3 matrix per sample (a homography: it also covers perspective). The answers are averaged, so a
// layer that moves during the shutter is blurred along its real path (position, scale, rotation, a
// parent's animation and the camera all included). The matrices arrive pre-multiplied and scaled so
// the numbers stay small (see shaderHomography()).
const char* const kSampledVertex = R"(#version 300 es
uniform vec4 uRect;  // left, bottom, right, top in normalised device coordinates
void main() {
    float x = (gl_VertexID & 1) == 0 ? uRect.x : uRect.z;
    float y = (gl_VertexID & 2) == 0 ? uRect.w : uRect.y;
    gl_Position = vec4(x, y, 0.0, 1.0);
}
)";

const char* const kSampledFragment = R"(#version 300 es
precision highp float;
uniform sampler2D uTexture;
uniform mat3 uH[32];
uniform float uW[32];
uniform int uCount;
uniform vec4 uView;  // centre x, centre y (pixels), 1 / scale, target height
out vec4 fragColor;
void main() {
    vec2 px = vec2(gl_FragCoord.x, uView.w - gl_FragCoord.y);
    vec3 v = vec3((px - uView.xy) * uView.z, 1.0);
    vec4 sum = vec4(0.0);
    for (int k = 0; k < uCount; ++k) {
        float weight = uW[k];
        if (weight <= 0.0) continue;
        mat3 h = uH[k];
        vec3 p = h * v;
        if (p.z <= 0.0) continue;  // behind the camera
        float inv = 1.0 / p.z;
        vec2 uv = p.xy * inv;
        // how fast the picture position changes per screen pixel (for edge smoothing and mip level)
        vec3 dx = h[0] * uView.z;
        vec3 dy = h[1] * uView.z;
        vec2 duvdx = (dx.xy - uv * dx.z) * inv;
        vec2 duvdy = (dy.xy - uv * dy.z) * inv;
        float gu = max(length(vec2(duvdx.x, duvdy.x)), 1e-12);
        float gv = max(length(vec2(duvdx.y, duvdy.y)), 1e-12);
        vec2 edge = min(uv, 1.0 - uv);
        float coverage = clamp(min(edge.x / gu, edge.y / gv) + 0.5, 0.0, 1.0);
        if (coverage <= 0.0) continue;
        sum += textureGrad(uTexture, uv, duvdx, duvdy) * (weight * coverage);
    }
    fragColor = sum;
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

    // The sampled path is optional: if a driver refuses it the plain path keeps working.
    m_sampledProgram = gl::linkProgram(kSampledVertex, kSampledFragment);
    if (m_sampledProgram == 0) {
        LOGE("ClipRenderer: the sampled shader (parenting / 3D / motion blur) failed to build");
    } else {
        m_sRect = glGetUniformLocation(m_sampledProgram, "uRect");
        m_sView = glGetUniformLocation(m_sampledProgram, "uView");
        m_sCount = glGetUniformLocation(m_sampledProgram, "uCount");
        m_sH = glGetUniformLocation(m_sampledProgram, "uH");
        m_sW = glGetUniformLocation(m_sampledProgram, "uW");
        m_sTexture = glGetUniformLocation(m_sampledProgram, "uTexture");
    }
    return true;
}

void ClipRenderer::release() {
    if (m_program) glDeleteProgram(m_program);
    m_program = 0;
    if (m_sampledProgram) glDeleteProgram(m_sampledProgram);
    m_sampledProgram = 0;
}

void ClipRenderer::drawSampled(const TextureStore::Entry& texture, const Sample* samples, int count,
                               const double rectPx[4], int targetW, int targetH) {
    if (m_sampledProgram == 0 || texture.texture == 0 || samples == nullptr || count < 1 ||
        targetW <= 0 || targetH <= 0) {
        return;
    }
    if (count > kMaxSamples) count = kMaxSamples;

    GLfloat matrices[kMaxSamples * 9];
    GLfloat weights[kMaxSamples];
    for (int i = 0; i < count; ++i) {
        for (int j = 0; j < 9; ++j) matrices[i * 9 + j] = samples[i].h[j];
        weights[i] = samples[i].weight;
    }
    const double scale = 0.5 * (targetW > targetH ? targetW : targetH);
    const float left = static_cast<float>(rectPx[0] / targetW * 2.0 - 1.0);
    const float right = static_cast<float>(rectPx[2] / targetW * 2.0 - 1.0);
    const float top = static_cast<float>(1.0 - rectPx[1] / targetH * 2.0);
    const float bottom = static_cast<float>(1.0 - rectPx[3] / targetH * 2.0);

    glUseProgram(m_sampledProgram);
    glUniform4f(m_sRect, left, bottom, right, top);
    glUniform4f(m_sView, 0.5f * targetW, 0.5f * targetH, static_cast<float>(1.0 / scale),
                static_cast<float>(targetH));
    glUniform1i(m_sCount, count);
    glUniformMatrix3fv(m_sH, count, GL_FALSE, matrices);
    glUniform1fv(m_sW, count, weights);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, texture.texture);
    glUniform1i(m_sTexture, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindTexture(GL_TEXTURE_2D, 0);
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
