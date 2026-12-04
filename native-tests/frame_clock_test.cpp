// Unit tests for vyra::FrameClock. No test framework needed: a failed CHECK prints the line and exits.
#include <cstdint>
#include <cstdio>
#include <cstdlib>

#include "core/frame_clock.h"

using vyra::FrameClock;

#define CHECK(cond)                                                                  \
    do {                                                                             \
        if (!(cond)) {                                                               \
            std::fprintf(stderr, "FAILED %s:%d  %s\n", __FILE__, __LINE__, #cond);   \
            std::exit(1);                                                            \
        }                                                                            \
    } while (0)

static const int64_t kSec = 1000000000LL;
static const int64_t kMs = 1000000LL;

static void paused_clock_does_not_move() {
    FrameClock c;
    c.configure(30, 1, 100);
    CHECK(c.update(5 * kSec) == 0);
    CHECK(!c.playing());
    CHECK(c.nsUntilNextFrame(5 * kSec) == INT64_MAX);
}

static void plays_at_exact_frame_rate() {
    FrameClock c;
    c.configure(30, 1, 900);
    c.play(0);
    CHECK(c.update(0) == 0);
    CHECK(c.update(33 * kMs) == 0);   // 33 ms is still inside frame 0
    CHECK(c.update(34 * kMs) == 1);   // 33.33 ms boundary passed
    CHECK(c.update(1 * kSec) == 30);
    CHECK(c.update(10 * kSec) == 300);
}

static void fractional_frame_rate_does_not_drift() {
    FrameClock c;
    c.configure(30000, 1001, 1000000);  // 29.97 fps
    c.play(0);
    // After exactly 1001 seconds, 30000 frames must have passed.
    CHECK(c.update(1001 * kSec) == 30000);
}

static void seek_clamps_and_rebases() {
    FrameClock c;
    c.configure(30, 1, 100);
    c.seek(-5, 0);
    CHECK(c.currentFrame() == 0);
    c.seek(5000, 0);
    CHECK(c.currentFrame() == 99);
    c.seek(10, 0);
    c.play(7 * kSec);                  // playing starts counting from the seek position
    CHECK(c.update(7 * kSec + 1 * kSec) == 40);
    c.seek(20, 9 * kSec);              // seeking while playing restarts the reference point
    CHECK(c.update(9 * kSec) == 20);
    CHECK(c.update(10 * kSec) == 50);
}

static void loops_when_enabled() {
    FrameClock c;
    c.configure(10, 1, 20);  // 2 seconds long
    c.setLooping(true);
    c.play(0);
    CHECK(c.update(2 * kSec) == 0);   // wrapped exactly to the start
    CHECK(c.update(3 * kSec) == 10);
    CHECK(c.playing());
}

static void stops_at_end_when_not_looping() {
    FrameClock c;
    c.configure(10, 1, 20);
    c.setLooping(false);
    c.play(0);
    CHECK(c.update(1 * kSec) == 10);
    CHECK(c.playing());
    CHECK(c.update(5 * kSec) == 19);  // last frame
    CHECK(!c.playing());
    // Pressing play on the last frame restarts from frame 0.
    c.play(6 * kSec);
    CHECK(c.playing());
    CHECK(c.currentFrame() == 0);
}

static void pause_freezes_the_current_frame() {
    FrameClock c;
    c.configure(30, 1, 900);
    c.play(0);
    c.pause(2 * kSec);
    CHECK(!c.playing());
    CHECK(c.currentFrame() == 60);
    CHECK(c.update(100 * kSec) == 60);
}

static void next_frame_timer_is_consistent() {
    FrameClock c;
    c.configure(30, 1, 900);
    c.play(0);
    c.update(0);
    // Frame 1 starts at 33.33 ms, so right after frame 0 we must wait about that long.
    int64_t wait = c.nsUntilNextFrame(0);
    CHECK(wait > 33 * kMs && wait <= 34 * kMs);
    // Once the boundary has passed, update() has work to do immediately.
    CHECK(c.nsUntilNextFrame(34 * kMs) == 0);
    CHECK(c.update(34 * kMs) == 1);
    CHECK(c.nsUntilNextFrame(34 * kMs) > 0);
}

static void configure_clamps_current_frame() {
    FrameClock c;
    c.configure(30, 1, 100);
    c.seek(90, 0);
    c.configure(30, 1, 50);
    CHECK(c.currentFrame() == 49);
    c.configure(0, 0, 0);  // nonsense input must not crash or divide by zero
    CHECK(c.durationFrames() == 1);
    CHECK(c.fpsNum() == 1 && c.fpsDen() == 1);
}

int main() {
    paused_clock_does_not_move();
    plays_at_exact_frame_rate();
    fractional_frame_rate_does_not_drift();
    seek_clamps_and_rebases();
    loops_when_enabled();
    stops_at_end_when_not_looping();
    pause_freezes_the_current_frame();
    next_frame_timer_is_consistent();
    configure_clamps_current_frame();
    std::printf("frame_clock: all tests passed\n");
    return 0;
}
