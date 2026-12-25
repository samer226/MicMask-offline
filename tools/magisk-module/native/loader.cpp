// MicMask — GPL-3.0-or-later
// Zygisk loader (zygisk/arm64-v8a.so): called by Zygisk when each app process starts.
//  - processes not in the whitelist: DLCLOSE_MODULE_LIBRARY immediately, leaving nothing behind
//  - MicMask itself: setenv MICMASK_ZYGISK=<version> (the App uses Os.getenv to tell that the Zygisk part of the module is active), then unload
//  - whitelisted processes: open + mmap /dev/micmask/{pcm,stat} directly (then close the fd; the mapping stays valid after specialization, so no root fd is left in the process),
//    claim a consumer slot, load the backend .so by fd, initialize ShadowHook, and install the audio capture hooks in postAppSpecialize
//  - build 6: ByteDance apps (planFor in shpath.h) don't start the built-in ShadowHook (a process can only have one, see bytedance/android-inline-hook#109),
//    the backend only hooks JNI and borrows the app's own ShadowHook once it is ready (see the top of backend.cpp)
// The structure follows GlassMic (lm060719/glassmic-module, GPL-3.0) native/zygisk_module.cpp; the companion / daemon was removed.
#include <sys/types.h>
#include "zygisk.hpp"
#include "micmask_shm.h"
#include "shpath.h"
#include "zmark.h"
#include <android/dlext.h>
#include <android/log.h>
#include <cerrno>
#include <cstdarg>
#include <ctime>
#include <csignal>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>

#ifndef MM_ZYG_VERSION
#define MM_ZYG_VERSION "6"   // = module.prop versionCode = the app's MicInjector.MODULE_BUILD (MM_MODULE_BUILD in micmask_shm.h is the build of the shared memory header; its layout is unchanged, still 3)
#endif
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "MicMaskZyg", __VA_ARGS__)

