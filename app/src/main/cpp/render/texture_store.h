#pragma once

#include <GLES3/gl3.h>

#include <cstddef>
#include <cstdint>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace vyra {

// Holds the GPU textures of the imported pictures, keyed by media id.
//
// The UI thread decodes a picture and calls queueImage(); the pixels are copied into a queue
// (guarded by a mutex). The render thread calls flush() once per frame, which turns the queue into
// OpenGL textures. This keeps every OpenGL call on the render thread, as the engine requires.
class TextureStore {
public:
    struct Entry {
        GLuint texture = 0;
        int width = 0;
        int height = 0;
    };

    // Any thread. `rgba` is width*height*4 bytes, PREMULTIPLIED alpha, first row = top of the picture
    // (exactly what Android's Bitmap.copyPixelsToBuffer produces for ARGB_8888).
    // Returns false (and queues nothing) for a bad size or null pointer.
    bool queueImage(int mediaId, int width, int height, const uint8_t* rgba);
    void queueRemove(int mediaId);

    // Render thread only, OpenGL context current: applies the queued changes.
    void flush();
    const Entry* find(int mediaId) const;
    size_t count() const { return m_entries.size(); }
    void releaseAll();

private:
    struct Pending {
        int mediaId = 0;
        bool remove = false;
        int width = 0;
        int height = 0;
        std::vector<uint8_t> pixels;
    };

    void destroyEntry(int mediaId);

    std::mutex m_mutex;
    std::vector<Pending> m_pending;               // guarded by m_mutex
    std::unordered_map<int, Entry> m_entries;     // render thread only
    GLint m_maxTextureSize = 0;                   // render thread only, queried on first flush
};

}  // namespace vyra
