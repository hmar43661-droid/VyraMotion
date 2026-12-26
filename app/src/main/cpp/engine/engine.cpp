#include "engine/engine.h"

#include <algorithm>
#include <chrono>
#include <utility>

#include "core/log.h"

namespace vyra {

namespace {
constexpr int64_t kFpsWindowNs = 500LL * 1000 * 1000;   // measure over half a second
constexpr int64_t kFpsGapNs = 250LL * 1000 * 1000;      // a longer pause restarts the measurement
}  // namespace

Engine::Engine() {
    m_thread = std::thread(&Engine::threadMain, this);
}

Engine::~Engine() {
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        m_quit = true;
        if (m_pendingWindow) {
            ANativeWindow_release(m_pendingWindow);
            m_pendingWindow = nullptr;
        }
    }
    m_wake.notify_all();
    if (m_thread.joinable()) m_thread.join();
}

int64_t Engine::nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

// ------------------------------------------------------------------------------------------
// Commands from the UI thread
// ------------------------------------------------------------------------------------------

void Engine::setWindow(ANativeWindow* window) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (m_pendingWindow) ANativeWindow_release(m_pendingWindow);  // superseded before it was used
    m_pendingWindow = window;
    m_windowChange = true;
    ++m_windowRequestGen;
    m_wake.notify_all();
}

void Engine::clearWindow() {
    std::unique_lock<std::mutex> lock(m_mutex);
    if (m_pendingWindow) {
        ANativeWindow_release(m_pendingWindow);
        m_pendingWindow = nullptr;
    }
    m_windowChange = true;
    const uint64_t gen = ++m_windowRequestGen;
    m_wake.notify_all();
    m_ack.wait_for(lock, std::chrono::seconds(2),
                   [&] { return m_windowAppliedGen >= gen || m_quit; });
}

