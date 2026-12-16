"""Other software against the mask: run `run.sh dump` first, then

    python tools/anoneval/attack.py <MicMask-eval folder> [conditions, comma separated] [--only spk,wer,emo]

Speaker: how often each recogniser names the right one of 26 (guessing 4 %). naive = it only has normal recordings of the suspects;
         informed = it has recordings of the suspects sent through the same profile.
Words:   Whisper large-v3-turbo, words wrong on the 26 test sentences.
Emotion: 7 acted emotions, EmoDB, 10 German speakers (guessing 14 %): openSMILE eGeMAPS + linear SVM, tested on a speaker it never heard.
         naive = trained on normal speech; informed = trained on speech masked the same way.
Needs: pip install sherpa-onnx soundfile scikit-learn opensmile; dl2/ with the models named below and x_emodb/ (README.md).
"""
import pathlib, re, sys
import numpy as np, soundfile as sf

args = [a for a in sys.argv[1:] if not a.startswith("--")]
only = sys.argv[sys.argv.index("--only") + 1].split(",") if "--only" in sys.argv else ["spk", "wer", "emo"]
if "--only" in sys.argv: args = [a for a in args if a != ",".join(only)]
E = pathlib.Path(args[0]); D = E / "out/dump"
conds = args[1].split(",") if len(args) > 1 else [d.name for d in sorted(D.iterdir(), key=lambda d: d.stat().st_mtime)]
MODELS = {"CAM++": "dl/campplus.onnx", "TitaNet-L": "dl2/nemo_en_titanet_large.onnx", "ResNet152": "dl2/wespeaker_en_voxceleb_resnet152_LM.onnx"}
read = lambda f: sf.read(f, dtype="float32")[0]
speakers = sorted({f.name.split("_")[1] for f in (D / "plain").glob("spk_*.wav")}, key=str)


def spk():
    import sherpa_onnx
    print(f"{'condition':26}" + "".join(f"{m + ' naive':>18}{'informed':>10}" for m in MODELS))
    res = {}
    for m, path in MODELS.items():
        x = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=str(E / path), num_threads=6))
        def emb(f):
            s = x.create_stream(); s.accept_waveform(16000, read(f)); s.input_finished(); v = np.array(x.compute(s)); return v / np.linalg.norm(v)
        refs = lambda c: np.stack([np.mean([emb(D / c / f"spk_{s}_{n}.wav") for n in range(3)], 0) for s in speakers])
        plain = refs("plain"); print(m, "...", flush=True)
        for c in conds:
            t = np.stack([emb(D / c / f"spk_{s}_3.wav") for s in speakers])
            top = lambda r: 100 * np.mean((t @ (r / np.linalg.norm(r, axis=1, keepdims=True)).T).argmax(1) == np.arange(len(speakers)))
            res[c, m] = top(plain), top(plain if c == "plain" else refs(c))
    for c in conds: print(f"{c:26}" + "".join(f"{res[c, m][0]:17.0f}%{res[c, m][1]:9.0f}%" for m in MODELS), flush=True)


def words(s): return re.sub(r"[^a-z' ]", " ", s.lower().replace("’", "'")).split()


def dist(a, b):
    p = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        q = [i]
        for j, y in enumerate(b, 1): q.append(min(p[j] + 1, q[-1] + 1, p[j - 1] + (x != y)))
        p = q
    return p[-1]


def wer():
    import sherpa_onnx
    w = next((E / "dl2/x_whisper").glob("*whisper*")); f = lambda k: str(next(p for p in sorted(w.glob(f"*{k}*"), key=lambda p: "int8" not in p.name)))
    r = sherpa_onnx.OfflineRecognizer.from_whisper(encoder=f("encoder"), decoder=f("decoder"), tokens=f("tokens"), language="en", task="transcribe", num_threads=8)
    for c in conds:
        bad = n = 0; ex = ""
        for s in speakers:
            st = r.create_stream(); st.accept_waveform(16000, read(D / c / f"spk_{s}_3.wav")); r.decode_stream(st)
            ref = words((D / c / f"spk_{s}_3.txt").read_text()); hyp = words(st.result.text); n += len(ref); bad += min(len(ref), dist(ref, hyp)); ex = ex or " ".join(hyp)[:70]
        print(f"{c:26} Whisper words wrong {100 * bad / n:4.0f}%   e.g. {ex!r}", flush=True)


def emo():
    import opensmile
    from sklearn.svm import SVC
    from sklearn.preprocessing import StandardScaler
    from sklearn.pipeline import make_pipeline
    sm = opensmile.Smile(feature_set=opensmile.FeatureSet.eGeMAPSv02, feature_level=opensmile.FeatureLevel.Functionals, num_workers=6)
    files = sorted(f.name for f in (D / "plain").glob("emo_*.wav"))
    who = np.array([f[4:6] for f in files]); y = np.array([f[9] for f in files])
    X = {c: np.nan_to_num(sm.process_files([str(D / c / f) for f in files]).to_numpy()) for c in dict.fromkeys(["plain", *conds])}
    def uar(train, test):
        hit = np.zeros(len(y), bool)
        for s in set(who):
            m = make_pipeline(StandardScaler(), SVC(kernel="linear", C=0.1, class_weight="balanced")).fit(X[train][who != s], y[who != s]); hit[who == s] = m.predict(X[test][who == s]) == y[who == s]
        return 100 * np.mean([hit[y == k].mean() for k in set(y)])
    for c in conds: print(f"{c:26} emotion named naive {uar('plain', c):4.0f}%  informed {uar(c, c):4.0f}%", flush=True)


for k in only: globals()[k](); print()
