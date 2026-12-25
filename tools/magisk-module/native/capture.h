// MicMask — GPL-3.0-or-later (interface adapted from GlassMic native/capture.h, GPL-3.0)
#pragma once
#include "micmask_shm.h"
#include <jni.h>
namespace mm {
extern const MmPcm* mappedAudio;
extern MmSlot* mappedStats;
bool fillAudio(void* out,bool floating,int channels,int rate,int frames,const void* stream);
// Build 6: installs inline hooks by library and symbol name (built-in ShadowHook or the target app's own), used by opensl.cpp too
using HookByName=void*(*)(const char* lib,const char* sym,void* proxy,void** orig);
extern HookByName hookSym;
void installAudioHooks();
void installRecordMetadata(JNIEnv* env,void* api);
void installOpenSl();
}
