# Log of the QNN speed tests

Device: vivo V2329A · Snapdragon 8 Gen 3 (SM8650, HTP v75) · Android 14 · ORT `onnxruntime-android-qnn` 1.22.0 + `qnn-runtime` 2.33.0.
Numbers are the mean of 5 runs in ms per run; input: hubert 16320 samples (about 1 s at 16k), synthesizer 100 frames. The error is the largest relative error against the CPU output of the same model.

## Conclusions (2026-11-23)
- **The release version stays on the CPU**, P1-6 (the QNN dependency) is put off. CPU in the foreground: hubert about 64–68 ms, synthesizer about 115–124 ms, far below the target of 300 ms.
- The GPU (QNN) works in the app process (needs `uses-native-library libOpenCL.so`) but takes only fragments of the graph and is 3–6 times slower than the CPU.
- The NPU (QNN HTP) **can be reached** in the app process: the static QDQ model of hubert creates a session for the whole graph (no fallback) and runs; but at 861 ms per run with an error of 1.17 it is slow and wrong, so not usable.
- HTP doesn't support the present models (MatMulInteger, QLinearConv, dynamic shapes); with the synthesizer made static, creating the QNN session gives `SafeInt Integer overflow` (cause not found).

## qnntest-3 (1e25d67): app in the foreground, with the DSP path and OpenCL fixed
| Model | Process | CPU | GPU (QNN) | HTP | HTP whole graph |
|---|---|---|---|---|---|
| hubert_qnn_a16w8 | App | 163.9 | FAIL (NHWC Conv) | 866.9 (error 1.26) | 861.1 (error 1.17) |
| synth_qnn_a16w8 | App | 381.5 | FAIL (SafeInt) | FAIL | FAIL |
| synth_f32_static | App | 322.9 | FAIL | FAIL | FAIL |
| hubert_dyn8 | App | 68.5 | 215.0 (0.130) | FAIL (6031) | FAIL (has CPU nodes) |
| rmvpe_q8 | App | 37.2 | 93.2 (0.136) | FAIL (6031) | FAIL |
| atri48_stream_qdq | App | 115.0 | CRASH | CRASH | CRASH |
| atri48_stream_b50_qdq | App | 190.5 | CRASH | CRASH | CRASH |
| hubert_qnn_a16w8 | shell | 182.7 | FAIL | ~865, then rc=139 | ~860, then rc=139 |
| hubert_dyn8 | shell | 63.4 | 365.4 | CRASH | CRASH |
| rmvpe_q8 | shell | 35.5 | 201.7 | CRASH | CRASH |
| atri48_stream_qdq | shell | 124.0 | CRASH | CRASH | CRASH |
| atri48_stream_b50_qdq | shell | 193.4 | CRASH | CRASH | CRASH |

## qnntest-2 (3749a90): the app's test process was throttled in the background
App: hubert_dyn8 CPU 832 / GPU 824 / HTP 830 (really fell back to the CPU); shell: hubert_dyn8 CPU 64.5, GPU 413, HTP execution error 6031; synthesizer on GPU/HTP: segmentation fault.
Causes: the `:probe` process was in the background; libOpenCL isn't in the app's namespace; `:probe` didn't set `ADSP_LIBRARY_PATH`.

## qnntest-1 (a5c9e0e)
shell: hubert/rmvpe QNN "Failed to finalize QNN graph"; atri48 on the GPU: segmentation fault, rc=139.

## Converting the models (convert/)
- `deq_hubert.py`: turns MatMulInteger+DynamicQuantizeLinear of hubert_dyn8 back into fp32 MatMul, fixed T=16320; `fold.py` folds constants.
- `qdq.py`: QNN QDQ quantization (A16W8, MinMax, 10 calibration clips). hubert A16W8 against fp32: cosine 0.973 (dyn8: 0.986); A8W8: cosine 0.085, not usable.
- `synth.py`: replaces the synthesizer's random operators (RandomNormalLike/RandomUniform) with constants and makes it static, only for speed tests, A16W8 SNR 16.3 dB.
- The synthesizer models come from character voices; by the project's rules they don't go into the public repository.

