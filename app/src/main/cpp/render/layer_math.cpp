#include "render/layer_math.h"

#include <algorithm>
#include <cmath>

namespace vyra {

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kBehindCamera = 1e-9;  // homogeneous w at or below this = not in front of the camera

double toRadians(double degrees) { return degrees * kPi / 180.0; }

// Linear part only (no translation): out = A * (x, y, z).
void applyLinear(const Mat4& a, double x, double y, double z, double out[3]) {
    for (int r = 0; r < 3; ++r) out[r] = a.m[r * 4 + 0] * x + a.m[r * 4 + 1] * y + a.m[r * 4 + 2] * z;
}

}  // namespace

// ---------------------------------------------------------------------------------------- matrices

Mat4 identity4() {
    Mat4 r{};
    for (int i = 0; i < 4; ++i) r.m[i * 4 + i] = 1.0;
    return r;
}

Mat4 multiply(const Mat4& a, const Mat4& b) {
    Mat4 r{};
    for (int row = 0; row < 4; ++row) {
        for (int col = 0; col < 4; ++col) {
            double sum = 0.0;
            for (int k = 0; k < 4; ++k) sum += a.m[row * 4 + k] * b.m[k * 4 + col];
            r.m[row * 4 + col] = sum;
        }
    }
    return r;
}

Mat4 translation(double x, double y, double z) {
    Mat4 r = identity4();
    r.m[3] = x;
    r.m[7] = y;
    r.m[11] = z;
    return r;
}

Mat4 scaling(double x, double y, double z) {
    Mat4 r = identity4();
    r.m[0] = x;
    r.m[5] = y;
    r.m[10] = z;
    return r;
}

Mat4 rotationZ(double degrees) {
    const double c = std::cos(toRadians(degrees));
    const double s = std::sin(toRadians(degrees));
    Mat4 r = identity4();
    r.m[0] = c;
    r.m[1] = -s;
    r.m[4] = s;
    r.m[5] = c;
    return r;
}

Mat4 rotationX(double degrees) {
    const double c = std::cos(toRadians(degrees));
    const double s = std::sin(toRadians(degrees));
    Mat4 r = identity4();
    r.m[5] = c;
    r.m[6] = s;
    r.m[9] = -s;
    r.m[10] = c;
    return r;
}

Mat4 rotationY(double degrees) {
    const double c = std::cos(toRadians(degrees));
    const double s = std::sin(toRadians(degrees));
    Mat4 r = identity4();
    r.m[0] = c;
    r.m[2] = -s;
    r.m[8] = s;
    r.m[10] = c;
    return r;
}

bool invert3(const Mat3& a, Mat3& out) {
    const double* m = a.m;
    const double c00 = m[4] * m[8] - m[5] * m[7];
    const double c01 = m[5] * m[6] - m[3] * m[8];
    const double c02 = m[3] * m[7] - m[4] * m[6];
    const double det = m[0] * c00 + m[1] * c01 + m[2] * c02;
    // |det| is at most the product of the row lengths; far below that the matrix is (nearly) flat.
    double bound = 1.0;
    for (int r = 0; r < 3; ++r) {
        bound *= std::sqrt(m[r * 3] * m[r * 3] + m[r * 3 + 1] * m[r * 3 + 1] + m[r * 3 + 2] * m[r * 3 + 2]);
    }
    if (!(bound > 0.0) || !std::isfinite(det) || std::fabs(det) <= 1e-9 * bound) return false;
    const double inv = 1.0 / det;
    out.m[0] = c00 * inv;
    out.m[1] = (m[2] * m[7] - m[1] * m[8]) * inv;
    out.m[2] = (m[1] * m[5] - m[2] * m[4]) * inv;
    out.m[3] = c01 * inv;
    out.m[4] = (m[0] * m[8] - m[2] * m[6]) * inv;
    out.m[5] = (m[2] * m[3] - m[0] * m[5]) * inv;
    out.m[6] = c02 * inv;
    out.m[7] = (m[1] * m[6] - m[0] * m[7]) * inv;
    out.m[8] = (m[0] * m[4] - m[1] * m[3]) * inv;
    return true;
}

