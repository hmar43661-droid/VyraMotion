// Unit tests for the Null / parenting / 3D / camera / motion blur maths and for protocol version 3.
// Pure logic, no OpenGL. Every expected number is worked out by hand in the comments, independent of
// the code under test.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

#include "render/layer_math.h"
#include "render/quad_math.h"
#include "timeline/timeline.h"

using namespace vyra;

#define CHECK(cond)                                                                  \
    do {                                                                             \
        if (!(cond)) {                                                               \
            std::fprintf(stderr, "FAILED %s:%d  %s\n", __FILE__, __LINE__, #cond);   \
            std::exit(1);                                                            \
        }                                                                            \
    } while (0)

static bool near(double a, double b, double eps = 1e-6) { return std::fabs(a - b) <= eps; }

static RenderSetup setup1000() {  // a square 1000 x 1000 target, project the same size
    RenderSetup s;
    s.targetW = s.targetH = s.projectW = s.projectH = 1000;
    return s;
}

static Timeline parse(const std::string& text) {
    Timeline t;
    std::string err;
    if (!Timeline::parse(text, t, &err)) {
        std::fprintf(stderr, "parse error: %s\n", err.c_str());
        std::exit(1);
    }
    return t;
}

static bool parseFails(const std::string& text, const char* mustContain) {
    Timeline t;
    std::string err;
    if (Timeline::parse(text, t, &err)) return false;
    return err.find(mustContain) != std::string::npos;
}

static const char* const kMedia = "VYRA-TL 3\nM id=1 type=image w=1000 h=1000 dur=0\n";

struct Corners {
    bool front = false;
    bool ok = false;
    double p[8] = {0, 0, 0, 0, 0, 0, 0, 0};  // TL TR BL BR as x,y in target pixels
};

static Corners cornersOf(const Timeline& t, int clipId, double frame, const RenderSetup& s) {
    const Clip* c = t.findClip(clipId);
    CHECK(c != nullptr);
    const CameraView cam = cameraAt(t, frame, s);
    const LayerProjection pr = projectLayer(t, *c, t.findMedia(c->mediaId), frame, s, cam);
    Corners out;
    out.ok = pr.ok;
    if (pr.ok) out.front = projectCorners(pr.toPixels, out.p);
    return out;
}

// ------------------------------------------------------------------------------------ protocol v3

static void parses_null_camera_parent_and_flags() {
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=100 parent=2 td=1 mb=180 vis=0 z=50 rx=10 ry=-20\n"
        "C id=2 kind=null track=1 start=0 len=100\n"
        "C id=3 kind=cam track=2 start=10 len=50 zoom=2 z=-30\n");
    const Clip* pic = t.findClip(1);
    const Clip* nul = t.findClip(2);
    const Clip* cam = t.findClip(3);
    CHECK(pic && nul && cam);
    CHECK(pic->kind == LayerKind::Media && nul->kind == LayerKind::Null && cam->kind == LayerKind::Camera);
    CHECK(pic->parentId == 2 && nul->parentId == 0);
    CHECK(pic->threeD && !pic->visible && near(pic->shutterDeg, 180));
    CHECK(near(pic->props.posZ, 50) && near(pic->props.rotX, 10) && near(pic->props.rotY, -20));
    CHECK(nul->mediaId == 0 && cam->mediaId == 0);  // no picture
    CHECK(near(cam->props.zoom, 2) && near(cam->props.posZ, -30));
    CHECK(t.findClip(99) == nullptr);
}

static void old_text_still_parses_with_safe_defaults() {
    const Timeline t = parse("VYRA-TL 2\nM id=1 w=10 h=10\nC id=5 media=1 start=0 len=10\n");
    const Clip* c = t.findClip(5);
    CHECK(c && c->kind == LayerKind::Media && c->parentId == 0 && c->visible && !c->threeD);
    CHECK(near(c->shutterDeg, 0) && near(c->props.zoom, 1) && near(c->props.posZ, 0));
}

static void evaluate_skips_null_camera_and_hidden_layers() {
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10\n"
        "C id=2 kind=null track=1 start=0 len=10\n"
        "C id=3 kind=cam track=2 start=0 len=10\n"
        "C id=4 media=1 track=3 start=0 len=10 vis=0\n"
        "C id=5 media=1 track=4 start=0 len=10\n");
    std::vector<ActiveClip> a;
    t.evaluate(3, 30, 1, a);
    CHECK(a.size() == 2 && a[0].clip->id == 1 && a[1].clip->id == 5);
}

static void active_camera_is_the_topmost_one_that_covers_the_frame() {
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 kind=cam track=0 start=0 len=100\n"
        "C id=2 kind=cam track=1 start=50 len=50\n"
        "C id=3 kind=cam track=2 start=0 len=100 vis=0\n");
    CHECK(t.activeCamera(10)->id == 1);       // the upper camera has not started, the top one is hidden
    CHECK(t.activeCamera(60)->id == 2);       // now the middle one is on top
    CHECK(t.activeCamera(100) == nullptr);    // everything ended
}

static void parent_rules_are_enforced() {
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5 parent=9\n", "unknown parent"));
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5 parent=1\n", "loop"));
    CHECK(parseFails(std::string(kMedia) +
                     "C id=1 media=1 start=0 len=5 parent=2\nC id=2 kind=null start=0 len=5 parent=1\n", "loop"));
    CHECK(parseFails(std::string(kMedia) +
                     "C id=1 media=1 start=0 len=5 parent=2\nC id=2 kind=cam track=1 start=0 len=5\n", "camera"));
    // a picture layer without media is an error, a Null without media is fine
    CHECK(parseFails("VYRA-TL 3\nC id=1 media=7 start=0 len=5\n", "unknown media"));
    CHECK(parseFails("VYRA-TL 3\nC id=1 start=0 len=5\n", "media="));
    CHECK(!parseFails("VYRA-TL 3\nC id=1 kind=null start=0 len=5\n", ""));
    // chains: 8 layers are fine, 9 are too many
    std::string ok = kMedia;
    for (int i = 1; i <= 8; ++i) {
        ok += "C id=" + std::to_string(i) + " kind=null track=" + std::to_string(i) + " start=0 len=5" +
              (i < 8 ? " parent=" + std::to_string(i + 1) : std::string()) + "\n";
    }
    parse(ok);
    const std::string eighth = "C id=8 kind=null track=8 start=0 len=5\n";
    std::string tooLong = ok;
    tooLong.replace(tooLong.find(eighth), eighth.size(), "C id=8 kind=null track=8 start=0 len=5 parent=9\n");
    tooLong += "C id=9 kind=null track=9 start=0 len=5\n";
    CHECK(parseFails(tooLong, "longer"));
}

