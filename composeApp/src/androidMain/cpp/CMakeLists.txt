# SpottyFly's AirPlay sender: the library in airplay2/ and a small bridge to Kotlin.
cmake_minimum_required(VERSION 3.22)
project(spottyfly_airplay LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(MBEDTLS_FATAL_WARNINGS OFF CACHE BOOL "" FORCE)
FetchContent_Declare(mbedtls
    GIT_REPOSITORY https://github.com/Mbed-TLS/mbedtls.git
    GIT_TAG 2ca6c285a0dd3f33982dd57299012dacab1ff206 # v3.6.0, pinned by commit
    GIT_SHALLOW TRUE)
FetchContent_MakeAvailable(mbedtls)

file(GLOB ED25519_SRC airplay2/third_party/ed25519/src/*.c)
list(FILTER ED25519_SRC EXCLUDE REGEX "/seed\\.c$")

add_library(spottyfly_airplay SHARED
    spottyfly_airplay.cpp
    airplay2/src/airplay_crypto.cpp
    airplay2/src/raop_sender.cpp
    airplay2/src/raop_loop.cpp
    airplay2/src/raop_mdns.cpp
    ${ED25519_SRC})
target_compile_definitions(spottyfly_airplay PRIVATE ED25519_NO_SEED)
target_include_directories(spottyfly_airplay PRIVATE airplay2/src airplay2/third_party/ed25519/src)
target_link_libraries(spottyfly_airplay PRIVATE mbedcrypto log)
target_link_options(spottyfly_airplay PRIVATE -Wl,-z,max-page-size=16384)
