# Native part of Shuttle: llama.cpp (a git submodule, pinned to a release) plus the small JNI
# bridge in shuttle_llm.cpp. Everything is linked into one library, libshuttle_llm.so.
#
# llama.cpp is built as static libraries for the CPU only: no GPU vendor drivers, no OpenMP
# runtime to ship, and nothing downloaded at build time (OpenSSL and the HTTP client are off,
# and KleidiAI comes from its own submodule).
cmake_minimum_required(VERSION 3.22.1)
project(shuttle_llm C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Every Pixel GrapheneOS supports has dot-product and half-precision instructions,
    # which roughly double the speed of 4-bit models over the arm64 baseline. This is the
    # minimum a phone needs, so it stays here: raising it would crash Pixel 6 and 7.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

    # KleidiAI is Arm's library of faster 4-bit and 8-bit matrix code. It checks the phone's
    # processor when the model loads and uses the best instructions it has (the matrix ones,
    # i8mm, from Pixel 8 on; dot-product on older phones), which the fixed minimum above can't.
    # llama.cpp would download it during the build; pointing at the submodule, pinned to the
    # version this llama.cpp asks for, keeps the build offline and reproducible.
    set(KLEIDIAI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/kleidiai")
    if(NOT EXISTS "${KLEIDIAI_DIR}/CMakeLists.txt")
        message(FATAL_ERROR "KleidiAI is missing: run git submodule update --init")
    endif()
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    set(FETCHCONTENT_SOURCE_DIR_KLEIDIAI "${KLEIDIAI_DIR}" CACHE PATH "" FORCE)
    set(FETCHCONTENT_FULLY_DISCONNECTED ON CACHE BOOL "" FORCE)
else()
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory(llama.cpp build-llama)

add_library(shuttle_llm SHARED shuttle_llm.cpp)
target_link_libraries(shuttle_llm PRIVATE llama android log)
# Only the JNI functions in shuttle_llm.cpp need to be visible from outside. Hiding everything
# that comes from the static libraries lets the linker drop the code nothing uses.
target_link_options(shuttle_llm PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
