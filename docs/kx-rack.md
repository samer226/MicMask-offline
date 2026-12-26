# kX rack (FX8010 interpreter) notes

## Sources

- Instruction semantics: `h/interface/dsp.h`, `dspnames.h`,
  `h/interface/plgmath.h` (`log_DANE` / `exp_DANE`) and `www/help/dane.htm` of the kX Project (kxproject/kx-audio-driver, GNU GPL v2 or later).
- Plugin microcode: extracted by `tools/kx/gen_microcode.py` from the `da_*.cpp` of each plugin in the kX source tree, generating `app/src/main/assets/kxfx/microcode.txt`;
  the original copyright line of each plugin is kept verbatim in the `P` lines of that file.
- The interpreter (`app/src/main/cpp/kx/`) and the Kotlin reference implementation (`kx/KxRefEngine.kt`) were written for this project and contain no kX source.

## Numeric model

- Data is 32-bit fixed-point 1.31; the accumulator is held in int64 (in units of 2^-31), equivalent to the high part of a 67-bit accumulator with 4 guard bits.
- MACS / MACSN / MACINTS / ACC3 / INTERP: results saturate to 32 bits, setting the S bit of CCR on saturation; MACW / MACWN / MACINTW: wrap around.
- MACMV: R ← A, and at the same time accumulator += X·Y.
- LOG / EXP: algorithm per the as10k1 manual (X is the max exponent 1..31, Y is the sign mode 0 keep / 1 absolute / 2 negative absolute / 3 invert).
- After every non-SKIP instruction CCR is set from the result: Z (=0), M (<0), N (normalized: top two bits differ), S (saturated); the B bit is not set (inferred: no dependency seen in kX microcode).

## SKIP

`SKIP R, CCR, TEST, N`: TEST of 0x7fffffff always skips; otherwise up to 3 groups of 10 bits each (low 5 bits: flags required to be 1, high 5 bits: flags required to be 0), and if any group is satisfied the next N instructions are skipped.
The unit test `skipMatchesDaneDocumentedTests` covers all common conditions listed in dane.htm (=0, ≠0, <0, ≤0, >0, ≥0, saturated, always skip).
How the hardware combines multiple condition groups (AND / OR) is not publicly documented; "OR" is assumed here; the microcode shipped with kX only uses the one-group / two-group forms above.

## TRAM

One ring buffer per delay line; per sample: run all plugins first → write accesses write → base address advances one slot → read accesses read (for the next sample).
Address registers are the sample count << 11, following kX convention.

## Verification

- `KxGoldenDumpTest` runs 14 plugins, 24000 samples each, with the Kotlin reference implementation and writes `app/build/kx-golden/*.bin`;
  `tools/kx/host_check.cpp` compares the native interpreter sample by sample (bit-exact required) and measures the time per sample.