namespace {
constexpr const char* SELF_PKG = "com.taocrypt.micmask";
// Zygisk stage marks (for the start-up diagnosis), see zmark.h (shared by loader and backend since build 6).
// One line each only when system_server forks, for MicMask itself, for a listed app / a refused one / a failed load, and when the path is chosen.
using mm::zmark;

// 2.1.4: hard-deny list of critical system processes: never loaded regardless of what the whitelist says (if in-process audio crashed in these processes it would hang the boot or trigger a RescueParty reboot / factory reset prompt).
// Kept consistent with inject/ZygDeny.kt on the App side (the App UI filters in sync; the App also strips them when writing the whitelist).
//  - system_server: unloaded directly in preServerSpecialize and never loaded (no need to list it here)
//  - uid < 10000 processes (phone com.android.phone, settings com.android.settings, bluetooth and most other core system apps): unloaded on the first line of preAppSpecialize; names are still listed as a double safeguard (uid differs on some ROMs)
const char* const kDenyExact[] = {
    "android",                                   // framework package (uid 1000)
    "com.android.systemui",                      // status bar / lock screen / navigation: a crash loop → RescueParty → recovery mode
    "com.android.settings",                      // system settings: must be openable during a rescue
    "com.android.phone",                         // phone / baseband service
    "com.android.server.telecom",                // call management
    "com.android.permissioncontroller",          // permission dialogs (the first screen after boot and grants all depend on it)
    "com.google.android.permissioncontroller",
    "com.android.networkstack",                  // network stack, always resident
    "com.google.android.networkstack",
    "com.android.bluetooth",                     // Bluetooth, always resident
    "com.android.nfc",
    "com.android.se",
    "com.google.android.gsf",                    // Google Services Framework (always resident)
    "com.android.vending",                       // Play Store (a resident dependency like GMS)
    // launcher (home screen): a crash loop = no way back to the home screen; the App UI additionally filters dynamically by "all HOME apps on this device"
    "com.android.launcher", "com.android.launcher2", "com.android.launcher3",
    "com.google.android.apps.nexuslauncher", "com.miui.home", "com.mi.android.globallauncher",
    "com.oppo.launcher", "com.coloros.launcher", "net.oneplus.launcher", "com.bbk.launcher2",
    "com.huawei.android.launcher", "com.hihonor.android.launcher", "com.sec.android.app.launcher",
    "com.transsion.hilauncher", "com.zui.launcher", "com.meizu.flyme.launcher",
};
// prefixes (including all their processes): GMS process names look like com.google.android.gms.persistent / .unstable / :car
const char* const kDenyPrefix[] = {
    "com.google.android.gms",                    // Google Play services and all its processes
    "com.google.process.",                       // com.google.process.gapps / .location and other shared GMS processes
    "com.android.providers.",                    // system content providers (media library, settings, contacts...), which every app depends on
    "android.process.",                          // android.process.acore / android.process.media
};

bool critical(const char* name) {
    for (const char* d : kDenyExact) if (strcmp(name, d) == 0) return true;
    for (const char* p : kDenyPrefix) if (strncmp(name, p, strlen(p)) == 0) return true;
    return false;
}

/**
 * Allowlist check (round5: clones ticked per user). The entries of targets.txt are separated by white space / , / ; and have two forms:
 *   package          old form: loaded for every user of this package (main space + clones)
 *   package@userId   new form: loaded only for this user (the app also writes a line with the bare package name for old modules)
 * If a package has any "package@" entry, only package@<userId of this process> counts, otherwise the bare name. userId < 0 = don't tell users apart (only whether it is listed).
 * Same as TargetSpec.moduleHit in the app (JVM unit test TargetSpecTest).
 */
bool listedIn(const char* buf, const char* base, int userId) {
    const size_t bl = strlen(base);
    if (bl == 0) return false;
    bool bare = false, per = false, hit = false;
    const char* p = buf;
    while (*p) {
        while (*p == ' ' || *p == '\n' || *p == '\r' || *p == '\t' || *p == ',' || *p == ';') ++p;
        const char* s = p;
        while (*p && *p != ' ' && *p != '\n' && *p != '\r' && *p != '\t' && *p != ',' && *p != ';') ++p;
        const size_t n = size_t(p - s);
        if (n < bl || memcmp(s, base, bl) != 0) continue;
        if (n == bl) { bare = true; continue; }
        if (s[bl] != '@') continue;
        per = true;
        // parses the decimal userId after @
        long v = 0; bool ok = n > bl + 1 && n - bl - 1 <= 9;
        for (size_t i = bl + 1; ok && i < n; ++i) { if (s[i] < '0' || s[i] > '9') ok = false; else v = v * 10 + (s[i] - '0'); }
        if (ok && userId >= 0 && v == userId) hit = true;
    }
    if (userId < 0) return bare || per;
    return per ? hit : bare;
}

bool listed(int fd, const char* base, int userId) {
    if (fd < 0) return false;
    static char buf[32768];
    ssize_t n = ::read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return false;
    buf[n] = 0;
    return listedIn(buf, base, userId);
}

template <class T>
T* mapFile(const char* path, int prot) {
    int fd = open(path, (prot & PROT_WRITE ? O_RDWR : O_RDONLY) | O_CLOEXEC);
    if (fd < 0) return nullptr;
    struct stat st {};
    void* p = MAP_FAILED;
    if (fstat(fd, &st) == 0 && size_t(st.st_size) == sizeof(T)) p = mmap(nullptr, sizeof(T), prot, MAP_SHARED, fd, 0);
    close(fd);
    return p == MAP_FAILED ? nullptr : static_cast<T*>(p);
}

/** Claim a consumer slot: an empty slot, or an old slot whose process is gone and which has not been read for 60 s */
mm::MmSlot* claim(mm::MmStat* st, int uid, const char* name) {
    if (!st || st->magic.load(std::memory_order_acquire) != mm::MM_STAT_MAGIC) {
        // the writer has not initialized stat yet: the reader fills the header first (several processes filling it at once give the same result)
        if (st) {
            st->version = mm::MM_STAT_VERSION; st->slots = mm::MM_SLOTS; st->slotSize = sizeof(mm::MmSlot); st->build = mm::MM_MODULE_BUILD;
            st->magic.store(mm::MM_STAT_MAGIC, std::memory_order_release);
        } else return nullptr;
    }
    const int32_t self = int32_t(getpid());
    const uint64_t now = mm::mmNowNs();
    for (int pass = 0; pass < 2; ++pass)
        for (auto& s : st->slot) {
            int32_t cur = s.pid.load(std::memory_order_acquire);
            if (pass == 0 && cur != 0) continue;
            if (pass == 1) {
                if (cur == 0 || cur == self) continue;
                uint64_t lr = s.lastReadNs.load(std::memory_order_relaxed);
                if (lr && now > lr && now - lr < 60000000000ULL) continue;
                if (!(kill(cur, 0) != 0 && errno == ESRCH)) continue;
            }
            if (!s.pid.compare_exchange_strong(cur, self, std::memory_order_acq_rel)) continue;
            s.uid.store(uint32_t(uid)); s.hookMask.store(0); s.stage.store(0); s.error.store(0); s.rate.store(0);
            s.lastReadNs.store(0); s.reads.store(0); s.frames.store(0); s.underrun.store(0); s.skipped.store(0); s.passthru.store(0); s.smoothed.store(0);
            memset(s.pkg, 0, sizeof(s.pkg));
            strncpy(s.pkg, name, sizeof(s.pkg) - 1);
            return &s;
        }
    return nullptr;
}
}  // namespace