static void bad_numbers_in_new_fields_are_rejected() {
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5 mb=fast\n", "mb="));
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5 td=x\n", "td="));
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5 parent=z\n", "parent="));
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=5 mb=9000 zoom=0 rx=999999\n");
    CHECK(near(t.findClip(1)->shutterDeg, 720) && near(t.findClip(1)->props.zoom, 0.05) && near(t.findClip(1)->props.rotX, 36000));
}

// ------------------------------------------------------------------------------------ bezier

static void bezier_matches_known_values() {
    // the straight line cubic-bezier(1/3, 1/3, 2/3, 2/3) is the identity
    for (int i = 0; i <= 20; ++i) {
        const double x = i / 20.0;
        CHECK(near(cubicBezierProgress(1.0 / 3, 1.0 / 3, 2.0 / 3, 2.0 / 3, x), x, 1e-6));
    }
    CHECK(near(cubicBezierProgress(0.42, 0, 0.58, 1, 0), 0) && near(cubicBezierProgress(0.42, 0, 0.58, 1, 1), 1));
    CHECK(near(cubicBezierProgress(0.42, 0, 0.58, 1, 0.5), 0.5, 1e-6));  // symmetric
    // CSS "ease" = cubic-bezier(0.25, 0.1, 0.25, 1): the commonly quoted midpoint is 0.8024 (browsers)
    CHECK(near(cubicBezierProgress(0.25, 0.1, 0.25, 1.0, 0.5), 0.80240, 1e-4));
    // ease-in (0.42,0,1,1) is below the diagonal, ease-out (0,0,0.58,1) above it
    CHECK(cubicBezierProgress(0.42, 0, 1, 1, 0.5) < 0.5 && cubicBezierProgress(0, 0, 0.58, 1, 0.5) > 0.5);
    // overshoot: y control point above 1 gives progress above 1 before the end
    double best = 0;
    for (int i = 1; i < 100; ++i) best = std::max(best, cubicBezierProgress(0.3, 1.5, 0.7, 1.5, i / 100.0));
    CHECK(best > 1.05);
    // curves with x control points 0 or 1 (flat slopes) still solve
    CHECK(near(cubicBezierProgress(0, 0, 1, 1, 0.5), 0.5, 1e-4));
    CHECK(near(cubicBezierProgress(1, 0, 0, 1, 0.5), 0.5, 1e-4));
    // monotonic for a valid ease curve
    double prev = -1;
    for (int i = 0; i <= 200; ++i) {
        const double y = cubicBezierProgress(0.2, 0.0, 0.0, 1.0, i / 200.0);
        CHECK(y >= prev - 1e-9);
        prev = y;
    }
}

static void bezier_keyframes_parse_and_evaluate() {
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=100\n"
        "K clip=1 ch=x f=0 v=0 i=bez bz=0.42,0,0.58,1\n"
        "K clip=1 ch=x f=10 v=100 i=lin\n"
        "K clip=1 ch=y f=0 v=0 i=bez bz=0.25,0.1,0.25,1\n"
        "K clip=1 ch=y f=10 v=100\n");
    const Clip* c = t.findClip(1);
    const auto& xs = c->keys[static_cast<int>(Channel::PosX)];
    CHECK(xs[0].interp == Interp::Bezier && near(xs[0].bezier.x1, 0.42) && near(xs[0].bezier.y2, 1));
    CHECK(near(c->propsAt(5).posX, 50, 1e-4));      // symmetric curve: halfway at half time
    CHECK(near(c->propsAt(5).posY, 80.24, 0.01));   // CSS ease
    CHECK(near(c->propsAt(0).posX, 0) && near(c->propsAt(10).posX, 100));
    // bad control points are an error, values are clamped into the allowed range
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5\nK clip=1 ch=x f=0 v=1 i=bez bz=1,2,3\n", "bz="));
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5\nK clip=1 ch=x f=0 v=1 i=bez bz=a,b,c,d\n", "bz="));
    CHECK(parseFails(std::string(kMedia) + "C id=1 media=1 start=0 len=5\nK clip=1 ch=x f=0 v=1 i=bez bz=1,2,3,4,5\n", "bz="));
    const Timeline clamped = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=5\nK clip=1 ch=x f=0 v=1 i=bez bz=-3,-9,7,9\n");
    const Keyframe& k = clamped.findClip(1)->keys[static_cast<int>(Channel::PosX)][0];
    CHECK(near(k.bezier.x1, 0) && near(k.bezier.y1, -2) && near(k.bezier.x2, 1) && near(k.bezier.y2, 3));
    // a bez key without bz= uses the default ease-in-out curve
    const Timeline dflt = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=5\nK clip=1 ch=x f=0 v=0 i=bez\nK clip=1 ch=x f=4 v=8\n");
    CHECK(near(dflt.findClip(1)->propsAt(2).posX, 4, 1e-4));
}

// ------------------------------------------------------------------------------------ 2D placement

static void identity_layer_covers_the_target() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10\n");
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(c.ok && c.front);
    CHECK(near(c.p[0], 0) && near(c.p[1], 0) && near(c.p[2], 1000) && near(c.p[3], 0));
    CHECK(near(c.p[4], 0) && near(c.p[5], 1000) && near(c.p[6], 1000) && near(c.p[7], 1000));
}

