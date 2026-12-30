cmake_minimum_required(VERSION 3.22.1)
project(keyvoice_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

set(KEYVOICE_LLAMA_PATCH_SCRIPT "${CMAKE_CURRENT_SOURCE_DIR}/patches/patch_llama_zenz.cmake")

FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG b13792
    GIT_SHALLOW TRUE
    PATCH_COMMAND ${CMAKE_COMMAND} -DLLAMA_SRC_DIR=<SOURCE_DIR> -P "${KEYVOICE_LLAMA_PATCH_SCRIPT}"
)
FetchContent_MakeAvailable(llama_cpp)

# 既存の FetchContent キャッシュがある場合でも確実にパッチが適用された状態を保証する（冪等）
execute_process(
    COMMAND ${CMAKE_COMMAND} -DLLAMA_SRC_DIR=${llama_cpp_SOURCE_DIR} -P "${KEYVOICE_LLAMA_PATCH_SCRIPT}"
    RESULT_VARIABLE PATCH_RES
)
if(NOT PATCH_RES EQUAL 0)
    message(FATAL_ERROR "Failed to apply KeyVoice zenz tokenizer patch to llama.cpp")
endif()

# Debugでも行列演算を担うC/C++コードは最適化し、実機で整形・変換速度を実用レベルに保つ。
foreach(target ggml-base ggml-cpu)
    target_compile_options(${target} PRIVATE "$<$<AND:$<CONFIG:Debug>,$<COMPILE_LANGUAGE:C,CXX>>:-O3>")
endforeach()

add_library(keyvoice_llama SHARED llama_jni.cpp)

target_link_libraries(
    keyvoice_llama
    PRIVATE
    llama
    android
    log
)
