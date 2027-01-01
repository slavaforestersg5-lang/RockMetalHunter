cmake_minimum_required(VERSION 3.22.1)
project(rockmetal_stem_separation LANGUAGES C CXX)

include(FetchContent)

# LAME 3.100 source snapshot, pinned for reproducible Android builds.
FetchContent_Declare(
    lame_android_source
    GIT_REPOSITORY https://github.com/xieyangxuejun/libmp3lame-android.git
    GIT_TAG bab342ae0a1e2caa545a48e5e950a0b1e36b9004
    GIT_SHALLOW FALSE
)
FetchContent_GetProperties(lame_android_source)
if(NOT lame_android_source_POPULATED)
    FetchContent_Populate(lame_android_source)
endif()

set(LAME_DIR ${lame_android_source_SOURCE_DIR}/jni/libmp3lame)
add_library(mp3lame STATIC
    ${LAME_DIR}/bitstream.c
    ${LAME_DIR}/fft.c
    ${LAME_DIR}/id3tag.c
    ${LAME_DIR}/mpglib_interface.c
    ${LAME_DIR}/presets.c
    ${LAME_DIR}/quantize.c
    ${LAME_DIR}/reservoir.c
    ${LAME_DIR}/tables.c
    ${LAME_DIR}/util.c
    ${LAME_DIR}/VbrTag.c
    ${LAME_DIR}/encoder.c
    ${LAME_DIR}/gain_analysis.c
    ${LAME_DIR}/lame.c
    ${LAME_DIR}/newmdct.c
    ${LAME_DIR}/psymodel.c
    ${LAME_DIR}/quantize_pvt.c
    ${LAME_DIR}/set_get.c
    ${LAME_DIR}/takehiro.c
    ${LAME_DIR}/vbrquantize.c
    ${LAME_DIR}/version.c
)
target_include_directories(mp3lame PUBLIC
    ${lame_android_source_SOURCE_DIR}/jni/include
    ${LAME_DIR}
)
target_compile_definitions(mp3lame PRIVATE
    STDC_HEADERS HAVE_STDINT_H HAVE_INTTYPES_H HAVE_ERRNO_H HAVE_FCNTL_H
)
target_compile_options(mp3lame PRIVATE -O2)

# Small JNI wrapper exposes PCM WAV -> MP3 CBR encoding to Kotlin.
add_library(lameencoder SHARED lame_jni.cpp)
target_include_directories(lameencoder PRIVATE
    ${lame_android_source_SOURCE_DIR}/jni/include
)
find_library(log-lib log)
target_link_libraries(lameencoder PRIVATE mp3lame ${log-lib})

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Pinned offline Demucs engine; only the tested 64-bit ARM device uses it.
    set(SDENGINE_JNI ON CACHE BOOL "Build the JNI bridge" FORCE)
    set(SDENGINE_JNI_CLASS "com/rockmetalhunter/NativeEngine" CACHE STRING "JNI class" FORCE)
    set(SDENGINE_TOOLS OFF CACHE BOOL "Do not build desktop tools in the Android app" FORCE)
    FetchContent_Declare(
        demucs_android_engine
        GIT_REPOSITORY https://github.com/jPaauwe/demucs-android.git
        GIT_TAG f4bc42b6c209beea2aa4a04d37c75cd06b0c90d2
        GIT_SUBMODULES_RECURSE TRUE
        PATCH_COMMAND git apply "${CMAKE_CURRENT_LIST_DIR}/patches/guitar-specialist-model-switch.patch"
    )
    FetchContent_MakeAvailable(demucs_android_engine)
else()
    message(STATUS "Offline Demucs is enabled only for arm64-v8a; keeping the app buildable for this ABI.")
    add_custom_target(stem_separation_unavailable ALL
        COMMAND ${CMAKE_COMMAND} -E echo "Demucs native engine skipped for ${ANDROID_ABI}")
endif()