// The new matrix path must put every picture exactly where the proven quad code (buildQuad) puts it.
static void matches_the_quad_code_for_many_random_poses() {
    unsigned seed = 12345;
    auto rnd = [&](double lo, double hi) {
        seed = seed * 1664525u + 1013904223u;
        return lo + (hi - lo) * ((seed >> 8) / 16777216.0);
    };
    for (int n = 0; n < 300; ++n) {
        RenderSetup s;
        s.targetW = static_cast<int>(rnd(300, 1920));
        s.targetH = static_cast<int>(rnd(300, 1080));
        s.projectW = static_cast<int>(rnd(300, 3840));
        s.projectH = static_cast<int>(rnd(300, 2160));
        const int mw = static_cast<int>(rnd(50, 4000));
        const int mh = static_cast<int>(rnd(50, 4000));
        const double x = rnd(-2000, 2000), y = rnd(-2000, 2000), sx = rnd(5, 500), sy = rnd(5, 500);
        const double rot = rnd(-720, 720), px = rnd(-0.5, 1.5), py = rnd(-0.5, 1.5);
        char line[512];
        std::snprintf(line, sizeof line,
                      "VYRA-TL 3\nM id=1 w=%d h=%d\nC id=1 media=1 start=0 len=10 x=%.4f y=%.4f sx=%.4f sy=%.4f rot=%.4f px=%.4f py=%.4f\n",
                      mw, mh, x, y, sx, sy, rot, px, py);
        const Timeline t = parse(line);
        const Clip* c = t.findClip(1);
        const double ps = s.pixelScale();
        const QuadGeometry q = buildQuad(s.targetW, s.targetH, mw, mh, c->props.posX * ps, c->props.posY * ps,
                                         c->props.scaleX, c->props.scaleY, c->props.rotation, 0.0f,
                                         c->props.pivotX, c->props.pivotY);
        const Corners got = cornersOf(t, 1, 0, s);
        CHECK(got.ok && q.visible);
        for (int i = 0; i < 4; ++i) {
            const double ex = (q.corner[i].x + 1.0) * 0.5 * s.targetW;
            const double ey = (1.0 - q.corner[i].y) * 0.5 * s.targetH;
            CHECK(near(got.p[i * 2], ex, 0.05) && near(got.p[i * 2 + 1], ey, 0.05));
        }
    }
}

// ------------------------------------------------------------------------------------ parenting

static void null_scale_zooms_its_children() {
    // Child: the full picture, centred. Null scaled to 200 % about the composition centre: the child's
    // corners double their distance from the centre (500 px -> 1000 px).
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10 parent=2\n"
        "C id=2 kind=null track=1 start=0 len=10 sx=200 sy=200\n");
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(c.ok && near(c.p[0], -500) && near(c.p[1], -500) && near(c.p[6], 1500) && near(c.p[7], 1500));
    // and without the link nothing moves
    const Timeline t2 = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10\n"
        "C id=2 kind=null track=1 start=0 len=10 sx=200 sy=200\n");
    const Corners d = cornersOf(t2, 1, 0, s);
    CHECK(near(d.p[0], 0) && near(d.p[6], 1000));
}

static void null_move_and_rotate_carry_the_child() {
    const RenderSetup s = setup1000();
    // child half size at (200, 0) from the centre; the Null turns 90 degrees clockwise about the centre
    // and then moves 50 px down: the child centre (200,0) -> (0,200) -> (0,250)
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10 parent=2 x=200 sx=50 sy=50\n"
        "C id=2 kind=null track=1 start=0 len=10 rot=90 y=50\n");
    const Corners c = cornersOf(t, 1, 0, s);
    const double cx = (c.p[0] + c.p[2] + c.p[4] + c.p[6]) / 4.0;
    const double cy = (c.p[1] + c.p[3] + c.p[5] + c.p[7]) / 4.0;
    CHECK(near(cx, 500) && near(cy, 500 + 250));
    // the child's own TL corner (-250,-250 from its centre) turned 90 deg cw becomes (+250,-250)
    CHECK(near(c.p[0], 500 + 250) && near(c.p[1], 750 - 250));
}

static void null_pivot_decides_the_zoom_target() {
    const RenderSetup s = setup1000();
    // Null pivot at the top-left corner (px=0, py=0) of the composition, scaled 200 %: the top-left stays put
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10 parent=2\n"
        "C id=2 kind=null track=1 start=0 len=10 sx=200 sy=200 px=0 py=0 x=-500 y=-500\n");
    // pivot lands at position (-500,-500) from the centre = the top-left corner of the screen
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(near(c.p[0], 0) && near(c.p[1], 0) && near(c.p[6], 2000) && near(c.p[7], 2000));
}

static void parents_chain_and_animate_together() {
    const RenderSetup s = setup1000();
    // grandparent moves 100 px right over 10 frames, parent scales 200 %, child is the picture
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=100 parent=2\n"
        "C id=2 kind=null track=1 start=0 len=100 parent=3 sx=200 sy=200\n"
        "C id=3 kind=null track=2 start=0 len=100\n"
        "K clip=3 ch=x f=0 v=0 i=lin\nK clip=3 ch=x f=10 v=100 i=lin\n");
    const Corners at0 = cornersOf(t, 1, 0, s);
    CHECK(near(at0.p[0], -500) && near(at0.p[6], 1500));
    // frame 2.5 (a fractional time, as motion blur uses): grandparent at x = 25
    const Corners mid = cornersOf(t, 1, 2.5, s);
    CHECK(near(mid.p[0], -500 + 25) && near(mid.p[6], 1500 + 25));
    // after the end of the keys the last value holds
    const Corners late = cornersOf(t, 1, 50, s);
    CHECK(near(late.p[0], -500 + 100));
}

static void a_parent_outside_its_own_time_range_still_drives_the_child() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=100 parent=2\n"
        "C id=2 kind=null track=1 start=40 len=10 x=300\n");
    CHECK(near(cornersOf(t, 1, 5, s).p[0], 300));   // before the Null starts
    CHECK(near(cornersOf(t, 1, 90, s).p[0], 300));  // after it ended
}

