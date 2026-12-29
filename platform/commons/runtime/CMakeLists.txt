# platform/commons/runtime/CMakeLists.txt

add_library(muplar_runtime_platform STATIC
    gpu_bridge.cpp
    gpu_bridge.h
)

if(APPLE)
    enable_language(OBJCXX)
    target_sources(muplar_runtime_platform PRIVATE host_window_mac.mm)
else()
    target_sources(muplar_runtime_platform PRIVATE host_window_stub.cpp)
endif()

target_include_directories(muplar_runtime_platform
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}
    PRIVATE
        ${CMAKE_SOURCE_DIR}/third_party/elfuse/src
        ${CMAKE_SOURCE_DIR}/third_party/elfuse/build
)

target_link_libraries(muplar_runtime_platform
    PUBLIC
        muplar_runtime_prefix
    PRIVATE
        muplar_angle
)

if(APPLE)
    target_link_libraries(muplar_runtime_platform PRIVATE "-framework AppKit")
    set_source_files_properties(host_window_mac.mm PROPERTIES
        COMPILE_OPTIONS "-fobjc-arc"
    )
endif()