Mat3 multiply3(const Mat3& a, const Mat3& b) {
    Mat3 r{};
    for (int row = 0; row < 3; ++row) {
        for (int col = 0; col < 3; ++col) {
            double sum = 0.0;
            for (int k = 0; k < 3; ++k) sum += a.m[row * 3 + k] * b.m[k * 3 + col];
            r.m[row * 3 + col] = sum;
        }
    }
    return r;
}

bool inverseAffine(const Mat4& a, Mat4& out) {
    Mat3 lin{{a.m[0], a.m[1], a.m[2], a.m[4], a.m[5], a.m[6], a.m[8], a.m[9], a.m[10]}};
    Mat3 inv{};
    if (!invert3(lin, inv)) return false;
    out = identity4();
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) out.m[r * 4 + c] = inv.m[r * 3 + c];
    }
    const double t[3] = {a.m[3], a.m[7], a.m[11]};
    for (int r = 0; r < 3; ++r) {
        out.m[r * 4 + 3] = -(inv.m[r * 3] * t[0] + inv.m[r * 3 + 1] * t[1] + inv.m[r * 3 + 2] * t[2]);
    }
    return true;
}

void transformPoint(const Mat4& a, double x, double y, double z, double out[3]) {
    for (int r = 0; r < 3; ++r) {
        out[r] = a.m[r * 4 + 0] * x + a.m[r * 4 + 1] * y + a.m[r * 4 + 2] * z + a.m[r * 4 + 3];
    }
}

// ---------------------------------------------------------------------------------------- layers

void layerBaseSize(const Clip& clip, const MediaInfo* media, const RenderSetup& setup, double& w, double& h) {
    if (clip.kind == LayerKind::Media) {
        if (media == nullptr || media->width <= 0 || media->height <= 0 || setup.targetW <= 0 || setup.targetH <= 0) {
            w = 0.0;
            h = 0.0;
            return;
        }
        const double fit = std::min(static_cast<double>(setup.targetW) / media->width,
                                    static_cast<double>(setup.targetH) / media->height);
        w = media->width * fit;
        h = media->height * fit;
    } else {
        w = setup.targetW;
        h = setup.targetH;
    }
}

Mat4 layerLocalMatrix(const Clip& clip, const ClipProps& p, const MediaInfo* media, const RenderSetup& setup) {
    const double ps = setup.pixelScale();
    double w = 0.0;
    double h = 0.0;
    layerBaseSize(clip, media, setup, w, h);
    const double ax = (p.pivotX - 0.5) * w;
    const double ay = (p.pivotY - 0.5) * h;
    const bool threeD = clip.threeD;
    const double z = threeD ? p.posZ * ps : 0.0;
    const double rx = threeD ? p.rotX : 0.0;
    const double ry = threeD ? p.rotY : 0.0;
    const Mat4 rotation = multiply(rotationZ(p.rotation), multiply(rotationY(ry), rotationX(rx)));
    Mat4 m = translation(-ax, -ay, 0.0);
    m = multiply(scaling(p.scaleX / 100.0, p.scaleY / 100.0, 1.0), m);
    m = multiply(rotation, m);
    m = multiply(translation(p.posX * ps, p.posY * ps, z), m);
    return m;
}

namespace {

Mat4 localAt(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup) {
    const ClipProps p = clip.propsAt(frame - static_cast<double>(clip.startFrame));
    return layerLocalMatrix(clip, p, timeline.findMedia(clip.mediaId), setup);
}

}  // namespace

Mat4 parentMatrix(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup) {
    Mat4 result = identity4();
    const Clip* cursor = &clip;
    for (int depth = 0; depth < kMaxParentChain && cursor->parentId != 0; ++depth) {
        const Clip* parent = timeline.findClip(cursor->parentId);
        if (parent == nullptr || parent->kind == LayerKind::Camera) break;
        result = multiply(localAt(timeline, *parent, frame, setup), result);
        cursor = parent;
    }
    return result;
}

Mat4 layerWorldMatrix(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup) {
    return multiply(parentMatrix(timeline, clip, frame, setup), localAt(timeline, clip, frame, setup));
}

// ---------------------------------------------------------------------------------------- camera