static void a_hidden_null_still_moves_its_children() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10 parent=2\n"
        "C id=2 kind=null track=1 start=0 len=10 x=120 vis=0\n");
    CHECK(near(cornersOf(t, 1, 0, s).p[0], 120));
}

static void parent_scale_to_zero_hides_the_child_instead_of_crashing() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=10 parent=2\n"
        "C id=2 kind=null track=1 start=0 len=10 sx=0 sy=0\n");
    CHECK(!cornersOf(t, 1, 0, s).ok);
}

// ------------------------------------------------------------------------------------ 3D

static void a_3d_layer_at_depth_zero_looks_2d() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1 x=40 sx=60 rot=20\n");
    const Timeline flat = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 x=40 sx=60 rot=20\n");
    const Corners a = cornersOf(t, 1, 0, s);
    const Corners b = cornersOf(flat, 1, 0, s);
    for (int i = 0; i < 8; ++i) CHECK(near(a.p[i], b.p[i], 1e-6));
}

static void a_flat_layer_ignores_depth_and_tilt() {
    // The 3D channels are stored on every layer, but only a layer with the 3D switch on may react to them
    // (a layer switched back to 2D must look exactly like it did before it was tilted).
    const RenderSetup s = setup1000();
    const Timeline tilted = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 x=40 sx=60 rot=20 rx=50 ry=35 z=400\n");
    const Timeline plain = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 x=40 sx=60 rot=20\n");
    const Corners a = cornersOf(tilted, 1, 0, s);
    const Corners b = cornersOf(plain, 1, 0, s);
    CHECK(a.ok && b.ok);
    for (int i = 0; i < 8; ++i) CHECK(near(a.p[i], b.p[i], 1e-6));
    // with the switch on the very same numbers do change the picture
    const Timeline on = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 x=40 sx=60 rot=20 rx=50 ry=35 z=400 td=1\n");
    const Corners c = cornersOf(on, 1, 0, s);
    CHECK(c.ok && std::fabs(c.p[0] - b.p[0]) > 1.0);
    // a flat Null does not carry depth or tilt to its children either
    const Timeline nullFlat = parse(std::string(kMedia) + "C id=1 media=1 track=0 start=0 len=10 parent=2\nC id=2 kind=null track=1 start=0 len=10 rx=60 ry=40 z=300\n");
    const Corners d = cornersOf(nullFlat, 1, 0, s);
    CHECK(near(d.p[0], 0, 1e-6) && near(d.p[6], 1000, 1e-6));
}

static void overshooting_curves_cannot_break_opacity_scale_or_lens() {
    const std::string over = "i=bez bz=0.34,1.56,0.64,1";      // goes past the end value on its way
    const std::string under = "i=bez bz=0.2,-1.5,0.8,1";       // dips below the start value first
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=20 td=1\n"
        "K clip=1 ch=opacity f=0 v=0.5 " + over + "\nK clip=1 ch=opacity f=10 v=1 i=lin\n"
        "K clip=1 ch=sx f=0 v=0 " + under + "\nK clip=1 ch=sx f=10 v=100 i=lin\n"
        "K clip=1 ch=sy f=0 v=0 " + under + "\nK clip=1 ch=sy f=10 v=100 i=lin\n"
        "K clip=1 ch=x f=0 v=0 " + over + "\nK clip=1 ch=x f=10 v=100 i=lin\n"
        "C id=2 kind=cam track=1 start=0 len=20\n"
        "K clip=2 ch=zoom f=0 v=40 " + over + "\nK clip=2 ch=zoom f=10 v=50 i=lin\n");
    const Clip* c = t.findClip(1);
    const Clip* cam = t.findClip(2);
    double maxOpacity = 0.0, minScale = 1e9, maxX = 0.0, maxZoom = 0.0;
    for (int f = 0; f <= 10; ++f) {
        const ClipProps p = c->propsAt(f);
        maxOpacity = std::max(maxOpacity, static_cast<double>(p.opacity));
        minScale = std::min(minScale, static_cast<double>(p.scaleX));
        maxX = std::max(maxX, static_cast<double>(p.posX));
        maxZoom = std::max(maxZoom, static_cast<double>(cam->propsAt(f).zoom));
        CHECK(p.opacity <= 1.0f && p.opacity >= 0.0f);
        CHECK(p.scaleX >= 0.0f && p.scaleY >= 0.0f);
    }
    CHECK(near(maxOpacity, 1.0, 1e-6));    // the curve did reach (and was held at) the limit
    CHECK(near(minScale, 0.0, 1e-6));
    CHECK(maxX > 101.0);                   // positions are allowed to overshoot, that is the whole point of the curve
    CHECK(near(maxZoom, 50.0, 1e-6));
    // the lens: the focal length never leaves 0.05x .. 50x of the default
    const RenderSetup s = setup1000();
    const double f0 = s.defaultFocal();
    for (int f = 0; f <= 10; ++f) {
        const double focal = cameraAt(t, f, s).focal;
        CHECK(focal <= f0 * 50.0 + 1e-6 && focal >= f0 * 0.05 - 1e-6);
    }
    // and the other way round: a lens shrinking towards its minimum
    const Timeline low = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=20 td=1\nC id=2 kind=cam track=1 start=0 len=20\n"
        "K clip=2 ch=zoom f=0 v=0.1 " + over + "\nK clip=2 ch=zoom f=10 v=0.05 i=lin\n");
    double minZoom = 1e9;
    for (int f = 0; f <= 10; ++f) minZoom = std::min(minZoom, static_cast<double>(low.findClip(2)->propsAt(f).zoom));
    CHECK(minZoom >= 0.05f - 1e-9);
}

