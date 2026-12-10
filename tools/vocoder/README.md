# Native NEON fp16 vocoder: offline verification tool

App side: `app/src/main/cpp/vocoder/` (kernels ported from [nasuiyile/mobile-rvc](https://github.com/nasuiyile/mobile-rvc), MIT, see NOTICE.md),
`core/.../VocoderSplit.kt` (splits the first-half graph + fp16 dec weights out of the streaming synthesizer ONNX on the phone), `app/.../NeonVocoder.kt` (JNI and cache), `LiveRvc.kt` (switch `ai_vocoder`).

## Splitting (PC/JVM, same code as on the phone)

```sh
TASK=":cli:installDist" sh build.sh          # or ./gradlew :cli:installDist
java -cp "cli/build/install/cli/lib/*" micmask.cli.VocTestKt model_stream_qdq.onnx outdir
# → outdir/pre.onnx (ORT first-half graph) check.onnx (original graph + z/har/cond outputs) dec.mmvoc (fp16 weights) names.txt
```

## Building voc_cli on a host (Linux arm64; fp16 needs CPU support for asimdhp; on x86_64 drop -march and only the fp32 scalar path runs)

```sh
S=app/src/main/cpp/vocoder
clang++ -std=c++17 -O3 -march=armv8.2-a+fp16 -c $S/conv_f16.cpp -o /tmp/f16.o
clang++ -std=c++17 -O3 $S/conv_f32.cpp $S/native_decoder.cpp tools/vocoder/voc_cli.cpp /tmp/f16.o -lpthread -o /tmp/voc_cli
```

## Comparison

```sh
python3 tools/vocoder/compare.py outdir /tmp/voc_cli calib.npz --threads 2 --n 4
```

`voc_cli` uses the regular layout by default. Append `--fused` after the repeat-count argument to compare the fused computation using the same weights and inputs. The two tests below need no model; they check, respectively, the output of each convolution layout and whether the thread pool skips or repeats work.

```sh
S=app/src/main/cpp/vocoder
c++ -std=c++17 -O2 -I"$S" "$S/conv_f32.cpp" tools/vocoder/conv_layout_check.cpp -pthread -o /tmp/check-layout
c++ -std=c++17 -O2 -I"$S" tools/vocoder/thread_pool_check.cpp -pthread -o /tmp/check-pool
/tmp/check-layout && /tmp/check-pool
```

When building `check-layout` on arm64, compile `conv_f16.cpp` separately into `/tmp/f16.o` as in the host build commands above and link it. On x86-64 it runs the scalar FP32 comparison.

`compare.py` implements an independent fp32 reference in PyTorch (it reads the ONNX weights directly and dequantizes them, bypassing the Kotlin extraction code) and outputs:
`neon16_vs_ref32` (fp16 kernel error), `neon32_vs_ref32`, `ref32_vs_ort` (gap between the dec of the existing ORT QDQ whole graph and fp32) and timing.

## 2026-11-25 host measurements (Neoverse-V2 arm64, 2 cores, not a phone)

| Model | NEON fp16 vs fp32 reference SNR | NEON fp32 vs reference | ORT QDQ dec vs reference | NEON fp16 2 threads | ORT whole graph 2 threads (of which first half) |
|---|---|---|---|---|---|
| Chuchu v2 40k L35 (convert_rvc.py) | 41–49 dB | 58–67 dB | 0.2–13.5 dB | ≈158 ms | ≈109 ms (≈12 ms) |
| atri48 v2 48k L35 (old export) | 45–55 dB | 61–74 dB | 13.6–22.9 dB | ≈192 ms | ≈129 ms (≈12 ms) |
| KIKI v1 40k L35 (phone .pth import template, cond not fused) | 50–51 dB | 69 dB | 8.6–13.8 dB | ≈160 ms | ≈110 ms (≈12 ms) |

Conclusion: the numerics are correct, but on this host ORT's int8 QDQ convolution (i8mm/dotprod) is about 1.5x faster than the fp16 kernel, so the "Auto" option benchmarks both at load time and enables NEON only when it is faster. Speed on a phone has to be measured on a real device.
