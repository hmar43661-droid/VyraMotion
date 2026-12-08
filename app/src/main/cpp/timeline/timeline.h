#pragma once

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
//   VYRA-TL 1
//   M id=1 type=image w=1920 h=1080 dur=0
//   C id=7 media=1 track=0 start=0 len=90 in=0 speed=1 opacity=1 x=0 y=0 sx=100 sy=100 rot=0
//
// M = media (dur = source length in microseconds, 0 for images)
// C = clip  (start/len in timeline frames, in = source in-point in microseconds,
//            x/y = pixels from the centre (+y down), sx/sy = percent, rot = degrees clockwise)

enum class MediaType { Image, Video };

struct MediaInfo {
    int id = 0;
    MediaType type = MediaType::Image;
    int width = 0;
    int height = 0;
    int64_t durationUs = 0;  // 0 for images
};

struct ClipProps {
    float opacity = 1.0f;   // 0..1
    float posX = 0.0f;      // pixels from the centre of the composition, +x to the right
    float posY = 0.0f;      // pixels from the centre, +y DOWN (screen convention)
    float scaleX = 100.0f;  // percent of "fit inside the composition"
    float scaleY = 100.0f;
    float rotation = 0.0f;  // degrees, clockwise on screen
};

struct Clip {
    int id = 0;
    int mediaId = 0;
    int track = 0;                // 0 = bottom layer, higher = in front
    int64_t startFrame = 0;       // first timeline frame the clip is visible on
    int64_t durationFrames = 1;   // number of timeline frames it covers
    int64_t srcInUs = 0;          // source position (microseconds) at the first frame
    float speed = 1.0f;           // 1 = normal; 2 = twice as fast
    ClipProps props;
};

// A clip that is visible at the evaluated time. Pointers stay valid as long as the Timeline lives.
struct ActiveClip {
    const Clip* clip = nullptr;
    const MediaInfo* media = nullptr;
    double localFrame = 0.0;   // frames since the clip started (fractional for sub-frame sampling)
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

    // First frame after the last clip (0 when empty).
    int64_t endFrame() const;

    // Appends the clips visible at `frame` to `out`, bottom layer first. `frame` may be fractional.
    void evaluate(double frame, int fpsNum, int fpsDen, std::vector<ActiveClip>& out) const;

private:
    std::vector<Clip> m_clips;  // sorted by track, then start frame
    std::unordered_map<int, MediaInfo> m_media;
};

}  // namespace vyra
