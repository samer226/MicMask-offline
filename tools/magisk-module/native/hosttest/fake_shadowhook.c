// Fake ShadowHook for tests on a PC: exports only the functions shhost.cpp looks for (hooks nothing).
// With FAKE_V1 the *_2 functions are missing (as in 1.x).
#include <stdint.h>
#include <stddef.h>
static int fake_init_errno = 2;   // SHADOWHOOK_ERRNO_UNINIT
static int fake_mode = 1;
__attribute__((visibility("default"))) void fake_set(int init_errno, int mode) { fake_init_errno = init_errno; fake_mode = mode; }
#ifdef FAKE_V1
__attribute__((visibility("default"))) const char* shadowhook_get_version(void) { return "shadowhook version 1.0.10"; }
#else
__attribute__((visibility("default"))) const char* shadowhook_get_version(void) { return "shadowhook version 2.0.1"; }
__attribute__((visibility("default"))) void* shadowhook_hook_sym_name_2(const char* l, const char* s, void* n, void** o, uint32_t f) { (void)l; (void)s; (void)f; if (o) *o = n; return (void*)0x2; }
#endif
__attribute__((visibility("default"))) int shadowhook_get_init_errno(void) { return fake_init_errno; }
__attribute__((visibility("default"))) int shadowhook_get_mode(void) { return fake_mode; }
__attribute__((visibility("default"))) int shadowhook_get_errno(void) { return 0; }
__attribute__((visibility("default"))) const char* shadowhook_to_errmsg(int e) { (void)e; return "OK"; }
__attribute__((visibility("default"))) void* shadowhook_hook_sym_name(const char* l, const char* s, void* n, void** o) { (void)l; (void)s; if (o) *o = n; return (void*)0x1; }
__attribute__((visibility("default"))) int shadowhook_unhook(void* stub) { (void)stub; return 0; }
