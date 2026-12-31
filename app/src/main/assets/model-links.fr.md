# Liens des modèles

MicMask ne se connecte jamais à Internet : il ne peut donc rien télécharger lui-même. Récupérez les fichiers avec un navigateur et ajoutez-les à la main. Ce sont toujours les mêmes trois étapes :

1. **Téléchargez.** Touchez **Copier** à côté d'un lien et collez-le dans la barre d'adresse d'un navigateur, sur ce téléphone ou sur un ordinateur. Si vous avez utilisé un ordinateur, copiez les fichiers sur ce téléphone.
2. **Importez.** Touchez le bouton d'importation indiqué dans la section et choisissez les fichiers. Pour en choisir plusieurs, maintenez le doigt sur le premier, puis touchez les autres.
3. **Attendez** que l'application indique que les fichiers ont été importés. Vous pouvez alors supprimer les téléchargements.

Ne renommez pas les fichiers : l'application les reconnaît à leur nom.

## De quoi avez-vous besoin ?

- **Mode Base** : rien.
- **Voix IA avec une voix toute prête** : HuBERT, RMVPE et une voix.
- **Voix IA avec une voix clonée à partir d'un enregistrement** : seulement les fichiers de clonage de voix. HuBERT et RMVPE ne sont pas nécessaires.
- **Mode Parole** : un modèle de reconnaissance et une voix.

Tout le reste de cette page est facultatif.

La plupart des fichiers viennent de projets qui n'ont rien à voir avec l'auteur du MicMask d'origine. Quatre n'existent que dans les espaces de l'auteur, parce que c'est l'auteur qui les a faits : HuBERT au format dont cette application a besoin, FCPE, et les modèles de restauration des aigus LavaSR et NovaSR. Les sections concernées le précisent.

## La méthode rapide : un fichier de départ

Un zip (200 Mo) avec tout ce qu'il faut à la voix IA, sauf une voix : HuBERT, le petit RMVPE, FCPE et le kit temps réel pour les voix clonées :

```
https://github.com/samer226/MicMask-offline/releases/download/starter-1/MicMask-starter-1.zip
```

