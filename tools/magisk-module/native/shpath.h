// MicMask — GPL-3.0-or-later
// In-process feeding: which ShadowHook to use (plain logic without Android, tests on a PC: hosttest/shpath_test.cpp).
//
// Why: ShadowHook's maintainer says in bytedance/android-inline-hook#109 that a process can only have one libshadowhook.so
// (it has global resources and changes the linker; two at once clash, in #109 the second shadowhook_init loops forever in the soinfo_call_constructors proxy)
// and that a latecomer should load the one already there. Douyin and other ByteDance apps bring their own (inferred, not checked in the packages), while we used to start
// our built-in one (linked statically, symbols hidden) already in preAppSpecialize: exactly "two in one process".
//
// Paths:
//   built-in (PLAN_EMBEDDED): all other apps, as in build 5, preAppSpecialize starts the built-in ShadowHook.
//   later (PLAN_DEFER): ByteDance apps. Neither the built-in ShadowHook nor inline hooks at the start, only Zygisk's JNI hooks take over
//                          Java AudioRecord; in the background it waits until the app's own ShadowHook is ready and borrows it for the inline hooks;
//                          none in time / not usable: Java recording only (JNI only). The built-in one is never started in ByteDance apps.
// The package list equals the app's inject/ByteFamily.kt (ByteFamilyTest reads this file and compares).
#pragma once
#include <cstdlib>
#include <cstring>

namespace mm {

enum ShPlan : int { PLAN_EMBEDDED = 0, PLAN_DEFER = 1 };

// Prefixes of ByteDance's packages (checked without the :process part). From public package names, inferred, may be incomplete.
// BYTE_FAMILY_BEGIN (ByteFamilyTest compares the strings between the two marks; change both lists together)
inline const char* const kByteFamily[] = {
    "com.ss.android",            // Douyin and its variants, Toutiao, Xigua, Dongchedi, Feishu … (com.ss.android.*)
    "com.bytedance",             // ByteDance's own tools and SDK hosts
    "com.zhiliaoapp",            // TikTok / TikTok Lite
    "com.larus",                 // Doubao
    "com.larksuite",             // Lark (international)
    "com.dragon.read",           // Tomato Novel
    "com.xs.fm",                 // Tomato FM
    "com.lemon.lv",              // Jianying (CapCut)
    "com.phoenix.read",          // Hongguo Short Drama
};
// BYTE_FAMILY_END

/** base = package (without the :process part); equal to a prefix or starting with "prefix." → ByteDance */
inline bool byteFamily(const char* base) {
    if (!base || !*base) return false;
    for (const char* p : kByteFamily) {
        const size_t n = strlen(p);
        if (strncmp(base, p, n) == 0 && (base[n] == 0 || base[n] == '.' || base[n] == ':')) return true;
    }
    return false;
}

inline ShPlan planFor(const char* base) { return byteFamily(base) ? PLAN_DEFER : PLAN_EMBEDDED; }

// ShadowHook constants (the same in v1.0.x and v2.0.x)
constexpr int SH_ERRNO_OK = 0, SH_ERRNO_UNINIT = 2;
constexpr int SH_MODE_SHARED = 0, SH_MODE_UNIQUE = 1, SH_MODE_MULTI = 2;
constexpr unsigned SH_HOOK_WITH_MULTI_MODE = 4;   // flags of v2's *_2 functions

/** shadowhook_get_version() looks like "shadowhook version 2.0.1" (v1 and v2) → major version; unknown → 0 */
inline int shMajor(const char* v) {
    if (!v) return 0;
    for (const char* p = v; *p; ++p)
        if (*p >= '0' && *p <= '9' && (p == v || p[-1] == ' ' || p[-1] == 'v')) return atoi(p);
    return 0;
}

enum ShAct : int { ACT_WAIT = 0, ACT_REUSE_MULTI = 1, ACT_REUSE_PLAIN = 2, ACT_JNI_ONLY = 3 };
enum ShWhy : int { WHY_NONE = 0, WHY_NO_HOST = 1, WHY_HOST_UNINIT = 2, WHY_HOST_INIT_ERR = 3, WHY_HOST_SHARED = 4 };

struct ShState {
    bool found = false;       // a library exporting ShadowHook's functions is in the process
    int initErrno = SH_ERRNO_UNINIT;  // its shadowhook_get_init_errno()
    int major = 0;            // its major version (shMajor)
    bool hasV2Api = false;    // it exports shadowhook_hook_sym_name_2
    int mode = -1;            // its shadowhook_get_mode(); not exported = -1
    bool timedOut = false;    // the waiting time is over
};
struct ShDecision { ShAct act; ShWhy why; };

/**
 * Decision at every look in ByteDance apps (PLAN_DEFER):
 *   not found / not ready yet: WAIT while there is time, then JNI_ONLY (retry allowed: looks again when the app starts to record)
 *   its start failed: JNI_ONLY (no retry; the built-in one isn't started either, that would make two)
 *   v2 (with *_2 functions): borrowed in multi mode (gets along with its shared / multi proxies; a proxy calls orig directly, as ours do)
 *   v1 or no *_2: only if its default is unique / multi (a proxy calls orig directly); shared mode wants CALL_PREV + POP_STACK in the proxy,
 *     ours aren't written that way → JNI_ONLY
 */
inline ShDecision shDecide(const ShState& s) {
    if (!s.found) return s.timedOut ? ShDecision{ACT_JNI_ONLY, WHY_NO_HOST} : ShDecision{ACT_WAIT, WHY_NONE};
    if (s.initErrno == SH_ERRNO_UNINIT) return s.timedOut ? ShDecision{ACT_JNI_ONLY, WHY_HOST_UNINIT} : ShDecision{ACT_WAIT, WHY_NONE};
    if (s.initErrno != SH_ERRNO_OK) return {ACT_JNI_ONLY, WHY_HOST_INIT_ERR};
    if (s.hasV2Api && s.major >= 2) return {ACT_REUSE_MULTI, WHY_NONE};
    if (s.mode == SH_MODE_UNIQUE || s.mode == SH_MODE_MULTI) return {ACT_REUSE_PLAIN, WHY_NONE};
    return {ACT_JNI_ONLY, WHY_HOST_SHARED};
}

/** After JNI_ONLY, is it worth looking again when the app starts to record (its ShadowHook may load / start late)? */
inline bool shRetriable(ShWhy w) { return w == WHY_NO_HOST || w == WHY_HOST_UNINIT; }

inline const char* shWhyName(ShWhy w) {
    switch (w) {
        case WHY_NO_HOST: return "no_host";
        case WHY_HOST_UNINIT: return "host_uninit";
        case WHY_HOST_INIT_ERR: return "host_init_err";
        case WHY_HOST_SHARED: return "host_shared_v1";
        default: return "none";
    }
}

/** How often to look: every 250 ms for the first 30 s (apps usually start ShadowHook while their Application starts) */
constexpr int SH_WAIT_TOTAL_MS = 30000, SH_WAIT_STEP_MS = 250;
/** After JNI_ONLY (retry allowed): look again at most this many times when the app starts to record */
constexpr int SH_LATE_TRIES = 3;

}  // namespace mm
