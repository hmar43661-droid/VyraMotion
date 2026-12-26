#include "timeline/timeline.h"

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstdlib>
#include <sstream>
#include <utility>

namespace vyra {

namespace {

using Fields = std::unordered_map<std::string, std::string>;

Fields splitFields(const std::string& line) {
    Fields fields;
    std::istringstream in(line);
    std::string token;
    in >> token;  // the record letter
    while (in >> token) {
        const size_t eq = token.find('=');
        if (eq == std::string::npos || eq == 0) continue;
        fields[token.substr(0, eq)] = token.substr(eq + 1);
    }
    return fields;
}

// strtod / strtoll on purpose: they cannot throw and let us reject trailing garbage via `end`.
// Missing means "key not present" (fine for optional fields); Bad means "present but not a number".
enum class Read { Missing, Ok, Bad };

Read readDouble(const Fields& f, const char* key, double& value) {
    auto it = f.find(key);
    if (it == f.end()) return Read::Missing;
    char* end = nullptr;
    errno = 0;
    const double v = std::strtod(it->second.c_str(), &end);
    if (end == it->second.c_str() || *end != '\0' || errno == ERANGE || !std::isfinite(v)) {
        return Read::Bad;
    }
    value = v;
    return Read::Ok;
}

Read readInt64(const Fields& f, const char* key, int64_t& value) {
    auto it = f.find(key);
    if (it == f.end()) return Read::Missing;
    char* end = nullptr;
    errno = 0;
    const long long v = std::strtoll(it->second.c_str(), &end, 10);
    if (end == it->second.c_str() || *end != '\0' || errno == ERANGE) return Read::Bad;
    value = static_cast<int64_t>(v);
    return Read::Ok;
}

std::string lineError(int lineNo, const std::string& what) {
    return "line " + std::to_string(lineNo) + ": " + what;
}

float clampf(double v, double lo, double hi) {
    return static_cast<float>(std::min(hi, std::max(lo, v)));
}

constexpr size_t kMaxKeysPerChannel = 5000;

}  // namespace

// ---------------------------------------------------------------------------------- channels + keys

const char* channelToken(Channel c) {
    switch (c) {
        case Channel::Opacity:  return "opacity";
        case Channel::PosX:     return "x";
        case Channel::PosY:     return "y";
        case Channel::ScaleX:   return "sx";
        case Channel::ScaleY:   return "sy";
        case Channel::Rotation: return "rot";
        case Channel::PivotX:   return "px";
        case Channel::PivotY:   return "py";
        case Channel::PosZ:     return "z";
        case Channel::RotX:     return "rx";
        case Channel::RotY:     return "ry";
        case Channel::Zoom:     return "zoom";
        case Channel::Count:    break;
    }
    return "";
}

bool channelFromToken(const std::string& token, Channel& out) {
    for (int i = 0; i < kChannelCount; ++i) {
        const Channel c = static_cast<Channel>(i);
        if (token == channelToken(c)) {
            out = c;
            return true;
        }
    }
    return false;
}

void channelRange(Channel c, double& lo, double& hi) {
    switch (c) {
        case Channel::Opacity:  lo = 0.0;       hi = 1.0;      break;
        case Channel::PosX:
        case Channel::PosY:     lo = -100000.0; hi = 100000.0; break;
        case Channel::ScaleX:
        case Channel::ScaleY:   lo = 0.0;       hi = 10000.0;  break;
        case Channel::Rotation: lo = -36000.0;  hi = 36000.0;  break;
        case Channel::PivotX:
        case Channel::PivotY:   lo = -10.0;     hi = 10.0;     break;
        case Channel::PosZ:     lo = -100000.0; hi = 100000.0; break;
        case Channel::RotX:
        case Channel::RotY:     lo = -36000.0;  hi = 36000.0;  break;
        case Channel::Zoom:     lo = 0.05;      hi = 50.0;     break;
        case Channel::Count:    lo = 0.0;       hi = 0.0;      break;
    }
}

double easeCurve(Interp interp, double t) {
    t = std::min(1.0, std::max(0.0, t));
    switch (interp) {
        case Interp::Ease:    return t * t * (3.0 - 2.0 * t);        // smooth at both ends
        case Interp::EaseIn:  return t * t;                           // starts slowly
        case Interp::EaseOut: return 1.0 - (1.0 - t) * (1.0 - t);   // ends slowly
        case Interp::Linear:
        case Interp::Hold:
        case Interp::Bezier:  return t;  // Bezier needs its control points: see segmentCurve()
    }
    return t;
}

double cubicBezierProgress(double x1, double y1, double x2, double y2, double x) {
    if (x <= 0.0) return 0.0;
    if (x >= 1.0) return 1.0;
    const double cx = 3.0 * x1;
    const double bx = 3.0 * (x2 - x1) - cx;
    const double ax = 1.0 - cx - bx;
    const double cy = 3.0 * y1;
    const double by = 3.0 * (y2 - y1) - cy;
    const double ay = 1.0 - cy - by;
    auto sampleX = [&](double t) { return ((ax * t + bx) * t + cx) * t; };
    auto sampleY = [&](double t) { return ((ay * t + by) * t + cy) * t; };
    auto slopeX = [&](double t) { return (3.0 * ax * t + 2.0 * bx) * t + cx; };

    // Newton's method first (fast); bisection when the slope is too flat to trust it.
    double t = x;
    bool solved = false;
    for (int i = 0; i < 8; ++i) {
        const double err = sampleX(t) - x;
        if (std::fabs(err) < 1e-7) {
            solved = true;
            break;
        }
        const double d = slopeX(t);
        if (std::fabs(d) < 1e-6) break;
        t -= err / d;
    }
    if (!solved) {
        double lo = 0.0;
        double hi = 1.0;
        t = x;
        for (int i = 0; i < 64; ++i) {
            const double err = sampleX(t);
            if (std::fabs(err - x) < 1e-7) break;
            if (x > err) lo = t; else hi = t;
            t = (hi - lo) * 0.5 + lo;
        }
    }
    return sampleY(t);
}

double segmentCurve(const Keyframe& key, double t) {
    if (key.interp == Interp::Bezier) {
        return cubicBezierProgress(key.bezier.x1, key.bezier.y1, key.bezier.x2, key.bezier.y2,
                                   std::min(1.0, std::max(0.0, t)));
    }
    return easeCurve(key.interp, t);
}

float& ClipProps::ref(Channel c) {
    switch (c) {
        case Channel::Opacity:  return opacity;
        case Channel::PosX:     return posX;
        case Channel::PosY:     return posY;
        case Channel::ScaleX:   return scaleX;
        case Channel::ScaleY:   return scaleY;
        case Channel::Rotation: return rotation;
        case Channel::PivotX:   return pivotX;
        case Channel::PivotY:   return pivotY;
        case Channel::PosZ:     return posZ;
        case Channel::RotX:     return rotX;
        case Channel::RotY:     return rotY;
        case Channel::Zoom:     return zoom;
        case Channel::Count:    break;
    }
    return opacity;  // unreachable for valid channels
}

float ClipProps::get(Channel c) const { return const_cast<ClipProps*>(this)->ref(c); }

float valueAtKeys(const std::vector<Keyframe>& keys, double localFrame, float fallback) {
    if (keys.empty()) return fallback;
    const double first = static_cast<double>(keys.front().frame);
    const double last = static_cast<double>(keys.back().frame);
    if (localFrame <= first) return keys.front().value;
    if (localFrame >= last) return keys.back().value;

    // first key strictly after localFrame; the segment is [previous, that key]
    const auto next = std::upper_bound(keys.begin(), keys.end(), localFrame,
                                       [](double f, const Keyframe& k) { return f < static_cast<double>(k.frame); });
    const Keyframe& b = *next;
    const Keyframe& a = *(next - 1);
    if (a.interp == Interp::Hold) return a.value;
    const double span = static_cast<double>(b.frame - a.frame);
    const double t = (localFrame - static_cast<double>(a.frame)) / span;
    return static_cast<float>(a.value + (b.value - a.value) * segmentCurve(a, t));
}

ClipProps Clip::propsAt(double localFrame) const {
    ClipProps p = props;
    for (int i = 0; i < kChannelCount; ++i) {
        if (keys[i].empty()) continue;
        const Channel c = static_cast<Channel>(i);
        p.ref(c) = valueAtKeys(keys[i], localFrame, props.get(c));
    }
    // A curve that overshoots (bezier y outside 0..1) must not push these past what they can mean:
    // more than 100 % opacity would burn the picture, a negative scale would mirror it, a lens
    // outside its range breaks the camera maths. Positions and angles may overshoot freely.
    p.opacity = std::min(1.0f, std::max(0.0f, p.opacity));
    p.scaleX = std::max(0.0f, p.scaleX);
    p.scaleY = std::max(0.0f, p.scaleY);
    p.zoom = std::min(50.0f, std::max(0.05f, p.zoom));
    return p;
}

// ---------------------------------------------------------------------------------- parsing

bool Timeline::parse(const std::string& text, Timeline& out, std::string* error) {
    auto fail = [&](const std::string& message) {
        if (error) *error = message;
        return false;
    };

    Timeline result;
    std::istringstream stream(text);
    std::string line;
    int lineNo = 0;
    bool sawHeader = false;

    struct PendingKey {
        int line;
        int clipId;
        Channel channel;
        Keyframe key;
    };
    std::vector<PendingKey> pendingKeys;  // K lines are resolved after every clip is known

    while (std::getline(stream, line)) {
        ++lineNo;
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty() || line[0] == '#') continue;

        if (!sawHeader) {
            if (line != "VYRA-TL 1" && line != "VYRA-TL 2" && line != "VYRA-TL 3") {
                return fail(lineError(lineNo, "expected header 'VYRA-TL 1', 'VYRA-TL 2' or 'VYRA-TL 3'"));
            }
            sawHeader = true;
            continue;
        }

        const char kind = line[0];
        if (kind == 'M') {
            const Fields f = splitFields(line);
            MediaInfo m;
            int64_t id = 0, w = 0, h = 0, dur = 0;
            if (readInt64(f, "id", id) != Read::Ok) return fail(lineError(lineNo, "media needs a numeric id="));
            if (readInt64(f, "w", w) != Read::Ok || readInt64(f, "h", h) != Read::Ok || w <= 0 || h <= 0) {
                return fail(lineError(lineNo, "media needs positive numeric w= and h="));
            }
            if (readInt64(f, "dur", dur) == Read::Bad) return fail(lineError(lineNo, "dur= is not a number"));
            m.id = static_cast<int>(id);
            m.width = static_cast<int>(w);
            m.height = static_cast<int>(h);
            m.durationUs = std::max<int64_t>(0, dur);
            const auto type = f.find("type");
            m.type = (type != f.end() && type->second == "video") ? MediaType::Video : MediaType::Image;
            if (!result.m_media.emplace(m.id, m).second) {
                return fail(lineError(lineNo, "duplicate media id " + std::to_string(m.id)));
            }
        } else if (kind == 'C') {
            const Fields f = splitFields(line);
            Clip c;
            int64_t id = 0, media = 0, track = 0, start = 0, len = 0, in = 0, parent = 0, vis = 1, td = 0;
            if (readInt64(f, "id", id) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric id="));
            const auto kindField = f.find("kind");
            if (kindField != f.end()) {
                if (kindField->second == "null") c.kind = LayerKind::Null;
                else if (kindField->second == "cam") c.kind = LayerKind::Camera;
                // "media" and anything unknown: a picture layer
            }
            if (c.kind == LayerKind::Media) {
                if (readInt64(f, "media", media) != Read::Ok) {
                    return fail(lineError(lineNo, "clip needs a numeric media="));
                }
            }
            if (readInt64(f, "parent", parent) == Read::Bad) return fail(lineError(lineNo, "parent= is not a number"));
            if (readInt64(f, "vis", vis) == Read::Bad) return fail(lineError(lineNo, "vis= is not a number"));
            if (readInt64(f, "td", td) == Read::Bad) return fail(lineError(lineNo, "td= is not a number"));
            if (readInt64(f, "start", start) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric start="));
            if (readInt64(f, "len", len) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric len="));
            if (readInt64(f, "track", track) == Read::Bad) return fail(lineError(lineNo, "track= is not a number"));
            if (readInt64(f, "in", in) == Read::Bad) return fail(lineError(lineNo, "in= is not a number"));
            if (len < 1) return fail(lineError(lineNo, "len must be at least 1"));
            if (start < 0) return fail(lineError(lineNo, "start must not be negative"));
            if (track < 0 || track > 63) return fail(lineError(lineNo, "track must be 0..63"));

            c.id = static_cast<int>(id);
            c.mediaId = c.kind == LayerKind::Media ? static_cast<int>(media) : 0;
            c.parentId = parent > 0 ? static_cast<int>(parent) : 0;
            c.visible = vis != 0;
            c.threeD = td != 0;
            c.track = static_cast<int>(track);
            c.startFrame = start;
            c.durationFrames = len;
            c.srcInUs = std::max<int64_t>(0, in);

            // Optional numbers: absent = default, present-but-malformed = error, out of range = clamped.
            struct Opt { const char* key; float* dst; double lo, hi; };
            const Opt opts[] = {
                {"speed", &c.speed, 0.05, 16.0},
                {"opacity", &c.props.opacity, 0.0, 1.0},
                {"x", &c.props.posX, -100000.0, 100000.0},
                {"y", &c.props.posY, -100000.0, 100000.0},
                {"sx", &c.props.scaleX, 0.0, 10000.0},
                {"sy", &c.props.scaleY, 0.0, 10000.0},
                {"rot", &c.props.rotation, -36000.0, 36000.0},
                {"px", &c.props.pivotX, -10.0, 10.0},
                {"py", &c.props.pivotY, -10.0, 10.0},
                {"z", &c.props.posZ, -100000.0, 100000.0},
                {"rx", &c.props.rotX, -36000.0, 36000.0},
                {"ry", &c.props.rotY, -36000.0, 36000.0},
                {"zoom", &c.props.zoom, 0.05, 50.0},
                {"mb", &c.shutterDeg, 0.0, 720.0},
            };
            for (const Opt& o : opts) {
                double v = 0.0;
                const Read r = readDouble(f, o.key, v);
                if (r == Read::Bad) {
                    return fail(lineError(lineNo, std::string(o.key) + "= is not a number"));
                }
                if (r == Read::Ok) *o.dst = clampf(v, o.lo, o.hi);
            }
            result.m_clips.push_back(c);
        } else if (kind == 'K') {
            const Fields f = splitFields(line);
            int64_t clipId = 0, frame = 0;
            double value = 0.0;
            if (readInt64(f, "clip", clipId) != Read::Ok) return fail(lineError(lineNo, "keyframe needs a numeric clip="));
            if (readInt64(f, "f", frame) != Read::Ok) return fail(lineError(lineNo, "keyframe needs a numeric f="));
            if (readDouble(f, "v", value) != Read::Ok) return fail(lineError(lineNo, "keyframe needs a numeric v="));
            const auto ch = f.find("ch");
            Channel channel = Channel::Opacity;
            if (ch == f.end()) return fail(lineError(lineNo, "keyframe needs ch="));
            if (!channelFromToken(ch->second, channel)) continue;  // a property from a newer app: ignore
            Interp interp = Interp::Linear;
            BezierCurve bezier;
            const auto it = f.find("i");
            if (it != f.end()) {
                if (it->second == "hold") interp = Interp::Hold;
                else if (it->second == "ease") interp = Interp::Ease;
                else if (it->second == "in") interp = Interp::EaseIn;
                else if (it->second == "out") interp = Interp::EaseOut;
                else if (it->second == "bez") interp = Interp::Bezier;
                // "lin" and anything unknown: straight line
            }
            if (interp == Interp::Bezier) {
                const auto bz = f.find("bz");
                if (bz != f.end()) {
                    double n[4] = {0, 0, 0, 0};
                    size_t pos = 0;
                    bool ok = true;
                    for (int i = 0; i < 4 && ok; ++i) {
                        const size_t comma = bz->second.find(',', pos);
                        const std::string part = bz->second.substr(
                            pos, comma == std::string::npos ? std::string::npos : comma - pos);
                        char* end = nullptr;
                        errno = 0;
                        const double v = std::strtod(part.c_str(), &end);
                        ok = !part.empty() && end != part.c_str() && *end == '\0' && errno != ERANGE && std::isfinite(v);
                        if (ok) n[i] = v;
                        if (i < 3) {
                            ok = ok && comma != std::string::npos;
                            pos = comma == std::string::npos ? 0 : comma + 1;
                        } else {
                            ok = ok && comma == std::string::npos;  // exactly four numbers
                        }
                    }
                    if (!ok) return fail(lineError(lineNo, "bz= needs four numbers: x1,y1,x2,y2"));
                    bezier.x1 = clampf(n[0], 0.0, 1.0);
                    bezier.y1 = clampf(n[1], -2.0, 3.0);
                    bezier.x2 = clampf(n[2], 0.0, 1.0);
                    bezier.y2 = clampf(n[3], -2.0, 3.0);
                }
            }
            double lo = 0.0, hi = 0.0;
            channelRange(channel, lo, hi);
            Keyframe k;
            k.frame = frame;
            k.value = clampf(value, lo, hi);
            k.interp = interp;
            k.bezier = bezier;
            pendingKeys.push_back({lineNo, static_cast<int>(clipId), channel, k});
        }
        // any other record letter: ignored on purpose (newer Kotlin, older engine)
    }

    if (!sawHeader) return fail("empty timeline text");

    // Every picture layer must point at a known media item, and clip ids must be unique.
    std::unordered_map<int, size_t> byId;
    for (size_t i = 0; i < result.m_clips.size(); ++i) {
        const Clip& c = result.m_clips[i];
        if (c.kind == LayerKind::Media && result.m_media.find(c.mediaId) == result.m_media.end()) {
            return fail("clip " + std::to_string(c.id) + " uses unknown media " +
                        std::to_string(c.mediaId));
        }
        if (!byId.emplace(c.id, i).second) {
            return fail("duplicate clip id " + std::to_string(c.id));
        }
    }

    // Parenting: the parent must exist, must not be a camera, and the chain must end (no loops) within
    // kMaxParentChain layers. A rejected timeline leaves the old one in place, so a bug on the Kotlin
    // side shows up as an error message instead of an endless loop on the render thread.
    for (const Clip& c : result.m_clips) {
        if (c.parentId == 0) continue;
        int length = 1;
        const Clip* cursor = &c;
        while (cursor->parentId != 0) {
            const auto it = byId.find(cursor->parentId);
            if (it == byId.end()) {
                return fail("clip " + std::to_string(cursor->id) + " follows unknown parent " +
                            std::to_string(cursor->parentId));
            }
            const Clip* parent = &result.m_clips[it->second];
            if (parent->kind == LayerKind::Camera) {
                return fail("clip " + std::to_string(cursor->id) + " cannot follow a camera");
            }
            if (parent->id == c.id) {
                return fail("parent loop through clip " + std::to_string(c.id));
            }
            cursor = parent;
            if (++length > kMaxParentChain) {
                return fail("parent chain of clip " + std::to_string(c.id) + " is longer than " +
                            std::to_string(kMaxParentChain));
            }
        }
    }

    // Attach the keyframes to their clips: sorted by frame, one key per frame (the later line wins).
    for (const PendingKey& pk : pendingKeys) {
        Clip* target = nullptr;
        for (Clip& c : result.m_clips) {
            if (c.id == pk.clipId) {
                target = &c;
                break;
            }
        }
        if (target == nullptr) {
            return fail(lineError(pk.line, "keyframe refers to unknown clip " + std::to_string(pk.clipId)));
        }
        std::vector<Keyframe>& list = target->keys[static_cast<int>(pk.channel)];
        if (list.size() >= kMaxKeysPerChannel) {
            return fail(lineError(pk.line, "too many keyframes on one property"));
        }
        list.push_back(pk.key);
    }
    for (Clip& c : result.m_clips) {
        for (auto& list : c.keys) {
            std::stable_sort(list.begin(), list.end(),
                             [](const Keyframe& a, const Keyframe& b) { return a.frame < b.frame; });
            std::vector<Keyframe> unique;
            for (const Keyframe& k : list) {
                if (!unique.empty() && unique.back().frame == k.frame) {
                    unique.back() = k;
                } else {
                    unique.push_back(k);
                }
            }
            list.swap(unique);
        }
    }

    std::stable_sort(result.m_clips.begin(), result.m_clips.end(), [](const Clip& a, const Clip& b) {
        if (a.track != b.track) return a.track < b.track;
        return a.startFrame < b.startFrame;
    });
    for (size_t i = 0; i < result.m_clips.size(); ++i) result.m_clipIndex[result.m_clips[i].id] = i;

    out = std::move(result);
    return true;
}

const MediaInfo* Timeline::findMedia(int id) const {
    const auto it = m_media.find(id);
    return it == m_media.end() ? nullptr : &it->second;
}

const Clip* Timeline::findClip(int id) const {
    const auto it = m_clipIndex.find(id);
    return it == m_clipIndex.end() ? nullptr : &m_clips[it->second];
}

const Clip* Timeline::activeCamera(double frame) const {
    for (auto it = m_clips.rbegin(); it != m_clips.rend(); ++it) {  // topmost layer first
        const Clip& c = *it;
        if (c.kind != LayerKind::Camera || !c.visible) continue;
        const double start = static_cast<double>(c.startFrame);
        if (frame >= start && frame < start + static_cast<double>(c.durationFrames)) return &c;
    }
    return nullptr;
}

int64_t Timeline::endFrame() const {
    int64_t end = 0;
    for (const Clip& c : m_clips) end = std::max(end, c.startFrame + c.durationFrames);
    return end;
}

void Timeline::evaluate(double frame, int fpsNum, int fpsDen, std::vector<ActiveClip>& out) const {
    const double secondsPerFrame = fpsNum > 0 ? static_cast<double>(fpsDen) / fpsNum : 0.0;
    for (const Clip& c : m_clips) {
        if (c.kind != LayerKind::Media || !c.visible) continue;  // Nulls and Cameras are never drawn
        const double start = static_cast<double>(c.startFrame);
        if (frame < start || frame >= start + static_cast<double>(c.durationFrames)) continue;
        ActiveClip a;
        a.clip = &c;
        a.media = findMedia(c.mediaId);
        a.localFrame = frame - start;
        a.props = c.propsAt(a.localFrame);
        a.srcTimeSec = static_cast<double>(c.srcInUs) / 1e6 +
                       a.localFrame * secondsPerFrame * static_cast<double>(c.speed);
        out.push_back(a);
    }
}

}  // namespace vyra
