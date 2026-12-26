#include "render/compositor.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "core/log.h"
#include "render/shader_layer.h"

namespace vyra {

namespace {

// The preview never renders larger than this on its long side. Keeps memory and GPU time safe on
// mid-range phones. The project's real resolution is stored separately and used for export.
constexpr int kMaxPreviewLongSide = 1920;

// Quads are drawn this many pixels larger than the picture so the edge can fade smoothly.
constexpr float kEdgeMarginPx = 1.0f;

// The marker of a selected Null object is a small picture kept in the texture store under this id
// (real picture ids start at 1). It is a square outline with a faint fill and a cross in the middle.
constexpr int kGuideTextureId = -7;
constexpr int kGuideTexturePx = 128;
// Its side, as a fraction of the shorter side of the render target.
constexpr double kGuideSizeFraction = 0.15;

// Premultiplied RGBA, first row = top. Rose, like a Null bar on the timeline.
void buildGuidePixels(std::vector<uint8_t>& out) {
    const int n = kGuideTexturePx;
    out.assign(static_cast<size_t>(n) * n * 4, 0);
    const double centre = (n - 1) * 0.5;
    for (int y = 0; y < n; ++y) {
        for (int x = 0; x < n; ++x) {
            const int edge = std::min(std::min(x, y), std::min(n - 1 - x, n - 1 - y));
            const double dx = std::abs(x - centre);
            const double dy = std::abs(y - centre);
            const bool cross = (dx <= 1.5 && dy <= 24.0) || (dy <= 1.5 && dx <= 24.0);
            const bool dot = dx * dx + dy * dy <= 25.0;
            double alpha = 0.12;                    // faint fill
            if (edge < 5 || cross || dot) alpha = 1.0;
            uint8_t* px = &out[(static_cast<size_t>(y) * n + x) * 4];
            px[0] = static_cast<uint8_t>(255.0 * alpha + 0.5);
            px[1] = static_cast<uint8_t>(143.0 * alpha + 0.5);
            px[2] = static_cast<uint8_t>(180.0 * alpha + 0.5);
            px[3] = static_cast<uint8_t>(255.0 * alpha + 0.5);
        }
    }
}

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
    std::vector<uint8_t> guide;
    buildGuidePixels(guide);
    m_textures.queueImage(kGuideTextureId, kGuideTexturePx, kGuideTexturePx, guide.data());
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

void Compositor::drawPlain(const ActiveClip& a, const TextureStore::Entry& tex, const FrameContext& ctx) {
    const ClipProps& p = a.props;  // keyframes already applied for this frame
    if (p.opacity <= 0.f) return;
    // Positions are stored in PROJECT pixels (a 4K project has 3840 px across). The preview target can
    // be smaller (capped at 1920), so scale them to the target; the picture then looks identical.
    const float pixelScale = m_projectWidth > 0 ? static_cast<float>(ctx.width) / m_projectWidth : 1.f;
    const QuadGeometry quad = buildQuad(ctx.width, ctx.height, tex.width, tex.height,
                                        p.posX * pixelScale, p.posY * pixelScale, p.scaleX, p.scaleY, p.rotation,
                                        kEdgeMarginPx, p.pivotX, p.pivotY);
    m_clipRenderer.draw(tex, quad, p.opacity);
}

// A layer that follows a parent, lives in 3D or has motion blur: the picture is the average of one or
// more samples in time (one sample = no blur), each sample being the layer's full transform at that
// moment: its own animation, its parents' animation and the camera.
void Compositor::drawSampled(const ActiveClip& a, const TextureStore::Entry& tex, const FrameContext& ctx,
                             const RenderSetup& setup, const Timeline& timeline) {
    const Clip& clip = *a.clip;
    const double frame = static_cast<double>(ctx.frame);

    int count = 1;
    if (clip.shutterDeg > 0.0f) {
        count = blurSampleCount(blurTravelPx(timeline, clip, a.media, frame, setup), ctx.maxBlurSamples);
    }
    const double start = static_cast<double>(clip.startFrame);
    const double end = start + static_cast<double>(clip.durationFrames);

    m_samples.clear();
    double left = 1e30, top = 1e30, right = -1e30, bottom = -1e30;
    bool wholeTarget = false;
    for (int k = 0; k < count; ++k) {
        const double t = blurSampleTime(frame, k, count, clip.shutterDeg);
        if (t < start || t >= end) continue;  // the layer is not there at this moment (still counts as 1/count)
        const ClipProps props = clip.propsAt(t - start);
        if (props.opacity <= 0.f) continue;
        const CameraView camera = clip.threeD ? cameraAt(timeline, t, setup) : defaultCamera(setup);
        const LayerProjection projection = projectLayer(timeline, clip, a.media, t, setup, camera);
        if (!projection.ok) continue;

        ClipRenderer::Sample sample;
        if (!shaderHomography(projection.toPixels, setup, sample.h)) continue;
        sample.weight = props.opacity / static_cast<float>(count);
        m_samples.push_back(sample);

        double corners[8];
        if (projectCorners(projection.toPixels, corners)) {
            for (int i = 0; i < 4; ++i) {
                left = std::min(left, corners[i * 2]);
                right = std::max(right, corners[i * 2]);
                top = std::min(top, corners[i * 2 + 1]);
                bottom = std::max(bottom, corners[i * 2 + 1]);
            }
        } else {
            wholeTarget = true;  // reaches past the camera plane: it can cover the whole screen
        }
    }
    if (m_samples.empty()) return;

    double rect[4] = {0.0, 0.0, static_cast<double>(ctx.width), static_cast<double>(ctx.height)};
    if (!wholeTarget) {
        rect[0] = std::max(0.0, std::floor(left) - 2.0);
        rect[1] = std::max(0.0, std::floor(top) - 2.0);
        rect[2] = std::min(static_cast<double>(ctx.width), std::ceil(right) + 2.0);
        rect[3] = std::min(static_cast<double>(ctx.height), std::ceil(bottom) + 2.0);
        if (rect[2] <= rect[0] || rect[3] <= rect[1]) return;  // entirely off screen
    }
    m_clipRenderer.drawSampled(tex, m_samples.data(), static_cast<int>(m_samples.size()), rect, ctx.width, ctx.height);
}

// A square marker at the selected Null object (a Null draws nothing, so without it nobody could see where it is).
// Drawn last and sharp (one sample, no motion blur); only while the Null is on the timeline at this frame.
void Compositor::drawGuide(const FrameContext& ctx, const RenderSetup& setup, const Timeline& timeline) {
    if (ctx.guideClipId == 0 || !m_clipRenderer.sampledPathAvailable()) return;
    const Clip* clip = timeline.findClip(ctx.guideClipId);
    if (clip == nullptr || clip->kind != LayerKind::Null) return;
    const double frame = static_cast<double>(ctx.frame);
    const double start = static_cast<double>(clip->startFrame);
    if (frame < start || frame >= start + static_cast<double>(clip->durationFrames)) return;
    const TextureStore::Entry* tex = m_textures.find(kGuideTextureId);
    if (tex == nullptr) return;

    const CameraView camera = clip->threeD ? cameraAt(timeline, frame, setup) : defaultCamera(setup);
    const double size = kGuideSizeFraction * std::min(setup.targetW, setup.targetH);
    const LayerProjection projection = projectGuide(timeline, *clip, frame, setup, camera, size);
    if (!projection.ok) return;

    ClipRenderer::Sample sample;
    if (!shaderHomography(projection.toPixels, setup, sample.h)) return;
    sample.weight = 1.0f;

    double rect[4] = {0.0, 0.0, static_cast<double>(ctx.width), static_cast<double>(ctx.height)};
    double corners[8];
    if (projectCorners(projection.toPixels, corners)) {
        double left = corners[0], right = corners[0], top = corners[1], bottom = corners[1];
        for (int i = 1; i < 4; ++i) {
            left = std::min(left, corners[i * 2]);
            right = std::max(right, corners[i * 2]);
            top = std::min(top, corners[i * 2 + 1]);
            bottom = std::max(bottom, corners[i * 2 + 1]);
        }
        rect[0] = std::max(0.0, std::floor(left) - 2.0);
        rect[1] = std::max(0.0, std::floor(top) - 2.0);
        rect[2] = std::min(static_cast<double>(ctx.width), std::ceil(right) + 2.0);
        rect[3] = std::min(static_cast<double>(ctx.height), std::ceil(bottom) + 2.0);
        if (rect[2] <= rect[0] || rect[3] <= rect[1]) return;  // entirely off screen
    }
    m_clipRenderer.drawSampled(*tex, &sample, 1, rect, ctx.width, ctx.height);
}

void Compositor::drawClips(const FrameContext& ctx, const Timeline& timeline) {
    m_active.clear();
    timeline.evaluate(static_cast<double>(ctx.frame), ctx.fpsNum, ctx.fpsDen, m_active);

    RenderSetup setup;
    setup.targetW = ctx.width;
    setup.targetH = ctx.height;
    setup.projectW = m_projectWidth > 0 ? m_projectWidth : ctx.width;
    setup.projectH = m_projectHeight > 0 ? m_projectHeight : ctx.height;

    // Draw order: bottom layer first. Inside a run of consecutive 3D layers the farthest one goes first,
    // so a layer pushed back in depth ends up behind a layer in front of it whatever their track order.
    const size_t n = m_active.size();
    m_order.resize(n);
    m_depth.assign(n, 0.0);
    const double frame = static_cast<double>(ctx.frame);
    CameraView camera = defaultCamera(setup);
    bool cameraReady = false;
    for (size_t i = 0; i < n; ++i) {
        m_order[i] = i;
        const ActiveClip& a = m_active[i];
        if (a.clip->threeD && a.media != nullptr) {
            if (!cameraReady) {
                camera = cameraAt(timeline, frame, setup);
                cameraReady = true;
            }
            const LayerProjection p = projectLayer(timeline, *a.clip, a.media, frame, setup, camera);
            m_depth[i] = p.ok ? p.depth : 0.0;
        }
    }
    for (size_t i = 0; i < n;) {
        if (!m_active[i].clip->threeD) {
            ++i;
            continue;
        }
        size_t j = i;
        while (j < n && m_active[j].clip->threeD) ++j;
        std::stable_sort(m_order.begin() + static_cast<std::ptrdiff_t>(i), m_order.begin() + static_cast<std::ptrdiff_t>(j),
                         [this](size_t x, size_t y) { return m_depth[x] > m_depth[y]; });
        i = j;
    }

    for (size_t index : m_order) {
        const ActiveClip& a = m_active[index];
        if (a.media == nullptr) continue;
        const TextureStore::Entry* tex = m_textures.find(a.media->id);
        if (tex == nullptr) continue;  // picture not uploaded (yet): draw nothing for this clip

        const Clip& clip = *a.clip;
        const bool needsSampling = clip.threeD || clip.parentId != 0 || clip.shutterDeg > 0.0f;
        if (needsSampling && m_clipRenderer.sampledPathAvailable()) {
            drawSampled(a, *tex, ctx, setup, timeline);
        } else {
            drawPlain(a, *tex, ctx);  // also the safety net when the driver refused the sampled shader
        }
    }
    drawGuide(ctx, setup, timeline);
}

}  // namespace vyra
