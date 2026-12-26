#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace vyra {

// The editing model as the render thread sees it: which media exist and which clips are placed on
// which layers at which times. It is PURE LOGIC (no OpenGL, no Android), so it is unit-tested on
// a normal computer (native-tests/timeline_test.cpp).
//
// Kotlin owns the editable model (data/TimelineModel.kt) and sends a snapshot of it as text after
// every change. The format is one record per line, `key=value` pairs, forward compatible
// (unknown keys and unknown record letters are ignored):
//
//   VYRA-TL 3
//   M id=1 type=image w=1920 h=1080 dur=0
//   C id=7 media=1 track=0 start=0 len=90 in=0 speed=1 opacity=1 x=0 y=0 sx=100 sy=100 rot=0 px=0.5 py=0.5
//   C id=8 kind=null track=1 start=0 len=90 parent=0 vis=1
//   C id=9 kind=cam track=2 start=0 len=90 x=0 y=0 z=0 rx=0 ry=0 rot=0 zoom=1
//   K clip=7 ch=x f=0 v=-300 i=ease
//   K clip=7 ch=x f=45 v=300 i=lin
//   K clip=8 ch=sx f=0 v=100 i=bez bz=0.42,0,0.58,1
//
// M = media (dur = source length in microseconds, 0 for images)
// C = layer (start/len in timeline frames, in = source in-point in microseconds,
//            x/y = pixels from the centre (+y down), sx/sy = percent, rot = degrees clockwise,
//            px/py = pivot inside the picture, 0..1 from the top-left, 0.5/0.5 = centre)
//            Version 3 adds: kind = media (default) | null | cam; parent = id of the layer whose
//            transform this one follows (0 = none); vis = 0 hides the layer (a hidden Null still moves
//            its children); td = 1 makes the layer 3D (z, rx, ry count and the camera sees it);
//            mb = motion blur shutter angle in degrees (0 = off; 180 = the classic film look);
//            z = depth in pixels (+ = away from the viewer), rx/ry = tilt / turn in degrees,
//            zoom = camera lens multiplier (1 = default 50 mm look). A Null has no picture (no media=)
//            and is never drawn; a Camera is never drawn either and looks at the 3D layers.
// K = keyframe of one property of a clip (new in version 2; version 1 text is still accepted):
//            ch = opacity|x|y|sx|sy|rot|px|py|z|rx|ry|zoom, f = frames since the clip started (may be
//            negative after a trim), v = value in the unit of that property, i = how the value travels to
//            the NEXT keyframe: lin (straight), hold (jump), ease (smooth both ends), in, out, or
//            bez (a CSS style cubic-bezier, given as bz=x1,y1,x2,y2).
//            A property with keyframes ignores the plain value on the C line.

enum class MediaType { Image, Video };

// How many layers a parent chain may have (child, its parent, its grandparent ...).
constexpr int kMaxParentChain = 8;

struct MediaInfo {
    int id = 0;
    MediaType type = MediaType::Image;
    int width = 0;
    int height = 0;
    int64_t durationUs = 0;  // 0 for images
};

// The animatable numbers of a clip. The order is part of the Kotlin <-> C++ contract only through
// the text tokens (see channelToken), never through these integers.
enum class Channel : int {
    Opacity = 0, PosX, PosY, ScaleX, ScaleY, Rotation, PivotX, PivotY,
    PosZ, RotX, RotY, Zoom,  // 3D (version 3)
    Count
};
constexpr int kChannelCount = static_cast<int>(Channel::Count);

// How a value travels from one keyframe to the next one.
enum class Interp : uint8_t { Linear, Hold, Ease, EaseIn, EaseOut, Bezier };

// A CSS style cubic-bezier(x1, y1, x2, y2): the curve runs from (0,0) to (1,1); x is time, y is progress.
struct BezierCurve {
    float x1 = 0.42f;
    float y1 = 0.0f;
    float x2 = 0.58f;
    float y2 = 1.0f;
};

struct Keyframe {
    int64_t frame = 0;  // frames since the clip started
    float value = 0.0f;
    Interp interp = Interp::Linear;
    BezierCurve bezier;  // only used when interp == Bezier
};

const char* channelToken(Channel c);
bool channelFromToken(const std::string& token, Channel& out);
// Allowed range of a channel (values are clamped to it when parsed).
void channelRange(Channel c, double& lo, double& hi);

// 0..1 -> 0..1 shape of one segment. Linear and Hold are straight (Hold is handled by the caller).
// Bezier needs its control points: use segmentCurve() for any interpolation.
double easeCurve(Interp interp, double t);

