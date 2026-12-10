# LiteRT / MediaTek single-stage probe

This tool is installed and run separately. With one fixed input it first builds a LiteRT CPU reference, then tries NPU inference through the MediaTek interface the system already exposes. MicMask's real-time vocoder and the Shizuku service keep using their own performance configuration. For supported models and driver requirements see [Google's LiteRT notes on MediaTek](https://developers.google.com/edge/litert/next/mediatek).

## Build and test data

From the MicMask repository root, build with the same JDK 17, Android SDK 37 and Gradle Wrapper as the CPU build. Resolving dependencies for the first time needs access to Google Maven; add `--offline` when the project cache already has them. The default output is `tools/mediatek-probe/build/outputs/apk/debug/MicMaskMediaTekProbe-debug.apk`. The packaged contents have been checked: they include LiteRT, JNI, the MediaTek compile/dispatch plugin and the license notices of the three dependencies. The vendor driver is provided by the device.

```powershell
.\gradlew.bat -p tools/mediatek-probe assembleDebug
```

The probe reads three files from the directory chosen in the Android system file picker. Every input and output must be a fixed-shape float32 tensor. Each vector has at most 2 million elements and the model is limited to 256 MiB. Both vector files are little-endian, element by element, with no header.

| File | Content |
| --- | --- |
| `stage.tflite` | A single-input, single-output stage that has passed the host numerical check |
| `input.f32` | The same input fed to ORT, LiteRT CPU and the NPU request |
| `expected.f32` | The desktop ONNX Runtime CPU reference output for the same window |

### Generating the test directory from your own HuBERT weights

The PowerShell commands below run from the repository root, using Python 3.12 and a virtual environment inside the project. The last line can be changed to your own `hubert_dyn8.onnx` path. The converter uses the fixed speech sample in the repository, extracts three windows starting at 0, 2 and 4 seconds, runs inference with both desktop ORT and LiteRT CPU, and writes the first input and the ORT reference output.

```powershell
py -3.12 -m venv build/rvc-perf/mediatek-venv
$python = ".\build\rvc-perf\mediatek-venv\Scripts\python.exe"
& $python -m pip install --only-binary=:all: --cache-dir build/rvc-perf/pip onnx2tf==2.6.9
& $python tools/mediatek-probe/conversion/convert_hubert.py build/rvc-perf/models/hubert_dyn8.onnx build/rvc-perf/mediatek/speech
```

This host verification used Windows x64, onnx2tf 2.6.9, ONNX 1.20.1, ORT 1.26.0 and LiteRT CPU 2.1.2. The seven-layer convolutional front end of the real HuBERT was converted into a 16,828,960-byte model. Its input is a 16 kHz waveform `[1,16320]`. The original ONNX output is `[1,50,512]` and the converted output is `[1,512,50]`. The script transposes the reference output explicitly before comparing; the maximum element-wise absolute error over the three speech segments is `2.33 × 10⁻⁷`. When this is later reconnected to HuBERT, the axis order the Transformer needs must be restored too.

The front end has 32 LiteRT built-in operators, including 7 `CONV_2D` and 7 `GELU`, plus reductions, arithmetic, reshapes and transposes. The full HuBERT v2 had two conversion attempts. In the direct export, the encoder positional convolution produced a custom `ONNX_CONV`, and desktop LiteRT reported a missing implementation when allocating tensors. Splitting the grouped convolution into 16 convolutions and concatenating them ran, but for the first speech segment 38,383 of the 38,400 outputs exceeded the tolerance, with a maximum absolute difference of about 3.698. The cause of the difference is still to be located. By default the converter generates the seven-layer front end that passes the numerical check.

The conversion command generates the three phone input files and `host-check.json` in the given directory. The report stores the error of each window, the axis order, the model operators and the tool versions. The phone probe uses LiteRT 2.3.0 and re-verifies the CPU reference on the phone.

On the desktop, LiteRT 2.3.0 `CompiledModel`, the same version as the Android probe, was also used to verify input, invocation, readback and release with the actual files. The maximum absolute error of the first 25,600 features against ORT is within `2.70 × 10⁻⁷`. In a separate Python environment with `ai-edge-litert==2.3.0` and NumPy installed, `check_compiled_cpu.py build/rvc-perf/mediatek/speech` can be rerun. To reproduce the two failures of the full graph, pass `--scope full` and `--scope full-groups` to the converter, each with its own empty output directory. [Desktop CompiledModel check script](conversion/check_compiled_cpu.py)

## Standalone probe APK

1. Install the probe APK built above on an arm64 device running Android 12 or later. The package name is `com.taocrypt.micmask.mtkprobe`. Put the three files above into the same subdirectory that can be selected on the phone.
2. Open "RVC NeuroPilot 实验" (the app's UI is in Chinese), tap "选择实验文件夹并运行" (select experiment folder and run), and choose that subdirectory in the system picker. The separate `:probe` process first compares the LiteRT CPU output with the reference element by element and saves it, then requests the NPU. An ordinary app UID is enough to run this probe.
3. When it finishes, tap "复制报告" (copy report). The report is also saved at `files/last-probe.txt` in the app's private directory, and the run log tag is `RVC-MTK-PROBE`. The report records the device, system, process, actual library directory, input and output shapes, session creation time, first call time and the p50 / p95 of the following 10 calls. Input copy, invocation and readback are reported separately in microseconds. The current invocation does not enable LiteRT's application compile cache; load time on a cache hit has to be measured separately.
4. The numerical check requires every element to be finite and the absolute difference to be within `1e-4 + 1e-3 × |reference|`. When the system interface is unavailable, the run fails or the error is out of tolerance, the report uses the CPU output that has already been verified and saved. If not even the input or the CPU reference can be verified, the result is `NONE`. If a vendor driver makes the experiment process exit, the UI can report the fallback based on the CPU result already persisted.

The timings in this report cover only the given model stage. After the NPU request succeeds and the output passes, the node count and partition count are still recorded as unknown. Whole-graph coverage on the device, visibility from the MicMask injection process, end-to-end latency, heating and sound quality all remain to be verified on real hardware.
