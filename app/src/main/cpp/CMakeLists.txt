cmake_minimum_required(VERSION 3.22.1)
project(adguardian_native C CXX)
include(FetchContent)
FetchContent_Declare(lwip
  URL https://github.com/lwip-tcpip/lwip/archive/refs/tags/STABLE-2_2_1_RELEASE.zip
  DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
FetchContent_MakeAvailable(lwip)
add_library(adguardian_native SHARED native_bridge.cpp)
target_include_directories(adguardian_native PRIVATE ${lwip_SOURCE_DIR}/src/include)
target_link_libraries(adguardian_native PRIVATE log)
# lwIP source is fetched and headers are available. A platform port and netif
# must be added before linking/running the actual TCP/IP dataplane.
