cmake_minimum_required(VERSION 4.3)

project(muplar
    VERSION 0.1.0
    LANGUAGES C CXX
)

if(APPLE)
    enable_language(OBJC)
    enable_language(OBJCXX)
endif()

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -Wno-c++11-narrowing")

set(CMAKE_RUNTIME_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/bin)
set(CMAKE_VERBOSE_MAKEFILE ON)

include(cmake/Runtimes.cmake)

# ANGLE uses GN to generate its own incremental Ninja build.
set(ANGLE_LIB_DIR "${CMAKE_BINARY_DIR}/bin/angle")
set(ANGLE_LIBRARIES "${ANGLE_LIB_DIR}/libEGL.dylib" "${ANGLE_LIB_DIR}/libGLESv2.dylib")
if(PREBUILT_ANGLE)
    set(ANGLE_INCLUDE_DIR "${PREBUILT_ANGLE}/include")
    add_custom_target(angle_external
        COMMAND ${CMAKE_COMMAND} -E make_directory "${ANGLE_LIB_DIR}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${PREBUILT_ANGLE}/lib/libEGL.dylib" "${PREBUILT_ANGLE}/lib/libGLESv2.dylib"
            "${ANGLE_LIB_DIR}"
        BYPRODUCTS ${ANGLE_LIBRARIES}
        VERBATIM)
else()
    set(ANGLE_INCLUDE_DIR "${CMAKE_SOURCE_DIR}/third_party/angle/include")
    add_custom_target(angle_external
        COMMAND "${CMAKE_SOURCE_DIR}/tools/build-angle.sh" "${ANGLE_LIB_DIR}"
        BYPRODUCTS ${ANGLE_LIBRARIES}
        COMMENT "Building ANGLE for Metal"
        USES_TERMINAL
        VERBATIM
    )
endif()
add_library(muplar_angle INTERFACE)
add_dependencies(muplar_angle angle_external)
target_include_directories(muplar_angle INTERFACE "${ANGLE_INCLUDE_DIR}")
target_link_libraries(muplar_angle INTERFACE ${ANGLE_LIBRARIES})

# Build elfuse via its own Makefile.
include(ExternalProject)
set(ELFUSE_SRC_DIR    ${CMAKE_SOURCE_DIR}/third_party/elfuse)
if(PREBUILT_ELFUSE)
    set(ELFUSE_BUILD_DIR "${PREBUILT_ELFUSE}/include")
    set(ELFUSE_STATIC_LIB "${PREBUILT_ELFUSE}/lib/libelfuse.a")
    add_custom_target(elfuse_external)
else()
    include(cmake/Elfuse.cmake)
endif()

# Custom target other targets can depend on
add_custom_target(elfuse_lib DEPENDS elfuse_external)

# Importable CMake target for target_link_libraries(... elfuse)
add_library(elfuse STATIC IMPORTED GLOBAL)
set_target_properties(elfuse PROPERTIES
    IMPORTED_LOCATION ${ELFUSE_STATIC_LIB}
    INTERFACE_LINK_LIBRARIES "-framework Hypervisor -framework IOKit -framework CoreFoundation"
)
add_dependencies(elfuse elfuse_lib)

# =========================================
# Wine and DXMT are distributed together.
# =========================================
if(PREBUILT_WINE)
    set(WINE_PREFIX_DIR "${PREBUILT_WINE}/wine-prefix")
    add_custom_target(wine_lib)
    add_custom_target(dxmt_lib)
else()
    include(cmake/Wine.cmake)
endif()

# =========================================
# Linux Bootstrap: pre-downloaded Ubuntu Base rootfs
# Provides real distro coreutils for Linux instances
# (replaces BusyBox for Linux; Android still uses BusyBox)
# Run tools/setup-linux-bootstrap.sh once to download.
# =========================================
set(LINUX_BOOTSTRAP_DIR ${CMAKE_SOURCE_DIR}/third_party/linux-bootstrap)
set(LINUX_BOOTSTRAP_AARCH64 ${LINUX_BOOTSTRAP_DIR}/linux-bootstrap-aarch64.tar.gz)
set(LINUX_BOOTSTRAP_X86_64  ${LINUX_BOOTSTRAP_DIR}/linux-bootstrap-x86_64.tar.gz)

if(EXISTS "${LINUX_BOOTSTRAP_AARCH64}" OR EXISTS "${LINUX_BOOTSTRAP_X86_64}")
    message(STATUS "Linux bootstrap: found")
    set(MUPLAR_HAS_LINUX_BOOTSTRAP ON)
else()
    message(STATUS "Linux bootstrap: not found in source tree "
        "(will be downloaded dynamically at runtime if needed)")
    set(MUPLAR_HAS_LINUX_BOOTSTRAP OFF)
endif()

# =========================================
# Muplar Wayland: Wayland compositor
# =========================================
if(PREBUILT_WAYLAND)
    set(WAYLAND_STATIC_LIB "${PREBUILT_WAYLAND}/lib/libmuplar_wayland.a")
    add_custom_target(muplar_wayland_external)
