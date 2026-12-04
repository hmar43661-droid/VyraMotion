#pragma once

#include <EGL/egl.h>
#include <android/native_window.h>

#include <string>

namespace vyra {

// Information about the device's GPU driver, shown on the Settings screen.
struct GlInfo {
    std::string renderer;
    std::string vendor;
    std::string version;
    int maxTextureSize = 0;
};

// Owns the EGL display, an OpenGL ES 3 context and the drawing surface.
//
// A 1x1 off-screen "pbuffer" surface is kept so the context (and every texture, framebuffer and
// shader created in it) stays valid while the app has no window, for example when the user
// switches to another app and the Android Surface is destroyed.
//
// Not thread-safe: use it only from the render thread.
class EglContext {
public:
    ~EglContext() { shutdown(); }

    bool init();                              // creates context + pbuffer and makes it current
    bool attachWindow(ANativeWindow* window); // creates a window surface and makes it current
    void detachWindow();                      // back to the pbuffer; destroys the window surface
    bool swap();                              // presents the frame; false if the surface is lost
    void shutdown();

    bool hasWindow() const { return m_surface != EGL_NO_SURFACE; }
    int surfaceWidth() const;
    int surfaceHeight() const;

    // Creates a throw-away context on the calling thread and reads the driver strings.
    static bool probe(GlInfo& out);

private:
    EGLDisplay m_display = EGL_NO_DISPLAY;
    EGLConfig m_config = nullptr;
    EGLContext m_context = EGL_NO_CONTEXT;
    EGLSurface m_pbuffer = EGL_NO_SURFACE;
    EGLSurface m_surface = EGL_NO_SURFACE;
};

}  // namespace vyra
