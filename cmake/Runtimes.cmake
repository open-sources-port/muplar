option(MUPLAR_USE_PREBUILT "Use locked macOS arm64 runtime packages" OFF)
option(MUPLAR_USE_NATIVE_CACHE "Use staged CI builds for unpinned native libraries" OFF)
if(MUPLAR_USE_PREBUILT)
    if(NOT APPLE OR NOT CMAKE_SYSTEM_PROCESSOR MATCHES "^(arm64|aarch64)$" OR
       (CMAKE_OSX_ARCHITECTURES AND NOT CMAKE_OSX_ARCHITECTURES STREQUAL "arm64"))
        message(FATAL_ERROR "Prebuilt packages require macOS arm64")
    endif()
    find_package(Python3 REQUIRED COMPONENTS Interpreter)
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS
        "${CMAKE_SOURCE_DIR}/runtimes.lock.json" "${CMAKE_SOURCE_DIR}/tools/runtimes.py")
    set(cache_args "")
    if(MUPLAR_USE_NATIVE_CACHE)
        list(APPEND cache_args --use-cache)
    endif()
    foreach(component IN ITEMS angle elfuse wayland wine jdk)
        string(TOUPPER "${component}" upper)
        option(MUPLAR_BUILD_${upper}_FROM_SOURCE "Use local ${component} instead of a package" OFF)
        if(NOT MUPLAR_BUILD_${upper}_FROM_SOURCE)
            execute_process(
                COMMAND "${Python3_EXECUTABLE}" "${CMAKE_SOURCE_DIR}/tools/runtimes.py"
                        restore "${component}" --build "${CMAKE_BINARY_DIR}" ${cache_args}
                OUTPUT_VARIABLE PREBUILT_${upper}
                OUTPUT_STRIP_TRAILING_WHITESPACE
                COMMAND_ERROR_IS_FATAL ANY)
            if(PREBUILT_${upper})
                message(STATUS "Using ${component} from ${PREBUILT_${upper}}")
            endif()
        endif()
    endforeach()
endif()
