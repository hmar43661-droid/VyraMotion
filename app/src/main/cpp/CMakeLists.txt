cmake_minimum_required(VERSION 3.22.1)

project(vyra_engine LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# One shared library holds the whole native engine. Kotlin loads it with System.loadLibrary("vyra_engine").
# To add a new source file, add its path to this list (this is the only place you need to touch).
add_library(vyra_engine SHARED
    core/frame_clock.cpp
    gl/egl_context.cpp
    gl/gl_utils.cpp
    render/shader_layer.cpp
    render/texture_store.cpp
    render/clip_renderer.cpp
    render/compositor.cpp
    render/layer_math.cpp
    render/presenter.cpp
    timeline/timeline.cpp
    engine/engine.cpp
    jni/jni_bridge.cpp
)

# Lets sources include headers as "core/frame_clock.h", "gl/gl_utils.h", ...
target_include_directories(vyra_engine PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_compile_options(vyra_engine PRIVATE -Wall -Wextra -Wno-unused-parameter)

# android = ANativeWindow, log = logcat, EGL + GLESv3 = OpenGL ES 3.x
target_link_libraries(vyra_engine PRIVATE android log EGL GLESv3)

# Make the library compatible with devices that use 16 KB memory pages (required by newer Android).
target_link_options(vyra_engine PRIVATE -Wl,-z,max-page-size=16384)
