#pragma once

#include <cstdint>
#include <string>
#include <utility>

namespace vyra {

// What a layer needs to know to draw one frame.
struct FrameContext {
    int64_t frame = 0;         // timeline frame number
    double timeSec = 0.0;      // frame / fps
    double progress = 0.0;     // 0..1 across the composition (1 on the last frame)
    int width = 0;             // composition render-target size in pixels
    int height = 0;
    int fpsNum = 30;           // composition frame rate as a fraction (30000/1001 = 29.97)
    int fpsDen = 1;
    bool playing = false;      // the preview is running (the engine may lower motion blur quality)
    int maxBlurSamples = 32;   // upper limit of motion blur samples per layer (1 = no blur)
    int guideClipId = 0;       // the selected Null object to mark in the preview (0 = none); never part of an export
};

// Anything that can be drawn into the composition: a video, an image, text, a shape, an
// adjustment layer... Phase 2+ adds those; each one becomes a subclass of Layer.
//
// Contract: render() is called with the composition framebuffer bound, the viewport set to the
// full target and alpha blending enabled for PREMULTIPLIED alpha (GL_ONE, GL_ONE_MINUS_SRC_ALPHA).
// A layer must return the GL state it changed (other than the bound program/texture) to default.
class Layer {
public:
    virtual ~Layer() = default;

    virtual bool init() = 0;                        // called once, OpenGL context is current
    virtual void render(const FrameContext& ctx) = 0;
    virtual void release() = 0;                     // free GPU objects, OpenGL context is current

    const std::string& name() const { return m_name; }
    bool visible = true;
    float opacity = 1.0f;

protected:
    explicit Layer(std::string name) : m_name(std::move(name)) {}

private:
    std::string m_name;
};

}  // namespace vyra
