cmake_minimum_required(VERSION 3.22)
project(hearth_editor VERSION 0.1.0 LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
include(CTest)
if(ANDROID)
    # Use a stable directory for compiler diagnostics and native debug information.
    # These paths also contribute to ELF build IDs before stripping.
    add_compile_options("-ffile-prefix-map=${CMAKE_SOURCE_DIR}=/hearth"
                        "-ffile-prefix-map=${CMAKE_ANDROID_NDK}=/android-ndk"
                        "-fdebug-compilation-dir=/hearth")
    # Match the 16 KiB LOAD alignment of the pinned FFmpeg binaries supplied
    # to an Android build; check the resulting ELF segments before packaging.
    add_link_options(-Wl,-z,max-page-size=16384)
endif()

add_library(hearth_foundation STATIC foundation/src/foundation.cpp foundation/src/pcm.cpp)
target_include_directories(hearth_foundation PUBLIC foundation/include)
target_compile_options(hearth_foundation PRIVATE -Wall -Wextra -Werror)

add_library(hearth_photo SHARED photo/src/photo.cpp)
target_include_directories(hearth_photo PUBLIC photo/include foundation/include)
target_link_libraries(hearth_photo PRIVATE hearth_foundation)
target_compile_options(hearth_photo PRIVATE -Wall -Wextra -Werror)
# Blend modes and brush coverage use IEEE double arithmetic; forbidding fused
# multiply-add keeps host (x86-64/arm64) and Android arm64 results identical.
target_sources(hearth_photo PRIVATE photo/src/photo_layers.cpp photo/src/photo_filters.cpp
    photo/src/photo_pipeline.cpp)
set_source_files_properties(photo/src/photo_layers.cpp photo/src/photo_filters.cpp
    PROPERTIES COMPILE_OPTIONS -ffp-contract=off)
if(ANDROID)
    # Gradle's debug variant adds no optimization flag, and the pixel loops run on
    # 12-megapixel photos: keep the debug symbols but compile the photo engine at -O2.
    target_compile_options(hearth_photo PRIVATE $<$<CONFIG:Debug>:-O2>)
endif()

option(HEARTH_BUILD_JNI "Build JVM/Android JNI bridges" ON)
if(HEARTH_BUILD_JNI)
    if(NOT ANDROID)
        find_path(HEARTH_JNI_INCLUDE jni.h HINTS "$ENV{JAVA_HOME}/include" REQUIRED)
        if(APPLE)
            set(HEARTH_JNI_PLATFORM_SUFFIX darwin)
        elseif(WIN32)
            set(HEARTH_JNI_PLATFORM_SUFFIX win32)
        else()
            set(HEARTH_JNI_PLATFORM_SUFFIX linux)
        endif()
        find_path(HEARTH_JNI_PLATFORM jni_md.h
            HINTS "$ENV{JAVA_HOME}/include/${HEARTH_JNI_PLATFORM_SUFFIX}" REQUIRED)
    endif()
    add_library(hearth_photo_binding SHARED bindings/native/photo_jni.cpp)
    # PhotoLayerNativeBridge and PhotoPipelineNativeBridge load this same library.
    target_sources(hearth_photo_binding PRIVATE bindings/native/photo_layers_jni.cpp
        bindings/native/photo_pipeline_jni.cpp)
    target_include_directories(hearth_photo_binding PRIVATE photo/include foundation/include)
    if(NOT ANDROID)
        target_include_directories(hearth_photo_binding PRIVATE ${HEARTH_JNI_INCLUDE} ${HEARTH_JNI_PLATFORM})
    endif()
    target_link_libraries(hearth_photo_binding PRIVATE hearth_photo)
    target_compile_options(hearth_photo_binding PRIVATE -Wall -Wextra -Werror)
endif()

add_library(hearth_audio_ai SHARED
    audio-ai/src/asr_api.cpp
    audio-ai/src/text_translation_api.cpp
    audio-ai/legacy/common/json_utils.cpp
    audio-ai/legacy/common/engine_interface.cpp)
target_include_directories(hearth_audio_ai PUBLIC audio-ai/include foundation/include)
target_link_libraries(hearth_audio_ai PRIVATE hearth_foundation ${CMAKE_DL_LIBS})
target_compile_options(hearth_audio_ai PRIVATE -Wall -Wextra -Werror)

add_library(hearth_legacy_asr_adapter SHARED
    audio-ai/src/v1_adapter.cpp
    audio-ai/legacy/common/json_utils.cpp
    audio-ai/legacy/common/engine_interface.cpp)
target_include_directories(hearth_legacy_asr_adapter PRIVATE audio-ai/include foundation/include)
target_link_libraries(hearth_legacy_asr_adapter PRIVATE hearth_foundation ${CMAKE_DL_LIBS})
target_compile_options(hearth_legacy_asr_adapter PRIVATE -Wall -Wextra -Werror)

option(HEARTH_BUILD_MARIAN "Build the optional ONNX Runtime Marian translator plugin" OFF)
if(HEARTH_BUILD_MARIAN)
    set(HEARTH_ORT_INCLUDE "" CACHE PATH "Directory containing onnxruntime/onnxruntime_c_api.h")
    set(HEARTH_ORT_LIBRARY "" CACHE FILEPATH "Pinned ONNX Runtime shared library")
    if(NOT EXISTS "${HEARTH_ORT_INCLUDE}/onnxruntime/onnxruntime_c_api.h" OR
       NOT EXISTS "${HEARTH_ORT_LIBRARY}")
        message(FATAL_ERROR "HEARTH_BUILD_MARIAN requires pinned HEARTH_ORT_INCLUDE and HEARTH_ORT_LIBRARY")
    endif()
    add_library(hearth_onnxruntime SHARED IMPORTED)
    set_target_properties(hearth_onnxruntime PROPERTIES IMPORTED_LOCATION "${HEARTH_ORT_LIBRARY}")
    add_library(hearth_marian_text SHARED
        audio-ai/src/marian_text_plugin.cpp
        audio-ai/legacy/marian/marian_engine.cpp
        audio-ai/legacy/marian/marian_tokenizer.cpp
        audio-ai/legacy/common/json_utils.cpp
        audio-ai/legacy/common/engine_interface.cpp)
    target_include_directories(hearth_marian_text PRIVATE audio-ai/include foundation/include
        "${HEARTH_ORT_INCLUDE}")
    target_link_libraries(hearth_marian_text PRIVATE hearth_foundation hearth_onnxruntime)
    target_compile_options(hearth_marian_text PRIVATE -Wall -Wextra -Werror)
endif()

option(HEARTH_BUILD_MEDIA "Build the FFmpeg-backed media library" ON)
if(HEARTH_BUILD_MEDIA)
    if(ANDROID)
        set(HEARTH_FFMPEG_ANDROID_ROOT "" CACHE PATH
            "Existing project/module that supplies pinned FFmpeg headers and arm64 libraries")
        if(NOT HEARTH_FFMPEG_ANDROID_ROOT)
            message(FATAL_ERROR "HEARTH_FFMPEG_ANDROID_ROOT is required for Android media builds")
        endif()
        set(_ffmpeg_headers "${HEARTH_FFMPEG_ANDROID_ROOT}/src/main/cpp/ffmpeg/include")
        set(_ffmpeg_libs "${HEARTH_FFMPEG_ANDROID_ROOT}/src/main/jniLibs/${ANDROID_ABI}")
        foreach(_component avformat avcodec avfilter swscale swresample avutil)
            set(_library "${_ffmpeg_libs}/lib${_component}.so")
            if(NOT EXISTS "${_library}")
                message(FATAL_ERROR "Pinned FFmpeg library missing: ${_library}")
            endif()
            add_library("hearth_ffmpeg_${_component}" SHARED IMPORTED)
            set_target_properties("hearth_ffmpeg_${_component}" PROPERTIES IMPORTED_LOCATION "${_library}")
            list(APPEND _ffmpeg_targets "hearth_ffmpeg_${_component}")
        endforeach()
        if(NOT EXISTS "${_ffmpeg_headers}/libavformat/avformat.h")
            message(FATAL_ERROR "Pinned FFmpeg headers missing: ${_ffmpeg_headers}")
        endif()
    else()
        find_package(PkgConfig REQUIRED)
        pkg_check_modules(FFMPEG REQUIRED IMPORTED_TARGET
            libavformat libavcodec libavfilter libswscale libswresample libavutil)
        set(_ffmpeg_targets PkgConfig::FFMPEG)
    endif()
    add_library(hearth_image_media SHARED
        image-media/src/media_api.cpp
        image-media/src/video_trim.cpp
        image-media/legacy/media/media_engine.cpp
        image-media/legacy/ffmpeg/ffmpeg_pipeline.cpp
        image-media/legacy/common/json_utils.cpp
        image-media/legacy/common/engine_interface.cpp
        image-media/legacy/common/logging.cpp)
    target_compile_definitions(hearth_image_media PRIVATE FFMPEG_AVAILABLE=1)
    target_include_directories(hearth_image_media PUBLIC image-media/include foundation/include
        PRIVATE image-media/legacy/media image-media/legacy/ffmpeg image-media/legacy/common)
    if(ANDROID)
        target_include_directories(hearth_image_media PRIVATE "${_ffmpeg_headers}")
        target_link_libraries(hearth_image_media PRIVATE log)
    endif()
    target_link_libraries(hearth_image_media PRIVATE hearth_foundation ${_ffmpeg_targets})
    target_compile_options(hearth_image_media PRIVATE -Wall -Wextra -Wno-unused-parameter -Wno-deprecated-declarations)
endif()

if(HEARTH_BUILD_JNI AND HEARTH_BUILD_MEDIA)
    add_library(hearth_video_binding SHARED bindings/native/video_trim_jni.cpp)
    target_include_directories(hearth_video_binding PRIVATE image-media/include foundation/include)
    if(NOT ANDROID)
        target_include_directories(hearth_video_binding PRIVATE ${HEARTH_JNI_INCLUDE} ${HEARTH_JNI_PLATFORM})
    endif()
    target_link_libraries(hearth_video_binding PRIVATE hearth_image_media)
    target_compile_options(hearth_video_binding PRIVATE -Wall -Wextra -Werror)
    add_library(hearth_binding SHARED bindings/native/jni.cpp)
    target_include_directories(hearth_binding PRIVATE audio-ai/include image-media/include
        foundation/include)
    if(NOT ANDROID)
        target_include_directories(hearth_binding PRIVATE ${HEARTH_JNI_INCLUDE} ${HEARTH_JNI_PLATFORM})
    endif()
    target_link_libraries(hearth_binding PRIVATE hearth_audio_ai hearth_image_media)
    target_compile_options(hearth_binding PRIVATE -Wall -Wextra -Werror)
endif()

if(BUILD_TESTING)
    find_package(Python3 COMPONENTS Interpreter REQUIRED)
    add_test(NAME source_copy_integrity
        COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/scripts/verify-source-copies.py)
    add_executable(pcm_contract_test tests/pcm_contract_test.cpp)
    target_link_libraries(pcm_contract_test PRIVATE hearth_foundation)
    add_test(NAME pcm_contract COMMAND pcm_contract_test)
    add_executable(photo_contract_test tests/photo_contract_test.cpp)
    target_link_libraries(photo_contract_test PRIVATE hearth_photo)
    add_test(NAME photo_contract COMMAND photo_contract_test)
    add_executable(photo_layers_contract_test tests/photo_layers_contract_test.cpp)
    target_link_libraries(photo_layers_contract_test PRIVATE hearth_photo)
    target_compile_options(photo_layers_contract_test PRIVATE -Wall -Wextra -Werror -ffp-contract=off)
    add_test(NAME photo_layers_contract COMMAND photo_layers_contract_test)
    add_executable(photo_filters_contract_test tests/photo_filters_contract_test.cpp)
    target_link_libraries(photo_filters_contract_test PRIVATE hearth_photo)
    target_compile_options(photo_filters_contract_test PRIVATE -Wall -Wextra -Werror -ffp-contract=off)
    add_test(NAME photo_filters_contract COMMAND photo_filters_contract_test)
    add_executable(photo_pipeline_contract_test tests/photo_pipeline_contract_test.cpp)
    target_link_libraries(photo_pipeline_contract_test PRIVATE hearth_photo)
    target_compile_options(photo_pipeline_contract_test PRIVATE -Wall -Wextra -Werror -ffp-contract=off)
    add_test(NAME photo_pipeline_contract COMMAND photo_pipeline_contract_test)
    add_library(hearth_fixture_asr SHARED tests/fixture_asr_plugin.cpp)
    target_include_directories(hearth_fixture_asr PRIVATE audio-ai/include foundation/include)
    add_library(hearth_fixture_asr_v1 SHARED tests/fixture_asr_v1.cpp)
    target_include_directories(hearth_fixture_asr_v1 PRIVATE audio-ai/compat)
    add_library(hearth_fixture_text SHARED tests/fixture_text_plugin.cpp)
    target_include_directories(hearth_fixture_text PRIVATE audio-ai/include foundation/include)
    add_executable(asr_contract_test tests/asr_contract_test.cpp)
    target_link_libraries(asr_contract_test PRIVATE hearth_audio_ai)
    add_test(NAME asr_contract COMMAND asr_contract_test $<TARGET_FILE:hearth_fixture_asr>
        $<TARGET_FILE:hearth_legacy_asr_adapter> $<TARGET_FILE:hearth_fixture_asr_v1>)
    add_executable(text_contract_test tests/text_contract_test.cpp)
    target_link_libraries(text_contract_test PRIVATE hearth_audio_ai)
    add_test(NAME text_contract COMMAND text_contract_test $<TARGET_FILE:hearth_fixture_text>)
    if(HEARTH_BUILD_MARIAN)
        set(HEARTH_MARIAN_RU_EN_MODEL_DIR "" CACHE PATH "Optional pinned Russian-to-English Marian model fixture")
        set(HEARTH_MARIAN_EN_AR_MODEL_DIR "" CACHE PATH "Optional pinned English-to-Arabic Marian model fixture")
        if(HEARTH_MARIAN_RU_EN_MODEL_DIR OR HEARTH_MARIAN_EN_AR_MODEL_DIR)
            add_executable(marian_integration_test tests/marian_integration_test.cpp)
            target_link_libraries(marian_integration_test PRIVATE hearth_audio_ai)
            if(HEARTH_MARIAN_RU_EN_MODEL_DIR)
                add_test(NAME marian_ru_en COMMAND marian_integration_test
                    $<TARGET_FILE:hearth_marian_text> "${HEARTH_MARIAN_RU_EN_MODEL_DIR}"
                    ru en "Привет, мир.")
            endif()
            if(HEARTH_MARIAN_EN_AR_MODEL_DIR)
                add_test(NAME marian_en_ar COMMAND marian_integration_test
                    $<TARGET_FILE:hearth_marian_text> "${HEARTH_MARIAN_EN_AR_MODEL_DIR}"
                    en ar "Hello, world.")
            endif()
        endif()
    endif()
    if(HEARTH_BUILD_MEDIA)
        add_executable(video_trim_contract_test tests/video_trim_contract_test.cpp)
        target_link_libraries(video_trim_contract_test PRIVATE hearth_image_media)
        add_test(NAME video_trim_contract COMMAND video_trim_contract_test)
        add_executable(video_audio_mix_contract_test tests/video_audio_mix_contract_test.cpp)
        target_link_libraries(video_audio_mix_contract_test PRIVATE hearth_image_media)
        add_test(NAME video_audio_mix_contract COMMAND video_audio_mix_contract_test)
        add_executable(video_sequence_contract_test tests/video_sequence_contract_test.cpp)
        target_link_libraries(video_sequence_contract_test PRIVATE hearth_image_media)
        add_test(NAME video_sequence_contract COMMAND video_sequence_contract_test)
        add_executable(media_contract_test tests/media_contract_test.cpp)
        target_link_libraries(media_contract_test PRIVATE hearth_image_media)
        add_test(NAME media_contract COMMAND media_contract_test)
    endif()
endif()
