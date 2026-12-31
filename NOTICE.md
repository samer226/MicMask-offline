# NOTICE

MicMask is released under the GNU General Public License v3.0 (see LICENSE).

## Upstream project

MicMask is derived from atri-vc and keeps its copyright and license notice:

> atri-vc — https://github.com/spider996/atri-vc
> MIT License, Copyright (c) 2026 不太高性能萝卜籽
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## Third-party components

The full Apache-2.0 text is in notices/Apache-2.0.txt. The components under ui2/glass were ported via Miuzarte/ScrcpyForAndroid (Apache-2.0); the source file headers keep the attribution.

### mobile-rvc (MIT)

The native NEON fp16 vocoder (`app/src/main/cpp/vocoder/`: conv_f16/conv_f32 convolution kernels, thread pool, NSF-HiFiGAN decoder) is ported from
[nasuiyile/mobile-rvc](https://github.com/nasuiyile/mobile-rvc); the source file headers state the origin and the changes. Full text in `notices/mobile-rvc-MIT.txt`:

> mobile-rvc — https://github.com/nasuiyile/mobile-rvc
> MIT License, Copyright (c) 2026 nasuiyile
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

The decoder structure of mobile-rvc was in turn ported from RVC (listed in mobile-rvc's THIRD_PARTY_NOTICES.md), so its notice is kept as well. Full text in `notices/RVC-MIT.txt`:

> RVC-Project/Retrieval-based-Voice-Conversion-WebUI — https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
> MIT License, Copyright (c) 2023 liujing04, Copyright (c) 2023 源文雨, Copyright (c) 2023 Ftps
>
> (The license terms are the same as the MIT text above)

### libjamesdsp (GPL-2.0, included here under GPL-3.0 because upstream names no version) and RootlessJamesDSP (GPL-3.0)

The JamesDSP engine of the sound card's "Advanced (JamesDSP)" card (`app/src/main/cpp/jamesdsp/`, built as a separate `libmicmask_jdsp.so` that is loaded only when the card is on) is a copy of the libjamesdsp source code by James Fung ([james34602/JamesDSPManager](https://github.com/james34602/JamesDSPManager)), taken from [Audio4Linux/JDSP4Linux](https://github.com/Audio4Linux/JDSP4Linux) (with the subtree of ThePBone/JamesDSPManager's extensions branch and EELStdOutExtension, Tim Schneeberger). The upstream files are unchanged and keep their copyright headers; the text of the GPL-2.0 is in `app/src/main/cpp/jamesdsp/LICENSE`, the origin and license of each file in `app/src/main/cpp/jamesdsp/README.micmask`. The upstream headers don't name a version; under section 9 of the GPL-2.0, MicMask distributes the whole program under GPL-3.0.
The JNI wrapper (`jni_jamesdsp.c`) and the import of JamesDSP presets (`JdspPresetImport.kt`) follow interface ideas of [ThePBone/RootlessJamesDSP](https://github.com/ThePBone/RootlessJamesDSP) (GPL-3.0, Tim Schneeberger); the code is our own, not copied. The tube, dynamic bass and limiter threshold / release of the sound card's effect chain follow ideas of JamesDSP too, with our own code.

### RNNoise (BSD-3-Clause)

Noise reduction of the sound card's "Cleanup" card and the voice detection of its noise gate / AGC (`app/src/main/cpp/rnnoise/`, RNNoise v0.1.1, [xiph/rnnoise](https://github.com/xiph/rnnoise)), distributed with the APK, source unchanged. Full text in `notices/RNNoise-BSD-3.txt` (same as `app/src/main/cpp/rnnoise/COPYING`):

> rnnoise — https://github.com/xiph/rnnoise
> BSD-3-Clause, Copyright (c) 2017, Mozilla; Copyright (c) 2007-2017, Jean-Marc Valin; Copyright (c) 2005-2017, Xiph.Org Foundation; Copyright (c) 2003-2004, Mark Borgerding

### kX Project (GPL-2.0 or later, included here under GPL-3.0)

The sound card's "kX Rack" (`app/src/main/cpp/kx/`, `app/src/main/kotlin/com/taocrypt/micmask/kx/`): the meaning of the FX8010 instructions, the LOG/EXP algorithms and the use of SKIP/CCR follow `h/interface/dsp.h`, `dspnames.h`, `plgmath.h` and `www/help/dane.htm` of [kxproject/kx-audio-driver](https://github.com/kxproject/kx-audio-driver); the interpreter is our own code. The table of plugin microcode `app/src/main/assets/kxfx/microcode.txt` was extracted from the source code of the kX plugins (`da_*.cpp`) with `tools/kx/gen_microcode.py`; the original copyright line of each plugin (for some APS plugins including "E-mu Systems/Creative Technology, Ltd.") is kept in the `P` lines of that file. The conversion of parameters in `kx/KxPlugins.kt` is ported from the C++ source code of the kX plugins. Full text of the kX license in `notices/kX-Project-GPL-2.txt`:

> kX Project Audio Driver, DSP Effects and utilities, kX SDK
> Copyright (c) 2001-2014 Eugene Gavrilov and others. GNU GPL v2 or (at your option) any later version.

### MicUp (MIT)

"Bypass a heavy module after it was too slow several times in a row, try again when the user turns it on again" for the sound card's heavy modules (RNNoise, 15-band EQ, JamesDSP) and the GTCRN input noise reduction of the AI voice changer (`app/src/main/kotlin/com/taocrypt/micmask/inject/OverrunGuard.kt`) follows the idea of the plugin watchdog of [papergray/MicUp](https://github.com/papergray/MicUp); our own Kotlin code, not copied. Full text in `notices/MicUp-MIT.txt`:

> MicUp — https://github.com/papergray/MicUp
> MIT License, Copyright (c) 2026 Gray
>
> (The license terms are the same as the MIT text above)

### Quve (GPL-3.0) and ViPER4Shizuku (GPL-3.0): capturing the backing track

The "Quve way" of "Mixer → Backing → Capture" (`app/src/main/kotlin/com/taocrypt/micmask/inject/AccCaptureQuve.kt`) and the planning of the mix rules (`planMixRules`, `CAPTURED_USAGES`, `NON_CAPTURED_USAGES`, `MAX_CRITERIA_PER_MIX` in `inject/AccCapPlan.kt`) are adapted from [nanbeimerco/Quve](https://github.com/nanbeimerco/Quve) (GPL-3.0, v1.11.2 / commit 54d4720, `AudioLoopbackUserService.kt`): a loopback AudioPolicy with only `ROUTE_FLAG_LOOP_BACK` in a uid 2000 process, the "exclude all other usages" rules (they keep "pause when headphones are unplugged") and the way out with more than 20 rules, excluding a uid with `excludeMixRule`, registering with `registerAudioPolicyStatic`, building the sink from `REMOTE_SUBMIX` + `addr=` + `SUBMIX_FIXED_VOLUME` when `createAudioRecordSink` gives none, and playing the original sound with a low-latency AudioTrack of the own process. Letting the self-built sink belong to the shell package follows `capture-shizuku` of [Jirayu-ninl/ViPER4Shizuku](https://github.com/Jirayu-ninl/ViPER4Shizuku) (GPL-3.0, Copyright (C) 2026 TheIceJi).
Both are under GPL-3.0 like MicMask; the headers of the files with borrowed code keep the origin and license, and the full text of the license is this repository's `LICENSE`.
The "scrcpy way" (`inject/AccCapture.kt`) follows the idea of the playback audio source of [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy) (Apache-2.0); our own code, not copied.

### MeanVC2 voice cloning (experimental; the user imports the models, they are not distributed with the APK)

Live voice changing with a "voiceprint voice" and "Voice cloning" use the ONNX export of MeanVC2. The models are not included in this repository or the APK; the user imports the files, and their size and sha256 are checked.
Upstream: Hugging Face `kiarina/MeanVC2-ONNX` (revision `2db97430c6e315a819daa30e255e14615205a3d1`).

- **MeanVC2** (the conversion graphs fbank / asr / gtm / dit / vocos): MeanVC2: Robust Low-Latency Streaming Zero-Shot Voice Conversion,
  Guobin Ma, Yuxuan Xia, Yuepeng Jiang, Dake Guo, Hanke Xie, Jingbin Hu, Yanbo Wang, Lei Xie, Pengcheng Zhu (ASLP@NPU and others).
  Code https://github.com/ASLP-lab/MeanVC2 (commit 13acf84c1bf135ea5edad9c245b345289b06b33e, Apache-2.0 according to its README),
  weights https://huggingface.co/ASLP-lab/MeanVC2 (revision 39cdd19522fe896c227da691314d9a0e3b995486, Apache-2.0). Full Apache-2.0 text in notices/Apache-2.0.txt.
- **MeanVC2-ONNX / meanvc2_onnx** (kiarina, Apache-2.0): ONNX export and int8 quantization. MicMask's `MeanVc2Stream.kt` (streaming inference) and `MeanVc2Speaker.kt` (voiceprint extraction)
  are line-by-line ports of lib/src/stream.dart, lib/src/speaker.dart and tool/onnx_stream.py from https://github.com/kiarina/meanvc2_onnx.
- **Vocos** vocoder architecture: Copyright (c) 2023 Charactr Inc., MIT License, https://github.com/gemelo-ai/vocos, full text in notices/MIT-Vocos.txt.
- WeNet (Fast-U2++ streaming ASR encoder architecture, Apache-2.0, https://github.com/wenet-e2e/wenet); F5-TTS (the DiT backbone MeanVC2 is based on, https://github.com/SWivid/F5-TTS);
  the mel filter values of fbank come from torchaudio (BSD-2-Clause, https://github.com/pytorch/audio).
- **Speaker encoder** (`speaker/speaker.int8.onnx`, only needed to make a voiceprint): **Creative Commons Attribution-ShareAlike 3.0 Unported (CC BY-SA 3.0), not Apache-2.0.**
  The WavLM-Large + ECAPA-TDNN speaker verification model released by Microsoft in microsoft/UniSpeech (wavlm_large_finetune.pth,
  https://github.com/microsoft/UniSpeech/tree/main/downstreams/speaker_verification, repository license CC BY-SA 3.0), the checkpoint the MeanVC2 code uses for the reference voice.
  - **WavLM-Large**: Copyright (c) Microsoft Corporation, MIT License (notices/MIT-WavLM.txt), https://github.com/microsoft/unilm/tree/master/wavlm
    (weights from https://huggingface.co/s3prl/converted_ckpts, revision 8cad0b370e7e35f8d56951d95d2be036ea85510c)
  - WavLM model code from s3prl (Apache-2.0, https://github.com/s3prl/s3prl, commit ec8064b5889f81ca460fbe2c094ce576a6f120b7)
  - ECAPA-TDNN model code from the MeanVC2 repository (preprocess/models/ecapa_tdnn.py)
  - Changes (made by kiarina): exported as ONNX with a single waveform input (hidden layers and layer weighting as upstream); in speaker.int8.onnx the MatMul/Gemm weights are int8 quantized. The modified file is released under CC BY-SA 3.0.
  - Full license text in notices/CC-BY-SA-3.0-UniSpeech.txt (https://creativecommons.org/licenses/by-sa/3.0/). The app shows these credits and the license the first time, and the user must tick "the person whose voice it is has agreed" before importing it.
  - The voiceprint it makes (256 numbers) stays on the device and can be shared in an exported voice; whoever imports that voice doesn't need the encoder.

The original authors do not endorse this app. Only make voiceprints of your own voice or of someone who has agreed.

### LavaSR / NovaSR high-frequency completion (Apache-2.0, the user imports the models, they are not distributed with the APK)

"Advanced → Experimental → High-frequency completion" on the AI voice page (shown while a voiceprint voice is selected, off by default) extends MeanVC2's 16 kHz output to full-band 48 kHz with the two models below
(`lavasr_v2.fp16.onnx`, `lavasr_v2.int8.onnx`, `novasr.onnx`). They are not included in this repository or the APK. Full Apache-2.0 text in notices/Apache-2.0.txt.

- **LavaSR** (enhancer_v2) — Copyright Yatharth Sharma, Apache License 2.0. Code https://github.com/ysharma3501/LavaSR, weights https://huggingface.co/YatharthS/LavaSR.
  The network is based on Vocos (MIT, see above and notices/MIT-Vocos.txt).
- **NovaSR** — Copyright 2026 Yatharth Sharma, Apache License 2.0. Code https://github.com/ysharma3501/NovaSR, weights https://huggingface.co/YatharthS/NovaSR (pytorch_model_v1.bin).
  Upstream NOTICE: This product includes software developed by Yatharth Sharma https://github.com/ysharma3501
- Changes (Apache-2.0 section 4(b)): converted from the PyTorch weights to ONNX (opset 17) by MicMask. Of LavaSR only the backbone and the spectral head are exported (mel, ISTFT and the 8 kHz crossover are Kotlin code in the app,
  `BweDsp.kt`); the fp16 and int8 (MatMul / Gemm dynamic quantization) files are derived versions. In NovaSR the interpolation call was rewritten to a ratio so the length can vary; the values are unchanged.

The original authors do not endorse this app.

### TorchGate / noisereduce (MIT)

The input/output noise reduction (`app/src/main/kotlin/com/taocrypt/micmask/TorchGate.kt`, rewritten in Kotlin and changed to track the noise spectrum continuously) is based on
[TorchGate](https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI/tree/main/tools/torchgate) in RVC WebUI (author Asaf Zorea, released with RVC under the MIT license; notice in `notices/RVC-MIT.txt` above), whose spectral gating algorithm comes from
[timsainb/noisereduce](https://github.com/timsainb/noisereduce). Full text in `notices/noisereduce-MIT.txt`:

> noisereduce — https://github.com/timsainb/noisereduce
> MIT License, Copyright (c) 2019, Tim Sainburg
>
> (The license terms are the same as the MIT text above)

### GTCRN (MIT) and android-realtime-voice-isolation (MIT)

The default method of "Input noise reduction" of the AI voice changer (`core/src/main/kotlin/micmask/core/GtcrnStream.kt`) uses the GTCRN streaming model `core/src/main/resources/micmask/gtcrn.onnx` (352 KB), taken from `stream/onnx_models/gtcrn.onnx` of [Xiaobin-Rong/gtcrn](https://github.com/Xiaobin-Rong/gtcrn), sha256 `f648b02f2d7ff96ebcb0eec2219688a08ed12fe7e3d50f248605a90eba8cad17`, unchanged; we take the license of the weights to be the MIT license of the repository as a whole. Full text in `notices/GTCRN-MIT.txt`:

> gtcrn — https://github.com/Xiaobin-Rong/gtcrn
> MIT License, Copyright (c) 2024 Rong Xiaobin
>
> (The license terms are the same as the MIT text above)

Running this model hop by hop on Android (512-point sqrt-Hann STFT, hop 256, three cache tensors passed from frame to frame, mixing the original sound back in) follows [sk2andy/android-realtime-voice-isolation](https://github.com/sk2andy/android-realtime-voice-isolation) (MIT); our own Kotlin code. Full text in `notices/android-realtime-voice-isolation-MIT.txt`:

> android-realtime-voice-isolation — https://github.com/sk2andy/android-realtime-voice-isolation
> MIT License, Copyright (c) 2026 André Naumann
>
> (The license terms are the same as the MIT text above)

### FCPE pitch model (MIT, downloaded on demand, not distributed with the APK)

The optional "Pitch algorithm → FCPE" of live voice changing uses the FCPE model `fcpe_c_v001` bundled with torchfcpe 0.0.4. The ONNX export and INT8 (static QDQ) quantization were done by MicMask,
producing `fcpe_q8.onnx` (14,787,314 bytes, sha256 `46c0e81a0d115e068f49df8d957fb29cc19d7e101b23013ce933e190de84f7e6`),
hosted in the official model repository (CNB `taocrypt/MicMask` and the ModelScope mirror, `base/` directory, with `LICENSE-FCPE.txt`, `pitch` section of the manifest); it is downloaded from the model repository the user added only when the user selects FCPE, and is not included in this repository or the APK.
The mel front end and local_argmax decoding (`core/Fcpe.kt`) were rewritten in Kotlin following the torchfcpe source. Full MIT text in notices/FCPE-MIT.txt.

> FCPE — https://github.com/CNChTu/FCPE (PyPI: torchfcpe)
> MIT License
> Copyright (c) 2023 CN_ChiTu

### 3D-Speaker CAM++ speaker embedding model (Apache-2.0, downloaded on demand, not distributed with the APK)

The optional "Voiceprint gate" feature uses 3D-Speaker's CAM++ general Chinese speaker verification model (`speech_campplus_sv_zh-cn_16k-common`, trained on about 200,000 speakers, outputs 192-dimensional embeddings),
with the ONNX version exported by k2-fsa/sherpa-onnx. The model file `3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx` (28,281,139 bytes,
sha256 `e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25`) is downloaded from its original release address only when the user turns the feature on or enrolls a voiceprint,
and is not included in this repository or the APK. The fbank preprocessing (`SpeakerFbank.kt`) was rewritten in Kotlin following the parameters of 3D-Speaker / torchaudio Kaldi fbank.
Full Apache-2.0 text in notices/Apache-2.0.txt.

> 3D-Speaker — https://github.com/modelscope/3D-Speaker
> Copyright 3D-Speaker (https://github.com/alibaba-damo-academy/3D-Speaker). All Rights Reserved.
> Licensed under the Apache License, Version 2.0
>
> Model: ModelScope iic/speech_campplus_sv_zh-cn_16k-common — https://www.modelscope.cn/models/iic/speech_campplus_sv_zh-cn_16k-common (Apache License 2.0)
> Paper: Hui Wang, Siqi Zheng, Yafeng Chen, Luyao Cheng, Qian Chen. CAM++: A Fast and Efficient Network for Speaker Verification Using Context-Aware Masking. arXiv:2303.00332
>
> ONNX export: k2-fsa/sherpa-onnx — https://github.com/k2-fsa/sherpa-onnx (Apache-2.0),
> Release page https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models ,
> Mirror https://huggingface.co/csukuangfj/speaker-embedding-models

### WebRTC AEC3 / webrtc-aec3-kmp (software echo cancellation, MIT + BSD-3-Clause)

The optional "Software echo cancellation (experimental)" feature (`SoftAec.kt`, off by default) calls WebRTC's AEC3 echo canceller through the Maven dependency `cn.enaium.webrtc.aec3:webrtc-aec3-kmp-android:1.0.3`;
the APK contains its native library `libwebrtc_aec3_jni.so` (arm64-v8a only).

> webrtc-aec3-kmp (Kotlin bindings and JNI layer)— https://github.com/Enaium/webrtc-aec3-kmp
> The repository LICENSE is MIT License, Copyright (c) 2026 Enaium (full text in `notices/webrtc-aec3-kmp-MIT.txt`);
> note: the license declared in the POM this library publishes to Maven Central is BSD-3-Clause, which does not match the repository LICENSE; both are kept here.
>
> webrtc-aec3 (AEC3 source extracted from WebRTC, compiled into the .so as a submodule of the library above)— https://github.com/Enaium/webrtc-aec3
> WebRTC — https://webrtc.googlesource.com/src
> BSD 3-Clause License, Copyright (c) 2011, The WebRTC project authors. All rights reserved. (full text in `notices/WebRTC-BSD-3.txt`)
> WebRTC also ships an "Additional IP Rights Grant (Patents)" patent grant: the upstream webrtc-aec3 submodule does not include that file,
> so this project took the original text from the official WebRTC repository and included it as `notices/WebRTC-PATENTS.txt`; it applies to the parts that Google distributes as the WebRTC code package.

The native library also statically contains the following third-party code (compiled together with the WebRTC source):

> Abseil C++ (`absl/`)— https://github.com/abseil/abseil-cpp
> Apache License 2.0, Copyright The Abseil Authors (full text in `notices/Apache-2.0.txt`)
>
> JsonCpp (`base/jsoncpp/`, used by AEC3 to parse configuration JSON)— https://github.com/open-source-parsers/jsoncpp
> Copyright 2007-2011 Baptiste Lepilleur and The JsonCpp Authors; public domain in jurisdictions that recognize it, and released under the MIT License elsewhere (full text in `notices/jsoncpp-LICENSE.txt`)
>
> Ooura FFT (`common_audio/third_party/ooura/fft_size_128/ooura_fft.cc`)— http://www.kurims.kyoto-u.ac.jp/~ooura/fft.html
> Copyright Takuya OOURA, 1996-2001.
> "You may use, copy, modify and distribute this code for any purpose (include commercial use) and without fee. Please refer to this package when you modify this code."
> The changes by the WebRTC authors fall under the WebRTC license and patent grant above.

Thanks to Enaium, the WebRTC project authors, the Abseil authors, Baptiste Lepilleur and the JsonCpp authors, and Takuya OOURA.

### Alkove (Voice focus, Apache-2.0: code and model weights)

The optional "Voice focus (Alkove)" feature (`AlkoveFocus.kt` / `AlkoveStore.kt`, off by default) calls Alkove's on-device voice focus through the Maven dependency `ai.alkove:alkove:0.5.0`
(repository https://maven.alkove.ai); the APK contains its native library `libalkove.so` (arm64-v8a only).
The models `alkove-focus-1.alk`, `alkove-cue-1-preview.alk` and `alkove-timbre-1.alk` are not included in this repository or the APK;
they are downloaded from Hugging Face (or its mirror hf-mirror.com) at the revisions pinned by SDK 0.5.0, with sha256 verified, only when the user selects the feature or registers a voiceprint.
Alkove's code and model weights are both released under the Apache License 2.0 (full text in `notices/Apache-2.0.txt`), and its original NOTICE is included in `notices/alkove-NOTICE.txt`.

> Alkove — https://github.com/alkove-ai/alkove · https://alkove.ai
> Copyright 2026 Eddy Bordi. Licensed under the Apache License, Version 2.0
>
> Models: https://huggingface.co/alkove-ai/alkove-focus-1 (revision 69075e5),
> https://huggingface.co/alkove-ai/alkove-cue-1-preview (revision 0e1f303),
> https://huggingface.co/alkove-ai/alkove-timbre-1 (revision cb87ad7), all Apache License 2.0
>
> alkove-focus-1 was trained further from a GTCRN checkpoint (https://github.com/Xiaobin-Rong/gtcrn, trained on DNS3):
> MIT License, Copyright (c) 2024 Rong Xiaobin (full text in `notices/alkove-NOTICE.txt`)
>
> The text tables of alkove-core in libalkove.so (crates/core/src/text/tables.rs) are derived from the Unicode Character Database 16.0:
> Unicode License v3, Copyright © 1991-2024 Unicode, Inc. (full text in `notices/alkove-NOTICE.txt`)

The integration idea for this feature follows an Alkove integration proposal forwarded by a user (alkove-micmask.patch and its description): insert Alkove Focus before RVC in the live voice changing chain,
register the voiceprint in the app with Timbre, then hand it to the injection process. This repository re-implements it on the existing architecture (models downloaded at runtime, offered as a dropdown option alongside the Voiceprint gate, voiceprint passed through the tune parameters).
Thanks to Eddy Bordi and the Alkove project, Rong Xiaobin (GTCRN), and the user who made the proposal.

### VirtuMic (system permission module, MIT)

The Magisk installer entry of `tools/magisk-module/` (`META-INF/com/google/android/update-binary`, `updater-script`, modified)
and the module structure of "putting the app into `system/product/priv-app` and granting `MODIFY_AUDIO_ROUTING` / `CAPTURE_AUDIO_OUTPUT`
through `system/product/etc/permissions/privapp-permissions-*.xml`" follow the `systemless-overlay-module` of
[IndiTheo/VirtuMic](https://github.com/IndiTheo/VirtuMic).
The app-side "System permission mode" was re-implemented in this repository on top of the existing injection service; no Kotlin code from VirtuMic was copied. Full text in `notices/VirtuMic-MIT.txt`:

> MIT License, Copyright (c) 2026 IndiTheo and IndiDevs
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

Thanks to IndiTheo and IndiDevs.

### GlassMic (in-process audio, GPL-3.0)

The module's "In-process audio" (`tools/magisk-module/native/`) is based on and adapted from
[lm060719/glassmic-module](https://github.com/lm060719/glassmic-module) (GPL-3.0, commit c33b2d2):
the Zygisk loader structure (whitelist decided in `preAppSpecialize`, immediate unload when not listed, backend loaded by descriptor),
the `AudioRecord::read` / AAudio / OpenSL ES recording hooks and format metadata (JNI `native_start` / `native_release`),
per-stream allocated readers and the downsampling filter, the way the ShadowHook helper library is loaded by descriptor, and the dependency download script with pinned sha256.
MicMask changes this as follows: the shared channel lives in `/dev/micmask` (dedicated SELinux type `micmask_shm`) and is written by MicMask's injection service (48 kHz mono s16),
with no companion / daemon process; the reader lets the real mic through according to the heartbeat, skips ahead when beyond the target latency, and fills underruns with comfort noise. Both are GPL-3.0;
full text in `tools/magisk-module/licenses/glassmic-GPL-3.0.txt`. Thanks to the GlassMic authors.

The module also uses [ShadowHook](https://github.com/bytedance/android-inline-hook) v2.0.1 (MIT, Copyright (c) 2021-2026 ByteDance Inc.)
and the `zygisk.hpp` of [zygisk-module-sample](https://github.com/topjohnwu/zygisk-module-sample) (ISC, Copyright 2022-2023 John "topjohnwu" Wu),
both downloaded at build time with sha256 pinned in `tools/magisk-module/native/deps.lock.json`; the full license texts are distributed with the module (`licenses/`).

### Haze (Apache-2.0)

[chrisbanes/haze](https://github.com/chrisbanes/haze) `dev.chrisbanes.haze:haze:1.7.3` (Copyright 2024 Christopher Banes and the Haze project contributors) is a Maven dependency. It blurs the background of the soft glass bottom bar, the side bar on wide screens, the top bar and the dropdown panels (RenderEffect blur on Android 12+, a translucent colour below that). Full Apache-2.0 text in notices/Apache-2.0.txt.

### Interface shell: blurred top bar, soft glass bottom bar, side bar, glass dropdowns, button springs (Apache-2.0, partly adapted)

The files under `app/src/main/kotlin/com/taocrypt/micmask/ui2/chrome/` were written by MicMask after the design of the projects below; a few parameters and constructs are adapted from Apache-2.0 code, as stated in the file headers:

- Design reference: [katiusu/NetPilot](https://github.com/katiusu/NetPilot) (Apache-2.0, © 2026 远方缘分的天空): the blurred top bar of sub-pages with its round glass back button, "Bottom bar style → Soft glass", "Side bar style → Left panel", the dropdowns on the settings page. The wide-screen condition (`shouldShowSplitPane`) is taken from its `ui/util/BlurUtils.kt`; "turn blur off in power saving mode" follows its `core/PowerSaveWatcher.kt` (`ACTION_POWER_SAVE_MODE_CHANGED` registered once per process; `ChromePower.kt` is MicMask's own code).
- These effects of NetPilot come from miuix-glass / miuix-ui of [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5 (Apache-2.0, Copyright 2026 compose-miuix-ui contributors). MicMask still uses miuix 0.9.4 without miuix-glass; adapted from its source are: the opacity curve and mask stops of the top bar's band, the 10 dp the band extends, and its layout "measure the foreground first, then spread the band to that height" (`GlassTopAppBar.kt`); the spring conversion "damping + response time → stiffness" (`MiuixEasing.kt`) and the values of the indicator / press / dropdown springs (`GlassMotion.kt`); the press scale formula (`GlassPress.kt`); separate leading and trailing springs for the two sides of the indicator (`GlassNavigationBar.kt`); start scale, fade times and closing blur of the dropdown panel (`GlassDropdownPopup.kt` / `GlassMotion.kt`).
- Continuous-curvature corners (`ChromeShapes.kt`) use `Path.addSquircleRect` of miuix-squircle, a dependency of miuix 0.9.4 (Apache-2.0, Copyright 2026 compose-miuix-ui contributors); the superellipses of Miuix's own components are switched by its `LocalSquircleEnabled`.

Thanks to the authors above.

| Component | License |
|---|---|
| AndroidX / Jetpack Compose | Apache-2.0 |
| Haze `dev.chrisbanes.haze:haze:1.7.3`: background blur | Apache-2.0 |
| Miuix (compose-miuix-ui): UI component library; the ui2/glass liquid glass components are based on its sample project; miuix-squircle continuous-curvature corners | Apache-2.0 |
| Miuix 0.9.5 miuix-glass / miuix-ui (compose-miuix-ui): band curve, spring values, press scale formula and more, adapted in ui2/chrome (see above) | Apache-2.0 |
| NetPilot (katiusu): design reference for the top bar, bottom bar, side bar, dropdowns and power saving behaviour in ui2/chrome; wide-screen condition | Apache-2.0 |
| LiteRT `com.google.ai.edge.litert:litert:2.4.2` and `litert-npu-runtime-mediatek:2.4.2`: inference runtime and MediaTek NPU dispatch library of the Dimensity NPU path (in testing; NeuronAdapter is the phone's own and not shipped) | Apache-2.0 |
| MeanVC2, its speaker encoder, LavaSR and NovaSR (voice cloning; imported by the user) | Apache-2.0; the speaker encoder CC BY-SA 3.0 (see above) |
| Kyant0/AndroidLiquidGlass(source of the liquid glass effect in the miuix sample) | Apache-2.0 |
| Shizuku API / Provider | Apache-2.0 |
| VirtuMic: installer entry and priv-app / privapp-permissions structure of the Magisk system permission module (tools/magisk-module) | MIT (see above) |
| GlassMic: Zygisk loader / recording hook / reader structure of the module's "In-process audio" (tools/magisk-module/native, adapted) | GPL-3.0 (see above) |
| ShadowHook v2.0.1: inline hook for in-process audio (statically linked into the module's libmicmask_zyg.so, plus libshadowhook_nothing.so) | MIT |
| zygisk-module-sample `zygisk.hpp`: Zygisk API header | ISC |
| ONNX Runtime | MIT |
| TorchGate (RVC WebUI, Asaf Zorea) / noisereduce: idea of spectral-gate noise reduction on input/output (TorchGate.kt, rewritten in Kotlin) | MIT (see above) |
| mobile-rvc: native NEON fp16 vocoder kernels (app/src/main/cpp/vocoder) | MIT (see above) |
| mobile-rvc: ideas and defaults for AI live "loudness follow", "formant" and "phase lock" (LiveRvc.kt, PhaseLock.kt, rewritten in Kotlin, formant changed to PSOLA) | MIT (see above) |
| RVC WebUI: synthesizer / vocoder structure (via mobile-rvc) | MIT (see notices/RVC-MIT.txt) |
| libjamesdsp (james34602/JamesDSPManager, via JDSP4Linux): JamesDSP engine of the sound card's "Advanced (JamesDSP)" card (app/src/main/cpp/jamesdsp, libmicmask_jdsp.so) | GPL-2.0, included under GPL-3.0 (single files MIT / zlib-like and others, see README.micmask) |
| RootlessJamesDSP (ThePBone): ideas for the JNI wrapper and the preset import (jni_jamesdsp.c, JdspPresetImport.kt, own code) | GPL-3.0 (see above) |
| RNNoise v0.1.1 (xiph/rnnoise): noise reduction and voice detection of the sound card (app/src/main/cpp/rnnoise) | BSD-3-Clause (see notices/RNNoise-BSD-3.txt) |
| kX Project: FX8010 semantics, plugin microcode and parameter conversion of the kX Rack (app/src/main/cpp/kx, kx/, assets/kxfx/microcode.txt) | GPL-2.0 or later, included under GPL-3.0 (see notices/kX-Project-GPL-2.txt) |
| MicUp (papergray/MicUp): idea of bypassing heavy modules that are too slow (OverrunGuard.kt, own Kotlin code) | MIT (see notices/MicUp-MIT.txt) |
| Quve (nanbeimerco/Quve): loopback strategy, planning of the mix rules and sink fallback of the "Quve way" (AccCaptureQuve.kt, AccCapPlan.kt, adapted) | GPL-3.0 (see above) |
| ViPER4Shizuku (TheIceJi): letting the self-built recording sink belong to the shell package (AccCaptureQuve.kt, reference) | GPL-3.0 (see above) |
| scrcpy (Genymobile): idea of the playback audio source of the "scrcpy way" (AccCapture.kt, own code) | Apache-2.0 (see notices/Apache-2.0.txt) |
| GTCRN streaming model gtcrn.onnx (Xiaobin-Rong/gtcrn, default input noise reduction of the AI voice changer) / android-realtime-voice-isolation: idea of streaming it (GtcrnStream.kt, own Kotlin code) | MIT (see above) |
| TTS front-end data tables (GPT-SoVITS / pypinyin / g2pW / chinese-roberta vocabularies) | MIT / MIT / Apache-2.0 / Apache-2.0 |
| libtashkeel (Musharraf Omer): model that adds Arabic vowel marks, `app/src/main/assets/speech/arabic_marks.onnx`, unchanged | MIT (full text in notices/libtashkeel-MIT.txt) |
| Wiktionary, North and South Levantine Arabic (extracted by kaikki.org): the words and their pronunciation in `app/src/main/assets/speech/lebanese.txt`, reduced to a sound spelling and turned towards Lebanese (`tools/lebanese_words.py`); the everyday words in `tools/lebanese_words.txt` were written for this app | CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/), like the file made from them |
| FrequencyWords (Hermit Dave, https://github.com/hermitdave/FrequencyWords, from OpenSubtitles 2018): the word lists in `app/src/main/assets/speech/words_en_fr.txt`, the 12,000 most used words of English and French, and the order of the Arabic words above | CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/) |
| POLIPHONE (Salvi et al., 2024, https://zenodo.org/records/13903412): microphone measurements of 9 Huawei and Xiaomi phones. The tone curves in `inject/PhoneMics.kt` are derived from them: averaged into 12 bands, strong peaks and dips reduced, range limited | CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/) |
| LibriSpeech dev-clean-2 (Panayotov et al., 2015, https://www.openslr.org/12): the sound shapes in `core/…/VoiceShapes.kt` are averages over recordings of 26 of its speakers (tools/anoneval/Codebook.kt) | CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/) |
| sherpa-onnx keyword spotter `kws-zipformer-gigaspeech-3.3M-2024-01-01` (k2-fsa, trained with icefall on GigaSpeech): `app/src/main/assets/speech/kws`, the int8 files renamed, `scores.txt` read out of its `bpe.model` | Apache-2.0 (full text in `notices/Apache-2.0.txt`) |
| CED-tiny sound classifier (Heinrich Dinkel et al., https://github.com/RicherMans/CED; converted by k2-fsa as `sherpa-onnx-ced-tiny-audio-tagging-2024-04-19`): `app/src/main/assets/speech/tag`, the int8 model, files renamed | GPL-3.0, the same license as this app (`LICENSE`) |
| Built-in sound effects app/src/main/assets/sfx | CC0 1.0 / public domain (see sfx/LICENSES.md) |
| 3D-Speaker CAM++ speaker embedding model (ONNX exported by sherpa-onnx; the Voiceprint gate downloads it on demand, not distributed with the APK) | Apache-2.0 (see above) |
| webrtc-aec3-kmp: Kotlin/JNI bindings for software echo cancellation (Maven dependency, includes libwebrtc_aec3_jni.so) | MIT (POM says BSD-3-Clause, see above) |
| WebRTC AEC3 (via webrtc-aec3-kmp) and the Abseil / JsonCpp / Ooura FFT it contains | BSD-3-Clause + patent grant / Apache-2.0 / MIT or public domain / Ooura license (see above) |
| Alkove SDK `ai.alkove:alkove` (includes libalkove.so) and the Focus / Cue / Timbre model weights (Voice focus downloads them on demand, not distributed with the APK) | Apache-2.0 (Focus is derived from GTCRN, MIT; text tables Unicode License v3; see above) |
| Concentus `io.github.jaredmdobson:concentus:1.0.2`: Opus codec for Link's MicMask-native protocol (shared by the phone and desktop apps) | BSD-3-Clause (libopus: Xiph.Org, Skype, CSIRO, Microsoft, etc.; full text in notices/concentus-BSD-3.txt) |
| JmDNS `org.jmdns:jmdns`: desktop LAN discovery (mDNS) | Apache-2.0 |
| JSON-java `org.json:json`: desktop parsing of GitHub Release / Beacon data | Public Domain |
| Compose Multiplatform (JetBrains): desktop UI framework | Apache-2.0 |
| ZXing core `com.google.zxing:core:3.5.3`: Link QR code generation and decoding (phone) | Apache-2.0 (Copyright ZXing authors) |
| zxing-android-embedded `com.journeyapps:zxing-android-embedded:4.3.0`: Link QR scanning UI (phone) | Apache-2.0 (Copyright JourneyApps) |
| JNA `net.java.dev.jna:jna:5.15.0` (includes jnidispatch.dll): desktop calls to Windows system interfaces / the native audio library | Dual-licensed Apache-2.0 or LGPL-2.1+; MicMask uses it under Apache-2.0 |
| QR Code generator (Project Nayuki)`io.nayuki:qrcodegen:1.8.0`: desktop "Receive" QR code generation | MIT (full text in notices/qrcodegen-MIT.txt) |
| Tailscale remote networking plugin (`plugins/tailscale`, based on the tailscale.com Go library): **not distributed with the APK / desktop installer**, released separately | Plugin code GPL-3.0; Tailscale is BSD-3-Clause; other dependencies are listed in `micmask-tailscale-<version>-<platform>-licenses.txt` released with the plugin |

### Link QR codes and desktop components (ZXing, JNA, QR Code generator)

- Link QR pairing on the phone uses [ZXing](https://github.com/zxing/zxing) (`com.google.zxing:core`, Copyright ZXing authors) and
  [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded) (Copyright JourneyApps), both Apache License 2.0 (full text in `notices/Apache-2.0.txt`).
- The desktop app calls Windows interfaces and the native audio library `mmaudio.dll` through [JNA](https://github.com/java-native-access/jna); JNA is dual-licensed under Apache-2.0 or LGPL-2.1 (or later), and MicMask chooses Apache-2.0 (full text in `notices/Apache-2.0.txt`).
- The desktop "Receive" QR code is generated by [Project Nayuki's QR Code generator](https://github.com/nayuki/QR-Code-generator), MIT License; full text in `notices/qrcodegen-MIT.txt`:

> QR Code generator library — https://www.nayuki.io/page/qr-code-generator-library
> Copyright (c) Project Nayuki. (MIT License)

### Tailscale remote networking plugin (not distributed with the installers)

`plugins/tailscale/` is an optional remote networking plugin (based on the Go library of [tailscale.com](https://github.com/tailscale/tailscale), BSD-3-Clause, Copyright (c) 2020 Tailscale Inc & contributors).
The plugin is **not included in the APK or the desktop installer** and is released separately as standalone files; the plugin for each platform ships with a complete third-party license list
`micmask-tailscale-<version>-<platform>-licenses.txt` (generated by CI and released with the plugin); see `README.md` in the plugin directory (which contains the original BSD-3-Clause text of tailscale.com). "Tailscale" is a trademark of Tailscale Inc.; MicMask is not affiliated with it.

### Ready-made phrases (`app/src/main/assets/phrases/`)

Synthetic speech made on a PC by `tools/phrases.py` with Kokoro-82M v0.19 (voices `af` and `am_michael`), https://huggingface.co/hexgrad/Kokoro-82M, Apache-2.0. The model itself is not shipped.

### Vocal expressions (`app/src/main/assets/expressions/`)

Made on a PC by `tools/expressions.py` from 471 recordings; `tools/expressions.json` says which part of which recording each one is. Changed: cut, low rumble removed, loudness adjusted, saved as Ogg Vorbis. The women's yodelling and beatboxing and the men's ululating and whining are made by computer from a recording of the other sex, played faster or slower.

Recordings of real people:

- FSD50K (Fonseca et al.), https://zenodo.org/records/4060432: 78 sounds from Freesound. The numbers are Freesound sound IDs (`https://freesound.org/s/<number>/`).
  - CC BY 3.0, https://creativecommons.org/licenses/by/3.0/: AderuMoro (213293, 264918); andrutzab (391169); balloonhead (362335); Bram (19522, 19531); Ch0cchi (15291); digifishmusic (65370); Eelke (162860); jorickhoofd (180296, 180309, 180310); kleine_blume (319537); LiamG_SFX (323083); LittleRainySeasons (334053, 338719); monkslut (35208); njazzz (149978); Otakua (219914); silversatyr (333271); unfa (180036); VocalPercussion (245337); ZyryTSounds (219110).
  - CC0 1.0: Hjaarlmarch (220058); aldenroth2 (272031); anas76 (222022); AntumDeluge (417826); aslamshoev (343411); bennyConsulting (156558); BigKahuna360 (263508); bowlingballout (87412); ckvoiceover (401333); Danieka (221518); ddarkerthanblackk (266359); DissingCreeps (359154); domvoice (150231); Drkvixn91 (318081, 318084, 318087); Ellenskellington (220307, 220311); etheron369 (331630); fernandesbljr (391301); FngerSounds (249791); georgisound (369295); Halgrimm (218894); husky70 (157303); jasonLON (125403); jawbutch (344415); jmayoff (254884); joe_anderson22 (426897); JohnsonBrandEditing (243376, 243380); JúliaLN (382989); Kinoton (368798); Kodack (256603); loisgwenllian (142602); MadamVicious (219778, 223851); Mafon2 (278108); NikoMyth (348134); noahpardo (352389); Reitanna (220026, 235097, 235165, 252241, 252242, 323698, 323711, 323712, 343986, 351162); RutgerMuller (51136); tcrocker68 (235586); tgfcoder (146873); thatkellytrna (425782); Topschool (404142); Under7dude (163383).
- 17 more sounds from Freesound, taken from https://huggingface.co/datasets/benjamin-paine/freesound-laion-640k. The numbers are Freesound sound IDs too.
  - CC BY 4.0, https://creativecommons.org/licenses/by/4.0/: Benboncan (62876); drotzruhn (405204).
  - CC BY 3.0: DWOBoyle (144258); vikuserro (341039); xpoki (432764).
  - CC0 1.0: Astounded (484841); bandooga (543778); DarkNightPrincess (621774); nuncaconoci (535462); Reitanna (235158); SamsterBirdies (398979); SuddenDice (568732, 621881, 622293, 622352); unfa (183262, 183416).
- Vocal Imitation Set v1.1.3, https://zenodo.org/records/1340763, Bongjun Kim and Bryan Pardo, Northwestern University, CC BY 4.0: 24 recordings.
- EmoGator, https://github.com/fredbuhl/EmoGator, Fred W. Buhl, Apache-2.0: 100 recordings.

Made by computer:

- Vocal Burst DB, https://huggingface.co/datasets/laion/vocal-burst-db, LAION, CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/): 227 recordings.
- Synthetic Vocal Bursts and Voice Acting, https://huggingface.co/datasets/laion/synthetic-vocal-bursts-voice-acting, LAION, CC BY 4.0: 25 recordings.

### sherpa-onnx, espeak-ng, Silero VAD, ONNX Runtime 1.28.2 (Speech mode)

Speech mode (`speech/`) uses sherpa-onnx 1.13.8 from its official Android release (`sherpa-onnx-1.13.8.aar`, unmodified apart from what `tools/sherpa_vendor.py` does):
its Kotlin API (`app/libs/sherpa-onnx-1.13.8-classes.jar`), its JNI library `libsherpa-onnx-jni.so`, and the ONNX Runtime 1.28.2 it was built against,
shipped as `libsherpa_ortx.so`. Only the library file name inside the two binaries' dynamic string tables is changed, so they don't clash with the app's own ONNX Runtime.
Speech recognition and voice models are not distributed with the APK; the user imports them from local files.

> sherpa-onnx — https://github.com/k2-fsa/sherpa-onnx · Copyright (c) 2022-2026 Xiaomi Corporation and contributors. Licensed under the Apache License, Version 2.0 (full text in `notices/Apache-2.0.txt`)
>
> espeak-ng (compiled into libsherpa-onnx-jni.so for text-to-phoneme conversion) — https://github.com/espeak-ng/espeak-ng · GNU General Public License v3.0 or later, the same license as this app (`LICENSE`)
>
> ONNX Runtime 1.28.2 — https://github.com/microsoft/onnxruntime · Copyright (c) Microsoft Corporation. MIT License
>
> Silero VAD (`app/src/main/assets/speech/silero_vad.onnx`) — https://github.com/snakers4/silero-vad · Copyright (c) 2020-present Silero Team. MIT License

The MIT License text for ONNX Runtime and Silero VAD:

> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

### Firefox translation models (Mozilla, MPL-2.0; not part of the app)

`MicMask-translation-1.zip`, which users can import into Speech mode, holds four translation models of Mozilla Firefox (`tiny/fren`, `tiny/enfr`, `base-memory/aren`, `base-memory/enar`) from
https://github.com/mozilla/firefox-translations-models, Mozilla Public License 2.0, full text in `notices/MPL-2.0.txt`. MicMask changed the file format (marian → ONNX, `tools/translate/convert.py`); the weights and the vocabularies are unchanged.
MicMask is not affiliated with Mozilla.

## Models and voices

This repository and the released APK contain no voice models. Models that users import themselves or download through repositories they add belong to their respective rights holders, and users must make sure they are authorized to use them.

## Name and icon

The name "MicMask" and its icon are used only to identify this project. Modified versions based on this project should use a different name and icon to avoid confusion with the official version.

### liquid-glass (MIT)

The liquid glass refraction of the sponsor wall danmaku on the website (`site/vendor/liquid-glass.js`) is included unmodified from
[deepika-builds/liquid-glass](https://github.com/deepika-builds/liquid-glass); the file header states the origin. Full text in `notices/liquid-glass-MIT.txt`:

> liquid-glass — https://github.com/deepika-builds/liquid-glass
> MIT License, Copyright (c) 2026 Deepika Rao

### MicYou (GPL-3.0-or-later + MicYou Plugin Exception 1.0)

The Link feature is compatible with the LAN protocol of [MicYou](https://github.com/MicYou-Dev/MicYou) (handshake string, `MicY`/`MicU` frame format, Protobuf messages and field numbers, port and mDNS service type, session and heartbeat rules);
the protocol codec and send/receive logic (`app/src/main/kotlin/com/taocrypt/micmask/link/`) were re-implemented following MicYou's public source; the `.proto` message definitions embedded in `tools/micyou_sim.py` are taken from MicYou's
`tauri-app/crates/micyou-protocol/proto/network.proto`. Thanks to the MicYou authors and contributors.
The `MmLink*.kt` files in the same directory (MicMask Link's own protocol: SPAKE2 pairing, AES-GCM, Opus/PCM; specification in `docs/link-protocol.md`) were designed and implemented by MicMask itself and contain no MicYou code.

> MicYou — Turns your Android device into a high-quality PC microphone.
> Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
>
> This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by
> the Free Software Foundation, either version 3 of the License, or (at your option) any later version, with the MicYou Plugin Exception.

MicMask as a whole is released under GPL-3.0; under section 7 of GPLv3, the parts of MicMask that follow MicYou are provided under plain GPL-3.0 without its plugin exception.
"MicYou" is the name of its authors' project; MicMask only states "compatible with the MicYou desktop app" in its UI and documentation, does not use its name or icon for promotion, and is not affiliated with its authors.

### VB-CABLE (VB-Audio Software, donationware, bundled unmodified with the desktop installer)

The installer of the MicMask desktop app (Windows) **bundles unmodified** VB-Audio Software's official driver pack `VBCABLE_Driver_Pack46.zip` (downloaded at build time from
https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack46.zip with sha256 verified, with no modification);
when VB-CABLE is not detected on first run, the desktop app can install it with one click as administrator.

> **VB-CABLE is provided by VB-Audio Software (Vincent Burel) and is donationware; please support the author at [vb-cable.com](https://vb-cable.com).**
> Copyright V.Burel ©2010-2024. All rights reserved.

According to VB-Audio's distribution terms (https://vb-audio.com/Services/licensing.htm, "VB-CABLE Distribution with another product", checked on 2026-11-28):
the VB-CABLE package may be distributed unmodified with software and may be embedded in an installer for silent installation, provided that users can clearly identify VB-CABLE as a VB-Audio application and have the opportunity to donate;
the source of VB-CABLE, www.vb-cable.com, and "VB-CABLE is donationware, contributions are welcome" must be stated. When distributed in professional environments such as companies and institutions, a license must be bought from VB-Audio by quantity.
VB-CABLE A+B and C+D may not be distributed and MicMask does not bundle them. VB-CABLE is not GPL software and is not bound by MicMask's GPL-3.0; MicMask is not affiliated with VB-Audio.

## RVC benchmark speech

`core/src/main/resources/micmask/bench-speech.wav` is taken from the recording of John F. Kennedy's inaugural address of 20 January 1961, held by the John F. Kennedy Presidential Library and Museum. The audio source page marks the recording as a work in the US federal government public domain. The excerpt is 94.300 to 100.300 seconds of the original recording, resampled to 48 kHz mono PCM16, with 5 ms fades at the start and end for looped playback. [Recording source and rights statement](https://commons.wikimedia.org/wiki/File:JFK_inaugural_address.ogg)
