cmake_minimum_required(VERSION 3.22)
project(doomcore C)

add_library(doomcore SHARED
    doom_jni.c
)

target_compile_definitions(doomcore PRIVATE
    DOOM_IMPLEMENTATION
    DOOM_IMPLEMENT_PRINT
    DOOM_IMPLEMENT_MALLOC
    DOOM_IMPLEMENT_FILE_IO
    DOOM_IMPLEMENT_GETTIME
    DOOM_IMPLEMENT_EXIT
    DOOM_IMPLEMENT_GETENV
)

target_link_libraries(doomcore
    android
    log
)
