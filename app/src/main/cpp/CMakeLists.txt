cmake_minimum_required(VERSION 3.22)
project(tamlil_native C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

set(WHISPER_DIR ${CMAKE_SOURCE_DIR}/../../../../third_party/whisper.cpp)

# Build whisper.cpp + ggml as static libs, CPU only
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Tuned for recent flagships (Armv8.6+: int8 matrix multiply). NOT for older phones yet.
    set(GGML_CPU_ARM_ARCH "armv8.6-a+dotprod+fp16+i8mm" CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)
endif()

# per-step hook for real encoder progress (see patches/)
include(${CMAKE_SOURCE_DIR}/../../../../patches/apply_whisper_patch.cmake)

add_subdirectory(${WHISPER_DIR} whisper_build)

add_library(tamlil SHARED
    jni.cpp
    quantize.cpp
    ${WHISPER_DIR}/examples/common-ggml.cpp
)
target_include_directories(tamlil PRIVATE
    ${WHISPER_DIR}/include
    ${WHISPER_DIR}/ggml/include
    ${WHISPER_DIR}/examples
)
target_compile_options(tamlil PRIVATE -O3 -fvisibility=hidden)
find_library(LOG_LIB log)
target_link_libraries(tamlil whisper ggml ${LOG_LIB} android)
