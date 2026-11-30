cmake_minimum_required(VERSION 3.22.1)
project("oscar_core")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(
    oscar_core
    SHARED
    jni_bridge.cpp
)

find_library(log-lib log)

target_link_libraries(
    oscar_core
    ${log-lib}
)