#pragma once

#include "timeline/timeline.h"

namespace vyra {

// The maths behind Null layers (parenting), 3D layers, the camera and motion blur. PURE LOGIC (no
// OpenGL, no Android): it is unit-tested on a normal computer (native-tests/layer_math_test.cpp) and the
// compositor only turns its results into pixels.
//
// Coordinates ("world" space), the same as the rest of the engine:
//   origin = centre of the composition, +x right, +y DOWN, +z AWAY from the viewer, units = pixels of
//   the render target. A picture layer lies in the plane z = 0 until it is made 3D.
//
// Every layer has a LOCAL matrix  T(position) * R * S * T(-pivot)  that maps the layer's own picture
// (fitted into the composition, centred) into world space. A layer that follows a parent (Null or any
// layer) is placed by  parentMatrix * localMatrix  (that is what "parenting" means), and the chain can
// be several layers long. Rotations are applied X first, then Y, then Z (like After Effects):
//   rot  (Z) positive = clockwise on screen
//   rx   (X) positive = the top edge tips AWAY from the viewer
//   ry   (Y) positive = the right edge turns AWAY from the viewer
// A layer that is NOT 3D ignores z, rx and ry, so switching 3D off never leaves a hidden skew behind.
//
// The camera is an orbit camera: it looks at the target point (x, y, 0), sits "distance" away on the
// view axis and can be moved along it (z = dolly), orbited (rx pitch, ry yaw, rot roll) and zoomed
// (zoom multiplies the focal length). With all values at their defaults it changes nothing, so a 3D
// layer at z = 0 looks exactly like a 2D layer.

struct Mat4 {
    double m[16];  // row-major, column vectors: p' = M * p
};

struct Mat3 {
    double m[9];  // row-major
};

Mat4 identity4();
Mat4 multiply(const Mat4& a, const Mat4& b);  // a * b (b is applied first)
Mat4 translation(double x, double y, double z);
Mat4 scaling(double x, double y, double z);
Mat4 rotationX(double degrees);  // see the conventions above
Mat4 rotationY(double degrees);
Mat4 rotationZ(double degrees);
// Inverse of a matrix whose last row is (0 0 0 1). False when it cannot be inverted.
bool inverseAffine(const Mat4& a, Mat4& out);
void transformPoint(const Mat4& a, double x, double y, double z, double out[3]);

bool invert3(const Mat3& a, Mat3& out);
Mat3 multiply3(const Mat3& a, const Mat3& b);

// What the maths needs to know about the render target.
struct RenderSetup {
    int targetW = 1;   // render target size in pixels
    int targetH = 1;
    int projectW = 1;  // the project's real size: positions are stored in project pixels
    int projectH = 1;

    double pixelScale() const { return projectW > 0 ? static_cast<double>(targetW) / projectW : 1.0; }
    // Focal length of the default camera in target pixels: a 50 mm lens on a 36 mm wide frame
    // (about 39.6 degrees across), the After Effects default.
    double defaultFocal() const { return static_cast<double>(targetW) * 50.0 / 36.0; }
};

// Size of a picture layer after "fit inside the composition" (before the layer's own scale).
// A Null uses the composition size so its pivot has the same meaning (0..1 across the picture).
void layerBaseSize(const Clip& clip, const MediaInfo* media, const RenderSetup& setup, double& w, double& h);

// The layer's own matrix at the values `p`.
Mat4 layerLocalMatrix(const Clip& clip, const ClipProps& p, const MediaInfo* media, const RenderSetup& setup);

// Product of the local matrices of all ancestors of `clip` at `frame` (identity without a parent).
Mat4 parentMatrix(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup);

// parentMatrix * the layer's own matrix at `frame` (may be fractional).
Mat4 layerWorldMatrix(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup);

struct CameraView {
    Mat4 view;          // world -> camera space (camera looks along +z)
    double focal = 1.0; // focal length in target pixels
};

CameraView defaultCamera(const RenderSetup& setup);
// The camera that is active at `frame` (default camera if there is none).
CameraView cameraAt(const Timeline& timeline, double frame, const RenderSetup& setup);

struct LayerProjection {
    bool ok = false;     // false: the layer cannot be drawn (scaled to nothing, edge-on, ...)
    Mat3 toPixels{};     // (u, v, 1) of the picture -> homogeneous target pixels (x, y, w), origin top-left
    double depth = 0.0;  // distance of the picture centre from the camera plane (for ordering 3D layers)
};

// Where the picture of `clip` lands on screen at `frame`. `camera` is only used for 3D layers.
LayerProjection projectLayer(const Timeline& timeline, const Clip& clip, const MediaInfo* media,
                             double frame, const RenderSetup& setup, const CameraView& camera);

// The little square that marks a selected Null object in the preview (the Null itself draws nothing): a
// `sizePx` square centred on the Null's pivot point, placed by the Null's own matrix, its parents and the
// camera exactly like a picture layer, so it shows where the layers that follow the Null will be.
LayerProjection projectGuide(const Timeline& timeline, const Clip& clip, double frame, const RenderSetup& setup,
                             const CameraView& camera, double sizePx);

// The four picture corners (TL, TR, BL, BR) in target pixels: out = x0,y0,x1,y1,... False when a corner is
// at or behind the camera plane (then the picture reaches the edge of the screen and beyond).
bool projectCorners(const Mat3& toPixels, double out[8]);

// The matrix the blur shader needs: target pixels (centred, scaled by 1/S, S = half the longer side)
// -> (u, v, 1) times a positive factor, column-major as OpenGL wants it. False when singular.
bool shaderHomography(const Mat3& toPixels, const RenderSetup& setup, float out[9]);

// How many sub-frame samples motion blur needs when the picture's corners travel `travelPx` pixels during
// the shutter: about one sample per 1.25 px, between 2 and `maxSamples`; 1 (= no blur) below 0.3 px.
int blurSampleCount(double travelPx, int maxSamples);

// Total distance (pixels) the picture's corners travel while the shutter is open at `frame`.
// 1e9 when the picture swings through the camera plane (so the caller uses the most samples).
double blurTravelPx(const Timeline& timeline, const Clip& clip, const MediaInfo* media, double frame,
                    const RenderSetup& setup);

// The time of sub-frame sample k of n (box filter, centred on the frame).
double blurSampleTime(double frame, int k, int n, double shutterDegrees);

}  // namespace vyra
