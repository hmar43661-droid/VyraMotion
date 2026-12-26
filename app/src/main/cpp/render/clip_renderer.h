#pragma once

#include <GLES3/gl3.h>

#include "render/quad_math.h"
#include "render/texture_store.h"

namespace vyra {

// Draws one textured, transformed picture into the composition (an image clip, later a video frame).
//
// The caller (Compositor) has bound the composition framebuffer, set the viewport and enabled
// premultiplied-alpha blending (GL_ONE, GL_ONE_MINUS_SRC_ALPHA). The corners come from
// buildQuad(), so every transform (position, scale, rotation) is plain tested maths and the
// shader only places four corners and fades the picture's edge by one pixel for smooth outlines.
class ClipRenderer {
public:
    // One moment of a layer for the sampled path: the matrix that turns a screen pixel into a position
    // on the picture (column-major, see shaderHomography()) and how much it counts (opacity / samples).
    struct Sample {
        float h[9];
        float weight;
    };
    static constexpr int kMaxSamples = 32;

    bool init();      // OpenGL context must be current
    void release();

    void draw(const TextureStore::Entry& texture, const QuadGeometry& quad, float opacity);

    // False when the driver refused the sampled shader; layers that need it are then drawn without
    // their parent / 3D / blur so the picture is at least visible.
    bool sampledPathAvailable() const { return m_sampledProgram != 0; }

    // Draws a layer as the AVERAGE of `count` samples (1..kMaxSamples) inside the pixel rectangle
    // `rectPx` = {left, top, right, bottom} of a `targetW` x `targetH` render target. With one sample it
    // is a plain perspective-correct picture; with several it is true motion blur.
    void drawSampled(const TextureStore::Entry& texture, const Sample* samples, int count,
                     const double rectPx[4], int targetW, int targetH);

private:
    GLuint m_program = 0;
    GLint m_uCorner = -1;
    GLint m_uUv = -1;
    GLint m_uSize = -1;
    GLint m_uOpacity = -1;
    GLint m_uTexture = -1;

    GLuint m_sampledProgram = 0;
    GLint m_sRect = -1;
    GLint m_sView = -1;
    GLint m_sCount = -1;
    GLint m_sH = -1;
    GLint m_sW = -1;
    GLint m_sTexture = -1;
};

}  // namespace vyra
