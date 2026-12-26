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
    src/view_lifecycle_hook.c
    src/view_camera.c
    src/camera_dynamics.c
    src/camera_runtime.c
    src/lap_hook.c
    src/next_lap_hook.c
    src/pause_menu_hook.c
    src/steer_limit_hook.c
    src/fps_unlock_hook.c
    src/crash_hook.c
    src/aliv_crypto.c
    src/livery_hook.c
    src/race_length_hook.c
    src/settings_defaults_hook.c
    src/res_hook.c
    src/aa_hook.c
    src/unity_log_hook.c
)

find_library(log-lib log)
find_library(z-lib z)
find_library(m-lib m)

target_link_libraries(ala-core ${log-lib} ${z-lib} ${m-lib} shadowhook::shadowhook)

add_library(
    livery-png
    SHARED
    src/livery_png_fast.c
)
target_compile_options(livery-png PRIVATE -O3)
target_link_libraries(livery-png ${z-lib} ${log-lib})

# NDK r26 needs explicit ELF alignment for Android devices with 16 KiB pages.
foreach(native_target IN ITEMS ala-core livery-png)
    target_link_options(${native_target} PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384"
    )
endforeach()
