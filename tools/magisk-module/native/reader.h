// MicMask — GPL-3.0-or-later
// Reader: fill the shared ring buffer (48 kHz mono s16) into the recording buffer according to the sample rate / channels / format of the target stream.
// The resampling filter and the per-stream reader allocation are adapted from GlassMic (lm060719/glassmic-module, GPL-3.0) native/reader.h.
// Rules: heartbeat > 500 ms or state off → leave the buffer untouched (pass the real mic through); behind by more than target + 60 ms → jump forward to the target latency;
//       underrun → fill with ±3 LSB comfort noise (never pure 0: WeChat treats all zeros as a microphone fault).
// Round 6 smooth splicing (same idea as MmDriftCtl / MmStretch on the App side):
//   - real mic → shared audio (feeding starts / heartbeat recovers): the buffer holds the real mic, so crossfade to shared audio over the first 8 ms;
//   - shared audio → real mic (stop / heartbeat expired): this read is not passed through immediately; crossfade from the continuation of the shared audio back to the real mic over the first 8 ms;
//   - forward jump when behind: search ±5 ms around the new position for the offset that best continues the old position (normalized cross-correlation) and splice over with an 8 ms crossfade (WSOLA style);
//   - underrun: fade the last sample out to comfort noise over 5 ms; fade in over 5 ms when data returns.
// Called from the audio callback: no memory allocation, no lock waiting, no thread_local.
#pragma once
#include "micmask_shm.h"
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstring>

namespace mm {

constexpr int MM_XFADE_MS = 8;      // crossfade on switch / forward jump
constexpr int MM_UFADE_MS = 5;      // underrun fade-out / recovery fade-in
constexpr int MM_SEARCH = 240;      // forward-jump similarity search: ±5 ms (48 kHz samples)
constexpr int MM_CORR = 240;        // correlation window 5 ms

class Reader {
    uint32_t generation_ = 0;
    int rate_ = 0;
    double cursor_ = 0;
    uint64_t lastRead_ = 0;
    uint32_t noise_ = 0x12345678u;
    // smooth splicing state (unit: frames of this stream)
    bool shared_ = false;           // whether the previous read used shared audio
    int xIn_ = 0;                   // real mic → shared: remaining crossfade frames
    int jump_ = 0;                  // forward jump: remaining crossfade frames
    double jumpOld_ = 0;            // old position before the forward jump (keeps advancing)
    int fadeIn_ = 0;                // underrun recovery: remaining fade-in frames
    int under_ = 0;                 // frames the underrun has lasted
    float last_ = 0;                // latest shared sample output (-1..1)
    std::array<std::array<float, 17>, 64> filter_{};

