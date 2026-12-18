cmake_minimum_required(VERSION 3.22.1)
project("cppeditor")

add_library(cppeditor SHARED
    native-lib.cpp
    editor_core.cpp
)

target_include_directories(cppeditor PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_link_libraries(cppeditor
    android
    log
)
