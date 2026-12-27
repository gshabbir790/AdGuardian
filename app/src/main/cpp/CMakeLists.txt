cmake_minimum_required(VERSION 3.22.1)
project(adguardian_native CXX)

add_library(adguardian_native SHARED native_bridge.cpp)
target_link_libraries(adguardian_native PRIVATE log)

# lwIP is not fetched: nothing uses it yet, and its top-level CMake project
# does not configure for Android. Add it with the Android port and netif.