static void depth_shrinks_the_picture_like_a_real_lens() {
    const RenderSetup s = setup1000();
    const double f = s.defaultFocal();
    // Pushed back by one focal length: the camera is 2f away instead of f, so the picture is half size.
    char line[200];
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 td=1 z=%.4f\n", f);
    const Timeline t = parse(std::string(kMedia) + line);
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(near(c.p[0], 250, 1e-4) && near(c.p[6], 750, 1e-4));
    // pulled toward the viewer by half a focal length: distance f/2 -> twice as big
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 td=1 z=%.4f\n", -f / 2);
    const Corners d = cornersOf(parse(std::string(kMedia) + line), 1, 0, s);
    CHECK(near(d.p[0], -500, 1e-4) && near(d.p[6], 1500, 1e-4));
    // a 2D layer ignores depth completely
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 z=%.4f rx=40 ry=40\n", f);
    const Corners e = cornersOf(parse(std::string(kMedia) + line), 1, 0, s);
    CHECK(near(e.p[0], 0) && near(e.p[6], 1000));
}

static void tilt_x_sends_the_top_edge_away() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1 rx=40\n");
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(c.ok && c.front);
    const double topWidth = c.p[2] - c.p[0];
    const double bottomWidth = c.p[6] - c.p[4];
    CHECK(topWidth < bottomWidth - 1.0);  // far edge looks narrower
    CHECK(near(c.p[0] + c.p[2], 1000, 1e-6) && near(c.p[4] + c.p[6], 1000, 1e-6));  // still centred left-right
}

static void turn_y_sends_the_right_edge_away() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1 ry=40\n");
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(c.ok && c.front);
    const double leftHeight = c.p[5] - c.p[1];
    const double rightHeight = c.p[7] - c.p[3];
    CHECK(rightHeight < leftHeight - 1.0);
}

static void ninety_degrees_edge_on_is_not_drawn() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1 ry=90\n");
    CHECK(!cornersOf(t, 1, 0, s).ok);
}

static void a_layer_behind_the_camera_is_not_drawn() {
    const RenderSetup s = setup1000();
    const double f = s.defaultFocal();
    char line[200];
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 td=1 z=%.4f\n", -2.0 * f);
    CHECK(!cornersOf(parse(std::string(kMedia) + line), 1, 0, s).ok);
    // half in front, half behind: drawn, but the corners report it
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 td=1 z=%.4f rx=80\n", -0.9 * f);
    const Corners c = cornersOf(parse(std::string(kMedia) + line), 1, 0, s);
    CHECK(c.ok && !c.front);
}

// ------------------------------------------------------------------------------------ the Null marker

static Corners guideOf(const Timeline& t, int clipId, double frame, const RenderSetup& s, double size) {
    const Clip* c = t.findClip(clipId);
    CHECK(c != nullptr);
    const CameraView cam = c->threeD ? cameraAt(t, frame, s) : defaultCamera(s);
    const LayerProjection pr = projectGuide(t, *c, frame, s, cam, size);
    Corners out;
    out.ok = pr.ok;
    if (pr.ok) out.front = projectCorners(pr.toPixels, out.p);
    return out;
}

static void the_null_marker_sits_on_the_nulls_position() {
    const RenderSetup s = setup1000();
    // 1000 x 1000 target, a 100 px marker: centred on (500 + 100, 500 - 50) = (600, 450)
    Corners c = guideOf(parse(std::string(kMedia) + "C id=2 kind=null track=1 start=0 len=10 x=100 y=-50\n"), 2, 0, s, 100);
    CHECK(c.ok && c.front);
    CHECK(near(c.p[0], 550) && near(c.p[1], 400));  // TL
    CHECK(near(c.p[2], 650) && near(c.p[3], 400));  // TR
    CHECK(near(c.p[4], 550) && near(c.p[5], 500));  // BL
    CHECK(near(c.p[6], 650) && near(c.p[7], 500));  // BR
}

static void the_null_marker_grows_with_the_nulls_scale() {
    const RenderSetup s = setup1000();
    // scale 200 %: a 200 px marker around the same centre (600, 450)
    const Corners c = guideOf(parse(std::string(kMedia) + "C id=2 kind=null track=1 start=0 len=10 x=100 y=-50 sx=200 sy=200\n"), 2, 0, s, 100);
    CHECK(near(c.p[0], 500) && near(c.p[1], 350));
    CHECK(near(c.p[6], 700) && near(c.p[7], 550));
}

static void the_null_marker_turns_with_the_null_and_stays_on_the_position_whatever_the_pivot() {
    const RenderSetup s = setup1000();
    // pivot in the top-left corner and a quarter turn clockwise: the marker still sits on (600, 450);
    // the point (x, y) of the marker goes to (-y, x), so the top-left corner (-50,-50) lands on (650, 400)
    const Corners c = guideOf(parse(std::string(kMedia) + "C id=2 kind=null track=1 start=0 len=10 x=100 y=-50 rot=90 px=0 py=0\n"), 2, 0, s, 100);
    CHECK(c.ok);
    CHECK(near(c.p[0], 650) && near(c.p[1], 400));  // TL
    CHECK(near(c.p[2], 650) && near(c.p[3], 500));  // TR
    CHECK(near(c.p[4], 550) && near(c.p[5], 400));  // BL
    CHECK(near(c.p[6], 550) && near(c.p[7], 500));  // BR
}

static void the_null_marker_follows_the_parent_of_the_null() {
    const RenderSetup s = setup1000();
    // the Null follows a second Null that is 200 px to the right: the marker moves with it
    const Corners c = guideOf(parse(std::string(kMedia) +
        "C id=2 kind=null track=1 start=0 len=10 x=100 y=-50 parent=3\nC id=3 kind=null track=2 start=0 len=10 x=200\n"), 2, 0, s, 100);
    CHECK(near(c.p[0], 750) && near(c.p[1], 400));
    CHECK(near(c.p[6], 850) && near(c.p[7], 500));
}

