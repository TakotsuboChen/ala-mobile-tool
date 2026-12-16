cmake_minimum_required(VERSION 3.22.1)
project("ala-core")

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

# Only build for the architectures the game ships
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "Only arm64-v8a is supported")
endif()

include_directories(src)

# ShadowHook is provided via prefab (com.bytedance.android:shadowhook).
find_package(shadowhook REQUIRED CONFIG)

add_library(
    ala-core
    SHARED
    src/ala_core.c
    src/native_log.c
    src/il2cpp_hooks.c
    src/pedal_hook.c
    src/slip_feedback.c
    src/kerb_haptic.c
    src/drs_hook.c
    src/overtake_hook.c
    src/unlock_hook.c
    src/music_hook.c
    src/intro_hook.c
    src/hide_pedals_hook.c
    src/hud_hide_hook.c
    src/lap_hook.c
    src/next_lap_hook.c
    src/steer_limit_hook.c
    src/dlc_guard_hook.c
    src/fps_unlock_hook.c
    src/crash_hook.c
    src/aliv_crypto.c
    src/livery_hook.c
    src/fmod_bank_loader.c
    src/fmod_graph_engine.c
    src/aaudio_output.c
    src/engine_sound_hook.c
    third_party/stb_vorbis.c
)

set_source_files_properties(
    src/fmod_bank_loader.c
    src/fmod_graph_engine.c
    src/aaudio_output.c
    src/engine_sound_hook.c
    third_party/stb_vorbis.c
    PROPERTIES COMPILE_FLAGS "-O3"
)

find_library(log-lib log)
find_library(z-lib z)
find_library(m-lib m)
find_library(aaudio-lib aaudio)

target_link_libraries(ala-core ${log-lib} ${z-lib} ${m-lib} ${aaudio-lib} shadowhook::shadowhook)

add_library(
    livery-png
    SHARED
    src/livery_png_fast.c
)
target_compile_options(livery-png PRIVATE -O3)
target_link_libraries(livery-png ${z-lib} ${log-lib})
