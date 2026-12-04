#pragma once

#include <cstdint>

namespace vyra {

// Maps wall-clock time to timeline frames.
//
// This class is deliberately pure logic (no Android, no OpenGL, no threads) so it can be
// unit-tested on a normal computer. The Engine owns one instance and protects it with a mutex.
//
// Frame numbers are integers starting at 0. The frame rate is a fraction (fpsNum / fpsDen),
// so 30 fps is 30/1 and 29.97 fps is 30000/1001. Playback position is always computed from a
// reference point (baseFrame at baseNs), never by adding small steps, so it cannot drift.
class FrameClock {
public:
    FrameClock() = default;

    // Sets frame rate and length. The current frame is clamped into the new range.
    void configure(int32_t fpsNum, int32_t fpsDen, int64_t durationFrames);
    void setLooping(bool loop) { m_loop = loop; }
    bool looping() const { return m_loop; }

    void play(int64_t nowNs);
    void pause(int64_t nowNs);
    void seek(int64_t frame, int64_t nowNs);

    // Advances to wall time nowNs and returns the current frame.
    // Stops playback by itself when the end is reached and looping is off.
    int64_t update(int64_t nowNs);

    // Nanoseconds until the displayed frame changes. 0 means "update() has work to do now".
    // Returns INT64_MAX when paused.
    int64_t nsUntilNextFrame(int64_t nowNs) const;

    int64_t currentFrame() const { return m_frame; }
    bool playing() const { return m_playing; }
    int64_t durationFrames() const { return m_duration; }
    int32_t fpsNum() const { return m_fpsNum; }
    int32_t fpsDen() const { return m_fpsDen; }

private:
    int64_t rawFrameAt(int64_t nowNs) const;     // unwrapped frame index for a wall time
    int64_t resolve(int64_t rawFrame) const;     // applies loop / clamp rules

    int32_t m_fpsNum = 30;
    int32_t m_fpsDen = 1;
    int64_t m_duration = 1;
    bool m_loop = true;
    bool m_playing = false;
    int64_t m_frame = 0;       // frame currently shown
    int64_t m_baseFrame = 0;   // reference frame...
    int64_t m_baseNs = 0;      // ...at this wall time
};

}  // namespace vyra