Touchez **Voix → Voix IA → Importer un modèle** et choisissez le zip tel quel ; ne le décompressez pas. Ajoutez ensuite une voix : une voix toute prête ou un clone (pour cela, il vous faut aussi l'encodeur vocal). Les deux sont décrits plus bas.

## Pour commencer

Shizuku permet à MicMask d'accéder au micro des autres applications sans root :

```
https://github.com/RikkaApps/Shizuku/releases
```

Les nouvelles versions de ce MicMask hors ligne :

```
https://github.com/samer226/MicMask-offline/releases
```

## Voix IA : modèles de base

Chaque voix toute prête a besoin de **HuBERT** et de **RMVPE**. Vous les ajoutez une seule fois.

**Comment les ajouter :** téléchargez les fichiers, puis touchez **Voix → Voix IA → Importer un modèle** et choisissez-les. Quand un modèle est en plusieurs morceaux, choisissez **tous ses morceaux à la fois** ; MicMask les assemble.

**RMVPE** détecte la hauteur. Prenez l'un de ces deux-là.

De NewComer00 sur Hugging Face, un seul petit fichier (19 Mo, licence MIT). Lors d'un test avec 14 personnes, il a trouvé la même hauteur que l'original :

```
https://huggingface.co/NewComer00/rmvpe-quant/resolve/main/models/rmvpe-int8-qdq-bypass.onnx
```

Ou l'original de l'auteur de MicMask, en 6 morceaux (94 Mo au total). Prenez celui-ci si vous voulez utiliser **HuBERT / hauteur sur NPU** :

```
https://cnb.build/taocrypt/MicMask/-/lfs/8b65c8b06f536213eccd58108ae64ef19953b7ffb86ef0705f585fa0ac9f6424?name=base__rmvpe_q8.onnx.p00
https://cnb.build/taocrypt/MicMask/-/lfs/a3317e919cd36b3b7a392054e32ed900bf38aded6a5c43f307160c88f02e6305?name=base__rmvpe_q8.onnx.p01
https://cnb.build/taocrypt/MicMask/-/lfs/23688b6a15eed0528383d73fb75c468fc62a4f2276fb73a99c0abc14de84bb94?name=base__rmvpe_q8.onnx.p02
https://cnb.build/taocrypt/MicMask/-/lfs/4e69873a04075487b9eda721e23e94468eea67c150eb574d46b6a5a7840d2d4a?name=base__rmvpe_q8.onnx.p03
https://cnb.build/taocrypt/MicMask/-/lfs/935dc312abf98d76977d7c3293354cf4839b57fb132bd45c0a531224a4ab40d1?name=base__rmvpe_q8.onnx.p04
https://cnb.build/taocrypt/MicMask/-/lfs/fe43342d7bc9eadd05d3470f897079a31f8ffbe5d1178467a28d60fa6ea15ef7?name=base__rmvpe_q8.onnx.p05
```

**HuBERT** reconnaît ce que vous dites. Seul l'auteur de MicMask le propose au format dont cette application a besoin, en 8 morceaux (118 Mo au total). Les fichiers HuBERT d'autres projets ne fonctionnent pas ici :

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

**FCPE** est facultatif : c'est une deuxième façon, plus rapide, de détecter la hauteur, à choisir sous **Algorithme de hauteur**. Un fichier (14 Mo) de l'auteur de MicMask ; les fichiers FCPE d'autres projets ne fonctionnent pas ici :

```
https://github.com/Taocrypt/MicMask/releases/download/v2.1.1-alpha.27/fcpe_q8.onnx
```

## Voix IA : voix toutes prêtes

MicMask est livré sans voix. Il accepte les voix RVC, versions 1 et 2, avec hauteur.

**Comment en ajouter une :**

1. Téléchargez le fichier `.pth`. Si vous avez reçu un `.zip`, décompressez-le d'abord : ouvrez-le dans le gestionnaire de fichiers du téléphone et choisissez **Extraire**.
2. Touchez **Voix → Voix IA → Importer un modèle** et choisissez le fichier `.pth`. MicMask le convertit, ce qui prend quelques minutes. Gardez l'application ouverte.
3. Choisissez la voix dans la liste sous **Voix locales**.

Un fichier `.index` est facultatif. Il peut rapprocher un peu le son de la voix, mais il dépasse souvent 100 Mo. Si vous le voulez, choisissez-le en même temps que son fichier `.pth`.

Des anglophones enregistrés pour la collection d'enregistrements vocaux VCTK, transformés en voix RVC par Nekochu (licence Apache 2.0, 53 Mo chacune). Trois femmes :

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p231/rmvpe/Fp231rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p262/rmvpe/Fp262rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/F/p280/rmvpe/Fp280rmvpe.pth
```

Trois hommes :

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p226/rmvpe/Mp226rmvpe.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p274/Mp274.pth
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample/resolve/main/M/p311/Mp311.pth
```

Toutes les voix de cette collection :

```
https://huggingface.co/Nekochu/RVC-VCTK_Voice-sample
```

Des voix que leurs interprètes proposent eux-mêmes, sur leurs propres pages. Ce sont deux voix de personnages japonais, utilisables avec n'importe quelle langue. Les pages sont en japonais : laissez le navigateur les traduire et lisez-y les règles.

Amitaro, cinq styles, gratuit. Vous devez citer la source, et vous n'avez pas le droit de faire croire que c'est votre vraie voix. Pas pour des contenus pour adultes, politiques ou religieux. Laissez de côté le gros fichier `.index` :

```
https://amitaro.net/synth/rvc/
```

Tsukuyomi-chan, cinq variantes dans un seul `.zip` (244 Mo), gratuit. Pas pour s'attaquer à des personnes, ni pour la politique ou la religion :

```
https://tyc.rei-yumesaki.net/work/software/rvc/
```

Il y en a beaucoup d'autres sur Hugging Face :

```
https://huggingface.co/models?search=rvc
```

Pour entraîner vous-même une voix sur un ordinateur :

```
https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
```

N'utilisez que votre propre voix, ou des voix que vous avez l'autorisation d'utiliser. Regardez les règles de chaque voix : les voix d'exemple de certains autres changeurs de voix ne peuvent être utilisées que dans ce programme.

## Voix IA : cloner une voix à partir d'un enregistrement

Cela crée une voix à partir de 5 à 10 secondes de parole. Tous les fichiers viennent de kiarina sur Hugging Face.

Le kit temps réel, 5 fichiers (74 Mo au total) :

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/fbank.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/asr.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/dit.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/vocos.int8.onnx
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/gtm.onnx
```

L'encodeur vocal (369 Mo, licence CC BY-SA 3.0). Il n'est nécessaire que pendant la création d'une voix, vous pouvez donc le supprimer ensuite :

```
https://huggingface.co/kiarina/MeanVC2-ONNX/resolve/main/speaker/speaker.int8.onnx
```

**Comment les ajouter et créer une voix :**

1. Touchez **Voix → Voix IA → Plus → Extraire une voix**. Lisez l'avis, cochez la case et touchez **Accepter et choisir le fichier**.
2. Choisissez les six fichiers ensemble.
3. Sur la même page, enregistrez 5 à 10 secondes ou choisissez un enregistrement. Touchez **Écouter** pour l'entendre, puis **Enregistrer comme voix**.
4. Revenez en arrière et choisissez la nouvelle voix dans la liste sous **Voix locales**.

Ne clonez que votre propre voix, ou la voix d'une personne qui a donné son accord.

## Voix clonées : un son plus clair

Facultatif. Une voix clonée sonne un peu terne, comme au téléphone. La **Restauration des aigus** ajoute les sons aigus qui manquent. L'auteur de MicMask a converti ces modèles, seul son dépôt les propose donc. Avec les réglages normaux, il vous faut les trois.

LavaSR int8, pour le direct, 4 morceaux (14 Mo au total) :

```
https://cnb.build/taocrypt/MicMask/-/lfs/ce6b393001012d4c3e13dbefb701f8b45fbe31010fe9adc7758ccf48d6b4d522?name=meanvc2__sr__lavasr_v2.int8.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/d522917a5b57887bb9d6aa4466306c8636a209f3331e24f639666d24375bd2cb?name=meanvc2__sr__lavasr_v2.int8.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/62af265454cb1cffb60492b8c21018b2bf5418b9ce9ef8d725855fa90fc91c1b?name=meanvc2__sr__lavasr_v2.int8.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/7238a730d54aef08ddc3070b8520fbdf18ee1d64036ae067696ffe10219039ef?name=meanvc2__sr__lavasr_v2.int8.onnx.p003
```

LavaSR fp16, pour les enregistrements et les écoutes, 7 morceaux (27 Mo au total) :

```
https://cnb.build/taocrypt/MicMask/-/lfs/a348c33e6b0f67c14ad141bd421476140517d6696b7c656b47fe5882bb27eb90?name=meanvc2__sr__lavasr_v2.fp16.onnx.p000
https://cnb.build/taocrypt/MicMask/-/lfs/31156bb0855ce35f89998799595c0b09aa918a15d8c49f616a2dd0c041428c99?name=meanvc2__sr__lavasr_v2.fp16.onnx.p001
https://cnb.build/taocrypt/MicMask/-/lfs/7864fc85f154b469207f76b76dcf3a4b05600b667e27ac80a58f56c2fba47785?name=meanvc2__sr__lavasr_v2.fp16.onnx.p002
https://cnb.build/taocrypt/MicMask/-/lfs/c4ed53b36f9e7502e0f13403275c9d73838f1e181c5cb94052a5b4c6e7b5301d?name=meanvc2__sr__lavasr_v2.fp16.onnx.p003
https://cnb.build/taocrypt/MicMask/-/lfs/ffa66279934c6c4a30644f428d96ffa94a75a463b57f268ca7e8f03424cf6768?name=meanvc2__sr__lavasr_v2.fp16.onnx.p004
https://cnb.build/taocrypt/MicMask/-/lfs/4998f83038ac9197774a2006ee3ba382788f26940357bd67651dc9eb820e905c?name=meanvc2__sr__lavasr_v2.fp16.onnx.p005
https://cnb.build/taocrypt/MicMask/-/lfs/bdab31e5632ab95729f0ffa6ad32b2a085ce5f3f75e13a552aa714081e956378?name=meanvc2__sr__lavasr_v2.fp16.onnx.p006
```

NovaSR, pour les téléphones trop lents pour LavaSR, un fichier (0,2 Mo) :

```
https://cnb.build/taocrypt/MicMask/-/lfs/cef10bb3f25f295d5bb119342f8d0f306f0a544dcff511421f5025f5242dda75?name=novasr.onnx
```

**Comment les ajouter :** touchez **Voix → Voix IA → Importer un modèle** et choisissez les douze fichiers à la fois. Choisissez ensuite une voix clonée et activez **Avancé → Expérimental → Restauration des aigus**.

## Voix IA : plus rapide sur les téléphones Snapdragon

Le moteur NPU de Qualcomm (60 Mo), sous la licence propre de Qualcomm. Il n'est utile que sur les Snapdragon 888, 8 Gen 1 et plus récents, 7 Gen 1 et plus récents, 7s Gen 2 et 6 Gen 1. L'onglet **Téléphone** indique si le vôtre en fait partie. Importez-le avec **Importer un modèle** :

```
https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/qnn-runtime-2.42.0.aar
```

## Retirer les personnes à proximité

Trois petits fichiers (4,5 Mo au total) pour **Réglages → Empreinte vocale → Mise au point vocale**. Il vous faut les trois. Importez-les avec **Voix → Voix IA → Importer un modèle**.

```
https://huggingface.co/alkove-ai/alkove-focus-1/resolve/main/alkove-focus-1.alk
https://huggingface.co/alkove-ai/alkove-cue-1-preview/resolve/main/alkove-cue-1-preview.alk
https://huggingface.co/alkove-ai/alkove-timbre-1/resolve/main/alkove-timbre-1.alk
```

Pour le **filtre d'empreinte vocale** (mode IA seulement, 27 Mo), à importer au même endroit :

```
https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx
```

## Mode Parole

Il vous faut **un modèle de reconnaissance et une voix**. Les téléchargements sont des archives `.tar.bz2` : décompressez-les d'abord, sur un ordinateur (7-Zip demande deux passes) ou avec une application de décompression. Importez ensuite tout le dossier décompressé avec **Modèles de parole → Importer un dossier de modèle**, et gardez le nom du dossier.

Reconnaissance, anglais seulement, léger et rapide (102 Mo) :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2
```

Reconnaissance, anglais, français, allemand et espagnol en un seul modèle, rapide (98 Mo). Bien pour **Parler au lieu d'écrire** :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-fast-conformer-ctc-en-de-es-fr-14288-int8.tar.bz2
```

Reconnaissance, arabe seulement, rapide (114 Mo). Pour un usage privé uniquement : sa licence (Moonshine Community License) interdit l'usage commercial. Il connaît surtout l'arabe littéral, et moins bien le libanais :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-ar-quantized-2026-02-27.tar.bz2
```

Reconnaissance, nombreuses langues : Whisper tiny (110 Mo) ou base (197 Mo, moins d'erreurs, plus lent) :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2
```

Voix, anglais américain (64 Mo chacune) : Lessac, Amy, Ryan :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-medium.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ryan-medium.tar.bz2
```

Voix, arabe : Kareem, homme (21 Mo). Un texte sans signes de voyelles convient, l'application les ajoute :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ar_JO-kareem-medium-int8.tar.bz2
```

Voix, français : Siwis, femme (21 Mo) et Tom, homme (67 Mo) :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-siwis-medium-int8.tar.bz2
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-fr_FR-tom-medium.tar.bz2
```

Traduction (**Traduire en**) : le fichier `MicMask-translation-1.zip`, préparé pour cette appli à partir des modèles de traduction de Mozilla Firefox (licence MPL-2.0). Il traduit entre l'anglais, le français et l'arabe. Ouvrez cette page, cherchez le fichier sous **Assets** et importez-le tel quel avec **Importer le fichier de traduction** ; ne le décompressez pas :

```
https://github.com/samer226/MicMask-offline/releases
```

De nombreuses voix dans un seul paquet, plusieurs langues (126 Mo, plus lent) :

```
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2
```

Tous les autres modèles de reconnaissance et les autres voix, dans de nombreuses langues. L'application accepte Whisper, Moonshine, SenseVoice, Paraformer, Zipformer et NeMo CTC pour la reconnaissance, et les voix Piper, VITS et Kokoro :

```
https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
```

Pour décompresser les archives sous Windows :

```
https://www.7-zip.org/
```

## Le dépôt de l'auteur de MicMask

Le dépôt communautaire du MicMask d'origine contient les modèles de base ci-dessus, des voix toutes prêtes, le modèle de phrase pour la **Conversion de fichier** et les modèles pour la **Synthèse vocale** (chinois, environ 640 Mo). Sa page est en chinois :

```
https://cnb.build/taocrypt/MicMask
```

Les gros fichiers sont dans son dossier `parts`. Le début du nom indique à quoi appartient un morceau : `base__` modèles de base, `models__` voix, `file__` Conversion de fichier, `tts__` Synthèse vocale. Les petits fichiers de synthèse vocale sont dans le dossier `tts`. Importez toujours tous les morceaux d'un fichier à la fois.

Le dépôt indique lui-même que ses voix viennent de tiers et que la question de leur autorisation n'est pas réglée.

Dernière vérification : 22 décembre 2026. Si un lien ne fonctionne plus, raccourcissez-le jusqu'à la partie qui précède `/resolve/` ou `/download/` et cherchez-y le fichier.
