#pragma once

#include <android/native_window.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <thread>

#include "core/frame_clock.h"
#include "gl/egl_context.h"
#include "render/compositor.h"
#include "render/presenter.h"
#include "timeline/timeline.h"

namespace vyra {

// The native engine for one open project.
//
// It owns a dedicated RENDER THREAD. All OpenGL work happens on that thread; the Android UI thread
// only sends small commands (play, seek, new surface...) through the thread-safe methods below and
// is never blocked by rendering. The one exception is clearWindow(), which waits until the render
// thread has let go of the Android Surface (Android requires this before a Surface is destroyed).
//
// Playback state lives in a FrameClock protected by m_mutex. The render thread sleeps while there
// is nothing to draw: while paused it wakes only when something changes; while playing it wakes
// exactly when the next frame is due.
class Engine {
public:
    struct State {
        int64_t frame = 0;
        bool playing = false;
        int64_t durationFrames = 1;
        int renderFpsX100 = 0;  // measured presentation rate while playing, in 1/100 fps
        bool failed = false;    // OpenGL could not be initialised
    };

    Engine();
    ~Engine();
    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    // Takes ownership of one reference to `window` (from ANativeWindow_fromSurface).
    void setWindow(ANativeWindow* window);
    // Blocks (max 2 s) until the render thread has released the window.
    void clearWindow();

    void setComposition(int width, int height, int fpsNum, int fpsDen, int64_t durationFrames);
    void setLooping(bool loop);
    void play();
    void pause();
    void seek(int64_t frame);
    void stepFrames(int64_t delta);
    void requestRedraw();
    // Upper limits of motion blur samples per layer while playing and while paused (1 = blur off, max 32).
    // Fewer samples while playing keeps the preview smooth on weaker GPUs.
    void setBlurQuality(int playingSamples, int stillSamples);

    // The Null object to mark in the preview (the selected one); 0 = none. Preview only.
    void setGuideClip(int clipId);

    // Replaces the whole editing model (media list + clips). Thread-safe; the render thread picks
    // the new timeline up before its next frame.
    void setTimeline(std::shared_ptr<const Timeline> timeline);
    // Queues a decoded picture (RGBA8, premultiplied, first row = top) for upload to the GPU.
    // The pixels are copied before this returns. False if the size or pointer is invalid.
    bool setImage(int mediaId, int width, int height, const uint8_t* rgba);
    void removeMedia(int mediaId);

    State state() const;

private:
    void threadMain();
    void renderFrame(int64_t frame, int fpsNum, int fpsDen, int64_t durationFrames,
                     const Timeline* timeline, bool playing);
    void updateFpsMeter(int64_t nowNs);
    static int64_t nowNs();

    // ---- shared between threads; guarded by m_mutex ----
    mutable std::mutex m_mutex;
    std::condition_variable m_wake;  // tells the render thread there is work
    std::condition_variable m_ack;   // tells waiting callers the render thread applied a change
    FrameClock m_clock;
    ANativeWindow* m_pendingWindow = nullptr;
    bool m_windowChange = false;
    uint64_t m_windowRequestGen = 0;
    uint64_t m_windowAppliedGen = 0;
    int m_compWidth = 1280;
    int m_compHeight = 720;
    bool m_compChange = true;
    bool m_dirty = true;       // something changed: draw one frame even if the frame number did not
    bool m_hasWindow = false;  // written by the render thread only
    bool m_quit = false;
    std::shared_ptr<const Timeline> m_timeline;  // never null after construction of the first timeline

    std::atomic<int> m_renderFpsX100{0};
    std::atomic<bool> m_failed{false};
    std::atomic<int> m_blurPlayingSamples{12};
    std::atomic<int> m_blurStillSamples{32};
    std::atomic<int> m_guideClipId{0};

    // ---- render thread only ----
    EglContext m_egl;
    Compositor m_compositor;
    Presenter m_presenter;
    ANativeWindow* m_window = nullptr;
    int64_t m_fpsWindowStartNs = 0;
    int64_t m_lastFrameNs = 0;
    int m_fpsFrames = 0;

    std::thread m_thread;  // declared last: starts only after every other member exists
};

}  // namespace vyra