static void the_null_marker_is_seen_by_the_camera_when_the_null_is_3d() {
    const RenderSetup s = setup1000();
    const double f = s.defaultFocal();
    char line[300];
    // dolly forward by f/2: everything at z = 0 looks twice as big, the marker too (200 px around the centre)
    std::snprintf(line, sizeof line,
                  "C id=2 kind=null track=1 start=0 len=10 td=1\nC id=3 kind=cam track=2 start=0 len=10 z=%.4f\n", f / 2);
    const Corners c = guideOf(parse(std::string(kMedia) + line), 2, 0, s, 100);
    CHECK(c.ok && c.front);
    CHECK(near(c.p[0], 400, 1e-4) && near(c.p[1], 400, 1e-4));
    CHECK(near(c.p[6], 600, 1e-4) && near(c.p[7], 600, 1e-4));
    // a flat (2D) Null ignores the camera
    const Corners flat = guideOf(parse(std::string(kMedia) +
        "C id=2 kind=null track=1 start=0 len=10\nC id=3 kind=cam track=2 start=0 len=10 z=300\n"), 2, 0, s, 100);
    CHECK(near(flat.p[0], 450) && near(flat.p[6], 550));
}

static void the_null_marker_refuses_nonsense() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10\nC id=2 kind=null track=1 start=0 len=10\n");
    CHECK(!guideOf(t, 1, 0, s, 100).ok);   // a picture layer has no marker (no media is given to the guide)
    CHECK(!guideOf(t, 2, 0, s, 0).ok);     // no size
    CHECK(!guideOf(t, 2, 0, s, -5).ok);
    // squeezed to nothing: not drawn, no crash
    const Timeline flat = parse(std::string(kMedia) + "C id=2 kind=null track=1 start=0 len=10 sx=0 sy=0\n");
    CHECK(!guideOf(flat, 2, 0, s, 100).ok);
}

// ------------------------------------------------------------------------------------ camera

static void default_camera_does_not_change_anything() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=10 td=1 x=30 y=-20 sx=70 rot=11\n"
        "C id=2 kind=cam track=1 start=0 len=10\n");
    const Timeline none = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1 x=30 y=-20 sx=70 rot=11\n");
    const Corners a = cornersOf(t, 1, 0, s);
    const Corners b = cornersOf(none, 1, 0, s);
    for (int i = 0; i < 8; ++i) CHECK(near(a.p[i], b.p[i], 1e-6));
}

static void camera_dolly_zoom_and_pan() {
    const RenderSetup s = setup1000();
    const double f = s.defaultFocal();
    char line[300];
    // dolly forward by f/2: distance f/2, the layer at z = 0 is twice as big
    std::snprintf(line, sizeof line, "C id=1 media=1 start=0 len=10 td=1\nC id=2 kind=cam track=1 start=0 len=10 z=%.4f\n", f / 2);
    Corners c = cornersOf(parse(std::string(kMedia) + line), 1, 0, s);
    CHECK(near(c.p[0], -500, 1e-4) && near(c.p[6], 1500, 1e-4));
    // zoom lens x2 does the same without moving
    c = cornersOf(parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1\nC id=2 kind=cam track=1 start=0 len=10 zoom=2\n"), 1, 0, s);
    CHECK(near(c.p[0], -500, 1e-4) && near(c.p[6], 1500, 1e-4));
    // pan: the camera looks 100 px to the right, so the scene slides 100 px to the left
    c = cornersOf(parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10 td=1\nC id=2 kind=cam track=1 start=0 len=10 x=100\n"), 1, 0, s);
    CHECK(near(c.p[0], -100, 1e-6) && near(c.p[6], 900, 1e-6));
    // a 2D layer does not react to the camera at all
    c = cornersOf(parse(std::string(kMedia) + "C id=1 media=1 start=0 len=10\nC id=2 kind=cam track=1 start=0 len=10 x=100 z=300 zoom=3\n"), 1, 0, s);
    CHECK(near(c.p[0], 0) && near(c.p[6], 1000));
}

static void camera_orbit_keeps_the_target_in_the_middle() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=10 td=1\nC id=2 kind=cam track=1 start=0 len=10 ry=35 rx=-15 rot=7\n");
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(c.ok && c.front);
    // the centre of the picture is at the target, which stays at the middle of the screen
    // (a quad's centre is not the average of its projected corners, so intersect the diagonals instead)
    const double x1 = c.p[0], y1 = c.p[1], x2 = c.p[6], y2 = c.p[7];   // TL - BR
    const double x3 = c.p[2], y3 = c.p[3], x4 = c.p[4], y4 = c.p[5];   // TR - BL
    const double d = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4);
    const double ix = ((x1 * y2 - y1 * x2) * (x3 - x4) - (x1 - x2) * (x3 * y4 - y3 * x4)) / d;
    const double iy = ((x1 * y2 - y1 * x2) * (y3 - y4) - (y1 - y2) * (x3 * y4 - y3 * x4)) / d;
    CHECK(near(ix, 500, 1e-6) && near(iy, 500, 1e-6));
}

static void camera_rotation_around_the_view_axis_rolls_the_picture() {
    const RenderSetup s = setup1000();
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=10 td=1\nC id=2 kind=cam track=1 start=0 len=10 rot=90\n");
    // a camera rolled 90 degrees clockwise makes the world turn 90 degrees counter-clockwise: TL -> BL position
    const Corners c = cornersOf(t, 1, 0, s);
    CHECK(near(c.p[0], 0, 1e-6) && near(c.p[1], 1000, 1e-6));
}

