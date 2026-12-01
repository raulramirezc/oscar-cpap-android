cmake_minimum_required(VERSION 3.22.1)
project("oscar_core")

add_library(
    oscar_core
    SHARED
    oscar_core.cpp
)

find_library(
    log-lib
    log
)

target_link_libraries(
    oscar_core
    ${log-lib}
)