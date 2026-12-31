# روابط تنزيل النماذج

لا يتصل MicMask بالإنترنت أبداً، لذا لا يستطيع تنزيل أي شيء بنفسه. احصل على الملفات بمتصفح وأضفها يدوياً. الخطوات ثلاث دائماً:

1. **التنزيل.** اضغط **نسخ** بجانب الرابط والصقه في شريط العنوان في متصفح، على هذا الهاتف أو على حاسوب. إذا استخدمت حاسوباً، فانسخ الملفات إلى هذا الهاتف.
2. **الاستيراد.** اضغط زر الاستيراد المذكور في القسم واختر الملفات. لاختيار عدة ملفات، اضغط مطولاً على الأول ثم اضغط على البقية.
3. **انتظر** حتى يقول التطبيق إن الملفات استُوردت. بعدها يمكنك حذف التنزيلات.

لا تغيّر أسماء الملفات: التطبيق يتعرف عليها من أسمائها.

## ماذا تحتاج؟

- **الوضع الأساسي**: لا شيء.
- **صوت الذكاء الاصطناعي بصوت جاهز**: HuBERT وRMVPE وصوت واحد.
- **صوت الذكاء الاصطناعي بصوت مستنسخ من تسجيل**: ملفات استنساخ الصوت فقط. لا حاجة إلى HuBERT وRMVPE.
- **وضع الكلام**: نموذج تعرّف واحد وصوت واحد.

كل ما عدا ذلك في هذه الصفحة اختياري.

معظم الملفات من مشاريع لا علاقة لها بمؤلف MicMask الأصلي. أربعة منها لا توجد إلا في أماكن المؤلف نفسه، لأنه هو من صنعها: HuBERT بالصيغة التي يحتاجها هذا التطبيق، وFCPE، ونموذجا الترددات العالية LavaSR وNovaSR. وتلك الأقسام تقول ذلك.

## الطريقة السريعة: ملف بداية واحد

ملف zip واحد (200 MB) فيه كل ما يحتاجه صوت الذكاء الاصطناعي ما عدا الصوت: HuBERT وRMVPE الصغير وFCPE وحزمة الوقت الفعلي للأصوات المستنسخة:

```
https://github.com/samer226/MicMask-offline/releases/download/starter-1/MicMask-starter-1.zip
```

اضغط **الصوت ← صوت الذكاء الاصطناعي ← استيراد نموذج** واختر ملف zip كما هو؛ لا تفك ضغطه. ثم أضف صوتاً: صوتاً جاهزاً، أو صوتاً مستنسخاً (ولهذا تحتاج أيضاً إلى مرمّز المتحدث). كلاهما موصوف أدناه.

## البداية

يتيح Shizuku لـ MicMask الوصول إلى ميكروفون التطبيقات الأخرى دون روت:

```
https://github.com/RikkaApps/Shizuku/releases
```

الإصدارات الجديدة من MicMask الذي يعمل دون إنترنت:

```
https://github.com/samer226/MicMask-offline/releases
```

## صوت الذكاء الاصطناعي: النماذج الأساسية

كل صوت جاهز يحتاج إلى **HuBERT** و**RMVPE**. تضيفهما مرة واحدة.

**كيف تضيفهما:** نزّل الملفات، ثم اضغط **الصوت ← صوت الذكاء الاصطناعي ← استيراد نموذج** واختَرها. عندما يأتي النموذج على أجزاء، اختر **كل أجزائه معاً**؛ وسيدمجها MicMask.

**RMVPE** يجد طبقة الصوت. خذ واحداً من هذين.

من NewComer00 على Hugging Face، ملف صغير واحد (19 MB، رخصة MIT). في اختبار مع 14 متحدثاً وجد الطبقة نفسها التي وجدها الأصلي:

```
https://huggingface.co/NewComer00/rmvpe-quant/resolve/main/models/rmvpe-int8-qdq-bypass.onnx
```

أو الأصلي من مؤلف MicMask، ‏6 أجزاء (94 MB معاً). خذ هذا إذا أردت استخدام **HuBERT / الطبقة على NPU**:

```
https://cnb.build/taocrypt/MicMask/-/lfs/8b65c8b06f536213eccd58108ae64ef19953b7ffb86ef0705f585fa0ac9f6424?name=base__rmvpe_q8.onnx.p00
https://cnb.build/taocrypt/MicMask/-/lfs/a3317e919cd36b3b7a392054e32ed900bf38aded6a5c43f307160c88f02e6305?name=base__rmvpe_q8.onnx.p01
https://cnb.build/taocrypt/MicMask/-/lfs/23688b6a15eed0528383d73fb75c468fc62a4f2276fb73a99c0abc14de84bb94?name=base__rmvpe_q8.onnx.p02
https://cnb.build/taocrypt/MicMask/-/lfs/4e69873a04075487b9eda721e23e94468eea67c150eb574d46b6a5a7840d2d4a?name=base__rmvpe_q8.onnx.p03
https://cnb.build/taocrypt/MicMask/-/lfs/935dc312abf98d76977d7c3293354cf4839b57fb132bd45c0a531224a4ab40d1?name=base__rmvpe_q8.onnx.p04
https://cnb.build/taocrypt/MicMask/-/lfs/fe43342d7bc9eadd05d3470f897079a31f8ffbe5d1178467a28d60fa6ea15ef7?name=base__rmvpe_q8.onnx.p05
```