CameraView defaultCamera(const RenderSetup& setup) {
    CameraView c;
    c.focal = setup.defaultFocal();
    c.view = translation(0.0, 0.0, c.focal);
    return c;
}

CameraView cameraAt(const Timeline& timeline, double frame, const RenderSetup& setup) {
    const Clip* cam = timeline.activeCamera(frame);
    if (cam == nullptr) return defaultCamera(setup);

    const ClipProps p = cam->propsAt(frame - static_cast<double>(cam->startFrame));
    const double ps = setup.pixelScale();
    const double f0 = setup.defaultFocal();
    const double distance = f0 - p.posZ * ps;  // dolly: positive z moves the camera toward the scene
    // Roll turns the camera about its own view axis (innermost), then pitch, then yaw about the vertical.
    const Mat4 rotation = multiply(rotationY(p.rotY), multiply(rotationX(p.rotX), rotationZ(p.rotation)));
    Mat4 local = translation(0.0, 0.0, -distance);
    local = multiply(rotation, local);
    local = multiply(translation(p.posX * ps, p.posY * ps, 0.0), local);
    const Mat4 world = multiply(parentMatrix(timeline, *cam, frame, setup), local);

    CameraView out;
    if (!inverseAffine(world, out.view)) return defaultCamera(setup);
    out.focal = f0 * std::min(50.0, std::max(0.05, static_cast<double>(p.zoom)));
    return out;
}

// ---------------------------------------------------------------------------------------- projection

namespace {

// Where a w x h rectangle of the layer's own space lands on screen; its top-left corner is at (left, top)
// in layer space (the picture of a layer is centred on the origin: left = -w/2, top = -h/2).
LayerProjection projectRect(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup,
                            const CameraView& camera, double w, double h, double left, double top) {
    LayerProjection out;
    if (w <= 0.0 || h <= 0.0) return out;

    const Mat4 world = layerWorldMatrix(timeline, clip, frame, setup);
    const Mat4 full = clip.threeD ? multiply(camera.view, world) : world;
    double u[3];
    double v[3];
    double o[3];
    applyLinear(full, w, 0.0, 0.0, u);
    applyLinear(full, 0.0, h, 0.0, v);
    transformPoint(full, left, top, 0.0, o);

    Mat3 m{};
    if (clip.threeD) {
        const double f = camera.focal;
        m.m[0] = f * u[0]; m.m[1] = f * v[0]; m.m[2] = f * o[0];
        m.m[3] = f * u[1]; m.m[4] = f * v[1]; m.m[5] = f * o[1];
        m.m[6] = u[2];     m.m[7] = v[2];     m.m[8] = o[2];
        double centre[3];
        transformPoint(full, left + 0.5 * w, top + 0.5 * h, 0.0, centre);
        out.depth = centre[2];
        // Entirely behind the camera plane: nothing to draw.
        const double corner[4] = {o[2], o[2] + u[2], o[2] + v[2], o[2] + u[2] + v[2]};
        if (*std::max_element(corner, corner + 4) <= kBehindCamera) return out;
    } else {
        m.m[0] = u[0]; m.m[1] = v[0]; m.m[2] = o[0];
        m.m[3] = u[1]; m.m[4] = v[1]; m.m[5] = o[1];
        m.m[6] = 0.0;  m.m[7] = 0.0;  m.m[8] = 1.0;
        out.depth = 0.0;
    }
    // The origin of the target is its top-left corner, the maths so far is centred.
    const double cx = 0.5 * setup.targetW;
    const double cy = 0.5 * setup.targetH;
    for (int c = 0; c < 3; ++c) {
        m.m[c] += cx * m.m[6 + c];
        m.m[3 + c] += cy * m.m[6 + c];
    }
    Mat3 probe{};
    if (!invert3(m, probe)) return out;
    out.toPixels = m;
    out.ok = true;
    return out;
}

}  // namespace

LayerProjection projectLayer(const Timeline& timeline, const Clip& clip, const MediaInfo* media,
                             double frame, const RenderSetup& setup, const CameraView& camera) {
    double w = 0.0;
    double h = 0.0;
    layerBaseSize(clip, media, setup, w, h);
    return projectRect(timeline, clip, frame, setup, camera, w, h, -0.5 * w, -0.5 * h);
}

