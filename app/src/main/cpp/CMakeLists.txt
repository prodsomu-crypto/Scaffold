cmake_minimum_required(VERSION 3.22.1)
project(AuroraNative LANGUAGES C CXX)

include(FetchContent)

set(TE_ADD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(JUCE_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(JUCE_BUILD_EXTRAS OFF CACHE BOOL "" FORCE)
set(JUCE_ENABLE_MODULE_SOURCE_GROUPS OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    tracktion_engine
    GIT_REPOSITORY https://github.com/Tracktion/tracktion_engine.git
    GIT_TAG f222a3b23ccf4d3ffd4abe1c5eea9ae5e75b76d2
    GIT_SUBMODULES_RECURSE TRUE
)
FetchContent_MakeAvailable(tracktion_engine)

add_library(aurora_engine SHARED NativeEngine.cpp)
target_compile_features(aurora_engine PRIVATE cxx_std_20)
target_compile_definitions(aurora_engine PRIVATE
    JUCE_WEB_BROWSER=0
    JUCE_USE_CURL=0
    JUCE_PLUGINHOST_AU=0
    JUCE_PLUGINHOST_VST3=0
    JUCE_MODAL_LOOPS_PERMITTED=1
    JUCE_STRICT_REFCOUNTEDPOINTER=1
    TRACKTION_ENABLE_TIMESTRETCH_SOUNDTOUCH=1
)
target_link_libraries(aurora_engine PRIVATE
    tracktion::tracktion_core
    tracktion::tracktion_engine
    tracktion::tracktion_graph
    juce::juce_audio_devices
    juce::juce_audio_processors
    juce::juce_audio_utils
    android
    log
)
set_target_properties(aurora_engine PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN YES
)