void Engine::setComposition(int width, int height, int fpsNum, int fpsDen,
                            int64_t durationFrames) {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_clock.configure(fpsNum, fpsDen, durationFrames);
    m_compWidth = width;
    m_compHeight = height;
    m_compChange = true;
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::setLooping(bool loop) {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_clock.setLooping(loop);
    m_wake.notify_all();
}

void Engine::play() {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_clock.play(nowNs());
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::pause() {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_clock.pause(nowNs());
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::seek(int64_t frame) {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_clock.seek(frame, nowNs());
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::stepFrames(int64_t delta) {
    std::lock_guard<std::mutex> lock(m_mutex);
    const int64_t now = nowNs();
    m_clock.pause(now);
    m_clock.seek(m_clock.currentFrame() + delta, now);
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::requestRedraw() {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_dirty = true;
    m_wake.notify_all();
}

void Engine::setBlurQuality(int playingSamples, int stillSamples) {
    m_blurPlayingSamples = std::min(ClipRenderer::kMaxSamples, std::max(1, playingSamples));
    m_blurStillSamples = std::min(ClipRenderer::kMaxSamples, std::max(1, stillSamples));
    requestRedraw();
}

void Engine::setGuideClip(int clipId) {
    if (m_guideClipId.exchange(clipId) != clipId) requestRedraw();
}

void Engine::setTimeline(std::shared_ptr<const Timeline> timeline) {
    std::lock_guard<std::mutex> lock(m_mutex);
    m_timeline = std::move(timeline);
    m_dirty = true;
    m_wake.notify_all();
}

bool Engine::setImage(int mediaId, int width, int height, const uint8_t* rgba) {
    if (!m_compositor.textures().queueImage(mediaId, width, height, rgba)) return false;
    requestRedraw();
    return true;
}

void Engine::removeMedia(int mediaId) {
    m_compositor.textures().queueRemove(mediaId);
    requestRedraw();
}

Engine::State Engine::state() const {
    State s;
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        s.frame = m_clock.currentFrame();
        s.playing = m_clock.playing();
        s.durationFrames = m_clock.durationFrames();
    }
    s.renderFpsX100 = m_renderFpsX100.load();
    s.failed = m_failed.load();
    return s;
}

// ------------------------------------------------------------------------------------------
// Render thread
// ------------------------------------------------------------------------------------------

void Engine::threadMain() {
    bool eglReady = m_egl.init();
    bool glReady = eglReady && m_presenter.init() && m_compositor.init();
    if (!glReady) {
        LOGE("Engine: OpenGL ES 3 initialisation failed; rendering is disabled");
        m_failed = true;
    }

    int64_t lastRenderedFrame = -1;

    for (;;) {
        ANativeWindow* newWindow = nullptr;
        bool windowChange = false;
        uint64_t windowGen = 0;
        bool compChange = false;
        int compW = 0;
        int compH = 0;
        bool dirty = false;
        int64_t frame = 0;
        int fpsNum = 30;
        int fpsDen = 1;
        int64_t duration = 1;
        bool playing = false;
        std::shared_ptr<const Timeline> timeline;

        {
            std::unique_lock<std::mutex> lock(m_mutex);

            // Sleep until there is something to do.
            while (!m_quit && !m_windowChange && !m_compChange && !m_dirty) {
                if (m_clock.playing() && m_hasWindow) {
                    const int64_t wait = m_clock.nsUntilNextFrame(nowNs());
                    if (wait <= 0) break;  // the next frame is due now
                    m_wake.wait_for(lock, std::chrono::nanoseconds(wait));
                } else {
                    m_wake.wait(lock);
                }
            }
            if (m_quit) break;

            if (m_windowChange) {
                windowChange = true;
                newWindow = m_pendingWindow;
                m_pendingWindow = nullptr;
                windowGen = m_windowRequestGen;
                m_windowChange = false;
            }
            if (m_compChange) {
                compChange = true;
                compW = m_compWidth;
                compH = m_compHeight;
                m_compChange = false;
            }
            frame = m_clock.update(nowNs());
            fpsNum = m_clock.fpsNum();
            fpsDen = m_clock.fpsDen();
            duration = m_clock.durationFrames();
            playing = m_clock.playing();
            timeline = m_timeline;
            dirty = m_dirty;
            m_dirty = false;
        }

        if (windowChange) {
            m_egl.detachWindow();
            if (m_window) {
                ANativeWindow_release(m_window);
                m_window = nullptr;
            }
            bool attached = false;
            if (newWindow != nullptr) {
                if (eglReady && m_egl.attachWindow(newWindow)) {
                    m_window = newWindow;
                    attached = true;
                } else {
                    ANativeWindow_release(newWindow);
                }
            }
            {
                std::lock_guard<std::mutex> lock(m_mutex);
                m_hasWindow = attached;
                m_windowAppliedGen = windowGen;
            }
            m_ack.notify_all();
            dirty = true;
        }

        if (compChange && glReady) {
            m_compositor.setComposition(compW, compH);
            dirty = true;
        }

        if (glReady && m_egl.hasWindow() && (dirty || frame != lastRenderedFrame)) {
            renderFrame(frame, fpsNum, fpsDen, duration, timeline.get(), playing);
            lastRenderedFrame = frame;
        }
    }

    // Shut down: GPU objects must be freed on the thread that owns the OpenGL context.
    if (eglReady) {
        m_egl.detachWindow();
        m_compositor.release();
        m_presenter.release();
        m_egl.shutdown();
    }
    if (m_window) {
        ANativeWindow_release(m_window);
        m_window = nullptr;
    }
}

void Engine::renderFrame(int64_t frame, int fpsNum, int fpsDen, int64_t durationFrames,
                         const Timeline* timeline, bool playing) {
    FrameContext fc;
    fc.frame = frame;
    fc.fpsNum = fpsNum;
    fc.fpsDen = fpsDen;
    fc.timeSec = static_cast<double>(frame) * fpsDen / fpsNum;
    fc.progress = durationFrames > 1
                      ? static_cast<double>(frame) / static_cast<double>(durationFrames - 1)
                      : 0.0;
    fc.playing = playing;
    fc.maxBlurSamples = playing ? m_blurPlayingSamples.load() : m_blurStillSamples.load();
    fc.guideClipId = m_guideClipId.load();

    m_compositor.render(fc, timeline);
    m_presenter.present(m_compositor.target(), m_egl.surfaceWidth(), m_egl.surfaceHeight());

    if (!m_egl.swap()) {
        // The window was lost under us. Android will call clearWindow()/setWindow() shortly.
        LOGW("eglSwapBuffers failed (0x%x); dropping the window", eglGetError());
        m_egl.detachWindow();
        if (m_window) {
            ANativeWindow_release(m_window);
            m_window = nullptr;
        }
        std::lock_guard<std::mutex> lock(m_mutex);
        m_hasWindow = false;
        return;
    }
    updateFpsMeter(nowNs());
}

void Engine::updateFpsMeter(int64_t now) {
    if (m_fpsFrames > 0 && now - m_lastFrameNs > kFpsGapNs) m_fpsFrames = 0;  // was paused
    m_lastFrameNs = now;
    if (m_fpsFrames == 0) m_fpsWindowStartNs = now;
    ++m_fpsFrames;

    const int64_t elapsed = now - m_fpsWindowStartNs;
    if (elapsed >= kFpsWindowNs) {
        const int64_t intervals = m_fpsFrames - 1;
        m_renderFpsX100 = static_cast<int>(intervals * 100LL * 1000000000LL / elapsed);
        m_fpsFrames = 0;
    }
}

}  // namespace vyra