**HuBERT** يتعرف على ما تقوله. لا يقدمه بالصيغة التي يحتاجها هذا التطبيق إلا مؤلف MicMask، على 8 أجزاء (118 MB معاً). ملفات HuBERT من مشاريع أخرى لا تعمل هنا:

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

**FCPE** اختياري: طريقة ثانية أسرع لإيجاد طبقة الصوت، تُختار تحت **خوارزمية الطبقة**. ملف واحد (14 MB) من مؤلف MicMask؛ ملفات FCPE من مشاريع أخرى لا تعمل هنا:

```
https://github.com/Taocrypt/MicMask/releases/download/v2.1.1-alpha.27/fcpe_q8.onnx
```

## صوت الذكاء الاصطناعي: أصوات جاهزة

يأتي MicMask دون أصوات. وهو يقبل أصوات RVC، الإصدارين 1 و2، مع طبقة الصوت.

**كيف تضيف صوتاً:**

1. نزّل ملف `.pth`. إذا حصلت على `.zip`، ففك ضغطه أولاً: افتحه في مدير الملفات في الهاتف واختر **فك الضغط**.
2. اضغط **الصوت ← صوت الذكاء الاصطناعي ← استيراد نموذج** واختر ملف `.pth`. يحوّله MicMask، ويستغرق ذلك بضع دقائق. أبقِ التطبيق مفتوحاً.
3. اختر الصوت من القائمة تحت **الأصوات المحلية**.

ملف `.index` اختياري. قد يقرّب الصوت قليلاً من الصوت الأصلي، لكنه غالباً أكبر من 100 MB. إذا أردته، فاختره مع ملف `.pth` الخاص به.

متحدثون بالإنجليزية سُجّلت أصواتهم لمجموعة الكلام VCTK، وحوّلها Nekochu إلى أصوات RVC (رخصة Apache 2.0، ‏53 MB لكل منها). ثلاث نساء:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p231/rmvpe/Fp231rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p262/rmvpe/Fp262rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p280/rmvpe/Fp280rmvpe.pth
```

ثلاثة رجال:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p226/rmvpe/Mp226rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p274/Mp274.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p311/Mp311.pth
```

كل أصوات هذه المجموعة:

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample
```

أصوات يقدمها أصحابها بأنفسهم، على صفحاتهم الخاصة. كلاهما صوت شخصية يابانية ويمكن استخدامه مع أي لغة. الصفحات باليابانية، فاجعل المتصفح يترجمها، واقرأ القواعد هناك.

Amitaro، خمسة أساليب، مجاني. يجب أن تذكر المصدر، ولا يجوز لك أن تدّعي أنه صوتك الحقيقي. ليس للمحتوى الإباحي أو السياسي أو الديني. لا تأخذ ملف `.index` الكبير:

```
https://amitaro.net/synth/rvc/
```

Tsukuyomi-chan، خمسة أشكال في ملف `.zip` واحد (244 MB)، مجاني. ليس لمهاجمة الناس، ولا للسياسة أو الدين:

```
https://tyc.rei-yumesaki.net/work/software/rvc/
```

يوجد كثير غيرها على Hugging Face:

```
https://huggingface.co/models?search=rvc
```

لتدريب صوت خاص بك على حاسوب:

```
https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
```

استخدم صوتك فقط، أو أصواتاً لديك إذن باستخدامها. انظر في قواعد كل صوت: الأصوات النموذجية في بعض مغيّرات الصوت الأخرى لا يجوز استخدامها إلا في ذلك البرنامج.

## صوت الذكاء الاصطناعي: استنساخ صوت من تسجيل

يصنع هذا صوتاً من 5 إلى 10 ثوانٍ من الكلام. كل الملفات من kiarina على Hugging Face.

حزمة الوقت الفعلي، 5 ملفات (74 MB معاً):

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/fbank.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/asr.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/dit.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/vocos.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/gtm.onnx
```

