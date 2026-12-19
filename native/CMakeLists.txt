cmake_minimum_required(VERSION 3.28)
project(gdinmc_share LANGUAGES CXX)

# The Bridge's optional native library, which shares the game's pictures on the GPU (ADR 0009). It builds into the Bridge's
# native folder, so the mod's jar carries it like the Bridge's scripts.
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

include(FetchContent)
set(GODOTCPP_SYSTEM_HEADERS ON CACHE BOOL "" FORCE)
# Only the classes the library calls, which builds godot-cpp in about a minute instead of many.
set(GODOTCPP_BUILD_PROFILE "${CMAKE_CURRENT_SOURCE_DIR}/build_profile.json" CACHE PATH "" FORCE)
set(GODOTCPP_TARGET template_release CACHE STRING "" FORCE)
# godot-cpp has no tag past 4.5, whose API has every call the library makes, and Godot 4.8 loads an extension built on it.
FetchContent_Declare(godot-cpp
    GIT_REPOSITORY https://github.com/godotengine/godot-cpp.git
    GIT_TAG godot-4.5-stable
    GIT_SHALLOW TRUE)
FetchContent_MakeAvailable(godot-cpp)

add_library(gdinmc_share SHARED src/register_types.cpp src/shared_pictures.cpp)
if(WIN32)
    target_sources(gdinmc_share PRIVATE src/d3d12_pool.cpp)
elseif(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    # Only the headers: the library calls Vulkan through the loader Godot already loaded.
    find_path(VULKAN_HEADERS vulkan/vulkan.h REQUIRED)
    target_include_directories(gdinmc_share SYSTEM PRIVATE "${VULKAN_HEADERS}")
    target_sources(gdinmc_share PRIVATE src/vulkan_pool.cpp)
    target_link_libraries(gdinmc_share PRIVATE ${CMAKE_DL_LIBS})
endif()
target_compile_features(gdinmc_share PRIVATE cxx_std_23)
target_compile_options(gdinmc_share PRIVATE -Wall -Wextra -Wpedantic)
target_link_libraries(gdinmc_share PRIVATE godot::cpp)
if(WIN32)
    target_link_options(gdinmc_share PRIVATE -static -s)
else()
    target_link_options(gdinmc_share PRIVATE -static-libstdc++ -static-libgcc -s)
endif()
set(BRIDGE_NATIVE "${CMAKE_CURRENT_SOURCE_DIR}/../bridge/addons/gdinmc_bridge/native")
set_target_properties(gdinmc_share PROPERTIES
    PREFIX ""
    CXX_VISIBILITY_PRESET hidden
    POSITION_INDEPENDENT_CODE ON
    LIBRARY_OUTPUT_DIRECTORY "${BRIDGE_NATIVE}"
    RUNTIME_OUTPUT_DIRECTORY "${BRIDGE_NATIVE}")
