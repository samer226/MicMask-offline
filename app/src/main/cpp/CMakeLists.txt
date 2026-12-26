# MicMask native vocoder (NEON fp16 NSF-HiFiGAN dec), arm64-v8a only.
# Kernels ported from nasuiyile/mobile-rvc (MIT), see the headers of vocoder/*.cpp and notices/.
cmake_minimum_required(VERSION 3.22)
project(micmask_vocoder C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(micmask_vocoder SHARED
  cpu_affinity.cpp
  live_decimator.cpp
  vocoder/conv_f32.cpp
  vocoder/conv_f16.cpp
  vocoder/native_decoder.cpp
  vocoder/jni_vocoder.cpp
  # Writer end of in-process audio supply (Zygisk module): the layout header is shared with the module
  shm/jni_shm.cpp
  # Round 6: the Tailscale plugin host process (:ts) chdirs to a writable directory before loading the plugin (see proc/jni_proc.cpp)
  proc/jni_proc.cpp
  # Noise removal of the virtual sound card: RNNoise v0.1.1 (Xiph, BSD-3, see rnnoise/COPYING)
  rnnoise/denoise.c rnnoise/rnn.c rnnoise/rnn_data.c rnnoise/pitch.c rnnoise/kiss_fft.c rnnoise/celt_lpc.c
  rnnoise/jni_rnnoise.c
  # kX rack: interpreter for FX8010 DSP instructions (own code; meaning taken from the kX Project's headers and documents, see kx/kx_engine.h)
  kx/kx_engine.cpp kx/jni_kx.cpp)
target_include_directories(micmask_vocoder PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../tools/magisk-module/native)
target_compile_options(micmask_vocoder PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections
  -Wall -Wextra -Wno-unused-parameter)
if(ANDROID_ABI STREQUAL "arm64-v8a")
  # The fp16 kernels are called only after asimdhp+fphp is detected at runtime; the library itself can still load on ARMv8.0
  set_source_files_properties(vocoder/conv_f16.cpp PROPERTIES COMPILE_OPTIONS "-march=armv8.2-a+fp16")
endif()
set_source_files_properties(rnnoise/denoise.c rnnoise/rnn.c rnnoise/rnn_data.c rnnoise/pitch.c rnnoise/kiss_fft.c rnnoise/celt_lpc.c rnnoise/jni_rnnoise.c
  PROPERTIES COMPILE_OPTIONS "-w")
set_source_files_properties(live_decimator.cpp PROPERTIES COMPILE_OPTIONS "-ffp-contract=off")
# kX interpreter hot loop: always compiled with Release-level optimization regardless of CMAKE_BUILD_TYPE (Debug for debug packages).
# test9 checked compile_commands.json of the debug package: kx_engine.cpp was actually "-g … -O3" (the target-level -O3 comes after the build type flags and takes effect),
# here -O3 is pinned once more per source file and assert is disabled, so that later changes to the build type / toolchain default flags cannot drop it back to -O0.
set_source_files_properties(kx/kx_engine.cpp PROPERTIES COMPILE_OPTIONS "-O3;-DNDEBUG")
target_link_libraries(micmask_vocoder PRIVATE log)
target_link_options(micmask_vocoder PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)

# Optional JamesDSP engine for the virtual sound card: libjamesdsp (James Fung, GPL-2.0, released with this project as GPL-3.0 under the 'any version' clause;
# some files also carry MIT / BSD and other licenses, see each file header and jamesdsp/README.micmask). A separate .so; the sound card still works if loading it fails.
file(GLOB_RECURSE MM_JDSP_SRC CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/jamesdsp/jdsp/*.c)
add_library(micmask_jdsp SHARED ${MM_JDSP_SRC} jamesdsp/EELStdOutExtension.c jamesdsp/jni_jamesdsp.c)
target_include_directories(micmask_jdsp PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/jamesdsp/jdsp ${CMAKE_CURRENT_SOURCE_DIR}/jamesdsp)
target_compile_options(micmask_jdsp PRIVATE -std=gnu11 -O2 -ffunction-sections -fdata-sections -w
  -Wno-error=incompatible-pointer-types -Wno-error=implicit-int -Wno-error=implicit-function-declaration -Wno-error=int-conversion)
target_link_libraries(micmask_jdsp PRIVATE log m)
target_link_options(micmask_jdsp PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