مرمّز المتحدث (369 MB، رخصة CC BY-SA 3.0). لا تحتاج إليه إلا أثناء صنع الصوت، فيمكنك حذفه بعد ذلك:

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/speaker/speaker.int8.onnx
```

**كيف تضيفها وتصنع صوتاً:**

1. اضغط **الصوت ← صوت الذكاء الاصطناعي ← المزيد ← استخراج صوت**. اقرأ الإشعار، وضع علامة في المربع، واضغط **الموافقة واختيار الملف**.
2. اختر الملفات الستة كلها معاً.
3. في الصفحة نفسها، سجّل من 5 إلى 10 ثوانٍ أو اختر تسجيلاً. اضغط **معاينة** للاستماع، ثم **حفظ كصوت**.
4. ارجع واختر الصوت الجديد من القائمة تحت **الأصوات المحلية**.

استنسخ صوتك فقط، أو صوت شخص وافق على ذلك.

## الأصوات المستنسخة: صوت أوضح

اختياري. يبدو الصوت المستنسخ باهتاً قليلاً، كما في الهاتف. **استعادة الترددات العالية** تضيف النغمات العالية المفقودة. مؤلف MicMask هو من حوّل هذه النماذج، لذا لا توجد إلا في مستودعه. مع الإعدادات العادية تحتاج إلى الثلاثة كلها.

LavaSR int8، للاستخدام المباشر، 4 أجزاء (14 MB معاً):

```
https://cnb.build/taocrypt/MicMask/-/lfs/ce6b393001012d4c3e13dbefb701f8b45fbe31010fe9adc7758ccf48d6b4d522?name=meanvc2__sr__lavasr_v2.int8.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/d522917a5b57887bb9d6aa4466306c8636a209f3331e24f639666d24375bd2cb?name=meanvc2__sr__lavasr_v2.int8.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/62af265454cb1cffb60492b8c21018b2bf5418b9ce9ef8d725855fa90fc91c1b?name=meanvc2__sr__lavasr_v2.int8.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/7238a730d54aef08ddc3070b8520fbdf18ee1d64036ae067696ffe10219039ef?name=meanvc2__sr__lavasr_v2.int8.onnx.p003
```

LavaSR fp16، للتسجيلات والمعاينات، 7 أجزاء (27 MB معاً):

```
https://cnb.build/taocrypt/MicMask/-/lfs/a348c33e6b0f67c14ad141bd421476140517d6696b7c656b47fe5882bb27eb90?name=meanvc2__sr__lavasr_v2.fp16.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/31156bb0855ce35f89998799595c0b09aa918a15d8c49f616a2dd0c041428c99?name=meanvc2__sr__lavasr_v2.fp16.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/7864fc85f154b469207f76b76dcf3a4b05600b667e27ac80a58f56c2fba47785?name=meanvc2__sr__lavasr_v2.fp16.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/c4ed53b36f9e7502e0f13403275c9d73838f1e181c5cb94052a5b4c6e7b5301d?name=meanvc2__sr__lavasr_v2.fp16.onnx.p003
https://cnb.build/taocrypt/MicMask/-/lfs/ffa66279934c6c4a30644f428d96ffa94a75a463b57f268ca7e8f03424cf6768?name=meanvc2__sr__lavasr_v2.fp16.onnx.p004
https://cnb.build/taocrypt/MicMask/-/lfs/4998f83038ac9197774a2006ee3ba382788f26940357bd67651dc9eb820e905c?name=meanvc2__sr__lavasr_v2.fp16.onnx.p005
https://cnb.build/taocrypt/MicMask/-/lfs/bdab31e5632ab95729f0ffa6ad32b2a085ce5f3f75e13a552aa714081e956378?name=meanvc2__sr__lavasr_v2.fp16.onnx.p006
```

NovaSR، للهواتف الأبطأ من أن تشغّل LavaSR، ملف واحد (0.2 MB):

```
https://cnb.build/taocrypt/MicMask/-/lfs/cef10bb3f25f295d5bb119342f8d0f306f0a544dcff511421f5025f5242dda75?name=novasr.onnx
```

**كيف تضيفها:** اضغط **الصوت ← صوت الذكاء الاصطناعي ← استيراد نموذج** واختر الملفات الاثني عشر كلها معاً. ثم اختر صوتاً مستنسخاً وشغّل **متقدم ← تجريبي ← استعادة الترددات العالية**.

## صوت الذكاء الاصطناعي: أسرع على هواتف Snapdragon

بيئة تشغيل NPU من Qualcomm ‏(60 MB)، برخصة Qualcomm الخاصة. لا تفيد إلا على Snapdragon 888، و8 Gen 1 وما بعده، و7 Gen 1 وما بعده، و7s Gen 2، و6 Gen 1. تبويب **الهاتف** يبيّن إن كان هاتفك واحداً منها. استوردها عبر **استيراد نموذج**:

```
https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/qnn-runtime-2.42.0.aar
```

## إزالة الأشخاص القريبين

ثلاثة ملفات صغيرة (4.5 MB معاً) من أجل **الإعدادات ← البصمة الصوتية ← التركيز الصوتي**. تحتاج إلى الثلاثة كلها. استوردها عبر **الصوت ← صوت الذكاء الاصطناعي ← استيراد نموذج**.

```
https://huggingface.co/alkove-ai/alkove-focus-1/resolve/main/alkove-focus-1.alk
https://huggingface.co/alkove-ai/alkove-cue-1-preview/resolve/main/alkove-cue-1-preview.alk
https://huggingface.co/alkove-ai/alkove-timbre-1/resolve/main/alkove-timbre-1.alk
```

من أجل **بوابة البصمة الصوتية** (وضع الذكاء الاصطناعي فقط، 27 MB)، وتُستورد من المكان نفسه:

```
https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx
```

## وضع الكلام

تحتاج إلى **نموذج تعرّف واحد وصوت واحد**. التنزيلات أرشيفات `.tar.bz2`: فك ضغطها أولاً، على حاسوب (يحتاج 7-Zip إلى مرحلتين) أو بتطبيق لفك الضغط. ثم استورد المجلد المفكوك كاملاً عبر **نماذج الكلام ← استيراد مجلد نموذج**، وأبقِ اسم المجلد كما هو.

التعرّف، الإنجليزية فقط، خفيف وسريع (102 MB):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2
```

