cmake_minimum_required(VERSION 3.22)
project(hearth_d3 LANGUAGES C CXX)

include(FetchContent)

# Opt-in native AI runtime. Point this at the audited, exact upstream Git checkout.
if(NOT DEFINED HEARTH_LLAMA_SOURCE OR NOT EXISTS "${HEARTH_LLAMA_SOURCE}/tools/server/server-decision.cpp")
    message(FATAL_ERROR "HEARTH_LLAMA_SOURCE must name the pinned llama.cpp source checkout")
endif()
execute_process(COMMAND git -C "${HEARTH_LLAMA_SOURCE}" rev-parse HEAD
    OUTPUT_VARIABLE LLAMA_REV OUTPUT_STRIP_TRAILING_WHITESPACE RESULT_VARIABLE REV_STATUS)
if(NOT REV_STATUS EQUAL 0 OR NOT LLAMA_REV STREQUAL "efe3626b119ff81033e309c3ba07a770bef2c546")
    message(FATAL_ERROR "D3 prototype requires the pinned llama.cpp revision efe3626b119ff81033e309c3ba07a770bef2c546")
endif()
# HEAD alone does not identify the code being compiled when tracked files were changed locally.
execute_process(COMMAND git -C "${HEARTH_LLAMA_SOURCE}" diff --no-ext-diff --ignore-submodules=none --quiet HEAD --
    RESULT_VARIABLE LLAMA_DIRTY_STATUS)
if(NOT LLAMA_DIRTY_STATUS EQUAL 0)
    message(FATAL_ERROR "D3 prototype requires an unmodified pinned llama.cpp checkout")
endif()
# Hidden index flags can cause git diff to miss changes to tracked inputs.
execute_process(COMMAND git -C "${HEARTH_LLAMA_SOURCE}" ls-files -v
    OUTPUT_VARIABLE LLAMA_INDEX_FLAGS RESULT_VARIABLE LLAMA_INDEX_STATUS)
if(NOT LLAMA_INDEX_STATUS EQUAL 0 OR LLAMA_INDEX_FLAGS MATCHES "(^|\n)[a-zS] ")
    message(FATAL_ERROR "D3 prototype requires a checkout without assume-unchanged or skip-worktree files")
endif()
# Check ignored files as well: an extra CMake file or header can affect a build
# even if Git's normal status considers it an ignored build artifact. Build the
# prototype outside the source checkout; never delete the owner's files here.
execute_process(COMMAND git -C "${HEARTH_LLAMA_SOURCE}" ls-files --others --directory
    OUTPUT_VARIABLE LLAMA_EXTRA_FILES OUTPUT_STRIP_TRAILING_WHITESPACE RESULT_VARIABLE LLAMA_EXTRA_STATUS)
if(NOT LLAMA_EXTRA_STATUS EQUAL 0 OR NOT LLAMA_EXTRA_FILES STREQUAL "")
    message(FATAL_ERROR "D3 prototype requires a source checkout without extra untracked or ignored files; preserve them and use a separate clean checkout")
endif()

