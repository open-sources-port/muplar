set(ELFUSE_BUILD_DIR  ${ELFUSE_SRC_DIR}/build)
set(ELFUSE_STATIC_LIB ${CMAKE_BINARY_DIR}/libelfuse.a)

# --- Write a build script so we avoid ALL CMake shell-escaping issues ---
# cmake -P runs this directly; no shell quoting involved.
set(ELFUSE_BUILD_SCRIPT ${CMAKE_BINARY_DIR}/build_elfuse.cmake)
file(WRITE ${ELFUSE_BUILD_SCRIPT}
"# Build elfuse via its Makefile and produce libelfuse.a
set(ELFUSE_SRC_DIR  \"${ELFUSE_SRC_DIR}\")
set(ELFUSE_BUILD_DIR \"${ELFUSE_BUILD_DIR}\")
set(ELFUSE_STATIC_LIB \"${ELFUSE_STATIC_LIB}\")
set(CMAKE_C_COMPILER \"${CMAKE_C_COMPILER}\")
set(CMAKE_AR \"${CMAKE_AR}\")

# Step 1: run elfuse's Makefile with explicit target 'elfuse'
message(STATUS \"build_elfuse: running make elfuse ...\")
execute_process(
    COMMAND make elfuse \"CC=${CMAKE_C_COMPILER}\" SIGN_IDENTITY=-
    WORKING_DIRECTORY \${ELFUSE_SRC_DIR}
    RESULT_VARIABLE RC
)
if(NOT RC EQUAL 0)
    message(FATAL_ERROR \"build_elfuse: make elfuse failed (exit \${RC})\")
endif()

# Step 2: collect .o files (exclude main.o — has a main() that conflicts)
file(GLOB_RECURSE ALL_OBJECTS \"\${ELFUSE_BUILD_DIR}/*.o\")
set(ELFUSE_OBJECTS \"\")
foreach(OBJ \${ALL_OBJECTS})
    if(NOT OBJ MATCHES \".*/main\\\\.o$\")
        list(APPEND ELFUSE_OBJECTS \"\${OBJ}\")
    endif()
endforeach()

if(NOT ELFUSE_OBJECTS)
    message(FATAL_ERROR
        \"build_elfuse: no .o files found under \${ELFUSE_BUILD_DIR}. \"
        \"Did make elfuse succeed?\")
endif()

# Step 3: create the static library
file(REMOVE \"\${ELFUSE_STATIC_LIB}\")
execute_process(
    COMMAND \"\${CMAKE_AR}\" rcs \"\${ELFUSE_STATIC_LIB}\" \${ELFUSE_OBJECTS}
    RESULT_VARIABLE RC
)
if(NOT RC EQUAL 0)
    message(FATAL_ERROR \"build_elfuse: ar rcs failed (exit \${RC})\")
endif()
message(STATUS \"build_elfuse: created \${ELFUSE_STATIC_LIB}\")
"
)

# ExternalProject just invokes our cmake -P script.
# No shell, no escaping, no pipes.
ExternalProject_Add(elfuse_external
    SOURCE_DIR      ${ELFUSE_SRC_DIR}
    CONFIGURE_COMMAND ""
    BUILD_COMMAND   ${CMAKE_COMMAND} -P ${ELFUSE_BUILD_SCRIPT}
    INSTALL_COMMAND ""
    BUILD_IN_SOURCE 0
    BUILD_ALWAYS    TRUE
    BUILD_BYPRODUCTS
        ${ELFUSE_BUILD_DIR}/shim_blob.h
        ${ELFUSE_BUILD_DIR}/version.h
        ${ELFUSE_BUILD_DIR}/dispatch.h
        ${ELFUSE_STATIC_LIB}
)
