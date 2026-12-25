// Tests on a PC: choice of the path (shpath.h) and finding the app's ShadowHook (shhost.cpp, with the fake library fake_shadowhook.c).
// How to run it: run_sh_tests.sh (zig c++ or clang++).
#include "../shpath.h"
#include "../shhost.h"
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
using namespace mm;
static int fails = 0;
static void chk(bool c, const char* m) { printf("%s %s\n", c ? "PASS" : "FAIL", m); if (!c) fails++; }

static ShState st(bool found, int ie, int major, bool v2, int mode, bool to) {
    ShState s; s.found = found; s.initErrno = ie; s.major = major; s.hasV2Api = v2; s.mode = mode; s.timedOut = to; return s;
}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IONBF, 0);
    // Package names
    chk(byteFamily("com.ss.android.ugc.aweme"), "Douyin");
    chk(byteFamily("com.ss.android.ugc.aweme.lite"), "Douyin Lite");
    chk(byteFamily("com.ss.android.ugc.live"), "Douyin Huoshan");
    chk(byteFamily("com.zhiliaoapp.musically"), "TikTok");
    chk(byteFamily("com.larus.nova"), "Doubao");
    chk(byteFamily("com.dragon.read"), "Tomato Novel (whole name)");
    chk(!byteFamily("com.dragon.reader"), "prefixes end at a dot: not com.dragon.reader");
    chk(!byteFamily("com.ss.androidx"), "prefixes end at a dot: not com.ss.androidx");
    chk(!byteFamily("com.tencent.mm"), "not WeChat");
    chk(!byteFamily(""), "not an empty name");
    chk(!byteFamily(nullptr), "not nullptr");
    chk(planFor("com.ss.android.ugc.aweme") == PLAN_DEFER && planFor("com.tencent.mobileqq") == PLAN_EMBEDDED, "planFor");
    // Versions
    chk(shMajor("shadowhook version 2.0.1") == 2, "version 2.0.1");
    chk(shMajor("shadowhook version 1.0.10") == 1, "version 1.0.10");
    chk(shMajor("2.1.0") == 2, "number alone");
    chk(shMajor(nullptr) == 0 && shMajor("x") == 0, "unknown = 0");
    // Decisions
    ShDecision d;
    d = shDecide(st(false, 2, 0, false, -1, false)); chk(d.act == ACT_WAIT, "not found, still time → wait");
    d = shDecide(st(false, 2, 0, false, -1, true)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_NO_HOST && shRetriable(d.why), "not found, time over → JNI only (retry allowed)");
    d = shDecide(st(true, 2, 2, true, 0, false)); chk(d.act == ACT_WAIT, "found but not ready → wait");
    d = shDecide(st(true, 2, 2, true, 0, true)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_UNINIT && shRetriable(d.why), "not ready, time over → JNI only (retry allowed)");
    d = shDecide(st(true, 12, 2, true, 0, false)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_INIT_ERR && !shRetriable(d.why), "the app's own failed to start → JNI only (no retry)");
    d = shDecide(st(true, 0, 2, true, 0, false)); chk(d.act == ACT_REUSE_MULTI, "v2, shared by default → borrowed in multi mode");
    d = shDecide(st(true, 0, 2, true, 1, false)); chk(d.act == ACT_REUSE_MULTI, "v2, unique by default → borrowed in multi mode");
    d = shDecide(st(true, 0, 1, false, 1, false)); chk(d.act == ACT_REUSE_PLAIN, "v1, unique → borrowed through the plain functions");
    d = shDecide(st(true, 0, 1, false, 0, false)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_SHARED, "v1 shared → JNI-only");
    d = shDecide(st(true, 0, 1, false, -1, false)); chk(d.act == ACT_JNI_ONLY, "v1 without get_mode → JNI only");
    d = shDecide(st(true, 0, 2, false, 2, false)); chk(d.act == ACT_REUSE_PLAIN, "no *_2 but multi by default → plain functions");

    // Hash functions (known values)
    chk(gnuHash("") == 5381 && gnuHash("printf") == 0x156b2bb8u, "GNU hash");
    chk(sysvHash("printf") == 0x077905a6u, "SysV hash");
    // Exports of a real library (glibc's libc)
    void* p = findExport("libc.so.6", "printf");
    chk(p != nullptr && p == dlsym(RTLD_DEFAULT, "printf"), "printf found in libc through .dynsym (same as dlsym)");

    HostSh h; int n = -1;
    chk(!findHostSh(&h, (const void*)&main, &n) && n == 0, "nothing found before the fake library is loaded");
    for (int i = 1; i < argc; ++i) {
        void* lib = dlopen(argv[i], RTLD_NOW | RTLD_LOCAL);
        chk(lib != nullptr, argv[i]);
        if (!lib) continue;
        auto set = reinterpret_cast<void (*)(int, int)>(dlsym(lib, "fake_set"));
        HostSh x; int cnt = 0;
        bool ok = findHostSh(&x, (const void*)&main, &cnt);
        chk(ok && cnt == 1, "the fake ShadowHook is found, and only one");
        chk(ok && x.get_init_errno && x.get_init_errno() == 2, "not started: errno=2");
        set(0, 1);
        chk(ok && x.get_init_errno() == 0 && x.get_mode && x.get_mode() == 1, "started: errno=0 mode=1");
        const bool v1 = strstr(argv[i], "v1") != nullptr;
        chk(ok && shMajor(x.get_version()) == (v1 ? 1 : 2), "version number");
        chk(ok && ((x.hook_sym_name_2 != nullptr) == !v1), "*_2 functions there or not, matching the version");
        void* orig = nullptr;
        chk(ok && x.hook_sym_name("libx.so", "f", (void*)&main, &orig) == (void*)0x1 && orig == (void*)&main, "its hook_sym_name can be called");
        // Skips itself: a library that contains skipAddr isn't taken
        HostSh y; int c2 = 0;
        findHostSh(&y, (const void*)set, &c2);
        chk(c2 == 0, "a library containing skipAddr is skipped");
        dlclose(lib);
    }
    printf(fails ? "FAILED %d\n" : "ALL PASS\n", fails);
    return fails ? 1 : 0;
}
