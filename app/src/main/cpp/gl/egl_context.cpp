#include "gl/egl_context.h"

#include <EGL/eglext.h>
#include <GLES3/gl3.h>

#include "core/log.h"

#ifndef EGL_OPENGL_ES3_BIT_KHR
#define EGL_OPENGL_ES3_BIT_KHR 0x00000040
#endif

namespace vyra {

namespace {

bool chooseConfig(EGLDisplay display, EGLint surfaceType, EGLConfig* out) {
    const EGLint attribs[] = {
        EGL_SURFACE_TYPE, surfaceType,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 0,
        EGL_STENCIL_SIZE, 0,
        EGL_NONE};
    EGLint count = 0;
    if (!eglChooseConfig(display, attribs, out, 1, &count) || count < 1) {
        LOGE("No suitable EGL config (error 0x%x)", eglGetError());
        return false;
    }
    return true;
}

EGLContext createEs3Context(EGLDisplay display, EGLConfig config) {
    const EGLint attribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    return eglCreateContext(display, config, EGL_NO_CONTEXT, attribs);
}

EGLSurface createPbuffer(EGLDisplay display, EGLConfig config) {
    const EGLint attribs[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    return eglCreatePbufferSurface(display, config, attribs);
}

std::string glString(GLenum name) {
    const GLubyte* s = glGetString(name);
    return s ? reinterpret_cast<const char*>(s) : "unknown";
}

}  // namespace

bool EglContext::init() {
    m_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (m_display == EGL_NO_DISPLAY) {
        LOGE("eglGetDisplay failed");
        return false;
    }
    if (!eglInitialize(m_display, nullptr, nullptr)) {
        LOGE("eglInitialize failed (0x%x)", eglGetError());
        return false;
    }
    if (!chooseConfig(m_display, EGL_WINDOW_BIT | EGL_PBUFFER_BIT, &m_config)) return false;

    m_context = createEs3Context(m_display, m_config);
    if (m_context == EGL_NO_CONTEXT) {
        LOGE("Could not create an OpenGL ES 3 context (0x%x)", eglGetError());
        return false;
    }
    m_pbuffer = createPbuffer(m_display, m_config);
    if (m_pbuffer == EGL_NO_SURFACE) {
        LOGE("Could not create the pbuffer surface (0x%x)", eglGetError());
        return false;
    }
    if (!eglMakeCurrent(m_display, m_pbuffer, m_pbuffer, m_context)) {
        LOGE("eglMakeCurrent(pbuffer) failed (0x%x)", eglGetError());
        return false;
    }
    LOGI("EGL ready. GL_RENDERER=%s GL_VERSION=%s", glString(GL_RENDERER).c_str(),
         glString(GL_VERSION).c_str());
    return true;
}

bool EglContext::attachWindow(ANativeWindow* window) {
    detachWindow();
    if (m_display == EGL_NO_DISPLAY || window == nullptr) return false;

    EGLint format = 0;
    eglGetConfigAttrib(m_display, m_config, EGL_NATIVE_VISUAL_ID, &format);
    ANativeWindow_setBuffersGeometry(window, 0, 0, format);

    m_surface = eglCreateWindowSurface(m_display, m_config, window, nullptr);
    if (m_surface == EGL_NO_SURFACE) {
        LOGE("eglCreateWindowSurface failed (0x%x)", eglGetError());
        return false;
    }
    if (!eglMakeCurrent(m_display, m_surface, m_surface, m_context)) {
        LOGE("eglMakeCurrent(window) failed (0x%x)", eglGetError());
        detachWindow();
        return false;
    }
    eglSwapInterval(m_display, 1);  // wait for the screen refresh: no tearing, no wasted frames
    return true;
}

void EglContext::detachWindow() {
    if (m_surface == EGL_NO_SURFACE) return;
    eglMakeCurrent(m_display, m_pbuffer, m_pbuffer, m_context);
    eglDestroySurface(m_display, m_surface);
    m_surface = EGL_NO_SURFACE;
}

bool EglContext::swap() {
    if (m_surface == EGL_NO_SURFACE) return false;
    return eglSwapBuffers(m_display, m_surface) == EGL_TRUE;
}

void EglContext::shutdown() {
    if (m_display == EGL_NO_DISPLAY) return;
    detachWindow();
    eglMakeCurrent(m_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (m_pbuffer != EGL_NO_SURFACE) eglDestroySurface(m_display, m_pbuffer);
    if (m_context != EGL_NO_CONTEXT) eglDestroyContext(m_display, m_context);
    m_pbuffer = EGL_NO_SURFACE;
    m_context = EGL_NO_CONTEXT;
    // eglTerminate is intentionally not called: the display is shared by the whole process.
    m_display = EGL_NO_DISPLAY;
}

int EglContext::surfaceWidth() const {
    EGLint w = 0;
    if (m_surface != EGL_NO_SURFACE) eglQuerySurface(m_display, m_surface, EGL_WIDTH, &w);
    return w;
}

int EglContext::surfaceHeight() const {
    EGLint h = 0;
    if (m_surface != EGL_NO_SURFACE) eglQuerySurface(m_display, m_surface, EGL_HEIGHT, &h);
    return h;
}

bool EglContext::probe(GlInfo& out) {
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display == EGL_NO_DISPLAY || !eglInitialize(display, nullptr, nullptr)) return false;

    EGLConfig config = nullptr;
    if (!chooseConfig(display, EGL_PBUFFER_BIT, &config)) return false;
    EGLContext context = createEs3Context(display, config);
    if (context == EGL_NO_CONTEXT) return false;
    EGLSurface pbuffer = createPbuffer(display, config);

    bool ok = false;
    if (pbuffer != EGL_NO_SURFACE && eglMakeCurrent(display, pbuffer, pbuffer, context)) {
        out.renderer = glString(GL_RENDERER);
        out.vendor = glString(GL_VENDOR);
        out.version = glString(GL_VERSION);
        GLint maxTex = 0;
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
        out.maxTextureSize = maxTex;
        ok = true;
    }
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (pbuffer != EGL_NO_SURFACE) eglDestroySurface(display, pbuffer);
    eglDestroyContext(display, context);
    return ok;
}

}  // namespace vyra
