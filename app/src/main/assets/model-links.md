# Model download links

MicMask never goes online, so it cannot download anything itself. Get the files with a browser and add them by hand. It is always the same three steps:

1. **Download.** Tap **Copy** next to a link and paste it into the address bar of a browser, on this phone or on a computer. If you used a computer, copy the files to this phone.
2. **Import.** Tap the import button named in the section and pick the files. To pick several, hold your finger on the first one, then tap the others.
3. **Wait** until the app says that the files were imported. Then you can delete the downloads.

Do not rename the files: the app recognises them by name.

## What do you need?

- **Basic mode**: nothing.
- **AI Voice with a ready-made voice**: HuBERT, RMVPE and one voice.
- **AI Voice with a voice cloned from a recording**: only the voice cloning files. HuBERT and RMVPE are not needed.
- **Speech mode**: one recognition model and one voice.

Everything else on this page is optional.

Most files come from projects that have nothing to do with the author of the original MicMask. Four exist only in the author's own places, because the author made them: HuBERT in the format this app needs, FCPE, and the high-frequency models LavaSR and NovaSR. Those sections say so.

## The quick way: one starter file

One zip (200 MB) with everything AI Voice needs except a voice: HuBERT, the small RMVPE, FCPE and the real-time kit for cloned voices:

```
https://github.com/samer226/MicMask-offline/releases/download/starter-1/MicMask-starter-1.zip
```

Tap **Voice → AI Voice → Import model** and pick the zip as it is; do not unpack it. Then add a voice: a ready-made one, or a clone (for that you also need the speaker encoder). Both are described below.

## Getting started

Shizuku lets MicMask reach the microphone of other apps without root:

```
https://github.com/RikkaApps/Shizuku/releases
```

New versions of this offline MicMask:

```
https://github.com/samer226/MicMask-offline/releases
```

## AI Voice: base models

Every ready-made voice needs **HuBERT** and **RMVPE**. You add them once.

**How to add them:** download the files, then tap **Voice → AI Voice → Import model** and pick them. When a model comes in pieces, pick **all its pieces together**; MicMask joins them.

**RMVPE** finds the pitch. Take one of these two.

From NewComer00 on Hugging Face, one small file (19 MB, MIT licence). In a test with 14 speakers it found the same pitch as the original:

```
https://huggingface.co/NewComer00/rmvpe-quant/resolve/main/models/rmvpe-int8-qdq-bypass.onnx
```

Or the original from the MicMask author, 6 pieces (94 MB together). Take this one if you want to use **HuBERT / pitch on NPU**:

```
https://cnb.build/taocrypt/MicMask/-/lfs/8b65c8b06f536213eccd58108ae64ef19953b7ffb86ef0705f585fa0ac9f6424?name=base__rmvpe_q8.onnx.p00
https://cnb.build/taocrypt/MicMask/-/lfs/a3317e919cd36b3b7a392054e32ed900bf38aded6a5c43f307160c88f02e6305?name=base__rmvpe_q8.onnx.p01
https://cnb.build/taocrypt/MicMask/-/lfs/23688b6a15eed0528383d73fb75c468fc62a4f2276fb73a99c0abc14de84bb94?name=base__rmvpe_q8.onnx.p02
https://cnb.build/taocrypt/MicMask/-/lfs/4e69873a04075487b9eda721e23e94468eea67c150eb574d46b6a5a7840d2d4a?name=base__rmvpe_q8.onnx.p03
https://cnb.build/taocrypt/MicMask/-/lfs/935dc312abf98d76977d7c3293354cf4839b57fb132bd45c0a531224a4ab40d1?name=base__rmvpe_q8.onnx.p04
https://cnb.build/taocrypt/MicMask/-/lfs/fe43342d7bc9eadd05d3470f897079a31f8ffbe5d1178467a28d60fa6ea15ef7?name=base__rmvpe_q8.onnx.p05
```

**HuBERT** recognises what you say. Only the MicMask author offers it in the format this app needs, in 8 pieces (118 MB together). HuBERT files from other projects do not work here:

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

**FCPE** is optional: a second, faster way to find the pitch, chosen under **Pitch algorithm**. One file (14 MB) from the MicMask author; FCPE files from other projects do not work here:

