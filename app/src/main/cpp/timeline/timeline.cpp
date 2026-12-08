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

}  // namespace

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

    while (std::getline(stream, line)) {
        ++lineNo;
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty() || line[0] == '#') continue;

        if (!sawHeader) {
            if (line.rfind("VYRA-TL 1", 0) != 0) {
                return fail(lineError(lineNo, "expected header 'VYRA-TL 1'"));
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
            int64_t id = 0, media = 0, track = 0, start = 0, len = 0, in = 0;
            if (readInt64(f, "id", id) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric id="));
            if (readInt64(f, "media", media) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric media="));
            if (readInt64(f, "start", start) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric start="));
            if (readInt64(f, "len", len) != Read::Ok) return fail(lineError(lineNo, "clip needs a numeric len="));
            if (readInt64(f, "track", track) == Read::Bad) return fail(lineError(lineNo, "track= is not a number"));
            if (readInt64(f, "in", in) == Read::Bad) return fail(lineError(lineNo, "in= is not a number"));
            if (len < 1) return fail(lineError(lineNo, "len must be at least 1"));
            if (start < 0) return fail(lineError(lineNo, "start must not be negative"));
            if (track < 0 || track > 63) return fail(lineError(lineNo, "track must be 0..63"));

            c.id = static_cast<int>(id);
            c.mediaId = static_cast<int>(media);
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
        }
        // any other record letter: ignored on purpose (newer Kotlin, older engine)
    }

    if (!sawHeader) return fail("empty timeline text");

    // Every clip must point at a known media item, and clip ids must be unique.
    std::unordered_map<int, bool> seen;
    for (const Clip& c : result.m_clips) {
        if (result.m_media.find(c.mediaId) == result.m_media.end()) {
            return fail("clip " + std::to_string(c.id) + " uses unknown media " +
                        std::to_string(c.mediaId));
        }
        if (!seen.emplace(c.id, true).second) {
            return fail("duplicate clip id " + std::to_string(c.id));
        }
    }

    std::stable_sort(result.m_clips.begin(), result.m_clips.end(), [](const Clip& a, const Clip& b) {
        if (a.track != b.track) return a.track < b.track;
        return a.startFrame < b.startFrame;
    });

    out = std::move(result);
    return true;
}

const MediaInfo* Timeline::findMedia(int id) const {
    const auto it = m_media.find(id);
    return it == m_media.end() ? nullptr : &it->second;
}

int64_t Timeline::endFrame() const {
    int64_t end = 0;
    for (const Clip& c : m_clips) end = std::max(end, c.startFrame + c.durationFrames);
    return end;
}

void Timeline::evaluate(double frame, int fpsNum, int fpsDen, std::vector<ActiveClip>& out) const {
    const double secondsPerFrame = fpsNum > 0 ? static_cast<double>(fpsDen) / fpsNum : 0.0;
    for (const Clip& c : m_clips) {
        const double start = static_cast<double>(c.startFrame);
        if (frame < start || frame >= start + static_cast<double>(c.durationFrames)) continue;
        ActiveClip a;
        a.clip = &c;
        a.media = findMedia(c.mediaId);
        a.localFrame = frame - start;
        a.srcTimeSec = static_cast<double>(c.srcInUs) / 1e6 +
                       a.localFrame * secondsPerFrame * static_cast<double>(c.speed);
        out.push_back(a);
    }
}

}  // namespace vyra
