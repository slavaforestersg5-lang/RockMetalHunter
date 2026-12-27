cmake_minimum_required(VERSION 3.22.1)
project(rockmetal_stem_separation LANGUAGES CXX)

include(FetchContent)

# Pin the open-source engine revision so builds remain reproducible.
set(SDENGINE_JNI ON CACHE BOOL "Build the JNI bridge" FORCE)
set(SDENGINE_JNI_CLASS "com/rockmetalhunter/NativeEngine" CACHE STRING "JNI class" FORCE)
set(SDENGINE_TOOLS OFF CACHE BOOL "Do not build desktop tools in the Android app" FORCE)

FetchContent_Declare(
    demucs_android_engine
    GIT_REPOSITORY https://github.com/jPaauwe/demucs-android.git
    GIT_TAG f4bc42b6c209beea2aa4a04d37c75cd06b0c90d2
    GIT_SUBMODULES_RECURSE TRUE
)
FetchContent_MakeAvailable(demucs_android_engine)