// Combined rotations: the ORDER matters, so the numbers below were computed outside this code (a separate
// script with plain formulas) for a 640 x 360 target and a 100 x 100 picture (fitted to 360 x 360).
//   layer:  world = T(pos) . Rz(rot) . Ry(ry) . Rx(rx) . (point - pivot)      (Z turns last, like After Effects)
//   camera: world = T(pan) . Ry(turn) . Rx(tilt) . Rz(roll) . T(0,0,-distance), the view is its inverse
static void combined_rotations_follow_the_documented_order() {
    RenderSetup s;
    s.targetW = s.projectW = 640;
    s.targetH = s.projectH = 360;
    const Timeline t = parse("VYRA-TL 3\nM id=1 type=image w=100 h=100\n"
                             "C id=1 media=1 start=0 len=10 td=1 x=40 y=-30 z=120 rx=35 ry=-20 rot=70\n");
    const Clip* c = t.findClip(1);
    CHECK(c != nullptr);
    const Mat4 m = layerLocalMatrix(*c, c->props, t.findMedia(1), s);
    struct Golden { double in[3]; double out[3]; };
    const Golden layer[] = {
        {{180, -180, 0}, {248.4833, 111.6959, 155.4538}},
        {{-180, 180, 0}, {-168.4833, -171.6959, 84.5462}},
        {{100, 0, 0}, {72.1394, 58.3022, 85.7980}},
        {{0, -90, 0}, {115.3162, -38.6240, 168.5087}},
    };
    for (const Golden& g : layer) {
        double r[3];
        transformPoint(m, g.in[0], g.in[1], g.in[2], r);
        CHECK(near(r[0], g.out[0], 2e-3) && near(r[1], g.out[1], 2e-3) && near(r[2], g.out[2], 2e-3));
    }

    const Timeline tc = parse("VYRA-TL 3\nM id=1 type=image w=100 h=100\n"
                              "C id=1 media=1 start=0 len=10 td=1\n"
                              "C id=2 kind=cam track=1 start=0 len=10 x=60 y=-20 z=150 rx=25 ry=-35 rot=40\n");
    const CameraView cam = cameraAt(tc, 0, s);
    const Golden view[] = {
        {{0, 0, 0}, {-16.6503, 56.6194, 716.1510}},
        {{100, 50, 30}, {39.7898, 23.2145, 811.5378}},
        {{-200, 120, -60}, {-1.3666, 276.1691, 618.3536}},
    };
    for (const Golden& g : view) {
        double r[3];
        transformPoint(cam.view, g.in[0], g.in[1], g.in[2], r);
        CHECK(near(r[0], g.out[0], 2e-3) && near(r[1], g.out[1], 2e-3) && near(r[2], g.out[2], 2e-3));
    }
}

static void camera_follows_its_parent_null() {
    const RenderSetup s = setup1000();
    const Timeline withNull = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=10 td=1\n"
        "C id=2 kind=cam track=1 start=0 len=10 parent=3\n"
        "C id=3 kind=null track=2 start=0 len=10 x=100 y=-40\n");
    const Timeline direct = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=10 td=1\n"
        "C id=2 kind=cam track=1 start=0 len=10 x=100 y=-40\n");
    const Corners a = cornersOf(withNull, 1, 0, s);
    const Corners b = cornersOf(direct, 1, 0, s);
    for (int i = 0; i < 8; ++i) CHECK(near(a.p[i], b.p[i], 1e-6));
}

static void camera_keyframes_animate_the_view() {
    const RenderSetup s = setup1000();
    const double f = s.defaultFocal();
    char line[300];
    std::snprintf(line, sizeof line,
                  "C id=1 media=1 start=0 len=100 td=1\nC id=2 kind=cam track=1 start=0 len=100\n"
                  "K clip=2 ch=z f=0 v=0 i=lin\nK clip=2 ch=z f=10 v=%.4f i=lin\n", f / 2);
    const Timeline t = parse(std::string(kMedia) + line);
    CHECK(near(cornersOf(t, 1, 0, s).p[0], 0, 1e-6));
    CHECK(near(cornersOf(t, 1, 10, s).p[0], -500, 1e-4));
    const double mid = cornersOf(t, 1, 5, s).p[0];  // distance 0.75 f -> scale 4/3 -> -166.67
    CHECK(near(mid, 500 - 500 * (4.0 / 3.0), 1e-4));
}

// ------------------------------------------------------------------------------------ homography for the shader

static void shader_homography_maps_pixels_back_to_the_picture() {
    RenderSetup s;
    s.targetW = 1280;
    s.targetH = 720;
    s.projectW = 1920;
    s.projectH = 1080;
    const Timeline t = parse("VYRA-TL 3\nM id=1 w=1600 h=900\n"
        "C id=1 media=1 start=0 len=10 td=1 x=120 y=-60 sx=75 rot=25 rx=20 ry=-30 z=200\n"
        "C id=2 kind=cam track=1 start=0 len=10 x=50 ry=10\n");
    const Clip* c = t.findClip(1);
    const LayerProjection p = projectLayer(t, *c, t.findMedia(1), 0, s, cameraAt(t, 0, s));
    CHECK(p.ok);
    float h[9];
    CHECK(shaderHomography(p.toPixels, s, h));
    double px[8];
    CHECK(projectCorners(p.toPixels, px));
    const double scale = 0.5 * std::max(s.targetW, s.targetH);
    static const double kU[4] = {0, 1, 0, 1};
    static const double kV[4] = {0, 0, 1, 1};
    for (int i = 0; i < 4; ++i) {
        const double vx = (px[i * 2] - 0.5 * s.targetW) / scale;
        const double vy = (px[i * 2 + 1] - 0.5 * s.targetH) / scale;
        const double a = h[0] * vx + h[3] * vy + h[6];   // column-major: element (row, col) = h[col*3 + row]
        const double b = h[1] * vx + h[4] * vy + h[7];
        const double w = h[2] * vx + h[5] * vy + h[8];
        CHECK(w > 0);
        CHECK(near(a / w, kU[i], 1e-4) && near(b / w, kV[i], 1e-4));
    }
}

// ------------------------------------------------------------------------------------ motion blur

static void blur_sample_counts_follow_the_travel() {
    CHECK(blurSampleCount(0.0, 32) == 1);
    CHECK(blurSampleCount(0.29, 32) == 1);
    CHECK(blurSampleCount(0.31, 32) == 2);
    CHECK(blurSampleCount(10.0, 32) == 8);
    CHECK(blurSampleCount(1000.0, 32) == 32);
    CHECK(blurSampleCount(1000.0, 12) == 12);
    CHECK(blurSampleCount(1000.0, 1) == 1);  // quality cap 1 = blur off
    CHECK(blurSampleCount(1e9, 32) == 32);
}

