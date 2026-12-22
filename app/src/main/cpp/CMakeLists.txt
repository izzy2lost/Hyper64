# SPDX-License-Identifier: GPL-2.0-only
cmake_minimum_required(VERSION 3.22.1)
project(hyper64 C)

# Single-driver MAME libretro core, built from third_party/mame by the app's buildMameCore task.
add_library(mame SHARED IMPORTED)
set_target_properties(mame PROPERTIES
    IMPORTED_LOCATION "${MAME_LIB_DIR}/${ANDROID_ABI}/libmame.so"
    # The core has no SONAME; link it as -lmame so the bridge needs "libmame.so", not a path.
    IMPORTED_NO_SONAME TRUE)

add_library(hyper SHARED bridge.c)
target_compile_options(hyper PRIVATE -O3 -Wall -Werror)
target_link_options(hyper PRIVATE -Wl,--no-undefined)
target_link_libraries(hyper PRIVATE mame android log aaudio EGL GLESv2)
