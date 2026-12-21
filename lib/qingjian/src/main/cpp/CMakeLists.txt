cmake_minimum_required(VERSION 3.18)

project(fcitx5-android-lib-qingjian VERSION ${VERSION_NAME} LANGUAGES CXX)

add_link_options("LINKER:--hash-style=gnu,--build-id=none")

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(fcitx5 REQUIRED CONFIG)
get_target_property(FCITX5_CMAKE_MODULES fcitx5::cmake INTERFACE_INCLUDE_DIRECTORIES)
set(CMAKE_MODULE_PATH ${FCITX5_CMAKE_MODULES} ${CMAKE_MODULE_PATH})

find_package(ECM MODULE)
find_package(Fcitx5Core MODULE)

set(nlohmann_json_DIR "${PREBUILT_DIR}/nlohmann_json/${ANDROID_ABI}/share/cmake/nlohmann_json")
find_package(nlohmann_json REQUIRED)

find_package(Threads REQUIRED)

# dummy target, matching the other native library modules
add_custom_target(cmake)

if(NOT DEFINED ANDROID_PLATFORM_LEVEL)
    set(ANDROID_PLATFORM_LEVEL ${ANDROID_NATIVE_API_LEVEL})
endif()
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(QINGJIAN_RUST_TARGET aarch64-linux-android)
    set(QINGJIAN_RUST_CC aarch64-linux-android${ANDROID_PLATFORM_LEVEL}-clang)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(QINGJIAN_RUST_TARGET armv7-linux-androideabi)
    set(QINGJIAN_RUST_CC armv7a-linux-androideabi${ANDROID_PLATFORM_LEVEL}-clang)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(QINGJIAN_RUST_TARGET x86_64-linux-android)
    set(QINGJIAN_RUST_CC x86_64-linux-android${ANDROID_PLATFORM_LEVEL}-clang)
else()
    message(FATAL_ERROR "qingjian bridge has no Rust target mapping for Android ABI '${ANDROID_ABI}'")
endif()
string(REPLACE "-" "_" QINGJIAN_RUST_ENV_TARGET "${QINGJIAN_RUST_TARGET}")
string(TOUPPER "${QINGJIAN_RUST_ENV_TARGET}" QINGJIAN_RUST_TARGET_UPPER)

find_program(CARGO cargo HINTS "$ENV{HOME}/.cargo/bin" REQUIRED)
file(GLOB QINGJIAN_NDK_TOOLCHAINS
    LIST_DIRECTORIES true
    "${CMAKE_ANDROID_NDK}/toolchains/llvm/prebuilt/*")
list(GET QINGJIAN_NDK_TOOLCHAINS 0 QINGJIAN_NDK_TOOLCHAIN)
if(WIN32)
    set(QINGJIAN_RUST_LINKER "${QINGJIAN_NDK_TOOLCHAIN}/bin/${QINGJIAN_RUST_CC}.cmd")
    set(QINGJIAN_RUST_AR "${QINGJIAN_NDK_TOOLCHAIN}/bin/llvm-ar.exe")
else()
    set(QINGJIAN_RUST_LINKER "${QINGJIAN_NDK_TOOLCHAIN}/bin/${QINGJIAN_RUST_CC}")
    set(QINGJIAN_RUST_AR "${QINGJIAN_NDK_TOOLCHAIN}/bin/llvm-ar")
endif()
set(QINGJIAN_RUST_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../rust")
set(QINGJIAN_CARGO_TARGET_DIR "${QINGJIAN_RUST_DIR}/target")
set(QINGJIAN_BRIDGE_LIB
    "${QINGJIAN_CARGO_TARGET_DIR}/${QINGJIAN_RUST_TARGET}/release/libqingjian_bridge.a")

add_custom_target(qingjian_bridge_build
    COMMAND ${CMAKE_COMMAND} -E env
        "RUSTUP_TOOLCHAIN=1.100.0"
        "CARGO_TARGET_DIR=${QINGJIAN_CARGO_TARGET_DIR}"
        "CC_${QINGJIAN_RUST_ENV_TARGET}=${QINGJIAN_RUST_LINKER}"
        "AR_${QINGJIAN_RUST_ENV_TARGET}=${QINGJIAN_RUST_AR}"
        "CARGO_TARGET_${QINGJIAN_RUST_TARGET_UPPER}_LINKER=${QINGJIAN_RUST_LINKER}"
        "${CARGO}" build --release --locked --target "${QINGJIAN_RUST_TARGET}"
        --manifest-path "${QINGJIAN_RUST_DIR}/Cargo.toml"
    BYPRODUCTS "${QINGJIAN_BRIDGE_LIB}"
    WORKING_DIRECTORY "${QINGJIAN_RUST_DIR}"
    COMMENT "Building qingjian Rust bridge for ${ANDROID_ABI}"
    VERBATIM)

add_library(qingjian_bridge STATIC IMPORTED GLOBAL)
set_target_properties(qingjian_bridge PROPERTIES IMPORTED_LOCATION "${QINGJIAN_BRIDGE_LIB}")

add_library(qingjian MODULE
    factory.cpp
    qingjian.cpp
    ipc/connection.cpp
    key/mapping.cpp
    settings/command.cpp
)

target_include_directories(qingjian PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_compile_definitions(qingjian PRIVATE QINGJIAN_HAS_CUSTOM_IM_INFO)
target_link_libraries(qingjian PRIVATE
    Fcitx5::Core
    nlohmann_json::nlohmann_json
    Threads::Threads
    qingjian_bridge
    dl
    log
    m
)
add_dependencies(qingjian qingjian_bridge_build)

install(TARGETS qingjian LIBRARY DESTINATION "${CMAKE_INSTALL_LIBDIR}/fcitx5")
install(FILES data/addon/qingjian.conf DESTINATION "${FCITX_INSTALL_PKGDATADIR}/addon" COMPONENT config)
install(FILES data/inputmethod/qingjian.conf DESTINATION "${FCITX_INSTALL_DATADIR}/fcitx5/inputmethod" COMPONENT config)

# The small sample dictionary keeps the module self-testable. A real build replaces it with the
# pinned dict.qj / zhangju-lite.qjm fetched by tools/fetch-qingjian-data.sh.
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/dict.qj")
    install(FILES "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/dict.qj"
        DESTINATION "${FCITX_INSTALL_DATADIR}/qingjian" COMPONENT config)
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/dict.tsv")
    install(FILES "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/dict.tsv"
        DESTINATION "${FCITX_INSTALL_DATADIR}/qingjian" COMPONENT config)
endif()
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/zhangju-lite.qjm")
    install(FILES "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/zhangju-lite.qjm"
        DESTINATION "${FCITX_INSTALL_DATADIR}/qingjian" COMPONENT config)
endif()
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/english.qj")
    install(FILES "${CMAKE_CURRENT_SOURCE_DIR}/../../../data/english.qj"
        DESTINATION "${FCITX_INSTALL_DATADIR}/qingjian" COMPONENT config)
endif()
