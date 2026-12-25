// MicMask — GPL-3.0-or-later
// Finds the ShadowHook the target app loaded itself (the library that exports shadowhook_*) and takes its functions by address for the backend to borrow.
// Not dlopen(RTLD_NOLOAD): our backend lives in zygote's default linker namespace, the app's libraries in the namespace of its class loader,
// and RTLD_NOLOAD usually finds nothing across namespaces. Instead dl_iterate_phdr goes through the loaded libraries and .dynsym is searched here (GNU hash / SysV hash).
// Only reads memory: no dlopen, changes nothing. No Android in this file (tests on a PC: hosttest/shpath_test.cpp with glibc).
#pragma once
#include <cstddef>
#include <cstdint>

namespace mm {

struct HostSh {
    char path[256] = {0};          // path of the library (as dl_iterate_phdr names it)
    const char* (*get_version)() = nullptr;
    int (*get_init_errno)() = nullptr;
    int (*get_mode)() = nullptr;          // in v1 and v2; missing = nullptr
    int (*get_errno)() = nullptr;
    const char* (*to_errmsg)(int) = nullptr;
    void* (*hook_sym_name)(const char*, const char*, void*, void**) = nullptr;
    void* (*hook_sym_name_2)(const char*, const char*, void*, void**, uint32_t) = nullptr;  // only in v2
    int (*unhook)(void*) = nullptr;
};

/**
 * Searches this process's libraries for one that exports ShadowHook's functions (needs get_version / get_init_errno / get_errno / hook_sym_name).
 * Of several, the one named libshadowhook.so wins. The library that contains skipAddr is skipped (pass an address of this module, so that it doesn't find itself).
 * Found → true and out is filled; count (may be null) = number of candidates (>1: the process already has more than one).
 */
bool findHostSh(HostSh* out, const void* skipAddr, int* count = nullptr);

/** Finds an exported symbol in a loaded library (matched by the end of its dl_iterate_phdr name); for tests and diagnosis */
void* findExport(const char* libSuffix, const char* sym);

/** GNU hash / SysV hash (for tests) */
uint32_t gnuHash(const char* s);
uint32_t sysvHash(const char* s);

}  // namespace mm
