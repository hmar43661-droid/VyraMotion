#pragma once

#include <GLES3/gl3.h>

#include "gl/gl_utils.h"

namespace vyra {

// Draws the finished composition onto the screen surface, scaled to fit with black bars
// (letterboxing) so any aspect ratio (16:9, 9:16, 1:1, 4:5) is shown undistorted.
class Presenter {
public:
    bool init();      // OpenGL context must be current
    void release();
    void present(const gl::RenderTarget& source, int surfaceWidth, int surfaceHeight);

private:
    GLuint m_program = 0;
    GLint m_uTexture = -1;
};

}  // namespace vyra
