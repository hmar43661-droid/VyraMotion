#pragma once

#include <algorithm>
#include <cmath>

namespace vyra {

struct Vec2 {
    float x = 0.0f;
    float y = 0.0f;
};

// Where a clip's picture lands in the composition. Pure math (no OpenGL), unit-tested.
//
// Corner order is TL, TR, BL, BR (a triangle strip). `corner` is in normalised device coordinates
// (x right, y UP, -1..1) and `uv` is the texture coordinate of each corner (0,0 = top-left of the
// picture). The quad is made `marginPx` pixels larger on every side (uv runs slightly outside 0..1)
// so the fragment shader can fade the edge and avoid jagged outlines on rotated pictures.
struct QuadGeometry {
    Vec2 corner[4];
    Vec2 uv[4];
    Vec2 sizePx;     // visible picture size in composition pixels (without the margin)
    bool visible = true;
};

// A picture is first scaled to FIT inside the composition (contain), then scaled by scaleX/scaleY
// percent and rotated clockwise by rotationDeg, both around its PIVOT, and placed so that the pivot
// lands posX/posY pixels from the composition centre (+y down). pivotX/pivotY are 0..1 across the
// picture (0 = left/top edge, 0.5 = centre, 1 = right/bottom edge); the centre pivot gives the
// classic "rotate around the middle" behaviour.
inline QuadGeometry buildQuad(int compW, int compH, int mediaW, int mediaH, float posX, float posY,
                              float scaleXPct, float scaleYPct, float rotationDeg,
                              float marginPx, float pivotX = 0.5f, float pivotY = 0.5f) {
    QuadGeometry q;
    if (compW <= 0 || compH <= 0 || mediaW <= 0 || mediaH <= 0) {
        q.visible = false;
        return q;
    }
    const double fit = std::min(static_cast<double>(compW) / mediaW, static_cast<double>(compH) / mediaH);
    const double halfW = 0.5 * mediaW * fit * scaleXPct / 100.0;
    const double halfH = 0.5 * mediaH * fit * scaleYPct / 100.0;
    if (halfW < 0.01 || halfH < 0.01) {  // scaled to nothing
        q.visible = false;
        return q;
    }
    q.sizePx = {static_cast<float>(2.0 * halfW), static_cast<float>(2.0 * halfH)};

    const double rad = rotationDeg * 3.14159265358979323846 / 180.0;
    const double c = std::cos(rad);
    const double s = std::sin(rad);
    const double cx = 0.5 * compW + posX;
    const double cy = 0.5 * compH + posY;
    // The pivot's offset from the picture centre, in the scaled (on-screen) size of the picture.
    const double pivotOffX = (pivotX - 0.5) * 2.0 * halfW;
    const double pivotOffY = (pivotY - 0.5) * 2.0 * halfH;

    // Local corner signs (TL, TR, BL, BR) in a y-down frame.
    static const int kSx[4] = {-1, 1, -1, 1};
    static const int kSy[4] = {-1, -1, 1, 1};
    for (int i = 0; i < 4; ++i) {
        const double lx = kSx[i] * (halfW + marginPx);
        const double ly = kSy[i] * (halfH + marginPx);
        // rotate around the pivot (clockwise on a y-down screen)
        const double dx = lx - pivotOffX;
        const double dy = ly - pivotOffY;
        const double rx = dx * c - dy * s;
        const double ry = dx * s + dy * c;
        const double px = cx + rx;
        const double py = cy + ry;
        q.corner[i] = {static_cast<float>(px / compW * 2.0 - 1.0),
                       static_cast<float>(1.0 - py / compH * 2.0)};
        q.uv[i] = {static_cast<float>((lx + halfW) / (2.0 * halfW)),
                   static_cast<float>((ly + halfH) / (2.0 * halfH))};
    }
    return q;
}

}  // namespace vyra
