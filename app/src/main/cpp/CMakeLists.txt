cmake_minimum_required(VERSION 3.22.1)
project(turbomp3 C)

# LAME 3.99.5 (LGPL) encoder sources, vendored in ./lame. The mp3 decoder (mpglib) is not used.
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/*.c)

add_library(turbomp3 SHARED lame_jni.c ${LAME_SOURCES})

target_include_directories(turbomp3 PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/lame)

target_compile_definitions(turbomp3 PRIVATE STDC_HEADERS HAVE_STDINT_H)
target_compile_options(turbomp3 PRIVATE -O2 -w)

# 16 KB page alignment for Android 15+ devices
target_link_options(turbomp3 PRIVATE "-Wl,-z,max-page-size=16384")

if (ANDROID)
    find_library(log-lib log)
    target_link_libraries(turbomp3 ${log-lib} m)
else ()
    find_package(JNI REQUIRED)
    target_include_directories(turbomp3 PRIVATE ${JNI_INCLUDE_DIRS})
    target_link_libraries(turbomp3 m)
endif ()
