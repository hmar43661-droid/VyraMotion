// The only file that knows about both Java/Kotlin and the C++ engine.
//
// Every function name follows the JNI rule:  Java_<package with _>_<Class>_<method>
// so "Java_com_vyra_motion_engine_NativeEngine_nativePlay" is the Kotlin method
// com.vyra.motion.engine.NativeEngine.nativePlay(...). If you rename a Kotlin class, package
// or external method, rename the matching function here too, or the app crashes with
// UnsatisfiedLinkError the first time it is called.
//
// The engine pointer travels to Kotlin as a plain Long ("handle") and back.

#include <android/native_window_jni.h>
#include <jni.h>

#include <memory>
#include <string>

#include "engine/engine.h"
#include "gl/egl_context.h"

using vyra::Engine;

namespace {
inline Engine* fromHandle(jlong handle) { return reinterpret_cast<Engine*>(handle); }
}  // namespace

extern "C" {

// ---------------------------------------------------------------- NativeEngine (one per project)

JNIEXPORT jlong JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeCreate(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new Engine());
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    delete fromHandle(handle);
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetSurface(JNIEnv* env, jobject, jlong handle,
                                                          jobject surface) {
    Engine* engine = fromHandle(handle);
    if (!engine || !surface) return;
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);  // acquires a reference
    if (window) engine->setWindow(window);                            // engine releases it
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeClearSurface(JNIEnv*, jobject, jlong handle) {
    if (Engine* engine = fromHandle(handle)) engine->clearWindow();
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetComposition(JNIEnv*, jobject, jlong handle,
                                                              jint width, jint height,
                                                              jint fpsNum, jint fpsDen,
                                                              jlong durationFrames) {
    if (Engine* engine = fromHandle(handle)) {
        engine->setComposition(width, height, fpsNum, fpsDen, durationFrames);
    }
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetLooping(JNIEnv*, jobject, jlong handle,
                                                          jboolean loop) {
    if (Engine* engine = fromHandle(handle)) engine->setLooping(loop == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativePlay(JNIEnv*, jobject, jlong handle) {
    if (Engine* engine = fromHandle(handle)) engine->play();
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativePause(JNIEnv*, jobject, jlong handle) {
    if (Engine* engine = fromHandle(handle)) engine->pause();
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSeek(JNIEnv*, jobject, jlong handle, jlong frame) {
    if (Engine* engine = fromHandle(handle)) engine->seek(frame);
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeStep(JNIEnv*, jobject, jlong handle, jlong delta) {
    if (Engine* engine = fromHandle(handle)) engine->stepFrames(delta);
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeRedraw(JNIEnv*, jobject, jlong handle) {
    if (Engine* engine = fromHandle(handle)) engine->requestRedraw();
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetBlurQuality(JNIEnv*, jobject, jlong handle,
                                                              jint playingSamples, jint stillSamples) {
    if (Engine* engine = fromHandle(handle)) engine->setBlurQuality(playingSamples, stillSamples);
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetGuideClip(JNIEnv*, jobject, jlong handle, jint clipId) {
    if (Engine* engine = fromHandle(handle)) engine->setGuideClip(clipId);
}

// Fills out[0..4] = { frame, playing(0/1), durationFrames, renderFps*100, failed(0/1) }.
// A plain array is used so reading the state every screen refresh creates no Java objects.
JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeGetState(JNIEnv* env, jobject, jlong handle,
                                                        jlongArray out) {
    Engine* engine = fromHandle(handle);
    if (!engine || !out || env->GetArrayLength(out) < 5) return;
    const Engine::State s = engine->state();
    const jlong values[5] = {s.frame, s.playing ? 1 : 0, s.durationFrames, s.renderFpsX100,
                             s.failed ? 1 : 0};
    env->SetLongArrayRegion(out, 0, 5, values);
}

// Sends the whole editing model as text (see timeline/timeline.h for the format).
// Returns "" on success, otherwise the parser's error message (the engine keeps the old timeline).
JNIEXPORT jstring JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetTimeline(JNIEnv* env, jobject, jlong handle,
                                                           jstring text) {
    Engine* engine = fromHandle(handle);
    if (!engine || !text) return env->NewStringUTF("engine or text missing");
    const char* chars = env->GetStringUTFChars(text, nullptr);
    if (!chars) return env->NewStringUTF("out of memory");
    const std::string source(chars);
    env->ReleaseStringUTFChars(text, chars);

    auto timeline = std::make_shared<vyra::Timeline>();
    std::string error;
    if (!vyra::Timeline::parse(source, *timeline, &error)) return env->NewStringUTF(error.c_str());
    engine->setTimeline(std::move(timeline));
    return env->NewStringUTF("");
}

// `pixels` must be a DIRECT ByteBuffer holding width*height*4 bytes (RGBA, premultiplied alpha).
JNIEXPORT jboolean JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeSetImage(JNIEnv* env, jobject, jlong handle,
                                                        jint mediaId, jobject pixels, jint width,
                                                        jint height) {
    Engine* engine = fromHandle(handle);
    if (!engine || !pixels || width <= 0 || height <= 0) return JNI_FALSE;
    const void* address = env->GetDirectBufferAddress(pixels);
    const jlong capacity = env->GetDirectBufferCapacity(pixels);
    const jlong needed = static_cast<jlong>(width) * static_cast<jlong>(height) * 4;
    if (address == nullptr || capacity < needed) return JNI_FALSE;
    return engine->setImage(mediaId, width, height, static_cast<const uint8_t*>(address)) ? JNI_TRUE
                                                                                          : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_vyra_motion_engine_NativeEngine_nativeRemoveMedia(JNIEnv*, jobject, jlong handle,
                                                           jint mediaId) {
    if (Engine* engine = fromHandle(handle)) engine->removeMedia(mediaId);
}

// ---------------------------------------------------------------- NativeInfo (no engine needed)

// Returns "renderer\nvendor\nversion\nmaxTextureSize", or "" if OpenGL ES 3 is unavailable.
JNIEXPORT jstring JNICALL
Java_com_vyra_motion_engine_NativeInfo_probeGlInfo(JNIEnv* env, jobject) {
    vyra::GlInfo info;
    if (!vyra::EglContext::probe(info)) return env->NewStringUTF("");
    const std::string text = info.renderer + "\n" + info.vendor + "\n" + info.version + "\n" +
                             std::to_string(info.maxTextureSize);
    return env->NewStringUTF(text.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_vyra_motion_engine_NativeInfo_engineVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF("VyraEngine 0.5 (Phase 4B-2: Null, 3D camera, motion blur)");
}

}  // extern "C"