# Upgrade AGP RelWithDebInfo (-O2) to -O3 across Release and RelWithDebInfo so ggml NEON/i8mm/SME
# kernels get full loop vectorization and unrolling, and enforce 16 KiB ELF page alignment everywhere.
if(ANDROID)
    if(NOT CMAKE_BUILD_TYPE MATCHES "^(Release|RelWithDebInfo|MinSizeRel)$")
        set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
    endif()
    foreach(flag_var CMAKE_C_FLAGS_RELWITHDEBINFO CMAKE_CXX_FLAGS_RELWITHDEBINFO CMAKE_C_FLAGS_RELEASE CMAKE_CXX_FLAGS_RELEASE)
        if(DEFINED ${flag_var})
            string(REPLACE "-O2" "-O3" ${flag_var} "${${flag_var}}")
        endif()
    endforeach()
    # Avoid shipping the developer's checkout path through __FILE__ in GPU diagnostics.
    get_filename_component(HEARTH_SOURCE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." REALPATH)
    get_filename_component(HEARTH_LLAMA_ROOT "${HEARTH_LLAMA_SOURCE}" REALPATH)
    # CMake may shorten the macOS temporary path, and AGP hashes its build directory.
    string(REGEX REPLACE "^/private/tmp/" "/tmp/" HEARTH_LLAMA_ALIAS "${HEARTH_LLAMA_ROOT}")
    add_compile_options(-O3
        "-fdebug-compilation-dir=/hearth"
        "-ffile-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=/hearth-build"
        "-ffile-prefix-map=${HEARTH_LLAMA_ALIAS}=/llama.cpp"
        "-ffile-prefix-map=${HEARTH_SOURCE_ROOT}=/hearth"
        "-ffile-prefix-map=${HEARTH_LLAMA_ROOT}=/llama.cpp")
    set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
    set(CMAKE_MODULE_LINKER_FLAGS "${CMAKE_MODULE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
endif()

set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_USE_PREBUILT_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(HEARTH_REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../..")
set(HEARTH_GPU_VULKAN_ENABLED OFF)
set(HEARTH_GPU_OPENCL_ENABLED OFF)

# On Android ARM64, compile a full dynamic plugin stack (GGML_BACKEND_DL=ON):
#   1. All 7 ARM64 CPU ISA variants (armv8.0 .. armv8.6+i8mm .. armv9.2+sme) + Arm KleidiAI v1.24.0
#   2. Dynamic Vulkan 1.4 compute backend (libggml-vulkan.so) with OpSDot + KHR_cooperative_matrix
#   3. Dynamic Adreno OpenCL DP4A + MoE + XMEM backend (libggml-opencl.so) with zero DT_NEEDED on libOpenCL.so
if(ANDROID AND ANDROID_ABI STREQUAL "arm64-v8a")
    set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    unset(GGML_CPU_ARM_ARCH CACHE)

    # --- Optional override toggles (default ON for ARM64 release performance) ---
    option(HEARTH_ANDROID_VULKAN "Build dynamic ARM64 Vulkan compute backend" ON)
    option(HEARTH_ANDROID_OPENCL "Build dynamic ARM64 Adreno OpenCL compute backend" ON)

    if(HEARTH_ANDROID_VULKAN OR HEARTH_ANDROID_OPENCL)
        find_package(Python3 REQUIRED COMPONENTS Interpreter)
    endif()

    # --- 1. Vulkan 1.4 + SPIR-V Headers + Modern glslc ---
    if(HEARTH_ANDROID_VULKAN)
        FetchContent_Declare(
            hearth_vulkan_headers
            URL https://github.com/KhronosGroup/Vulkan-Headers/archive/d277a0a3cda9c682708c93279f0c72cd6b0ae3f3.tar.gz
            URL_HASH SHA256=cda011ecf44c32e281f11662933a02b42d5e1277243ebb2f1ebef8ee35876aae
        )
        FetchContent_Declare(
            hearth_spirv_headers
            URL https://github.com/KhronosGroup/SPIRV-Headers/archive/f6f78c717057ac7f5f3ea021f3f962aaf9d4da7e.tar.gz
            URL_HASH SHA256=310e2629c52ec63e37dcb01588283a685b639d4c01522bc91b282fd3b737c581
        )
        FetchContent_GetProperties(hearth_vulkan_headers)
        if(NOT hearth_vulkan_headers_POPULATED)
            FetchContent_Populate(hearth_vulkan_headers)
        endif()
        FetchContent_GetProperties(hearth_spirv_headers)
        if(NOT hearth_spirv_headers_POPULATED)
            FetchContent_Populate(hearth_spirv_headers)
        endif()

        # Header-only SPIRV-Headers CONFIG package for ggml-vulkan/CMakeLists.txt
        set(_spirv_cfg_dir "${CMAKE_CURRENT_BINARY_DIR}/spirv-headers-cmake")
        file(MAKE_DIRECTORY "${_spirv_cfg_dir}")
        file(WRITE "${_spirv_cfg_dir}/SPIRV-HeadersConfig.cmake"
            "if(NOT TARGET SPIRV-Headers::SPIRV-Headers)\n"
            "  add_library(SPIRV-Headers::SPIRV-Headers INTERFACE IMPORTED GLOBAL)\n"
            "  set_target_properties(SPIRV-Headers::SPIRV-Headers PROPERTIES\n"
            "    INTERFACE_INCLUDE_DIRECTORIES \"${hearth_spirv_headers_SOURCE_DIR}/include\")\n"
            "endif()\n"
        )
        set(SPIRV-Headers_DIR "${_spirv_cfg_dir}" CACHE PATH "" FORCE)

        # Locate glslc: prefer explicit HEARTH_GLSLC (e.g. modern shaderc v2026+ unlocking
        # GL_EXT_integer_dot_product & GL_KHR_cooperative_matrix), else NDK shader-tools glslc.
        set(_glslc_bin "")
        if(DEFINED HEARTH_GLSLC AND EXISTS "${HEARTH_GLSLC}")
            set(_glslc_bin "${HEARTH_GLSLC}")
        else()
            if(CMAKE_HOST_SYSTEM_NAME STREQUAL "Windows")
                set(_ndk_shader_dir "${ANDROID_NDK}/shader-tools/windows-x86_64/glslc.exe")
            elseif(CMAKE_HOST_SYSTEM_NAME STREQUAL "Darwin")
                set(_ndk_shader_dir "${ANDROID_NDK}/shader-tools/darwin-x86_64/glslc")
            else()
                set(_ndk_shader_dir "${ANDROID_NDK}/shader-tools/linux-x86_64/glslc")
            endif()
            if(EXISTS "${_ndk_shader_dir}")
                set(_glslc_bin "${_ndk_shader_dir}")
            else()
                find_program(_glslc_bin NAMES glslc NO_CMAKE_FIND_ROOT_PATH)
            endif()
        endif()

        set(_android_vulkan_lib "${CMAKE_SYSROOT}/usr/lib/aarch64-linux-android/${ANDROID_NATIVE_API_LEVEL}/libvulkan.so")
        if(NOT EXISTS "${_android_vulkan_lib}")
            set(_android_vulkan_lib "${CMAKE_SYSROOT}/usr/lib/aarch64-linux-android/28/libvulkan.so")
        endif()

        if(_glslc_bin AND EXISTS "${_android_vulkan_lib}")
            set(Vulkan_INCLUDE_DIR "${hearth_vulkan_headers_SOURCE_DIR}/include" CACHE PATH "" FORCE)
            set(Vulkan_LIBRARY "${_android_vulkan_lib}" CACHE FILEPATH "" FORCE)
            set(Vulkan_GLSLC_EXECUTABLE "${_glslc_bin}" CACHE FILEPATH "" FORCE)

            # Build a self-contained host toolchain for vulkan-shaders-gen so MinGW g++ produces
            # a standalone static .exe with zero missing-DLL errors inside Gradle's clean environment.
            find_program(_host_cc NAMES gcc clang cl NO_CMAKE_FIND_ROOT_PATH)
            find_program(_host_cxx NAMES g++ clang++ cl NO_CMAKE_FIND_ROOT_PATH)
            if(_host_cc AND _host_cxx)
                set(_host_tc "${CMAKE_CURRENT_BINARY_DIR}/hearth-host-toolchain.cmake")
                set(_host_extra_link "")
                if(CMAKE_HOST_SYSTEM_NAME STREQUAL "Windows" AND _host_cxx MATCHES "g\\+\\+")
                    set(_host_extra_link "set(CMAKE_EXE_LINKER_FLAGS \"-static -static-libgcc -static-libstdc++\")\n")
                endif()
                file(WRITE "${_host_tc}"
                    "set(CMAKE_BUILD_TYPE Release)\n"
                    "set(CMAKE_C_FLAGS \"-O2\")\n"
                    "set(CMAKE_CXX_FLAGS \"-O2\")\n"
                    "set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)\n"
                    "set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY NEVER)\n"
                    "set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE NEVER)\n"
                    "set(CMAKE_C_COMPILER \"${_host_cc}\")\n"
                    "set(CMAKE_CXX_COMPILER \"${_host_cxx}\")\n"
                    "${_host_extra_link}"
                )
                set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${_host_tc}" CACHE FILEPATH "" FORCE)
            endif()

            set(_vulkan_src "${HEARTH_LLAMA_SOURCE}/ggml/src/ggml-vulkan")
            set(_vulkan_patched_cpp "${CMAKE_CURRENT_BINARY_DIR}/vulkan-patched.cpp")
            execute_process(
                COMMAND "${Python3_EXECUTABLE}" "${HEARTH_REPO_ROOT}/scripts/ai/patch-vulkan-backend.py"
                    --source "${_vulkan_src}/ggml-vulkan.cpp"
                    --output "${_vulkan_patched_cpp}"
                COMMAND_ERROR_IS_FATAL ANY
            )

            set(GGML_VULKAN ON CACHE BOOL "" FORCE)
            set(HEARTH_GPU_VULKAN_ENABLED ON)
            message(STATUS "Hearth ARM64 GPU: Vulkan enabled (glslc=${_glslc_bin})")
        else()
            set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
            message(WARNING "Hearth ARM64 GPU: Vulkan disabled (glslc or libvulkan.so not found)")
        endif()
    else()
        set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
    endif()

    # --- 2. Adreno OpenCL DP4A + MoE + XMEM (Zero DT_NEEDED on libOpenCL.so) ---
    if(HEARTH_ANDROID_OPENCL)
        FetchContent_Declare(
            hearth_opencl_headers
            URL https://github.com/KhronosGroup/OpenCL-Headers/archive/669be0b6da0d23988025586045d9514d5a893bcd.tar.gz
            URL_HASH SHA256=10932a31d482566e15d4532e1530d7e0567f3f31ef8d1b6d5b6e40da9489f876
        )
        FetchContent_GetProperties(hearth_opencl_headers)
        if(NOT hearth_opencl_headers_POPULATED)
            FetchContent_Populate(hearth_opencl_headers)
        endif()

        set(_opencl_src "${HEARTH_LLAMA_SOURCE}/ggml/src/ggml-opencl")
        set(_opencl_shim_cpp "${CMAKE_CURRENT_BINARY_DIR}/opencl-shim.cpp")
        set(_opencl_patched_cpp "${CMAKE_CURRENT_BINARY_DIR}/opencl-patched.cpp")

        execute_process(
            COMMAND "${Python3_EXECUTABLE}" "${HEARTH_REPO_ROOT}/scripts/ai/generate-opencl-shim.py"
                --headers "${hearth_opencl_headers_SOURCE_DIR}"
                --source "${_opencl_src}/ggml-opencl.cpp"
                --source "${_opencl_src}/cl-program-cache.cpp"
                --source "${CMAKE_CURRENT_SOURCE_DIR}/common/opencl_loader.h"
                --output "${_opencl_shim_cpp}"
            COMMAND_ERROR_IS_FATAL ANY
        )
        execute_process(
            COMMAND "${Python3_EXECUTABLE}" "${HEARTH_REPO_ROOT}/scripts/ai/patch-opencl-backend.py"
                --source "${_opencl_src}/ggml-opencl.cpp"
                --output "${_opencl_patched_cpp}"
            COMMAND_ERROR_IS_FATAL ANY
        )

        add_library(hearth_opencl_driver STATIC "${_opencl_shim_cpp}")
        target_compile_features(hearth_opencl_driver PRIVATE cxx_std_17)
        target_include_directories(hearth_opencl_driver PRIVATE
            "${hearth_opencl_headers_SOURCE_DIR}"
            "${CMAKE_CURRENT_SOURCE_DIR}/common"
        )
        target_link_libraries(hearth_opencl_driver PUBLIC dl)

        set(OpenCL_INCLUDE_DIR "${hearth_opencl_headers_SOURCE_DIR}" CACHE PATH "" FORCE)
        set(OpenCL_LIBRARY hearth_opencl_driver CACHE STRING "" FORCE)
        set(GGML_OPENCL ON CACHE BOOL "" FORCE)
        set(GGML_OPENCL_EMBED_KERNELS ON CACHE BOOL "" FORCE)
        set(GGML_OPENCL_USE_ADRENO_KERNELS ON CACHE BOOL "" FORCE)
        set(GGML_OPENCL_USE_ADRENO_BIN_KERNELS OFF CACHE BOOL "" FORCE)
        set(GGML_OPENCL_PROFILING OFF CACHE BOOL "" FORCE)
        set(HEARTH_GPU_OPENCL_ENABLED ON)
        message(STATUS "Hearth ARM64 GPU: Adreno OpenCL dynamic zero-DT_NEEDED backend enabled")
    else()
        set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
    endif()
else()
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
    set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory("${HEARTH_LLAMA_SOURCE}" "${CMAKE_CURRENT_BINARY_DIR}/llama" EXCLUDE_FROM_ALL)

# Post-subdirectory wiring for dynamic GPU backends (leaves llama-cpp-d3 100% unmodified)
if(HEARTH_GPU_VULKAN_ENABLED AND TARGET ggml-vulkan)
    get_target_property(_vulkan_sources ggml-vulkan SOURCES)
    list(REMOVE_ITEM _vulkan_sources ggml-vulkan.cpp)
    set_property(TARGET ggml-vulkan PROPERTY SOURCES "${_vulkan_sources}")
    target_sources(ggml-vulkan PRIVATE "${_vulkan_patched_cpp}")
    target_include_directories(ggml-vulkan PRIVATE "${_vulkan_src}")
    target_link_libraries(ggml-vulkan PRIVATE SPIRV-Headers::SPIRV-Headers)
    set_target_properties(ggml-vulkan PROPERTIES
        LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    )
endif()

if(HEARTH_GPU_OPENCL_ENABLED AND TARGET ggml-opencl)
    get_target_property(_opencl_sources ggml-opencl SOURCES)
    list(REMOVE_ITEM _opencl_sources ggml-opencl.cpp)
    set_property(TARGET ggml-opencl PROPERTY SOURCES "${_opencl_sources}")
    target_sources(ggml-opencl PRIVATE "${_opencl_patched_cpp}")
    target_include_directories(ggml-opencl PRIVATE "${_opencl_src}")
    set_target_properties(ggml-opencl PROPERTIES
        LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
        CXX_VISIBILITY_PRESET hidden
        VISIBILITY_INLINES_HIDDEN ON
    )
endif()

# The session core is free of JNI and Android UI types, so host tests can link it directly.
add_library(hearth_d3_core STATIC d3_session.cpp d3_video_parts.cpp d3_image_limits.cpp svg_session.cpp)
target_compile_features(hearth_d3_core PRIVATE cxx_std_17)
target_compile_definitions(hearth_d3_core PRIVATE
    "HEARTH_LLAMA_REVISION=\"${LLAMA_REV}\""
    "HEARTH_REPACK_ENABLED=1"
)
if(GGML_CPU_KLEIDIAI)
    target_compile_definitions(hearth_d3_core PRIVATE "HEARTH_KLEIDIAI_ENABLED=1")
endif()
if(HEARTH_GPU_VULKAN_ENABLED)
    target_compile_definitions(hearth_d3_core PRIVATE "HEARTH_VULKAN_ENABLED=1")
endif()
if(HEARTH_GPU_OPENCL_ENABLED)
    target_compile_definitions(hearth_d3_core PRIVATE "HEARTH_OPENCL_ENABLED=1")
    target_include_directories(hearth_d3_core PRIVATE "${hearth_opencl_headers_SOURCE_DIR}")
endif()
target_include_directories(hearth_d3_core PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${HEARTH_LLAMA_SOURCE}/tools/server"
    "${HEARTH_LLAMA_SOURCE}/tools/mtmd"
    "${HEARTH_LLAMA_SOURCE}/common"
    "${HEARTH_LLAMA_SOURCE}/src"
)
target_link_libraries(hearth_d3_core PRIVATE server-context llama-common mtmd llama ggml vendor::stb z)
if(ANDROID)
    target_link_libraries(hearth_d3_core PRIVATE log dl)
endif()

if(ANDROID)
    add_library(hearth_d3 SHARED d3_jni.cpp svg_jni.cpp embedding_jni.cpp)
    target_compile_features(hearth_d3 PRIVATE cxx_std_17)
    target_compile_options(hearth_d3 PRIVATE -fvisibility=hidden -fstack-protector-strong)
    target_include_directories(hearth_d3 PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}"
        "${HEARTH_LLAMA_SOURCE}/ggml/include"
    )
    target_link_libraries(hearth_d3 PRIVATE hearth_d3_core log dl)
    # 16 KiB alignment + strict JNI-only export surface.
    target_link_options(hearth_d3 PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,--exclude-libs,ALL"
        "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    )
    # Ensure Gradle's externalNativeBuild packages every dynamic ARM64 CPU + GPU plugin alongside
    # libhearth_d3.so inside lib/arm64-v8a/ with 16 KiB ELF alignment.
    foreach(backend_plugin
        ggml-cpu-android_armv8.0_1
        ggml-cpu-android_armv8.2_1
        ggml-cpu-android_armv8.2_2
        ggml-cpu-android_armv8.6_1
        ggml-cpu-android_armv9.0_1
        ggml-cpu-android_armv9.2_1
        ggml-cpu-android_armv9.2_2
        ggml-vulkan
        ggml-opencl
    )
        if(TARGET ${backend_plugin})
            set_target_properties(${backend_plugin} PROPERTIES
                LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
            )
            add_dependencies(hearth_d3 ${backend_plugin})
        endif()
    endforeach()
endif()

# Command-line host/adb smoke binary; Gradle builds only hearth_d3 + backend plugins.
add_executable(d3_smoke d3_smoke.cpp)
target_compile_features(d3_smoke PRIVATE cxx_std_17)
target_link_libraries(d3_smoke PRIVATE hearth_d3_core)
if(ANDROID)
    target_link_options(d3_smoke PRIVATE "-Wl,-z,max-page-size=16384")
endif()

# Optional source-level contract fixtures; do not require model weights.
option(HEARTH_D3_CONTRACT_TESTS "Build D3 and Hearth AI core unit fixtures" OFF)
if(HEARTH_D3_CONTRACT_TESTS)
    add_executable(d3_question_validation_test d3_question_validation_test.cpp)
    target_compile_features(d3_question_validation_test PRIVATE cxx_std_17)
    target_include_directories(d3_question_validation_test PRIVATE "${HEARTH_LLAMA_SOURCE}/common")
    target_link_libraries(d3_question_validation_test PRIVATE llama-common)
    add_executable(d3_image_limits_test d3_image_limits_test.cpp d3_image_limits.cpp)
    target_compile_features(d3_image_limits_test PRIVATE cxx_std_17)
    target_link_libraries(d3_image_limits_test PRIVATE mtmd vendor::stb z)
    add_executable(hearth_ai_common_test hearth_ai_common_test.cpp)
    target_compile_features(hearth_ai_common_test PRIVATE cxx_std_17)
    target_include_directories(hearth_ai_common_test PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}"
        "${HEARTH_LLAMA_SOURCE}/ggml/include"
    )
endif()