```
https://github.com/Taocrypt/MicMask/releases/download/v2.1.1-alpha.27/fcpe_q8.onnx
```

## AI Voice: ready-made voices

MicMask comes without voices. It takes RVC voices, versions 1 and 2, with pitch.

**How to add one:**

1. Download the `.pth` file. If you got a `.zip`, unpack it first: open it in the phone's file manager and choose **Extract**.
2. Tap **Voice → AI Voice → Import model** and pick the `.pth` file. MicMask converts it, which takes a few minutes. Keep the app open.
3. Choose the voice in the list under **Local voices**.

An `.index` file is optional. It can bring the sound a little closer to the voice, but it is often bigger than 100 MB. If you want it, pick it together with its `.pth` file.

English speakers who were recorded for the VCTK speech collection, made into RVC voices by Nekochu (Apache 2.0 licence, 53 MB each). Three women:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p231/rmvpe/Fp231rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p262/rmvpe/Fp262rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p280/rmvpe/Fp280rmvpe.pth
```

Three men:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p226/rmvpe/Mp226rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p274/Mp274.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p311/Mp311.pth
```

All voices of this collection:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample
```

Voices that the speakers offer themselves, on their own pages. Both are Japanese character voices and can be used with any language. The pages are in Japanese, so let the browser translate them, and read the rules there.

Amitaro, five styles, free. You must name the source, and you may not pretend that it is your real voice. Not for adult, political or religious content. Leave out the big `.index` file:

```
https://amitaro.net/synth/rvc/
```

Tsukuyomi-chan, five variants in one `.zip` (244 MB), free. Not for attacking people, and not for politics or religion:

```
https://tyc.rei-yumesaki.net/work/software/rvc/
```

Many more are on Hugging Face:

```
https://huggingface.co/models?search=rvc
```

To train a voice of your own on a computer:

```
https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
```

Use only your own voice, or voices you have permission to use. Look at the rules of each voice: the sample voices of some other voice changers may only be used in that program.

## AI Voice: clone a voice from a recording

This makes a voice out of 5 to 10 seconds of speech. All files come from kiarina on Hugging Face.

The real-time kit, 5 files (74 MB together):

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/fbank.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/asr.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/dit.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/vocos.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/gtm.onnx
```

