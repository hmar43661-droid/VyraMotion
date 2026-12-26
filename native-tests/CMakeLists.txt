cmake_minimum_required(VERSION 3.16)
project(vyra_native_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

enable_testing()

# These tests compile engine code that has no Android/OpenGL dependency,
# so they run on any normal computer (and on the GitHub Actions Linux runner).
set(ENGINE_SRC ${CMAKE_CURRENT_SOURCE_DIR}/../app/src/main/cpp)

add_executable(frame_clock_test
    frame_clock_test.cpp
    ${ENGINE_SRC}/core/frame_clock.cpp)
target_include_directories(frame_clock_test PRIVATE ${ENGINE_SRC})
target_compile_options(frame_clock_test PRIVATE -Wall -Wextra)
add_test(NAME frame_clock COMMAND frame_clock_test)

add_executable(timeline_test
    timeline_test.cpp
    ${ENGINE_SRC}/timeline/timeline.cpp)
target_include_directories(timeline_test PRIVATE ${ENGINE_SRC})
target_compile_options(timeline_test PRIVATE -Wall -Wextra)
add_test(NAME timeline COMMAND timeline_test)

add_executable(layer_math_test
    layer_math_test.cpp
    ${ENGINE_SRC}/render/layer_math.cpp
    ${ENGINE_SRC}/timeline/timeline.cpp)
target_include_directories(layer_math_test PRIVATE ${ENGINE_SRC})
target_compile_options(layer_math_test PRIVATE -Wall -Wextra)
add_test(NAME layer_math COMMAND layer_math_test)
