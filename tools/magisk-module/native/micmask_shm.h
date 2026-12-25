// MicMask — GPL-3.0-or-later
//
// "In-process audio" shared channel (/dev/micmask): the memory layout shared by the injection service (writer; shell / root / priv-app) and
// Zygisk backend (reader; hooks audio capture reads inside the target app process).
//
//   /dev/micmask/pcm          MmPcm: 48 kHz mono s16 ring buffer (about 2 s) + heartbeat / generation / writeFrame
//   /dev/micmask/stat         MmStat: consumer slots of the reader (the target app processes); the writer only reads them to log
//   /dev/micmask/targets.txt  whitelist (package names, whitespace-separated), read by the Zygisk loader in preAppSpecialize
//   /dev/micmask/status       module status (text, written by post-fs-data)
//
// The layout idea follows SharedAudio / ClientStats of GlassMic (lm060719/glassmic-module, GPL-3.0),
// changed to s16 mono, with the writer in the injection service and the reader mmapping the /dev file directly (no companion / daemon).
// Changing the layout requires changing MM_PCM_VERSION / MM_STAT_VERSION and the file sizes in post-fs-data.sh at the same time.
#pragma once
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <time.h>

namespace mm {

constexpr uint32_t MM_PCM_MAGIC = 0x314D4D50;   // "PMM1"
constexpr uint32_t MM_PCM_VERSION = 1;
constexpr uint32_t MM_STAT_MAGIC = 0x314D4D53;  // "SMM1"
// 2 (since 2.1.1-alpha.23): the MmStat header carries the module build number build; slot layout = smoothed + pkg[48] from round 6 (alpha.18) on.
// 1: the header has no build. Modules alpha.18-22 (smoothed + pkg[48]) and alpha.17 and earlier (pkg[56], no smoothed) all write 1,
//    and the reader tells them apart by slot content (see the legacy parsing in jni_shm.cpp on the App side).
constexpr uint32_t MM_STAT_VERSION = 2;
// Module build number = versionCode in module.prop = MICMASK_ZYGISK set by the loader; MicInjector.MODULE_BUILD on the App side must match it
constexpr uint32_t MM_MODULE_BUILD = 3;
constexpr uint32_t MM_RATE = 48000;
constexpr uint32_t MM_CAPACITY = 96000;          // 2 s
constexpr uint32_t MM_SLOTS = 32;
constexpr uint32_t MM_DEFAULT_TARGET_MS = 40;    // reader target latency (the writer can change it)
constexpr uint32_t MM_LATE_EXTRA_MS = 60;        // jump forward when behind by more than target + 60 ms
constexpr uint64_t MM_STALE_NS = 500000000ULL;   // heartbeat older than 500 ms → pass the real mic through

constexpr const char* MM_DIR = "/dev/micmask";
constexpr const char* MM_PCM = "/dev/micmask/pcm";
constexpr const char* MM_STAT = "/dev/micmask/stat";
constexpr const char* MM_TARGETS = "/dev/micmask/targets.txt";

static_assert(std::atomic<uint64_t>::is_always_lock_free, "u64 atomics");
static_assert(std::atomic<uint32_t>::is_always_lock_free, "u32 atomics");
static_assert(std::atomic<int16_t>::is_always_lock_free, "s16 atomics");
static_assert(sizeof(std::atomic<int16_t>) == 2, "s16 atomic size");

struct alignas(64) MmPcm {
    // the file is all zeros when newly created; the writer fills in the magic etc. fields on first open (magic is written last)
    std::atomic<uint32_t> magic;
    uint32_t version, rate, capacity;
    std::atomic<uint32_t> state;          // 0 = off (the reader passes the real mic through)  1 = feeding
    std::atomic<uint32_t> generation;     // the writer increments it on every open, and the reader realigns accordingly
    std::atomic<uint32_t> targetMs;
    std::atomic<int32_t> writerPid;
    std::atomic<uint64_t> heartbeatNs;    // CLOCK_MONOTONIC
    std::atomic<uint64_t> writeFrame;     // total frames written (monotonically increasing)
    uint8_t reserved[128 - 48];
    std::atomic<int16_t> samples[MM_CAPACITY];
};
static_assert(offsetof(MmPcm, samples) == 128, "pcm header");
static_assert(sizeof(MmPcm) == 128 + MM_CAPACITY * 2, "pcm size");  // 192128, used by post-fs-data.sh

// stage
enum : uint32_t { MM_STAGE_NONE = 0, MM_STAGE_BOUND = 1, MM_STAGE_INSTALLING = 2, MM_STAGE_HOOKED = 3, MM_STAGE_FAILED = 4 };
// hookMask bits
enum : uint32_t { MM_HOOK_RECORD_META = 1, MM_HOOK_RECORD_READ = 2, MM_HOOK_AAUDIO_READ = 4, MM_HOOK_AAUDIO_CB = 8, MM_HOOK_OPENSL = 16,
                  // round 6: the app requested AAudio EXCLUSIVE / low latency (may take the MMAP path); and it was downgraded to shared / normal because the AAudio hooks are incomplete (fallback)
                  MM_HOOK_AAUDIO_EXCL_SEEN = 32, MM_HOOK_AAUDIO_FORCED_SHARED = 64,
                  // Build 6 (ByteDance apps): Java AudioRecord.read taken over through JNI hooks (no inline hooks needed);
                  // inline hooks through the target app's own ShadowHook; waiting for the app's own ShadowHook (no inline hooks yet)
                  MM_HOOK_JNI_READ = 128, MM_HOOK_SH_HOST = 256, MM_HOOK_SH_WAIT = 512 };

struct alignas(64) MmSlot {
    std::atomic<int32_t> pid;             // 0 = idle
    std::atomic<uint32_t> uid;
    std::atomic<uint32_t> hookMask;
    std::atomic<uint32_t> stage;
    std::atomic<uint32_t> error;
    std::atomic<uint32_t> rate;           // sample rate of the latest read | channel count << 24
    std::atomic<uint64_t> lastReadNs;     // latest entry into the audio capture read
    std::atomic<uint64_t> reads;          // number of times shared audio replaced the read
    std::atomic<uint64_t> frames;
    std::atomic<uint64_t> underrun;       // frames of underrun (comfort noise filled in) (counted at 48 kHz)
    std::atomic<uint64_t> skipped;        // frames dropped by forward jumps (counted at 48 kHz)
    std::atomic<uint64_t> passthru;       // number of times the real mic was passed through (heartbeat expired / off)
    std::atomic<uint64_t> smoothed;       // round 6 (alpha.18): number of smooth splices (crossfades on switch / forward jump). It takes the **first** 8 bytes of the former pkg[56]
                                          // (pkg moves back accordingly and shrinks to 48 bytes); the slot size is unchanged but the old and new layouts cannot be read from each other directly:
                                          // with an old module and a new App these 8 bytes are the beginning of the package name (e.g. "com.andr"), and the App judges by the version/build of the MmStat header and the content, then parses with the old offsets
    char pkg[48];
};
static_assert(sizeof(MmSlot) == 128, "slot size");

struct alignas(64) MmStat {
    std::atomic<uint32_t> magic;
    uint32_t version, slots, slotSize;
    uint32_t build;                       // version ≥ 2: module build number (MM_MODULE_BUILD); 0 here for old modules
    uint8_t reserved[64 - 20];
    MmSlot slot[MM_SLOTS];
};
static_assert(sizeof(MmStat) == 64 + MM_SLOTS * 128, "stat size");     // 4160, used by post-fs-data.sh

inline uint64_t mmNowNs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return uint64_t(ts.tv_sec) * 1000000000ULL + uint64_t(ts.tv_nsec);
}

}  // namespace mm
