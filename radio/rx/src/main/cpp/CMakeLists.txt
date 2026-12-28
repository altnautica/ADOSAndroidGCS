# SPDX-License-Identifier: GPL-3.0-only
#
# Phone-radio WFB library: libsodium + the vendored WFB receive and transmit
# cores, wrapped by the JNI bridges in wfb_receiver_jni.cpp and
# wfb_transmitter_jni.cpp; and the over-the-air bind: key generation
# (bind_keys.cpp) and the bind tunnel's lwIP endpoint (bind_tunnel.cpp).

cmake_minimum_required(VERSION 3.22.1)
project(ados_wfbrx C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(VENDOR ${CMAKE_CURRENT_SOURCE_DIR}/vendor)

# Unreferenced code (the vendored command-line capture class) is dropped at
# link time; see compat/pcap.h.
add_compile_options(-ffunction-sections -fdata-sections)

# ------------------------------------------------------------------ libsodium
set(SODIUM_ROOT ${VENDOR}/libsodium/src/libsodium)
set(SODIUM_GEN ${CMAKE_CURRENT_BINARY_DIR}/sodium-gen)
set(VERSION 1.0.22)
set(SODIUM_LIBRARY_VERSION_MAJOR 26)
set(SODIUM_LIBRARY_VERSION_MINOR 4)
set(SODIUM_LIBRARY_MINIMAL_DEF "")
configure_file(${SODIUM_ROOT}/include/sodium/version.h.in ${SODIUM_GEN}/sodium/version.h @ONLY)

file(GLOB_RECURSE SODIUM_SOURCES CONFIGURE_DEPENDS ${SODIUM_ROOT}/*.c)
add_library(sodium STATIC ${SODIUM_SOURCES})
# The generated version.h includes "export.h" from include/sodium, so that
# directory is public too.
target_include_directories(sodium
    PUBLIC ${SODIUM_GEN} ${SODIUM_ROOT}/include ${SODIUM_ROOT}/include/sodium
    PRIVATE ${SODIUM_GEN}/sodium)
target_compile_definitions(sodium
    PUBLIC SODIUM_STATIC=1
    PRIVATE
        _GNU_SOURCE=1 CONFIGURED=1
        NATIVE_LITTLE_ENDIAN=1
        HAVE_ATOMIC_OPS=1 HAVE_C11_MEMORY_FENCES=1 HAVE_GCC_MEMORY_FENCES=1
        HAVE_INLINE_ASM=1 HAVE_INTTYPES_H=1 HAVE_STDINT_H=1
        HAVE_CLOCK_GETTIME=1 HAVE_GETPID=1 HAVE_MADVISE=1 HAVE_MLOCK=1 HAVE_MMAP=1
        HAVE_MPROTECT=1 HAVE_NANOSLEEP=1 HAVE_POSIX_MEMALIGN=1 HAVE_PTHREAD=1
        HAVE_PTHREAD_PRIO_INHERIT=1 HAVE_RAISE=1 HAVE_SYSCONF=1 HAVE_SYS_AUXV_H=1
        HAVE_SYS_MMAN_H=1 HAVE_SYS_PARAM_H=1 HAVE_SYS_RANDOM_H=1 HAVE_WEAK_SYMBOLS=1
        TLS=_Thread_local)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_definitions(sodium PRIVATE HAVE_TI_MODE=1 HAVE_ARMCRYPTO=1)
elseif(ANDROID_ABI STREQUAL "x86_64")
    target_compile_definitions(sodium PRIVATE
        HAVE_TI_MODE=1 HAVE_CPUID=1 HAVE_MMINTRIN_H=1 HAVE_EMMINTRIN_H=1 HAVE_PMMINTRIN_H=1
        HAVE_TMMINTRIN_H=1 HAVE_SMMINTRIN_H=1 HAVE_AVXINTRIN_H=1 HAVE_AVX2INTRIN_H=1
        HAVE_AVX512FINTRIN_H=1 HAVE_WMMINTRIN_H=1 HAVE_RDRAND=1)
endif()
target_compile_options(sodium PRIVATE
    -fvisibility=hidden -fno-strict-aliasing -fno-strict-overflow -fwrapv
    -Wno-unused-function -Wno-unknown-pragmas)

# ------------------------------------------------------------------ WFB receive and transmit core
# tx.cpp's command-line half (its main and the socket loops only main uses)
# sits behind __WFB_TX_SHARED_LIBRARY__, a recorded local patch
# (THIRD_PARTY_NOTICES.md), as rx.cpp's sits behind __WFB_RX_SHARED_LIBRARY__.
set(WFB_SRC ${VENDOR}/wfb-ng/src)
add_library(wfbrx_core STATIC
    ${WFB_SRC}/rx.cpp
    ${WFB_SRC}/tx.cpp
    ${WFB_SRC}/wifibroadcast.cpp
    ${WFB_SRC}/zfex.c
    ${WFB_SRC}/radiotap.c)
target_include_directories(wfbrx_core
    PUBLIC ${WFB_SRC} ${CMAKE_CURRENT_SOURCE_DIR}/compat)
target_compile_definitions(wfbrx_core
    PUBLIC
        __WFB_RX_SHARED_LIBRARY__
        __WFB_TX_SHARED_LIBRARY__
        PREINCLUDE_FILE=<${CMAKE_CURRENT_SOURCE_DIR}/wfb_log.h>
    PRIVATE
        ZFEX_UNROLL_ADDMUL_SIMD=8
        ZFEX_USE_INTEL_SSSE3
        ZFEX_USE_ARM_NEON
        ZFEX_INLINE_ADDMUL
        ZFEX_INLINE_ADDMUL_SIMD)
target_link_libraries(wfbrx_core PUBLIC sodium log)

# ------------------------------------------------------------------ bind tunnel (lwIP + wfb_tun framing)
include(${CMAKE_CURRENT_SOURCE_DIR}/bindtun.cmake)

# ------------------------------------------------------------------ JNI library
add_library(ados_wfbrx SHARED wfb_receiver_jni.cpp peer_seal.cpp wfb_transmitter_jni.cpp bind_keys.cpp bind_tunnel.cpp)
target_link_libraries(ados_wfbrx PRIVATE wfbrx_core bindtun_core sodium android log)
target_link_options(ados_wfbrx PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,-z,max-page-size=16384)
