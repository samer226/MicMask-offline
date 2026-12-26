// MicMask kX rack: FX8010 (EMU10K1 / 10K2) DSP instruction interpreter.
// Copyright (c) 2026 Taocrypt. GPL-3.0-or-later.
//
// Instruction semantics follow h/interface/dsp.h and dspnames.h of the kX Project (kxproject/kx-audio-driver, GPL-2 or later),
// h/interface/plgmath.h (log_DANE / exp_DANE, the LOG/EXP algorithm as described in the as10k1 manual) and www/help/dane.htm;
// the code is our own and contains no kX source. Not compared against real hardware; some details (CCR B/N flags, multi-term SKIP conditions) are inferred from how kX microcode uses them, see docs/kx-rack.md.
//
// Data: 32-bit fixed point (1.31), accumulator int64 (in units of 2^-31, equivalent to the upper part of a 67-bit accumulator with 4 guard bits).
// All state is allocated once in the Image; process() does not allocate or lock. Parameter changes go through a single-producer single-consumer ring queue.
#pragma once
#include <atomic>
#include <cstdint>
#include <cstddef>

namespace kx {

enum Op : int32_t { MACS = 0, MACS1, MACW, MACW1, MACINTS, MACINTW, ACC3, MACMV, ANDXOR, TSTNEG, LIMIT, LIMIT1, LOG, EXP, INTERP, SKIP };

// fixed register slots inside the engine (KxImage on the Kotlin side matches)
enum Slot : int32_t { S_SINK = 0, S_ACCUM = 1, S_CCR = 2, S_NOISE1 = 3, S_NOISE2 = 4, S_DBAC = 5, S_IRQ = 6, S_ZERO = 7, S_FIRST = 8 };

// CCR flag bits
enum : uint32_t { CC_B = 0x01, CC_N = 0x02, CC_M = 0x04, CC_Z = 0x08, CC_S = 0x10 };

constexpr int32_t MAGIC = 0x4B585231; // 'KXR1'
constexpr int HDR = 16;
constexpr int MAX_BP = 16;
constexpr int PROG_INTS = 4 + 2 * MAX_BP;

struct Ins { int32_t op, r, a, x, y; };
// pre-decoded instruction (test10): op already merges the pre-flag 'materialize accumulator / CCR back into the register first' (op | PRE_*), r is rewritten to the actual write slot
// (unwritable slot → dummy slot nreg), fk = how lazy CCR is computed (0 saturating, 1 non-saturating, 2 direct CCR write). One D_END at the end of each program segment.
struct DIns { int32_t r, a, x, y; uint8_t op, fk, pad0, pad1; };
enum : uint8_t { PRE_ACC = 0x10, PRE_CCR = 0x20, D_END = 0x40 };
struct Prog { int32_t start, len, mode, nbp; int32_t bpIn[MAX_BP], bpOut[MAX_BP]; };
struct Tram { int32_t* buf; int32_t size; int32_t base; };
struct Acc { int32_t data, addr, tram, write; };

struct Cmd { int32_t kind, a, b, c; };
enum CmdKind : int32_t { C_SETREG = 1, C_PATCH = 2, C_MODE = 3, C_CLEAR = 4 };

class Rack {
public:
    // build from an Image (int32 array); returns nullptr on failure. Call only off the audio thread.
    static Rack* create(const int32_t* img, size_t n);
    ~Rack();
    // mono float in and out (may be in place), any n. Audio thread.
    void process(const float* in, float* out, int n, const float* aux = nullptr);
    // per-sample integer interface (for tests): inL/inR → outL/outR
    void step(int32_t inL, int32_t inR, int32_t auxL, int32_t auxR, int32_t* outL, int32_t* outR);
    // parameter delivery (any non-audio thread; multiple writers must serialize externally). Returns false when the queue is full.
    bool push(const Cmd& c);
    int32_t nreg() const { return nreg_; }
    // the S_ACCUM slot mirrors the accumulator's saturated value in the hot loop (for speed); externally it still reports the initial value in the Image, same as the reference engine
    int32_t reg(int i) const { return (i >= 0 && i < nreg_) ? (i == S_ACCUM ? init_[i] : r_[i]) : 0; }
    // statistics: number of instructions executed (last process call)
    int64_t lastInstr() const { return lastInstr_; }
private:
    Rack() = default;
    void drain();
    inline void run(int32_t prog);
    void decode(int32_t i);
    void decodeAt(int32_t d, int32_t ci);
    int32_t nreg_ = 0, ncode_ = 0, ndcode_ = 0, nprog_ = 0, ntram_ = 0, nacc_ = 0;
    int32_t micL_ = S_ZERO, micR_ = S_ZERO, outL_ = S_ZERO, outR_ = S_ZERO, auxL_ = S_SINK, auxR_ = S_SINK, flags_ = 0;
    int32_t* r_ = nullptr; int32_t* init_ = nullptr;
    Ins* code_ = nullptr; DIns* dcode_ = nullptr; int32_t* dmap_ = nullptr; int32_t* dstart_ = nullptr; Prog* prog_ = nullptr; Tram* tram_ = nullptr; Acc* acc_ = nullptr; int32_t* tramMem_ = nullptr;
    int64_t accum_ = 0; uint32_t rng_ = 0x12345678u; int32_t dbac_ = 0;
    int64_t lastInstr_ = 0;
    static constexpr int QN = 4096;
    Cmd q_[QN];
    std::atomic<uint32_t> qw_{0}, qr_{0};
};

// LOG / EXP (as10k1 manual algorithm, see log_DANE in plgmath.h): public for unit testing
int32_t dsp_log(int32_t x, int32_t maxexp, int32_t sign);
int32_t dsp_exp(int32_t y, int32_t maxexp, int32_t sign);

} // namespace kx