التعرّف، الإنجليزية والفرنسية والألمانية والإسبانية في نموذج واحد، سريع (98 MB). مناسب لخيار **تكلّم بدل الكتابة**:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-fast-conformer-ctc-en-de-es-fr-14288-int8.tar.bz2
```

التعرّف، العربية فقط، سريع (114 MB). للاستعمال الخاص فقط: رخصته (Moonshine Community License) لا تسمح بالاستعمال التجاري. يعرف الفصحى أكثر، واللبنانية أقل:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-ar-quantized-2026-02-27.tar.bz2
```

التعرّف، لغات كثيرة: Whisper tiny ‏(110 MB) أو base ‏(197 MB، أخطاء أقل، أبطأ):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2
```

أصوات، الإنجليزية الأمريكية (64 MB لكل منها): Lessac وAmy وRyan:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ryan-medium.tar.bz2
```

صوت، العربية: Kareem، رجل (21 MB). النص دون تشكيل لا بأس به، فالتطبيق يضيفه:

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ar_JO-kareem-medium-int8.tar.bz2
```

أصوات، الفرنسية: Siwis، امرأة (21 MB) وTom، رجل (67 MB):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-siwis-medium-int8.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-tom-medium.tar.bz2
```

الترجمة (**الترجمة إلى**): الملف `MicMask-translation-1.zip`، أُعدّ لهذا التطبيق من نماذج الترجمة في Mozilla Firefox (رخصة MPL-2.0). يترجم بين الإنجليزية والفرنسية والعربية. افتح هذه الصفحة وابحث عن الملف تحت **Assets** واستورده كما هو عبر **استيراد ملف الترجمة**؛ لا تفك ضغطه:

```
https://github.com/samer226/MicMask-offline/releases
```

أصوات كثيرة في حزمة واحدة، بعدة لغات (126 MB، أبطأ):

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2
```

كل نماذج التعرّف والأصوات الأخرى، بلغات كثيرة. يقبل التطبيق Whisper وMoonshine وSenseVoice وParaformer وZipformer وNeMo CTC للتعرّف، وأصوات Piper وVITS وKokoro:

```
https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
```

لفك ضغط الأرشيفات على Windows:

```
https://www.7-zip.org/
```

## مستودع مؤلف MicMask

يضم المستودع المجتمعي الخاص بـ MicMask الأصلي النماذج الأساسية المذكورة أعلاه، وأصواتاً جاهزة، ونموذج الجمل الخاص بـ **تغيير صوت الملفات**، ونماذج **تحويل النص إلى كلام** (بالصينية، نحو 640 MB). صفحته بالصينية:

```
https://cnb.build/taocrypt/MicMask
```

الملفات الكبيرة في مجلده `parts`. بداية الاسم تدل على ما ينتمي إليه الجزء: `base__` النماذج الأساسية، و`models__` الأصوات، و`file__` تغيير صوت الملفات، و`tts__` تحويل النص إلى كلام. ملفات تحويل النص إلى كلام الصغيرة في المجلد `tts`. استورد دائماً كل أجزاء الملف معاً.

يقول المستودع نفسه إن أصواته تأتي من أطراف ثالثة وإن الإذن باستخدامها غير محسوم.

آخر فحص: 22 ديسمبر 2026. إذا توقف رابط عن العمل، فاختصره إلى الجزء الذي قبل `/resolve/` أو `/download/` وابحث عن الملف هناك.