static void blur_sample_times_are_a_centred_box_filter() {
    CHECK(near(blurSampleTime(10, 0, 1, 180), 10));
    // 180 degrees = half a frame; 4 samples sit at -3/16, -1/16, +1/16, +3/16 of a frame... of the full window 0.5
    CHECK(near(blurSampleTime(10, 0, 4, 180), 10 - 0.5 * 0.375));
    CHECK(near(blurSampleTime(10, 3, 4, 180), 10 + 0.5 * 0.375));
    double sum = 0;
    for (int k = 0; k < 16; ++k) sum += blurSampleTime(20, k, 16, 360);
    CHECK(near(sum / 16.0, 20, 1e-9));  // centred on the frame
    for (int k = 0; k < 16; ++k) {
        const double t = blurSampleTime(20, k, 16, 360);
        CHECK(t > 19.5 && t < 20.5);
    }
}

static void blur_travel_measures_real_movement() {
    const RenderSetup s = setup1000();
    // moves 100 px per frame; a 180 degree shutter covers half a frame = 50 px of travel
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=100 mb=180\nK clip=1 ch=x f=0 v=0 i=lin\nK clip=1 ch=x f=10 v=1000 i=lin\n");
    const Clip* c = t.findClip(1);
    CHECK(near(blurTravelPx(t, *c, t.findMedia(1), 5, s), 50.0, 1e-6));
    // standing still: no travel, so no blur
    const Timeline still = parse(std::string(kMedia) + "C id=1 media=1 start=0 len=100 mb=180\n");
    CHECK(near(blurTravelPx(still, *still.findClip(1), still.findMedia(1), 5, s), 0.0, 1e-9));
    // shutter 0 = off
    const Timeline off = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=100 mb=0\nK clip=1 ch=x f=0 v=0 i=lin\nK clip=1 ch=x f=10 v=1000 i=lin\n");
    CHECK(near(blurTravelPx(off, *off.findClip(1), off.findMedia(1), 5, s), 0.0, 1e-9));
    // a bigger shutter angle gives more travel (360 = a whole frame = 100 px)
    const Timeline full = parse(std::string(kMedia) +
        "C id=1 media=1 start=0 len=100 mb=360\nK clip=1 ch=x f=0 v=0 i=lin\nK clip=1 ch=x f=10 v=1000 i=lin\n");
    CHECK(near(blurTravelPx(full, *full.findClip(1), full.findMedia(1), 5, s), 100.0, 1e-6));
}

static void blur_sees_the_motion_of_parents_and_of_the_camera() {
    const RenderSetup s = setup1000();
    // the picture itself is still, its parent Null zooms: corners at the screen edge travel a lot
    const Timeline t = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=100 parent=2 mb=180\n"
        "C id=2 kind=null track=1 start=0 len=100\n"
        "K clip=2 ch=sx f=0 v=100 i=lin\nK clip=2 ch=sx f=10 v=300 i=lin\nK clip=2 ch=sy f=0 v=100 i=lin\nK clip=2 ch=sy f=10 v=300 i=lin\n");
    // scale changes 20 percent points per frame: a corner at distance 500*sqrt2 moves 0.2*707 = 141 px/frame; half a frame = 70.7
    const double travel = blurTravelPx(t, *t.findClip(1), t.findMedia(1), 5, s);
    CHECK(near(travel, 0.5 * 0.2 * 500.0 * std::sqrt(2.0), 0.01));
    // a moving camera blurs a still 3D layer
    const Timeline cam = parse(std::string(kMedia) +
        "C id=1 media=1 track=0 start=0 len=100 td=1 mb=180\nC id=2 kind=cam track=1 start=0 len=100\n"
        "K clip=2 ch=x f=0 v=0 i=lin\nK clip=2 ch=x f=10 v=200 i=lin\n");
    CHECK(blurTravelPx(cam, *cam.findClip(1), cam.findMedia(1), 5, s) > 5.0);
}

int main() {
    parses_null_camera_parent_and_flags();
    old_text_still_parses_with_safe_defaults();
    evaluate_skips_null_camera_and_hidden_layers();
    active_camera_is_the_topmost_one_that_covers_the_frame();
    parent_rules_are_enforced();
    bad_numbers_in_new_fields_are_rejected();
    bezier_matches_known_values();
    bezier_keyframes_parse_and_evaluate();
    identity_layer_covers_the_target();
    matches_the_quad_code_for_many_random_poses();
    null_scale_zooms_its_children();
    null_move_and_rotate_carry_the_child();
    null_pivot_decides_the_zoom_target();
    parents_chain_and_animate_together();
    a_parent_outside_its_own_time_range_still_drives_the_child();
    a_hidden_null_still_moves_its_children();
    parent_scale_to_zero_hides_the_child_instead_of_crashing();
    a_3d_layer_at_depth_zero_looks_2d();
    a_flat_layer_ignores_depth_and_tilt();
    overshooting_curves_cannot_break_opacity_scale_or_lens();
    depth_shrinks_the_picture_like_a_real_lens();
    tilt_x_sends_the_top_edge_away();
    turn_y_sends_the_right_edge_away();
    ninety_degrees_edge_on_is_not_drawn();
    a_layer_behind_the_camera_is_not_drawn();
    default_camera_does_not_change_anything();
    camera_dolly_zoom_and_pan();
    camera_orbit_keeps_the_target_in_the_middle();
    camera_rotation_around_the_view_axis_rolls_the_picture();
    combined_rotations_follow_the_documented_order();
    camera_follows_its_parent_null();
    camera_keyframes_animate_the_view();
    the_null_marker_sits_on_the_nulls_position();
    the_null_marker_grows_with_the_nulls_scale();
    the_null_marker_turns_with_the_null_and_stays_on_the_position_whatever_the_pivot();
    the_null_marker_follows_the_parent_of_the_null();
    the_null_marker_is_seen_by_the_camera_when_the_null_is_3d();
    the_null_marker_refuses_nonsense();
    shader_homography_maps_pixels_back_to_the_picture();
    blur_sample_counts_follow_the_travel();
    blur_sample_times_are_a_centred_box_filter();
    blur_travel_measures_real_movement();
    blur_sees_the_motion_of_parents_and_of_the_camera();
    std::puts("layer_math_test: all checks passed");
    return 0;
}
