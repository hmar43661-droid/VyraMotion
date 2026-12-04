#include "core/frame_clock.h"

#include <algorithm>

namespace vyra {

namespace {
constexpr int64_t kNsPerSecond = 1000000000LL;

int64_t ceilDiv(int64_t a, int64_t b) { return (a + b - 1) / b; }  // a >= 0, b > 0
}  // namespace

void FrameClock::configure(int32_t fpsNum, int32_t fpsDen, int64_t durationFrames) {
    m_fpsNum = std::max<int32_t>(1, fpsNum);
    m_fpsDen = std::max<int32_t>(1, fpsDen);
    m_duration = std::max<int64_t>(1, durationFrames);
    m_frame = std::min(m_frame, m_duration - 1);
    m_baseFrame = std::min(m_baseFrame, m_duration - 1);
}

int64_t FrameClock::rawFrameAt(int64_t nowNs) const {
    const int64_t elapsed = std::max<int64_t>(0, nowNs - m_baseNs);
    return m_baseFrame + (elapsed * m_fpsNum) / (static_cast<int64_t>(m_fpsDen) * kNsPerSecond);
}

int64_t FrameClock::resolve(int64_t rawFrame) const {
    if (rawFrame < m_duration) return rawFrame;
    return m_loop ? rawFrame % m_duration : m_duration - 1;
}

void FrameClock::play(int64_t nowNs) {
    if (m_playing) return;
    // Pressing play on the last frame (with looping off) starts again from the beginning.
    if (!m_loop && m_frame >= m_duration - 1) m_frame = 0;
    m_baseFrame = m_frame;
    m_baseNs = nowNs;
    m_playing = true;
}

void FrameClock::pause(int64_t nowNs) {
    if (!m_playing) return;
    update(nowNs);
    m_playing = false;
}

void FrameClock::seek(int64_t frame, int64_t nowNs) {
    m_frame = std::clamp<int64_t>(frame, 0, m_duration - 1);
    m_baseFrame = m_frame;
    m_baseNs = nowNs;
}

int64_t FrameClock::update(int64_t nowNs) {
    if (!m_playing) return m_frame;
    const int64_t raw = rawFrameAt(nowNs);
    if (!m_loop && raw >= m_duration - 1) {
        m_frame = m_duration - 1;
        m_playing = false;  // reached the end
    } else {
        m_frame = resolve(raw);
    }
    return m_frame;
}

int64_t FrameClock::nsUntilNextFrame(int64_t nowNs) const {
    if (!m_playing) return INT64_MAX;
    const int64_t raw = rawFrameAt(nowNs);
    if (!m_loop && raw >= m_duration - 1) return 0;  // update() will stop playback
    if (resolve(raw) != m_frame) return 0;           // a new frame is already due
    const int64_t nextStartNs =
        m_baseNs + ceilDiv((raw + 1 - m_baseFrame) * m_fpsDen * kNsPerSecond, m_fpsNum);
    return std::max<int64_t>(1, nextStartNs - nowNs);
}

}  // namespace vyra