LayerProjection projectGuide(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup,
                             const CameraView& camera, double sizePx) {
    double w = 0.0;
    double h = 0.0;
    layerBaseSize(clip, nullptr, setup, w, h);
    if (w <= 0.0 || h <= 0.0 || !(sizePx > 0.0)) return LayerProjection();
    const ClipProps p = clip.propsAt(frame - static_cast<double>(clip.startFrame));
    // The pivot point is the one point of the layer that stays where the position puts it.
    const double ax = (p.pivotX - 0.5) * w;
    const double ay = (p.pivotY - 0.5) * h;
    return projectRect(timeline, clip, frame, setup, camera, sizePx, sizePx, ax - 0.5 * sizePx, ay - 0.5 * sizePx);
}

bool projectCorners(const Mat3& t, double out[8]) {
    static const double kU[4] = {0.0, 1.0, 0.0, 1.0};
    static const double kV[4] = {0.0, 0.0, 1.0, 1.0};
    bool front = true;
    for (int i = 0; i < 4; ++i) {
        const double x = t.m[0] * kU[i] + t.m[1] * kV[i] + t.m[2];
        const double y = t.m[3] * kU[i] + t.m[4] * kV[i] + t.m[5];
        const double wgt = t.m[6] * kU[i] + t.m[7] * kV[i] + t.m[8];
        if (wgt <= kBehindCamera) {
            front = false;
            out[i * 2] = 0.0;
            out[i * 2 + 1] = 0.0;
            continue;
        }
        out[i * 2] = x / wgt;
        out[i * 2 + 1] = y / wgt;
    }
    return front;
}

bool shaderHomography(const Mat3& toPixels, const RenderSetup& setup, float out[9]) {
    const double s = 0.5 * std::max(setup.targetW, setup.targetH);
    if (!(s > 0.0)) return false;
    Mat3 d{};
    d.m[0] = 1.0 / s;
    d.m[2] = -0.5 * setup.targetW / s;
    d.m[4] = 1.0 / s;
    d.m[5] = -0.5 * setup.targetH / s;
    d.m[8] = 1.0;
    Mat3 inv{};
    if (!invert3(multiply3(d, toPixels), inv)) return false;
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) out[c * 3 + r] = static_cast<float>(inv.m[r * 3 + c]);  // column-major
    }
    return true;
}

// ---------------------------------------------------------------------------------------- motion blur

int blurSampleCount(double travelPx, int maxSamples) {
    if (maxSamples < 2 || !(travelPx >= 0.3)) return 1;
    const double wanted = std::ceil(travelPx / 1.25);
    return static_cast<int>(std::min<double>(maxSamples, std::max(2.0, wanted)));
}

double blurSampleTime(double frame, int k, int n, double shutterDegrees) {
    if (n <= 1) return frame;
    return frame + ((static_cast<double>(k) + 0.5) / n - 0.5) * shutterDegrees / 360.0;
}

double blurTravelPx(const Timeline& timeline, const Clip& clip, const MediaInfo* media, double frame,
                    const RenderSetup& setup) {
    if (!(clip.shutterDeg > 0.0f)) return 0.0;
    const double window = clip.shutterDeg / 360.0;
    constexpr int kProbes = 9;
    double previous[8] = {0, 0, 0, 0, 0, 0, 0, 0};
    double travel = 0.0;
    for (int j = 0; j < kProbes; ++j) {
        const double t = frame + (static_cast<double>(j) / (kProbes - 1) - 0.5) * window;
        const CameraView camera = clip.threeD ? cameraAt(timeline, t, setup) : defaultCamera(setup);
        const LayerProjection proj = projectLayer(timeline, clip, media, t, setup, camera);
        double now[8];
        if (!proj.ok || !projectCorners(proj.toPixels, now)) return 1e9;
        if (j > 0) {
            double longest = 0.0;
            for (int i = 0; i < 4; ++i) {
                longest = std::max(longest, std::hypot(now[i * 2] - previous[i * 2], now[i * 2 + 1] - previous[i * 2 + 1]));
            }
            travel += longest;
        }
        for (int i = 0; i < 8; ++i) previous[i] = now[i];
    }
    return travel;
}

}  // namespace vyra
