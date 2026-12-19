# Model download links

MicMask never goes online, so it cannot download anything itself. Get the files with a browser instead:

1. Tap **Copy** next to a link, or hold your finger on the link to select it.
2. Paste it into the address bar of a browser, on this phone or on a computer.
3. Copy the downloaded files to this phone and import them where the section says.

Do not rename the files: the app recognises them by name.

**What do you need?** Basic mode needs no models at all. For anything else, get only the section you want to use.

## Getting started

Shizuku lets MicMask reach the microphone of other apps without root:

```
https://github.com/RikkaApps/Shizuku/releases
```

New versions of this offline MicMask:

```
https://github.com/samer226/MicMask-offline/releases
```

## Removing people nearby

Three small files (4.5 MB together) for **Settings → Voiceprint recognition → Voice focus**. You need all three. Import them with **Voice → AI Voice → Import model**.

```
https://huggingface.co/alkove-ai/alkove-focus-1/resolve/main/alkove-focus-1.alk
https://huggingface.co/alkove-ai/alkove-cue-1-preview/resolve/main/alkove-cue-1-preview.alk
https://huggingface.co/alkove-ai/alkove-timbre-1/resolve/main/alkove-timbre-1.alk
```

For the **voiceprint gate** (AI mode only, 27 MB), imported in the same place:

```
https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx
```

## Speech mode

You need **one recognition model and one voice**. The downloads are `.tar.bz2` archives: unpack them first, on a computer (7-Zip needs two passes) or with an unpacking app. Then import the whole unpacked folder with **Speech models → Import model folder**, and keep the folder's name.

Recognition, English only, light and fast (102 MB):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2
```

Recognition, many languages: Whisper tiny (110 MB) or base (197 MB, fewer mistakes, slower):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2
```

Voices, American English (64 MB each): Lessac, Amy, Ryan:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ryan-medium.tar.bz2
```

Voice, Arabic: Kareem, male (21 MB). Text without vowel marks is fine, the app adds them:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ar_JO-kareem-medium-int8.tar.bz2
```

Voices, French: Siwis, female (21 MB) and Tom, male (67 MB):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-siwis-medium-int8.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-tom-medium.tar.bz2
```

Many voices in one package, several languages (126 MB, slower):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2
```

All other recognition models and voices, in many languages. The app takes Whisper, Moonshine, SenseVoice, Paraformer and Zipformer for recognition, and Piper, VITS and Kokoro voices:

```
https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
```

To unpack the archives on Windows:

```
https://www.7-zip.org/
```

## AI mode: base models

AI mode needs **HuBERT and RMVPE** once, plus at least one voice. The repository keeps both in pieces. Download every piece, then use **Voice → AI Voice → Import model** and select **all pieces together**. MicMask joins them.

HuBERT, 8 pieces (118 MB together):

```
https://cnb.build/taocrypt/MicMask/-/lfs/88b24f987d2e17bc4579af0aaf0b20b13cde697553be79b1f97bdc42bc42fe43?name=base__hubert_dyn8.onnx.p00
https://cnb.build/taocrypt/MicMask/-/lfs/1443234cd445970c2ee8f0dcebbf7e457133882f9272a811f220bd5e0cc59645?name=base__hubert_dyn8.onnx.p01
https://cnb.build/taocrypt/MicMask/-/lfs/0e6d82789b3c3de6d197a2301c2f4d0d0e3ac8fcc952efcb94347e0603f03129?name=base__hubert_dyn8.onnx.p02
https://cnb.build/taocrypt/MicMask/-/lfs/be1df4ffc5067e1452e748c1fe5618d1b2daecb263a968bb5ad9332f7fb9dd53?name=base__hubert_dyn8.onnx.p03
https://cnb.build/taocrypt/MicMask/-/lfs/171f903003a9ef7653e461e3856d9a7fff4798a10bf6b3b7c22fdfb5d8d49c75?name=base__hubert_dyn8.onnx.p04
https://cnb.build/taocrypt/MicMask/-/lfs/cbb90755b687e848fe8b1f22f75a89a0f9f764f1cbede2a0f153402a6ab988de?name=base__hubert_dyn8.onnx.p05
https://cnb.build/taocrypt/MicMask/-/lfs/a5aff004c1eed75c8dfc51e115e7fe1bfe5cf85a5f69ccb87a911d96e19a5588?name=base__hubert_dyn8.onnx.p06
https://cnb.build/taocrypt/MicMask/-/lfs/bfbd25149af35731c9461fbc92d8c79a9fb91f566a107e51400777b4b0f5cccc?name=base__hubert_dyn8.onnx.p07
```

RMVPE, 6 pieces (94 MB together):

```
https://cnb.build/taocrypt/MicMask/-/lfs/8b65c8b06f536213eccd58108ae64ef19953b7ffb86ef0705f585fa0ac9f6424?name=base__rmvpe_q8.onnx.p00
https://cnb.build/taocrypt/MicMask/-/lfs/a3317e919cd36b3b7a392054e32ed900bf38aded6a5c43f307160c88f02e6305?name=base__rmvpe_q8.onnx.p01
https://cnb.build/taocrypt/MicMask/-/lfs/23688b6a15eed0528383d73fb75c468fc62a4f2276fb73a99c0abc14de84bb94?name=base__rmvpe_q8.onnx.p02
https://cnb.build/taocrypt/MicMask/-/lfs/4e69873a04075487b9eda721e23e94468eea67c150eb574d46b6a5a7840d2d4a?name=base__rmvpe_q8.onnx.p03
https://cnb.build/taocrypt/MicMask/-/lfs/935dc312abf98d76977d7c3293354cf4839b57fb132bd45c0a531224a4ab40d1?name=base__rmvpe_q8.onnx.p04
https://cnb.build/taocrypt/MicMask/-/lfs/fe43342d7bc9eadd05d3470f897079a31f8ffbe5d1178467a28d60fa6ea15ef7?name=base__rmvpe_q8.onnx.p05
```

FCPE, optional, a second pitch method (14 MB, one file):

```
https://github.com/Taocrypt/MicMask/releases/download/v2.1.1-alpha.27/fcpe_q8.onnx
```

## AI mode: voices

MicMask comes without voices. It imports RVC voices: a `.pth` file, with its `.index` file if there is one. Many are on Hugging Face:

```
https://huggingface.co/models?search=rvc
```

To train a voice of your own on a computer:

```
https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
```

Use only your own voice, or voices you have permission to use.

## The MicMask model repository

The community repository of the original MicMask holds the base models above, ready-made voices, the sentence model for **File Voice Changing** and the models for **Text to Speech** (Chinese, about 640 MB). Its page is in Chinese:

```
https://cnb.build/taocrypt/MicMask
```

Big files are in its folder `parts`. The start of the name says what a piece belongs to: `base__` base models, `models__` voices, `file__` File Voice Changing, `tts__` Text to Speech. Small Text to Speech files are in the folder `tts`. Always import all pieces of a file together.

The repository itself says that its voices come from third parties and that their permission is not settled.

## Faster AI mode on Snapdragon phones

Qualcomm's NPU runtime (60 MB), under Qualcomm's own licence. It only helps on Snapdragon 888, 8 Gen 1 and newer, 7 Gen 1 and newer, 7s Gen 2 and 6 Gen 1. The **Phone** tab shows whether yours is one of them. Import it with **Import model**:

```
https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/qnn-runtime-2.42.0.aar
```

Last checked: 19 December 2026. If a link stops working, shorten it to the part before `/resolve/` or `/download/` and look for the file there.
