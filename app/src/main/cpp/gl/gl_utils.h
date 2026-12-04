#pragma once

#include <GLES3/gl3.h>

namespace vyra::gl {

// Vertex shader that draws a full-screen quad from gl_VertexID, so no vertex buffers are needed.
// Draw it with: glDrawArrays(GL_TRIANGLE_STRIP, 0, 4). It provides `vUv` (0..1, origin bottom-left).
extern const char* const kFullscreenVertexShader;

// Compile helpers. They log the driver's error message and return 0 on failure.
GLuint compileShader(GLenum type, const char* source);
GLuint linkProgram(const char* vertexSource, const char* fragmentSource);

// An off-screen RGBA8 texture plus the framebuffer that draws into it.
// All methods need a current OpenGL context.
struct RenderTarget {
    GLuint fbo = 0;
    GLuint texture = 0;
    int width = 0;
    int height = 0;

    bool create(int w, int h);
    void destroy();
    bool valid() const { return fbo != 0 && texture != 0; }
};

}  // namespace vyra::gl