else()
    set(WAYLAND_STATIC_LIB "${CMAKE_SOURCE_DIR}/third_party/muplar-wayland/target/release/libmuplar_wayland.a")
    set(MUPLAR_WAYLAND_BUILD_SHELL ${CMAKE_SOURCE_DIR}/tools/build-muplar-wayland.sh)
    ExternalProject_Add(muplar_wayland_external
        DOWNLOAD_COMMAND ""
        SOURCE_DIR      ${CMAKE_SOURCE_DIR}/third_party/muplar-wayland
        CONFIGURE_COMMAND ""
        BUILD_COMMAND   sh ${MUPLAR_WAYLAND_BUILD_SHELL}
        INSTALL_COMMAND ""
        BUILD_IN_SOURCE 0
        USES_TERMINAL_BUILD YES
        BINARY_DIR      ${CMAKE_BINARY_DIR}
        BUILD_BYPRODUCTS
            ${WAYLAND_STATIC_LIB}
    )
endif()

add_custom_target(muplar_wayland_bin DEPENDS muplar_wayland_external)

# =========================================
# EGL/GLESv2 Guest Stubs
# =========================================
set(STUBS_BUILD_SHELL ${CMAKE_SOURCE_DIR}/tools/build-egl-gles-stubs.sh)
set(GUEST_ARM64_EGL_SO ${CMAKE_BINARY_DIR}/bin/aarch64/libEGL.so)
set(GUEST_ARM64_GLES_SO ${CMAKE_BINARY_DIR}/bin/aarch64/libGLESv2.so)
set(GUEST_X64_EGL_SO ${CMAKE_BINARY_DIR}/bin/x86_64/libEGL.so)
set(GUEST_X64_GLES_SO ${CMAKE_BINARY_DIR}/bin/x86_64/libGLESv2.so)

ExternalProject_Add(egl_gles_stubs_external
    DOWNLOAD_COMMAND ""
    SOURCE_DIR      ${CMAKE_SOURCE_DIR}/tools/guest-egl-gles-stubs
    CONFIGURE_COMMAND ""
    BUILD_COMMAND   ${CMAKE_COMMAND} -E env "MUPLAR_BUILD_DIR=${CMAKE_BINARY_DIR}" sh ${STUBS_BUILD_SHELL}
    INSTALL_COMMAND ""
    BUILD_IN_SOURCE 0
    USES_TERMINAL_BUILD YES
    BINARY_DIR      ${CMAKE_BINARY_DIR}
    BUILD_BYPRODUCTS
        ${GUEST_ARM64_EGL_SO}
        ${GUEST_ARM64_GLES_SO}
        ${GUEST_X64_EGL_SO}
        ${GUEST_X64_GLES_SO}
)

add_custom_target(egl_gles_stubs_bin DEPENDS egl_gles_stubs_external)

set(MUPLAR_WINE_PREFIX_DIR ${WINE_PREFIX_DIR})
set(MUPLAR_HAS_WINE ON)
message(STATUS "Muplar Windows Compatibility: enabled")
message(STATUS "Windows compatibility runtime: configured")

# =========================================
# Global include directories
# =========================================
include_directories(
    ${CMAKE_SOURCE_DIR}/third_party/elfuse/src
    ${ELFUSE_BUILD_DIR}   # shim_blob.h / version.h / dispatch.h
)

# =========================================
# Build-time JDK (Eclipse Temurin 21)
# Used only to compile Muplar's tiny ART bootstrap jar. It is not bundled into
# production releases or used as a runtime host JVM.
# Run tools/setup-jdk.sh once to download.
# =========================================
if(APPLE)
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "arm64|aarch64")
        set(JDK_BIN_ARCH "macos-aarch64")
    else()
        set(JDK_BIN_ARCH "macos-x86_64")
    endif()

    if(PREBUILT_JDK)
        set(JDK_BIN_DIR "${PREBUILT_JDK}/third_party/jdk-bin/${JDK_BIN_ARCH}")
    else()
        set(JDK_BIN_DIR "${CMAKE_SOURCE_DIR}/third_party/jdk-bin/${JDK_BIN_ARCH}")
    endif()
    if(NOT PREBUILT_JDK AND NOT EXISTS "${JDK_BIN_DIR}/bin/javac" AND DEFINED ENV{JAVA_HOME})
        set(JDK_BIN_DIR "$ENV{JAVA_HOME}")
    endif()
    set(JDK_JAVA        ${JDK_BIN_DIR}/bin/java)
    set(JDK_JAVAC       ${JDK_BIN_DIR}/bin/javac)
    set(JDK_JAR         ${JDK_BIN_DIR}/bin/jar)

    if(EXISTS "${JDK_JAVAC}" AND EXISTS "${JDK_JAR}")
        message(STATUS "Build JDK: ${JDK_BIN_DIR}")
        set(MUPLAR_HAS_BUILD_JDK ON)
    else()
        message(WARNING
            "Build JDK not found at ${JDK_BIN_DIR}\n"
            "  Run: tools/setup-jdk.sh\n"
            "  Android ART bootstrap jar generation will fail until then.")
        set(MUPLAR_HAS_BUILD_JDK OFF)
    endif()
endif()

# =========================================
# Subdirectories
# =========================================
# add_subdirectory(core)
add_subdirectory(cli)
# add_subdirectory(compositor)
add_subdirectory(platform)
if(EXISTS "${CMAKE_SOURCE_DIR}/apps/CMakeLists.txt")
    add_subdirectory(apps)
else()
    message(STATUS "apps/ not found; building CLI/runtime targets only")
endif()

find_program(DETECTED_OBJCOPY
    NAMES objcopy
    PATHS
        /opt/homebrew/opt/binutils/bin
        /usr/local/opt/binutils/bin
    NO_DEFAULT_PATH
    NO_CMAKE_SYSTEM_PATH
    NO_SYSTEM_ENVIRONMENT_PATH
)