## Next steps (test package only)
fp16 hubert on HTP; find the SafeInt overflow of the synthesizer; rc=139 at the end of HTP in the shell process.

## qnntest-4, to be tested (2026-11-25, local build, not committed, not released)
Goal: rewrite the vocoder graph the way mobile-rvc does and give the fp32 graph to QNN HTP, which runs it in fp16 (`enable_htp_fp16_precision=1`).

**Conversion** (`convert/dec_rewrite.py`, results on the local machine in `/workspace/work/qnnconv/dec4/`; models made from character voices don't go into the repository)
- Dequantize (weight DQ folded into fp32, activation Q→DQ removed) → cut out dec (inputs z[1,192,35], har[1,1,35×upp], T=100 tier) → rewrite:
  - noise_convs.3 (k1) → Mul+Add; noise_convs.0/1/2 (k=2s, stride s) → polyphase split of har + 3-tap Conv with s channels;
  - 40k→48k tail `/rs/ConvTranspose` (1→1, up=6, K=144) → 24 Slices + Concat + MatMul[6×24] + interleaving (only in MicMask);
  - speaker condition: in the present models cond is already folded into the conv_pre bias, and so is the cond of flow; there is no convolution of length 1 to change.
- Check on the host (ORT CPU, 3 sets of jfk features): SNR before/after the rewrite 120–130 dB, largest absolute error ≤6e-7 (one 40k v2 and one 48k v2 voice);
  the rewritten whole synthesizer against the original with the same noise: SNR 120–130 dB. On the host, onnxconverter's fp16 approximation against fp32 gives 29–35 dB (says nothing about HTP).

**APK**: `qnntest-4.apk` (ORT 1.22.0 + QNN 2.33.0, as qnntest-3); for comparison `qnntest-4-ort129.apk` (ORT 1.29.0 + QNN 2.42.0, the versions mobile-rvc uses), same package name, install one over the other to switch.

**Steps on the phone**: import these files with "1'. Choose model files" (each .onnx with its `.onnx.inputs`), then tap "4. qnntest-4 (app process)", optionally "5. (shell)", and finally "Copy log".
| File | Purpose |
|---|---|
| `<voice>_dec_rw_notail.onnx` | rewritten vocoder (up to tanh, without the 48k tail): the most important test |
| `<voice>_dec_rw.onnx` | rewritten vocoder (with the rewritten 48k tail) |
| `<voice>_synth_rw.onnx` | rewritten whole synthesizer (random operators replaced by constants), to see whether the whole graph fits on HTP |
| `<voice>_dec_f32.onnx` | fp32 vocoder, not rewritten (comparison: HTP is expected to refuse it) |
| `hubert_f32_static.onnx` | fp32 hubert (T=16320), comparison for fp16 on HTP |

Tiers: CPU 4 threads / NPU fp16 (fallback allowed) / NPU fp16 whole graph (no fallback) / NPU fp16 whole graph + context cache (finalization mode 3, created first, then loaded from the cache).
Noted for each: whether the session was created and how long it took, first run, steady p50/p95 (20 runs), SNR against the CPU output; the last line is the "qnntest-4 summary".
What to look for: whether the whole graph (no fallback) creates a session; the `partition`/`supported` lines in the log (how many nodes QNN takes); whether SafeInt still appears; p50 compared with the CPU; SNR (for reference: NEON fp16 41–55 dB).

| Model | Process | ORT | CPU p50 | NPU fp16 | NPU whole graph | whole graph + cache | SNR |
|---|---|---|---|---|---|---|---|
| (to be filled in) | | | | | | | |

## qnntest-4, results on the phone (vivo V2329A, SM8650, Android 14, ORT 1.22 + QNN 2.33, 2026-11-25)
App process (p50, dec of the T=100 tier, real inputs):
| Model | CPU 4 threads fp32 | HTP fp16 | HTP whole graph, no fallback | HTP + context cache | SNR against the CPU |
|---|---|---|---|---|---|
| dingzhen_dec_rw_notail | 321.5 ms | 41.0 ms | 40.3 ms | 39.1 ms (loading 192 ms) | 11.8 dB |
| dingzhen_dec_rw | 333.6 ms | 41.1 ms | 41.2 ms | 40.5 ms (loading 189 ms) | 11.8 dB |
| atri48_dec_rw | 352.6 ms | 45.7 ms | 48.7 ms | 43.7 ms (loading 195 ms) | 15.3 dB |
- The whole graph without fallback creates a session, SafeInt didn't appear again; first compile 4–5 s, creating the context cache 6–10 s (about 31 MB).
- Not accurate enough: all HTP tiers have the same SNR (11.8 / 15.3 dB, largest relative error 0.83 / 0.22), below 20 dB; the fp16 simulation on the host gives 29–35 dB.
- shell process: HTP finishes the timing (p50 about 38–40 ms), but there is a segmentation fault (rc=139) after each check, probably when the session is released / the process exits (inferred).
- The ORT 1.29 package wasn't tested for comparison.

## qnntest-4-ort129 (ORT 1.29 + QNN 2.42) · vivo V2329A SM8650 · 2026-11-25 18:26
- SNR vs CPU: dingzhen 32.9 dB (largest relative error 0.024), atri48 34.1 dB (0.029). ORT 1.22/QNN 2.33 had 11.8/15.3 dB → the inaccuracy came from the old QNN backend (observed).
- App process, HTP p50: dingzhen_notail 38.5 / whole graph 39.0 / cache 36.6 ms; atri48 45.3 / 44.9 / 43.9 ms. CPU fp32 279–363 ms.
- shell process (uid 2000): HTP finished every check and printed the SNR, no segfault (observed). p50 dingzhen 36.6–38.7, atri48 43.6–45.2 ms.
- Creating the cache 6.6–9.1 s, loading it 173–204 ms; first compile 3.9–5.6 s.

## qnntest-6 (2026-11-25, vivo V2329A SM8650 Android 14, ORT 1.29 + external QNN 2.42 V75 package)
The APK has no libQnn*.so, the QNN package is imported as a zip; the app loads it from files/qnn, the shell from /data/local/tmp/micmask-qnn (observed; /proc/self/maps confirms that the external folder is mapped).
- All 12 checks × 2 processes finished, no crash; SNR as in qnntest-4 (32.9 / 34.1 dB).
- "no compiler · cache only" (without libQnnHtpPrepare.so, no Prepare in maps) runs in both app and shell: creating the session 223–289 ms, p50 35.9–44.0 ms.
- p50 (app/shell, ms): dingzhen_notail CPU 236/257, HTP 39.0/38.6, cache 36.1/36.1, cache only 36.0/35.9; atri48 CPU 309/343, HTP 45.0/44.5, cache 43.7/43.2, cache only 43.9/43.9; dingzhen_dec_rw CPU 264/287, HTP 38.7/38.9, cache 36.8/36.4, cache only 36.8/36.7.
- Creating the cache 5.7–8.8 s; creating the session for the whole graph the first time 3.4–5.5 s.
Conclusion: downloading when needed works; once the cache exists the compiler can be deleted, and running needs only about 6.4 MB of libraries.

## qnntest-7b / 7c (2026-11-26, general ORT 1.32 package: CPU / NNAPI / WebGPU, shell process, in ms)
| Device | Model | CPU 4 threads | NNAPI | WebGPU |
|---|---|---|---|---|
| vivo V2329A · SM8650 (7b) | hubert_dyn8 | about 60–70 | — | segmentation fault (rc=139) |
| vivo V2329A · SM8650 (7b) | rmvpe_q8 | 38 | — | 521 (largest relative error 6.574) |
| realme RMX5060 · MT6989 · Android 15 (7c) | hubert_dyn8 | 122.4 | 806.0 (creating the session 31340, output NaN) | 135.0 (error 0.179) |
| realme RMX5060 · MT6989 · Android 15 (7c) | rmvpe_q8 | 49.8 | 346.9 (creating the session 14547, error 0.094) | 348.2 (error 0.136) |

Conclusion: the GPU (WebGPU) and MediaTek's NNAPI are both slower than the CPU and have errors or crashes, so they aren't used; MediaTek phones stay on the CPU. With 7c the whole app process group ended in CRASH (CPU included), cause not looked into. For the log see `2026-11-26-qnntest-7c-realme-mt6989.log`.
