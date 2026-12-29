# platform/android-aarch64/android/CMakeLists.txt

# ── Source files ──────────────────────────────────────────────────────────────
set(MUPLAR_ANDROID_SOURCES
    android_aarch64_runtime.cpp
    android_runtime.cpp
    art_bootstrap.cpp
)

add_library(muplar_runtime_android STATIC
    ${MUPLAR_ANDROID_SOURCES}
)

# ── Include paths ─────────────────────────────────────────────────────────────
target_include_directories(muplar_runtime_android
    PUBLIC
        ${CMAKE_SOURCE_DIR}/platform/android-aarch64/android
        ${CMAKE_SOURCE_DIR}/platform/android-aarch64/elf
        ${CMAKE_SOURCE_DIR}/platform/android-aarch64/jni
        ${CMAKE_SOURCE_DIR}/platform/commons/runtime
    PRIVATE
        ${CMAKE_SOURCE_DIR}/third_party/elfuse/src
        ${CMAKE_SOURCE_DIR}/third_party/elfuse/build
)

# ── Link dependencies ─────────────────────────────────────────────────────────
target_link_libraries(muplar_runtime_android
    PUBLIC
        muplar_runtime_memory
        muplar_runtime_platform
        muplar_runtime_elf
        muplar_runtime_jni
        muplar_runtime_apk
        muplar_runtime_supervisor
        muplar_services_client
    PRIVATE
        # Android EGL handlers call the host libraries directly.
        muplar_angle
)

# ── Compiler flags ────────────────────────────────────────────────────────────
target_compile_options(muplar_runtime_android PRIVATE
    -Wall
    -Wextra
    -Wno-language-extension-token
    -Wno-reorder-init-list
)

target_compile_definitions(muplar_runtime_android PRIVATE
    MUPLAR_SOURCE_DIR="${CMAKE_SOURCE_DIR}"
)