The speaker encoder (369 MB, CC BY-SA 3.0 licence). It is only needed while you make a voice, so you can delete it afterwards:

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/speaker/speaker.int8.onnx
```

**How to add them and make a voice:**

1. Tap **Voice → AI Voice → More → Extract voice**. Read the notice, tick the box and tap **Agree and choose file**.
2. Pick all six files together.
3. On the same page, record 5 to 10 seconds or pick a recording. Tap **Preview** to listen, then **Save as voice**.
4. Go back and choose the new voice in the list under **Local voices**.

Clone only your own voice, or the voice of someone who agreed to it.

## Cloned voices: clearer sound

Optional. A cloned voice sounds a little dull, like on the phone. **High-frequency restoration** adds the missing high tones. The MicMask author converted these models, so only the author's repository has them. With the normal settings you need all three.

LavaSR int8, for live use, 4 pieces (14 MB together):

```
https://cnb.build/taocrypt/MicMask/-/lfs/ce6b393001012d4c3e13dbefb701f8b45fbe31010fe9adc7758ccf48d6b4d522?name=meanvc2__sr__lavasr_v2.int8.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/d522917a5b57887bb9d6aa4466306c8636a209f3331e24f639666d24375bd2cb?name=meanvc2__sr__lavasr_v2.int8.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/62af265454cb1cffb60492b8c21018b2bf5418b9ce9ef8d725855fa90fc91c1b?name=meanvc2__sr__lavasr_v2.int8.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/7238a730d54aef08ddc3070b8520fbdf18ee1d64036ae067696ffe10219039ef?name=meanvc2__sr__lavasr_v2.int8.onnx.p003
```

LavaSR fp16, for recordings and previews, 7 pieces (27 MB together):

```
https://cnb.build/taocrypt/MicMask/-/lfs/a348c33e6b0f67c14ad141bd421476140517d6696b7c656b47fe5882bb27eb90?name=meanvc2__sr__lavasr_v2.fp16.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/31156bb0855ce35f89998799595c0b09aa918a15d8c49f616a2dd0c041428c99?name=meanvc2__sr__lavasr_v2.fp16.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/7864fc85f154b469207f76b76dcf3a4b05600b667e27ac80a58f56c2fba47785?name=meanvc2__sr__lavasr_v2.fp16.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/c4ed53b36f9e7502e0f13403275c9d73838f1e181c5cb94052a5b4c6e7b5301d?name=meanvc2__sr__lavasr_v2.fp16.onnx.p003
https://cnb.build/taocrypt/MicMask/-/lfs/ffa66279934c6c4a30644f428d96ffa94a75a463b57f268ca7e8f03424cf6768?name=meanvc2__sr__lavasr_v2.fp16.onnx.p004
https://cnb.build/taocrypt/MicMask/-/lfs/4998f83038ac9197774a2006ee3ba382788f26940357bd67651dc9eb820e905c?name=meanvc2__sr__lavasr_v2.fp16.onnx.p005
https://cnb.build/taocrypt/MicMask/-/lfs/bdab31e5632ab95729f0ffa6ad32b2a085ce5f3f75e13a552aa714081e956378?name=meanvc2__sr__lavasr_v2.fp16.onnx.p006
```

NovaSR, for phones that are too slow for LavaSR, one file (0.2 MB):

```
https://cnb.build/taocrypt/MicMask/-/lfs/cef10bb3f25f295d5bb119342f8d0f306f0a544dcff511421f5025f5242dda75?name=novasr.onnx
```

**How to add them:** tap **Voice → AI Voice → Import model** and pick all twelve files together. Then choose a cloned voice and switch on **Advanced → Experimental → High-frequency restoration**.

## AI Voice: faster on Snapdragon phones

Qualcomm's NPU runtime (60 MB), under Qualcomm's own licence. It only helps on Snapdragon 888, 8 Gen 1 and newer, 7 Gen 1 and newer, 7s Gen 2 and 6 Gen 1. The **Phone** tab shows whether yours is one of them. Import it with **Import model**:

```
https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/qnn-runtime-2.42.0.aar
```

## Removing people nearby

Three small files (4.5 MB together) for **Settings → Voiceprint → Voice focus**. You need all three. Import them with **Voice → AI Voice → Import model**.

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

Recognition, English, French, German and Spanish in one, fast (98 MB). Good for **Talk instead of typing**:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-fast-conformer-ctc-en-de-es-fr-14288-int8.tar.bz2
```

Recognition, Arabic only, fast (114 MB). For private use only: its licence (Moonshine Community License) doesn't allow commercial use. It knows formal Arabic best and Lebanese less well:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-ar-quantized-2026-02-27.tar.bz2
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

Translation (**Translate into**): the file `MicMask-translation-1.zip`, made for this app from the translation models of Mozilla Firefox (MPL-2.0 licence). It translates between English, French and Arabic. Open this page, look for the file under **Assets** and import it as it is with **Import translation file**; do not unpack it:

```
https://github.com/samer226/MicMask-offline/releases
```

Many voices in one package, several languages (126 MB, slower):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2
```

All other recognition models and voices, in many languages. The app takes Whisper, Moonshine, SenseVoice, Paraformer, Zipformer and NeMo CTC for recognition, and Piper, VITS and Kokoro voices:

```
https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
```

To unpack the archives on Windows:

```
https://www.7-zip.org/
```

## The MicMask author's repository

The community repository of the original MicMask holds the base models above, ready-made voices, the sentence model for **File Voice Changing** and the models for **Text to Speech** (Chinese, about 640 MB). Its page is in Chinese:

```
https://cnb.build/taocrypt/MicMask
```

Big files are in its folder `parts`. The start of the name says what a piece belongs to: `base__` base models, `models__` voices, `file__` File Voice Changing, `tts__` Text to Speech. Small Text to Speech files are in the folder `tts`. Always import all pieces of a file together.

The repository itself says that its voices come from third parties and that their permission is not settled.

Last checked: 22 December 2026. If a link stops working, shorten it to the part before `/resolve/` or `/download/` and look for the file there.
