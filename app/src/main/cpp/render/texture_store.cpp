#include "render/texture_store.h"

#include <utility>

#include "core/log.h"

namespace vyra {

bool TextureStore::queueImage(int mediaId, int width, int height, const uint8_t* rgba) {
    if (rgba == nullptr || width <= 0 || height <= 0) return false;
    const size_t bytes = static_cast<size_t>(width) * static_cast<size_t>(height) * 4u;
    Pending p;
    p.mediaId = mediaId;
    p.width = width;
    p.height = height;
    p.pixels.assign(rgba, rgba + bytes);  // copy: the caller's buffer may be reused immediately
    std::lock_guard<std::mutex> lock(m_mutex);
    m_pending.push_back(std::move(p));
    return true;
}

void TextureStore::queueRemove(int mediaId) {
    Pending p;
    p.mediaId = mediaId;
    p.remove = true;
    std::lock_guard<std::mutex> lock(m_mutex);
    m_pending.push_back(std::move(p));
}

void TextureStore::destroyEntry(int mediaId) {
    auto it = m_entries.find(mediaId);
    if (it == m_entries.end()) return;
    if (it->second.texture) glDeleteTextures(1, &it->second.texture);
    m_entries.erase(it);
}

void TextureStore::flush() {
    std::vector<Pending> work;
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        if (m_pending.empty()) return;
        work.swap(m_pending);
    }
    if (m_maxTextureSize == 0) glGetIntegerv(GL_MAX_TEXTURE_SIZE, &m_maxTextureSize);

    for (Pending& p : work) {
        destroyEntry(p.mediaId);  // both "remove" and "replace" start by dropping the old texture
        if (p.remove) continue;

        if (p.width > m_maxTextureSize || p.height > m_maxTextureSize) {
            LOGE("TextureStore: %dx%d picture exceeds the GPU limit %d", p.width, p.height,
                 m_maxTextureSize);
            continue;
        }

        Entry e;
        glGenTextures(1, &e.texture);
        glBindTexture(GL_TEXTURE_2D, e.texture);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, p.width, p.height, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                     p.pixels.data());
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glGenerateMipmap(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, 0);

        const GLenum err = glGetError();
        if (err != GL_NO_ERROR) {
            LOGE("TextureStore: uploading media %d failed (GL error 0x%x)", p.mediaId, err);
            glDeleteTextures(1, &e.texture);
            continue;
        }
        e.width = p.width;
        e.height = p.height;
        m_entries[p.mediaId] = e;
    }
}

const TextureStore::Entry* TextureStore::find(int mediaId) const {
    const auto it = m_entries.find(mediaId);
    return it == m_entries.end() ? nullptr : &it->second;
}

void TextureStore::releaseAll() {
    for (auto& kv : m_entries) {
        if (kv.second.texture) glDeleteTextures(1, &kv.second.texture);
    }
    m_entries.clear();
    std::lock_guard<std::mutex> lock(m_mutex);
    m_pending.clear();
}

}  // namespace vyra
