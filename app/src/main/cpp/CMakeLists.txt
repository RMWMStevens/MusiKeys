cmake_minimum_required(VERSION 3.22)
project(musikeys CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

option(MUSIKEYS_AUTOPLAY "Hooks for checks on a phone: tapping every tile, and faults on purpose (debug builds)" OFF)

find_package(oboe REQUIRED CONFIG)
find_package(games-frame-pacing REQUIRED CONFIG)

add_library(musikeys SHARED app.cpp assets.cpp audio.cpp renderer.cpp)
target_compile_options(musikeys PRIVATE -Wall -Wextra -Werror)
if(MUSIKEYS_AUTOPLAY)
    target_compile_definitions(musikeys PRIVATE MUSIKEYS_AUTOPLAY)
endif()
target_link_libraries(musikeys oboe::oboe games-frame-pacing::swappy_static android log jnigraphics aaudio EGL GLESv3)