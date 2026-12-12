#include "render/compositor.h"

#include <algorithm>

#include "core/log.h"
#include "render/shader_layer.h"

namespace vyra {

namespace {

// The preview never renders larger than this on its long side. Keeps memory and GPU time safe on
// mid-range phones. The project's real resolution is stored separately and used for export.
constexpr int kMaxPreviewLongSide = 1920;

// Quads are drawn this many pixels larger than the picture so the edge can fade smoothly.
constexpr float kEdgeMarginPx = 1.0f;

// Layer 1: animated deep-violet to electric-blue gradient (opaque background).
const char* const kBackgroundShader = R"(
vec4 shade(vec2 uv) {
    vec3 deep   = vec3(0.04, 0.02, 0.10);
    vec3 violet = vec3(0.35, 0.12, 0.80);
    vec3 blue   = vec3(0.10, 0.45, 0.95);
    float k = clamp(uv.x * 0.6 + (1.0 - uv.y) * 0.4 + 0.15 * sin(uTime * 0.25 + uv.y * 3.0), 0.0, 1.0);
    vec3 col = mix(deep, violet, smoothstep(0.0, 0.7, k));
    col = mix(col, blue, smoothstep(0.6, 1.0, k) * 0.8);
    return vec4(col, 1.0);
}
)";

// Layer 2: pulsing semi-transparent disc with a solid ring. The transparency shows the gradient
// underneath, which proves alpha blending works.
const char* const kPulseShader = R"(
vec4 shade(vec2 uv) {
    vec2 p = (uv - 0.5) * vec2(uResolution.x / uResolution.y, 1.0);
    float r = 0.22 + 0.04 * sin(uTime * 3.0);
    float d = length(p) - r;
    float disc = 1.0 - smoothstep(-0.004, 0.004, d);
    float ring = 1.0 - smoothstep(0.0, 0.006, abs(d + 0.012));
    vec3 col = mix(vec3(0.66, 0.33, 0.97), vec3(0.22, 0.74, 0.97), uv.y);
    return vec4(col, max(disc * 0.45, ring));
}
)";

// Layer 3: a thin vertical line that sweeps across the picture over the whole duration, with
// tick marks every 10 percent. It shows exactly where the playhead is, in the rendered image.
const char* const kPlayheadShader = R"(
vec4 shade(vec2 uv) {
    float line = 1.0 - smoothstep(0.0, 0.004, abs(uv.x - uProgress));
    float nearestTick = abs(fract(uv.x * 10.0 + 0.5) - 0.5) / 10.0;
    float tick = step(0.94, uv.y) * (1.0 - smoothstep(0.0, 0.0015, nearestTick));
    return vec4(vec3(1.0), max(line, tick * 0.6));
}
)";

}  // namespace

bool Compositor::init() {
    buildDiagnosticScene();
    return !m_layers.empty() && m_clipRenderer.init();
}

void Compositor::buildDiagnosticScene() {
    std::vector<std::unique_ptr<Layer>> candidates;
    candidates.push_back(std::make_unique<ShaderLayer>("Diagnostic: gradient", kBackgroundShader));
    candidates.push_back(std::make_unique<ShaderLayer>("Diagnostic: pulse", kPulseShader));
    candidates.push_back(std::make_unique<ShaderLayer>("Diagnostic: playhead", kPlayheadShader));

    for (auto& layer : candidates) {
        if (layer->init()) {
            m_layers.push_back(std::move(layer));
        }
    }
    LOGI("Compositor: %zu of 3 diagnostic layers ready", m_layers.size());
}

void Compositor::release() {
    for (auto& layer : m_layers) layer->release();
    m_layers.clear();
    m_textures.releaseAll();
    m_clipRenderer.release();
    m_target.destroy();
}

void Compositor::setComposition(int width, int height) {
    width = std::max(1, width);
    height = std::max(1, height);
    m_projectWidth = width;  // clip positions are in project pixels, even when the preview is smaller
    m_projectHeight = height;

    const int longSide = std::max(width, height);
    if (longSide > kMaxPreviewLongSide) {
        const double scale = static_cast<double>(kMaxPreviewLongSide) / longSide;
        width = std::max(1, static_cast<int>(width * scale + 0.5));
        height = std::max(1, static_cast<int>(height * scale + 0.5));
    }
    if (m_target.valid() && m_target.width == width && m_target.height == height) return;

    if (!m_target.create(width, height)) {
        LOGE("Compositor: could not create a %dx%d render target", width, height);
    } else {
        LOGI("Compositor: render target %dx%d", width, height);
    }
}

void Compositor::render(const FrameContext& frame, const Timeline* timeline) {
    m_textures.flush();  // turn queued pictures into GPU textures
    if (!m_target.valid()) return;

    FrameContext ctx = frame;
    ctx.width = m_target.width;
    ctx.height = m_target.height;

    glBindFramebuffer(GL_FRAMEBUFFER, m_target.fbo);
    glViewport(0, 0, m_target.width, m_target.height);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);

    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);  // premultiplied alpha
    if (timeline == nullptr || timeline->clipCount() == 0) {
        for (auto& layer : m_layers) {
            if (layer->visible && layer->opacity > 0.f) layer->render(ctx);
        }
    } else {
        drawClips(ctx, *timeline);
    }
    glDisable(GL_BLEND);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
}

void Compositor::drawClips(const FrameContext& ctx, const Timeline& timeline) {
    m_active.clear();
    timeline.evaluate(static_cast<double>(ctx.frame), ctx.fpsNum, ctx.fpsDen, m_active);

    // Positions are stored in PROJECT pixels (a 4K project has 3840 px across). The preview target can
    // be smaller (capped at 1920), so scale them to the target; the picture then looks identical.
    const float pixelScale = m_projectWidth > 0 ? static_cast<float>(ctx.width) / m_projectWidth : 1.f;

    for (const ActiveClip& a : m_active) {
        const ClipProps& p = a.props;  // keyframes already applied for this frame
        if (a.media == nullptr || p.opacity <= 0.f) continue;
        const TextureStore::Entry* tex = m_textures.find(a.media->id);
        if (tex == nullptr) continue;  // picture not uploaded (yet): draw nothing for this clip

        const QuadGeometry quad = buildQuad(ctx.width, ctx.height, tex->width, tex->height,
                                            p.posX * pixelScale, p.posY * pixelScale, p.scaleX, p.scaleY, p.rotation, kEdgeMarginPx,
                                            p.pivotX, p.pivotY);
        m_clipRenderer.draw(*tex, quad, p.opacity);
    }
}

}  // namespace vyra