class MicMaskZygisk final : public zygisk::ModuleBase {
    zygisk::Api* api_ = nullptr;
    JNIEnv* env_ = nullptr;
    bool selected_ = false;
    void* backend_ = nullptr;
    void (*install_)() = nullptr;
    mm::MmSlot* slot_ = nullptr;

    void unload() { api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }

public:
    void onLoad(zygisk::Api* api, JNIEnv* env) override { api_ = api; env_ = env; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { zmark("ss_spec v=%s", MM_ZYG_VERSION); unload(); }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        if (args->uid < 10000 || !args->nice_name) { unload(); return; }
        const char* raw = env_->GetStringUTFChars(args->nice_name, nullptr);
        if (!raw) { env_->ExceptionClear(); unload(); return; }
        char name[256]{};
        strncpy(name, raw, sizeof(name) - 1);
        env_->ReleaseStringUTFChars(args->nice_name, raw);
        char base[256]{};
        strncpy(base, name, sizeof(base) - 1);
        if (char* c = strchr(base, ':')) *c = 0;

        if (strcmp(base, SELF_PKG) == 0) {
            setenv("MICMASK_ZYGISK", MM_ZYG_VERSION, 1);
            zmark("self %s v=%s", name, MM_ZYG_VERSION);
            unload();
            return;
        }
        // critical system process: do not read the whitelist and do not load (check both the full process name and the package name with the :suffix removed)
        if (critical(name) || critical(base)) {
            // only log a line if the whitelist really contains it (an old App version or a hand-written entry), so that "denied" is visible in the diagnostics
            if (listed(open(mm::MM_TARGETS, O_RDONLY | O_CLOEXEC), base, -1)) zmark("deny %s", name);
            unload();
            return;
        }
        // whitelist: /dev first (the App / injection service writes it in real time), falling back to the copy in the module directory (service.sh syncs it every 3 s)
        int dir = api_->getModuleDir();
        bool hit = false;
        // round5: ticked per user (package@userId), userId = uid / 100000 (AOSP UserHandle.PER_USER_RANGE)
        const int userId = int(args->uid) / 100000;
        int lf = open(mm::MM_TARGETS, O_RDONLY | O_CLOEXEC);
        if (lf >= 0) hit = listed(lf, base, userId);
        else if (dir >= 0) hit = listed(openat(dir, "targets.txt", O_RDONLY | O_CLOEXEC), base, userId);
        if (!hit) { if (dir >= 0) close(dir); unload(); return; }
        zmark("hit %s uid=%d user=%d", name, int(args->uid), userId);

        auto* pcm = mapFile<mm::MmPcm>(mm::MM_PCM, PROT_READ);
        auto* st = mapFile<mm::MmStat>(mm::MM_STAT, PROT_READ | PROT_WRITE);
        if (!pcm) {
            const int er = errno;
            LOGW("%s is on the whitelist but %s cannot be opened (errno=%d), not loading", base, mm::MM_PCM, er);
            zmark("nopcm %s errno=%d", name, er);
            if (st) munmap(st, sizeof(mm::MmStat));
            if (dir >= 0) close(dir);
            unload();
            return;
        }
        slot_ = claim(st, args->uid, name);
        int nothing = dir >= 0 ? openat(dir, "lib/arm64-v8a/libshadowhook_nothing.so", O_RDONLY | O_CLOEXEC) : -1;
        int bfd = dir >= 0 ? openat(dir, "lib/arm64-v8a/libmicmask_zyg.so", O_RDONLY | O_CLOEXEC) : -1;
        if (dir >= 0) close(dir);
        if (bfd >= 0) {
            android_dlextinfo ext{};
            ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
            ext.library_fd = bfd;
            backend_ = android_dlopen_ext("libmicmask_zyg.so", RTLD_NOW, &ext);
            close(bfd);
        }
        auto fail = [&](uint32_t err) {
            zmark("fail %u %s", err, name);
            if (slot_) { slot_->error.store(err); slot_->stage.store(mm::MM_STAGE_FAILED); }
            if (nothing >= 0) close(nothing);
            if (backend_) { dlclose(backend_); backend_ = nullptr; }
            munmap(pcm, sizeof(mm::MmPcm));
            // keep the stat mapping (the slot holds the failure reason, so the writer's log can see it); the loader unloads
            unload();
        };
        if (!backend_) { LOGW("backend library failed to load: %s", dlerror()); fail(2001); return; }
        auto bind = reinterpret_cast<void (*)(const mm::MmPcm*, mm::MmSlot*)>(dlsym(backend_, "mm_zyg_bind"));
        auto meta = reinterpret_cast<void (*)(JNIEnv*, void*)>(dlsym(backend_, "mm_zyg_metadata"));
        auto prepare = reinterpret_cast<int (*)(int)>(dlsym(backend_, "mm_zyg_prepare"));
        auto plan = reinterpret_cast<void (*)(const char*, int)>(dlsym(backend_, "mm_zyg_plan"));
        install_ = reinterpret_cast<void (*)()>(dlsym(backend_, "mm_zyg_install"));
        if (!bind || !meta || !prepare || !plan || !install_) { fail(2002); return; }
        const mm::ShPlan p = mm::planFor(base);
        const long long t0 = mm::monoUs();
        bind(pcm, slot_);
        plan(name, p);
        meta(env_, api_);
        const long long t1 = mm::monoUs();
        int e = prepare(nothing);
        if (nothing >= 0) close(nothing);
        if (e != 0 && slot_) slot_->error.store(uint32_t(e));
        // plan=defer: ByteDance app, built-in ShadowHook not started; jni_ms = time to hook JNI, prep_ms = prepare (with shadowhook_init on the built-in path)
        zmark("prepared %s e=%d plan=%s jni_ms=%.1f prep_ms=%.1f", name, e, p == mm::PLAN_DEFER ? "defer" : "embedded",
              (t1 - t0) / 1000.0, (mm::monoUs() - t1) / 1000.0);
        selected_ = true;
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (!selected_) return;
        try {
            auto fn = install_;
            std::thread([fn] { fn(); }).detach();
        } catch (...) {
            if (slot_) { slot_->stage.store(mm::MM_STAGE_FAILED); slot_->error.store(1000); }
        }
    }
};

REGISTER_ZYGISK_MODULE(MicMaskZygisk)
