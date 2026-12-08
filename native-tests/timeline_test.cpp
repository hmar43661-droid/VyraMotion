// Unit tests for vyra::Timeline (parsing + evaluation) and the quad math. Pure logic, no OpenGL.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>

#include "render/quad_math.h"
#include "timeline/timeline.h"

using vyra::ActiveClip;
using vyra::Timeline;

#define CHECK(cond)                                                                  \
    do {                                                                             \
        if (!(cond)) {                                                               \
            std::fprintf(stderr, "FAILED %s:%d  %s\n", __FILE__, __LINE__, #cond);   \
            std::exit(1);                                                            \
        }                                                                            \
    } while (0)

static bool near(double a, double b, double eps = 1e-4) { return std::fabs(a - b) <= eps; }

static const char* const kBasic =
    "VYRA-TL 1\n"
    "M id=1 type=image w=1920 h=1080 dur=0\n"
    "M id=2 type=video w=1280 h=720 dur=10000000\n"
    "C id=10 media=1 track=1 start=30 len=60 in=0 speed=1 opacity=0.5 x=100 y=-50 sx=80 sy=80 rot=15\n"
    "C id=11 media=2 track=0 start=0 len=90 in=2000000 speed=2\n";

static void parses_media_and_clips_sorted_by_track() {
    Timeline t;
    std::string err;
    CHECK(Timeline::parse(kBasic, t, &err));
    CHECK(t.clipCount() == 2);
    CHECK(t.clips()[0].id == 11);  // track 0 first
    CHECK(t.clips()[1].id == 10);
    const vyra::MediaInfo* m = t.findMedia(2);
    CHECK(m != nullptr && m->type == vyra::MediaType::Video && m->durationUs == 10000000);
    CHECK(t.findMedia(99) == nullptr);
    const vyra::Clip& c = t.clips()[1];
    CHECK(near(c.props.opacity, 0.5) && near(c.props.posX, 100) && near(c.props.posY, -50));
    CHECK(near(c.props.scaleX, 80) && near(c.props.rotation, 15));
    CHECK(t.endFrame() == 90);
}

static void rejects_bad_input_and_keeps_old_timeline() {
    Timeline t;
    std::string err;
    CHECK(Timeline::parse(kBasic, t, &err));

    CHECK(!Timeline::parse("", t, &err));
    CHECK(!Timeline::parse("hello\n", t, &err));
    CHECK(!Timeline::parse("VYRA-TL 1\nC id=1 media=5 start=0 len=10\n", t, &err));  // unknown media
    CHECK(err.find("unknown media") != std::string::npos);
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=10 h=10\nM id=1 w=10 h=10\n", t, &err));
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=10 h=10\nC id=1 media=1 start=0 len=0\n", t, &err));
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=10 h=10\nC id=1 media=1 start=-1 len=5\n", t, &err));
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=10 h=10\nC id=1 media=1 start=0 len=5 opacity=abc\n", t, &err));
    CHECK(err.find("opacity") != std::string::npos && err.find("line 3") != std::string::npos);
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=10 h=10\nC id=1 media=1 start=0 len=5\nC id=1 media=1 start=9 len=5\n", t, &err));
    CHECK(!Timeline::parse("VYRA-TL 1\nM id=1 w=0 h=10\n", t, &err));

    // every failure above must have left the earlier good timeline intact
    CHECK(t.clipCount() == 2 && t.findMedia(1) != nullptr);
}

static void ignores_unknown_records_and_keys() {
    Timeline t;
    std::string err;
    CHECK(Timeline::parse(
        "VYRA-TL 1\n# comment\n\nM id=1 w=10 h=10 future=1\nZ whatever=1\nC id=1 media=1 start=0 len=5 fx=blur\r\n",
        t, &err));
    CHECK(t.clipCount() == 1);
}

static void clamps_out_of_range_values() {
    Timeline t;
    CHECK(Timeline::parse(
        "VYRA-TL 1\nM id=1 w=10 h=10\nC id=1 media=1 start=0 len=5 speed=100 opacity=5 sx=-20\n", t, nullptr));
    CHECK(near(t.clips()[0].speed, 16.0));
    CHECK(near(t.clips()[0].props.opacity, 1.0));
    CHECK(near(t.clips()[0].props.scaleX, 0.0));
}

static void clip_is_active_from_start_to_end_exclusive() {
    Timeline t;
    CHECK(Timeline::parse(kBasic, t, nullptr));
    std::vector<ActiveClip> a;
    t.evaluate(29, 30, 1, a);
    CHECK(a.size() == 1 && a[0].clip->id == 11);
    a.clear();
    t.evaluate(30, 30, 1, a);
    CHECK(a.size() == 2);
    CHECK(a[0].clip->id == 11 && a[1].clip->id == 10);  // bottom layer first
    a.clear();
    t.evaluate(89, 30, 1, a);
    CHECK(a.size() == 2);
    a.clear();
    t.evaluate(90, 30, 1, a);  // both clips end exactly here
    CHECK(a.empty());
}

static void source_time_follows_in_point_and_speed() {
    Timeline t;
    CHECK(Timeline::parse(kBasic, t, nullptr));
    std::vector<ActiveClip> a;
    t.evaluate(0, 30, 1, a);
    CHECK(near(a[0].srcTimeSec, 2.0));            // in-point 2 s
    a.clear();
    t.evaluate(30, 30, 1, a);                     // one second of timeline at 2x speed
    CHECK(near(a[0].srcTimeSec, 2.0 + 2.0));
    CHECK(near(a[0].localFrame, 30.0));
    a.clear();
    t.evaluate(30.5, 30, 1, a);                   // sub-frame sampling (used by motion blur later)
    CHECK(near(a[0].localFrame, 30.5));
    CHECK(near(a[0].srcTimeSec, 2.0 + 2.0 * 30.5 / 30.0));
}

static void fractional_frame_rate_is_exact() {
    Timeline t;
    CHECK(Timeline::parse("VYRA-TL 1\nM id=1 type=video w=10 h=10 dur=99000000\nC id=1 media=1 start=0 len=3000\n", t, nullptr));
    std::vector<ActiveClip> a;
    t.evaluate(30000, 30000, 1001, a);  // frame 30000 at 29.97 fps is exactly 1001 seconds
    CHECK(a.empty());                   // beyond the clip (len 3000), so nothing
    t.evaluate(2997, 30000, 1001, a);   // 2997 frames at 29.97 fps = 100.0 s ... of 3000 frames
    CHECK(a.size() == 1 && near(a[0].srcTimeSec, 99.99999, 1e-3));
}

// ------------------------------------------------------------------------------------------ quad

using vyra::buildQuad;
using vyra::QuadGeometry;

static void full_frame_quad_covers_the_whole_screen() {
    QuadGeometry q = buildQuad(1920, 1080, 1920, 1080, 0, 0, 100, 100, 0, 0);
    CHECK(q.visible);
    CHECK(near(q.corner[0].x, -1) && near(q.corner[0].y, 1));    // TL
    CHECK(near(q.corner[1].x, 1) && near(q.corner[1].y, 1));     // TR
    CHECK(near(q.corner[2].x, -1) && near(q.corner[2].y, -1));   // BL
    CHECK(near(q.corner[3].x, 1) && near(q.corner[3].y, -1));    // BR
    CHECK(near(q.uv[0].x, 0) && near(q.uv[0].y, 0) && near(q.uv[3].x, 1) && near(q.uv[3].y, 1));
    CHECK(near(q.sizePx.x, 1920) && near(q.sizePx.y, 1080));
}

static void picture_is_fitted_inside_the_composition() {
    QuadGeometry q = buildQuad(1920, 1080, 1600, 1200, 0, 0, 100, 100, 0, 0);  // 4:3 picture
    CHECK(near(q.sizePx.x, 1440) && near(q.sizePx.y, 1080));
    CHECK(near(q.corner[1].x, 0.75) && near(q.corner[0].y, 1.0));
    QuadGeometry tall = buildQuad(1080, 1920, 1920, 1080, 0, 0, 100, 100, 0, 0);  // wide in portrait
    CHECK(near(tall.sizePx.x, 1080) && near(tall.sizePx.y, 607.5, 0.01));
}

static void position_moves_right_and_down() {
    QuadGeometry q = buildQuad(1920, 1080, 1920, 1080, 480, 270, 100, 100, 0, 0);
    CHECK(near(q.corner[0].x, -1 + 0.5) && near(q.corner[0].y, 1 - 0.5));
}

static void scale_shrinks_around_the_centre() {
    QuadGeometry q = buildQuad(1920, 1080, 1920, 1080, 0, 0, 50, 50, 0, 0);
    CHECK(near(q.corner[0].x, -0.5) && near(q.corner[0].y, 0.5));
    CHECK(near(q.corner[3].x, 0.5) && near(q.corner[3].y, -0.5));
    QuadGeometry stretched = buildQuad(1920, 1080, 1920, 1080, 0, 0, 100, 50, 0, 0);
    CHECK(near(stretched.corner[0].x, -1) && near(stretched.corner[0].y, 0.5));
}

static void rotation_is_clockwise_on_screen() {
    // Square picture in a square composition, rotated 90 degrees clockwise:
    // the top-left corner must move to where the top-right corner was.
    QuadGeometry q = buildQuad(1000, 1000, 500, 500, 0, 0, 100, 100, 90, 0);
    CHECK(near(q.corner[0].x, 1) && near(q.corner[0].y, 1));
    CHECK(near(q.corner[1].x, 1) && near(q.corner[1].y, -1));   // TR went to bottom-right
    // the picture content stays attached to its corners
    CHECK(near(q.uv[0].x, 0) && near(q.uv[0].y, 0));
}

static void rotation_keeps_pixel_proportions_in_a_wide_composition() {
    // 16:9 composition, a 100x100 px square rotated 45 degrees must stay a square in PIXELS.
    QuadGeometry q = buildQuad(1600, 900, 100, 100, 0, 0, 100, 100, 45, 0);
    // fit scales the square up to 900x900; its diagonal is 900*sqrt(2)
    const double halfDiagPx = 450.0 * std::sqrt(2.0);
    CHECK(near(q.corner[0].x * 800.0, 0.0, 1e-2) && near(q.corner[0].y * 450.0, halfDiagPx, 1e-2));
}

static void margin_grows_the_quad_and_extends_uv() {
    QuadGeometry q = buildQuad(1920, 1080, 1920, 1080, 0, 0, 100, 100, 0, 1);
    CHECK(q.corner[0].x < -1.0f && q.corner[0].y > 1.0f);
    CHECK(q.uv[0].x < 0.0f && q.uv[0].y < 0.0f && q.uv[3].x > 1.0f);
    CHECK(near(q.sizePx.x, 1920));  // reported size excludes the margin
}

static void zero_scale_is_invisible() {
    CHECK(!buildQuad(1920, 1080, 1920, 1080, 0, 0, 0, 100, 0, 0).visible);
    CHECK(!buildQuad(0, 1080, 1920, 1080, 0, 0, 100, 100, 0, 0).visible);
}

int main() {
    parses_media_and_clips_sorted_by_track();
    rejects_bad_input_and_keeps_old_timeline();
    ignores_unknown_records_and_keys();
    clamps_out_of_range_values();
    clip_is_active_from_start_to_end_exclusive();
    source_time_follows_in_point_and_speed();
    fractional_frame_rate_is_exact();
    full_frame_quad_covers_the_whole_screen();
    picture_is_fitted_inside_the_composition();
    position_moves_right_and_down();
    scale_shrinks_around_the_centre();
    rotation_is_clockwise_on_screen();
    rotation_keeps_pixel_proportions_in_a_wide_composition();
    margin_grows_the_quad_and_extends_uv();
    zero_scale_is_invisible();
    std::puts("timeline_test: all checks passed");
    return 0;
}