// Progress (y) of a CSS cubic-bezier at time x, both 0..1. Solved with Newton steps and bisection as a
// fallback; the Kotlin twin (cubicBezierProgress in data/TimelineModel.kt) uses the same steps.
double cubicBezierProgress(double x1, double y1, double x2, double y2, double x);

// The shape of the segment that starts at `key` (handles every interpolation including Bezier).
double segmentCurve(const Keyframe& key, double t);

struct ClipProps {
    float opacity = 1.0f;   // 0..1
    float posX = 0.0f;      // pixels from the centre of the composition, +x to the right
    float posY = 0.0f;      // pixels from the centre, +y DOWN (screen convention)
    float scaleX = 100.0f;  // percent of "fit inside the composition"
    float scaleY = 100.0f;
    float rotation = 0.0f;  // degrees, clockwise on screen (can exceed 360 for several turns)
    float pivotX = 0.5f;    // centre of rotation and scaling, 0..1 across the picture (0.5 = centre)
    float pivotY = 0.5f;
    float posZ = 0.0f;      // depth in pixels, + = away from the viewer (3D layers and cameras)
    float rotX = 0.0f;      // degrees; + tips the top edge away from the viewer (3D layers) / camera pitch
    float rotY = 0.0f;      // degrees; + turns the right edge away from the viewer (3D layers) / camera yaw
    float zoom = 1.0f;      // camera lens multiplier (1 = the default 50 mm look)

    float& ref(Channel c);
    float get(Channel c) const;
};

// What a layer is. A Null is an invisible helper that other layers can follow (parenting); a Camera
// is an invisible viewpoint that looks at the 3D layers.
enum class LayerKind : uint8_t { Media, Null, Camera };

struct Clip {
    int id = 0;
    LayerKind kind = LayerKind::Media;
    int mediaId = 0;              // 0 for Null and Camera
    int parentId = 0;             // 0 = follows nothing
    bool visible = true;          // the eye
    bool threeD = false;          // the 3D switch
    float shutterDeg = 0.0f;      // motion blur shutter angle, 0 = off
    int track = 0;                // 0 = bottom layer, higher = in front
    int64_t startFrame = 0;       // first timeline frame the clip is visible on
    int64_t durationFrames = 1;   // number of timeline frames it covers
    int64_t srcInUs = 0;          // source position (microseconds) at the first frame
    float speed = 1.0f;           // 1 = normal; 2 = twice as fast
    ClipProps props;              // the plain values (used for every channel without keyframes)
    std::array<std::vector<Keyframe>, kChannelCount> keys;  // each sorted by frame, one key per frame

    // The values at `localFrame` (frames since the clip started, may be fractional): the plain value
    // for channels without keyframes, the interpolated value for animated ones.
    ClipProps propsAt(double localFrame) const;
};

// The interpolated value of one channel. `keys` must be sorted; empty returns `fallback`. Before the
// first key it holds the first value, after the last key the last value.
float valueAtKeys(const std::vector<Keyframe>& keys, double localFrame, float fallback);

// A clip that is visible at the evaluated time. Pointers stay valid as long as the Timeline lives.
struct ActiveClip {
    const Clip* clip = nullptr;
    const MediaInfo* media = nullptr;
    double localFrame = 0.0;   // frames since the clip started (fractional for sub-frame sampling)
    ClipProps props;           // the clip's values at this time, keyframes applied
    double srcTimeSec = 0.0;   // position inside the source media, in seconds
};

class Timeline {
public:
    // Parses `text` into `out`. On failure `out` is left untouched, false is returned and `error`
    // (if given) receives a message that names the offending line.
    static bool parse(const std::string& text, Timeline& out, std::string* error);

    size_t clipCount() const { return m_clips.size(); }
    const std::vector<Clip>& clips() const { return m_clips; }
    const MediaInfo* findMedia(int id) const;
    const Clip* findClip(int id) const;

    // The camera that is looking at `frame`: the topmost visible Camera layer that covers it, or null
    // (then the default camera is used).
    const Clip* activeCamera(double frame) const;

    // First frame after the last clip (0 when empty).
    int64_t endFrame() const;

    // Appends the DRAWABLE layers visible at `frame` to `out`, bottom layer first (pictures only: Nulls
    // and Cameras are never drawn, hidden layers are skipped). `frame` may be fractional.
    void evaluate(double frame, int fpsNum, int fpsDen, std::vector<ActiveClip>& out) const;

private:
    std::vector<Clip> m_clips;  // sorted by track, then start frame
    std::unordered_map<int, MediaInfo> m_media;
    std::unordered_map<int, size_t> m_clipIndex;  // clip id -> index in m_clips
};

}  // namespace vyra