    void configure(int rate) {
        rate_ = rate;
        if (rate >= int(MM_RATE)) return;
        double cutoff = 0.45 * rate / MM_RATE;
        for (int phase = 0; phase < 64; ++phase) {
            double sum = 0;
            for (int t = 0; t < 17; ++t) {
                double x = t - 8 - double(phase) / 64;
                double sinc = std::fabs(x) < 1e-9 ? 2 * cutoff : std::sin(2 * M_PI * cutoff * x) / (M_PI * x);
                double window = 0.42 - 0.5 * std::cos(2 * M_PI * t / 16) + 0.08 * std::cos(4 * M_PI * t / 16);
                filter_[phase][t] = float(sinc * window);
                sum += filter_[phase][t];
            }
            for (auto& v : filter_[phase]) v = float(v / sum);
        }
    }
    int nextNoise() {  // -3..3
        noise_ = noise_ * 1664525u + 1013904223u;
        return int((noise_ >> 16) % 7u) - 3;
    }
    static float at(const MmPcm* s, uint64_t i) {
        return float(s->samples[i % MM_CAPACITY].load(std::memory_order_relaxed)) * (1.0f / 32768.0f);
    }
    /** Take one sample at position [cursor] (17 taps when downsampling, otherwise linear interpolation); the caller guarantees the data has been written */
    float sample(const MmPcm* s, double cursor, uint64_t oldest, bool down) const {
        const uint64_t index = uint64_t(cursor);
        const double frac = cursor - double(index);
        if (down) {
            const auto& flt = filter_[std::min(63, int(frac * 64))];
            float v = 0;
            for (int tap = 0; tap < 17; ++tap) v += at(s, uint64_t(std::max<int64_t>(int64_t(oldest), int64_t(index) + tap - 8))) * flt[tap];
            return v;
        }
        float a = at(s, index), b = at(s, index + 1);
        return a + float(frac) * (b - a);
    }
    /** Fine-tune the landing point of a forward jump: within [to-MM_SEARCH, to+MM_SEARCH] find the position that best continues what is at [from] (step 4, correlation window step 2) */
    static uint64_t bestJoin(const MmPcm* s, uint64_t from, uint64_t to, uint64_t oldest, uint64_t write) {
        double best = -2; uint64_t pick = to;
        for (int d = -MM_SEARCH; d <= MM_SEARCH; d += 4) {
            int64_t c = int64_t(to) + d;
            if (c < int64_t(oldest) || uint64_t(c) + MM_CORR + 2 >= write) continue;
            double xy = 0, xx = 0, yy = 0;
            for (int k = 0; k < MM_CORR; k += 2) { double x = at(s, from + k), y = at(s, uint64_t(c) + k); xy += x * y; xx += x * x; yy += y * y; }
            double e = xx * yy;
            double v = e > 1e-12 ? xy / std::sqrt(e) : 0;
            if (v > best) { best = v; pick = uint64_t(c); }
        }
        return pick;
    }
    static float rdOut(const void* out, bool floating, int idx) {
        return floating ? static_cast<const float*>(out)[idx] : float(static_cast<const int16_t*>(out)[idx]) * (1.0f / 32768.0f);
    }
    static void wrOut(void* out, bool floating, int idx, float v) {
        v = std::clamp(v, -1.0f, 1.0f);
        if (floating) static_cast<float*>(out)[idx] = v; else static_cast<int16_t*>(out)[idx] = int16_t(std::lrintf(v * 32767.0f));
    }

public:
    /** Returns true = out was overwritten with shared audio; false = untouched (the real mic is passed through) */
    bool fill(const MmPcm* s, MmSlot* slot, void* out, bool floating, int channels, int rate, int frames) {
        if (!s || !out || channels < 1 || channels > 8 || rate < 8000 || rate > 192000 || frames <= 0 || frames > 65536) return false;
        const uint64_t now = mmNowNs();
        if (slot) {
            slot->lastReadNs.store(now, std::memory_order_relaxed);
            slot->rate.store(uint32_t(rate) | (uint32_t(channels) << 24), std::memory_order_relaxed);
        }
        const uint64_t hb = s->heartbeatNs.load(std::memory_order_acquire);
        if (s->magic.load(std::memory_order_acquire) != MM_PCM_MAGIC || s->state.load(std::memory_order_acquire) == 0 ||
            !hb || hb > now + 50000000ULL || now - std::min(now, hb) > MM_STALE_NS) {
            if (slot) slot->passthru.fetch_add(1, std::memory_order_relaxed);
            lastRead_ = 0;
            if (!shared_) return false;
            // shared audio → real mic: the buffer holds the real mic, crossfade in over the first 8 ms from the previous shared sample (attenuated) to avoid a click
            shared_ = false; jump_ = 0; xIn_ = 0;
            const int n = std::min(frames, std::max(1, rate * MM_XFADE_MS / 1000));
            for (int f = 0; f < n; ++f) {
                const float w = float(f + 1) / float(n + 1);
                const float prev = last_ * (1.0f - w);
                for (int c = 0; c < channels; ++c) wrOut(out, floating, f * channels + c, rdOut(out, floating, f * channels + c) * w + prev);
            }
            if (slot) slot->smoothed.fetch_add(1, std::memory_order_relaxed);
            return true;
        }
        const uint64_t write = s->writeFrame.load(std::memory_order_acquire);
        const uint32_t gen = s->generation.load(std::memory_order_acquire);
        const uint32_t tms = std::clamp<uint32_t>(s->targetMs.load(std::memory_order_relaxed), 10u, 500u);
        const uint64_t target = uint64_t(tms) * MM_RATE / 1000;
        const uint64_t late = target + uint64_t(MM_LATE_EXTRA_MS) * MM_RATE / 1000;
        const uint64_t oldest = write > (MM_CAPACITY - 4800) ? write - (MM_CAPACITY - 4800) : 0;
        auto resync = [&] { cursor_ = double(std::max(oldest, write > target ? write - target : 0)); };
        const int xf = std::max(1, rate * MM_XFADE_MS / 1000), uf = std::max(1, rate * MM_UFADE_MS / 1000);
        if (gen != generation_ || !lastRead_ || now - lastRead_ > 250000000ULL || rate_ != rate) {
            generation_ = gen;
            resync();
            if (rate_ != rate) configure(rate);
            jump_ = 0; fadeIn_ = 0; under_ = 0;
        }
        // real mic → shared audio: crossfade the first 8 ms of this read with the real mic in the buffer
        if (!shared_) { xIn_ = xf; shared_ = true; }
        lastRead_ = now;
        if (cursor_ < double(oldest) || (write > cursor_ && write - uint64_t(cursor_) > late)) {
            const uint64_t before = uint64_t(cursor_);
            const bool canJoin = cursor_ >= double(oldest) && before + MM_CORR + 2 < write;
            resync();
            if (canJoin && uint64_t(cursor_) > before) {
                // WSOLA-style splice on voiced segments: fine-tune the landing point to the most similar position, keep advancing the old position and crossfade over to the new one
                const uint64_t to = bestJoin(s, before, uint64_t(cursor_), oldest, write);
                cursor_ = double(to); jumpOld_ = double(before); jump_ = xf;
                if (slot) slot->smoothed.fetch_add(1, std::memory_order_relaxed);
            }
            if (slot && uint64_t(cursor_) > before) slot->skipped.fetch_add(uint64_t(cursor_) - before, std::memory_order_relaxed);
        }
        const double step = double(MM_RATE) / rate;
        const bool down = rate < int(MM_RATE);
        const uint64_t need = down ? 8 : 1;
        uint64_t missing = 0;
        for (int f = 0; f < frames; ++f) {
            const uint64_t index = uint64_t(cursor_);
            float value;
            bool real = false;
            if (index + need < write) {
                value = sample(s, cursor_, oldest, down);
                if (jump_ > 0) {
                    const float w = float(xf - jump_ + 1) / float(xf + 1);
                    const float old = uint64_t(jumpOld_) + need < write ? sample(s, jumpOld_, oldest, down) : value;
                    value = old * (1.0f - w) + value * w;
                    jumpOld_ += step; --jump_;
                }
                if (under_ > 0) { fadeIn_ = uf; under_ = 0; }
                if (fadeIn_ > 0) { value *= float(uf - fadeIn_ + 1) / float(uf + 1); --fadeIn_; }
                cursor_ += step;
                real = true;
            } else {
                // underrun: fade the last sample out over 5 ms, then comfort noise; give up splicing if the forward jump was cut off midway
                ++missing; jump_ = 0;
                const float tail = under_ < uf ? last_ * float(uf - under_) / float(uf + 1) : 0.0f;
                ++under_;
                value = tail + float(nextNoise()) * (1.0f / 32768.0f);
            }
            value = std::clamp(value, -1.0f, 1.0f);
            if (real) {
                last_ = value;
                int16_t iv = int16_t(std::lrintf(value * 32767.0f));
                if (iv == 0) value = float(nextNoise()) * (1.0f / 32768.0f);   // never write pure 0 (WeChat treats all zeros as a microphone fault)
            } else last_ = value;
            if (xIn_ > 0) {
                const float w = float(xf - xIn_ + 1) / float(xf + 1);
                for (int c = 0; c < channels; ++c) wrOut(out, floating, f * channels + c, rdOut(out, floating, f * channels + c) * (1.0f - w) + value * w);
                --xIn_;
            } else {
                for (int c = 0; c < channels; ++c) wrOut(out, floating, f * channels + c, value);
            }
        }
        if (slot) {
            slot->reads.fetch_add(1, std::memory_order_relaxed);
            slot->frames.fetch_add(uint64_t(frames), std::memory_order_relaxed);
            if (missing) slot->underrun.fetch_add(uint64_t(double(missing) * step), std::memory_order_relaxed);
        }
        return true;
    }
};

// per stream (AudioRecord / AAudioStream / SL buffer queue) a reader is allocated permanently; the callback only does try-lock.
template <size_t N>
class ReaderPool {
    struct Slot {
        std::atomic<const void*> key{nullptr};
        std::atomic<uint64_t> touched{0};
        std::atomic_flag busy = ATOMIC_FLAG_INIT;
        Reader reader;
    };
    std::array<Slot, N> slots_{};
    static bool wanted(const Slot& s, int pass, const void* stream, uint64_t now) {
        const void* key = s.key.load(std::memory_order_relaxed);
        if (pass == 0) return key == stream;
        if (pass == 1) return key == nullptr;
        uint64_t touched = s.touched.load(std::memory_order_relaxed);
        return touched <= now && now - touched > 250000000ULL;
    }

public:
    bool fill(const void* stream, const MmPcm* s, MmSlot* stat, void* out, bool floating, int channels, int rate, int frames) {
        const uint64_t now = mmNowNs();
        Slot* found = nullptr;
        for (int pass = 0; pass < 3 && !found; ++pass)
            for (auto& slot : slots_) {
                if (!wanted(slot, pass, stream, now) || slot.busy.test_and_set(std::memory_order_acquire)) continue;
                if (wanted(slot, pass, stream, now)) { found = &slot; break; }
                slot.busy.clear(std::memory_order_release);
            }
        if (!found) return false;  // too many streams: pass the real mic through
        if (found->key.load(std::memory_order_relaxed) != stream) {
            found->reader = Reader{};
            found->key.store(stream, std::memory_order_relaxed);
        }
        found->touched.store(now, std::memory_order_relaxed);
        bool filled = found->reader.fill(s, stat, out, floating, channels, rate, frames);
        found->busy.clear(std::memory_order_release);
        return filled;
    }
};

}  // namespace mm
