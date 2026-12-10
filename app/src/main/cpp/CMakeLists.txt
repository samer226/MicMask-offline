# MicMask native vocoder (NEON fp16 NSF-HiFiGAN dec), arm64-v8a only.
# Kernels ported from nasuiyile/mobile-rvc (MIT), see the headers of vocoder/*.cpp and notices/.
cmake_minimum_required(VERSION 3.22)
project(micmask_vocoder CXX)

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
  proc/jni_proc.cpp)
target_include_directories(micmask_vocoder PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../tools/magisk-module/native)
target_compile_options(micmask_vocoder PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections
  -Wall -Wextra -Wno-unused-parameter)
if(ANDROID_ABI STREQUAL "arm64-v8a")
  # The fp16 kernels are called only after asimdhp+fphp is detected at runtime; the library itself can still load on ARMv8.0
  set_source_files_properties(vocoder/conv_f16.cpp PROPERTIES COMPILE_OPTIONS "-march=armv8.2-a+fp16")
endif()
set_source_files_properties(live_decimator.cpp PROPERTIES COMPILE_OPTIONS "-ffp-contract=off")
target_link_libraries(micmask_vocoder PRIVATE log)
target_link_options(micmask_vocoder PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
