cmake_minimum_required(VERSION 3.22)
project(musikeys_host_tests CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(rules_test rules_test.cpp)
target_include_directories(rules_test PRIVATE ../../main/cpp)
target_compile_definitions(rules_test PRIVATE SONG_FILE="${CMAKE_CURRENT_SOURCE_DIR}/../../main/assets/songs/fur_elise.txt")
if(MSVC)
    target_compile_options(rules_test PRIVATE /W4 /WX /utf-8)
else()
    target_compile_options(rules_test PRIVATE -Wall -Wextra -Werror)
    find_package(Threads REQUIRED)
    target_link_libraries(rules_test PRIVATE Threads::Threads)
endif()

enable_testing()
add_test(NAME rules COMMAND rules_test)
