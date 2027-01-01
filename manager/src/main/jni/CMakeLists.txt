cmake_minimum_required(VERSION 3.31)

project("shizuku")

set(CMAKE_CXX_STANDARD 17)

add_compile_options(-Werror=format -fdata-sections -ffunction-sections -fno-exceptions -fno-rtti -fno-threadsafe-statics)

if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    message("Builing Release...")

    add_compile_options(-Os -flto -fvisibility=hidden -fvisibility-inlines-hidden)
    add_link_options(-flto -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,--strip-all)
else ()
    message("Builing Debug...")

    add_definitions(-DDEBUG)
endif ()

find_package(boringssl REQUIRED CONFIG)
find_package(cxx REQUIRED CONFIG)

# Native functionality is implemented in the Rust static library. Each Android ABI
# gets its own build using the NDK toolchain selected by externalNativeBuild.
find_program(CARGO_EXECUTABLE cargo REQUIRED)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(RUST_TARGET "aarch64-linux-android")
elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
    set(RUST_TARGET "armv7-linux-androideabi")
elseif (ANDROID_ABI STREQUAL "x86")
    set(RUST_TARGET "i686-linux-android")
elseif (ANDROID_ABI STREQUAL "x86_64")
    set(RUST_TARGET "x86_64-linux-android")
else ()
    message(FATAL_ERROR "Unsupported Android ABI for Rust: ${ANDROID_ABI}")
endif ()

set(RUST_CARGO_FEATURE_ARGS)
if (CMAKE_BUILD_TYPE STREQUAL "Debug")
    list(APPEND RUST_CARGO_FEATURE_ARGS --features debug-starter)
endif ()

set(RUST_CRATE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../rust/native")
set(RUST_CARGO_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/cargo-target")
set(RUST_NATIVE_LIBRARY "${RUST_CARGO_TARGET_DIR}/${RUST_TARGET}/release/libshizuku_native.a")

add_custom_command(
        OUTPUT "${RUST_NATIVE_LIBRARY}"
        COMMAND ${CMAKE_COMMAND} -E env
                "CARGO_TARGET_DIR=${RUST_CARGO_TARGET_DIR}"
                ${CARGO_EXECUTABLE} build
                --manifest-path "${RUST_CRATE_DIR}/Cargo.toml"
                --release
                --target "${RUST_TARGET}"
                ${RUST_CARGO_FEATURE_ARGS}
        WORKING_DIRECTORY "${RUST_CRATE_DIR}"
        DEPENDS
                "${RUST_CRATE_DIR}/Cargo.toml"
                "${RUST_CRATE_DIR}/Cargo.lock"
                "${RUST_CRATE_DIR}/src/lib.rs"
                "${RUST_CRATE_DIR}/src/misc.rs"
                "${RUST_CRATE_DIR}/src/selinux.rs"
                "${RUST_CRATE_DIR}/src/starter.rs"
                "${RUST_CRATE_DIR}/src/adb_pairing.rs"
        COMMENT "Building Shizuku Rust native helpers for ${RUST_TARGET}"
        VERBATIM
)

add_custom_target(shizuku_rust_build DEPENDS "${RUST_NATIVE_LIBRARY}")
add_library(shizuku_rust STATIC IMPORTED GLOBAL)
set_target_properties(shizuku_rust PROPERTIES IMPORTED_LOCATION "${RUST_NATIVE_LIBRARY}")
add_dependencies(shizuku_rust shizuku_rust_build)

# JNI registration and Java-array marshalling stay in small C++ boundary files.
# Process, SELinux, filesystem, cgroup, and cryptographic implementations live in Rust.
add_executable(libshizuku.so
        starter.cpp helper.cpp)

target_link_libraries(libshizuku.so log dl shizuku_rust boringssl::crypto_static)

if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_custom_command(TARGET libshizuku.so POST_BUILD
            COMMAND ${CMAKE_STRIP} --remove-section=.comment "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}/libshizuku.so")
endif ()

add_library(adb SHARED
        adb_pairing.cpp)

target_link_libraries(adb log shizuku_rust boringssl::crypto_static cxx::cxx)

if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_custom_command(TARGET adb POST_BUILD
            COMMAND ${CMAKE_STRIP} --remove-section=.comment "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}/libadb.so")
endif ()
