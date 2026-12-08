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
    bool init();      // OpenGL context must be current
    void release();

    void draw(const TextureStore::Entry& texture, const QuadGeometry& quad, float opacity);

private:
    GLuint m_program = 0;
    GLint m_uCorner = -1;
    GLint m_uUv = -1;
    GLint m_uSize = -1;
    GLint m_uOpacity = -1;
    GLint m_uTexture = -1;
};

}  // namespace vyra
