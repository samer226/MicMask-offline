"""
Rhythm attack: who is speaking, from timing alone (no pitch, no sound colour)? See README.md, "Speaking rhythm".
  rhythm.py prep  <LibriSpeech/dev-clean-2> <folder>    six sessions of each speaker (consecutive sentences, no sentence twice) -> <folder>/in/*.wav, text.json
  run.sh rhythm   <folder> [condition,...]              the same sessions through the app's voice engine -> <folder>/<condition>/*.wav
  rhythm.py feat  <folder> <condition,...>              timing measurements of every session -> <folder>/<condition>.npz (the recordings are no longer needed then)
  rhythm.py score <folder> [condition,...]              the table
Needs numpy (prep also soundfile, for the FLAC files).
"""
import glob, itertools, json, os, sys, wave
import numpy as np

SR = 16000; HOP = 160; WIN = 400; K = 6


def prep(src, out):
    import soundfile as sf
    os.makedirs(f"{out}/in", exist_ok=True); text = {}
    for s in sorted(os.listdir(src)):
        fs = sorted(glob.glob(f"{src}/{s}/*/*.flac"), key=lambda f: [int(v) for v in os.path.basename(f)[:-5].split("-")])
        said = dict(l.strip().split(" ", 1) for t in glob.glob(f"{src}/{s}/*/*.trans.txt") for l in open(t))
        xs = [sf.read(f, dtype="float32")[0] for f in fs]; total = sum(map(len, xs)); at = 0; part = [[] for _ in range(K)]
        for f, x in zip(fs, xs):
            part[min(K - 1, int((at + len(x) / 2) / total * K))].append((x, said[os.path.basename(f)[:-5]])); at += len(x)
        for k, p in enumerate(part):
            sf.write(f"{out}/in/{s}_{k}.wav", np.concatenate([x for x, _ in p]), SR, subtype="PCM_16"); text[f"{s}_{k}"] = " ".join(t for _, t in p)
    json.dump(text, open(f"{out}/text.json", "w"))


def wav(f):
    with wave.open(f) as w: return np.frombuffer(w.readframes(w.getnframes()), np.int16).astype("f") / 32768


def frames(x):
    """per 10 ms: 0 quiet, 1 unvoiced, 2 voiced; loudness of the 300-3000 Hz band in dB (vowels carry it)"""
    n = (len(x) - WIN) // HOP; w = np.hanning(WIN).astype("f"); lab = np.zeros(n, int); band = np.zeros(n); full = np.zeros(n); r = np.zeros(n)
    f = np.fft.rfftfreq(1024, 1 / SR); sel = (f > 300) & (f < 3000); low = f < 1000
    ww = np.fft.irfft(np.abs(np.fft.rfft(w, 1024)) ** 2)[:320]
    for a in range(0, n, 4000):
        i = np.arange(a, min(n, a + 4000)); S = np.abs(np.fft.rfft(x[i[:, None] * HOP + np.arange(WIN)] * w, 1024)) ** 2
        full[i] = 10 * np.log10(S.sum(1) + 1e-9); band[i] = 10 * np.log10(S[:, sel].sum(1) + 1e-9)
        c = np.fft.irfft(S * low)[:, :320]; r[i] = (c[:, 40:267] / ww[40:267]).max(1) / (c[:, 0] / ww[0] + 1e-9)
    top = np.percentile(full, 95); lab[full > top - 32] = 1; lab[(full > top - 27) & (r > 0.55)] = 2
    for _ in range(2):   # single stray frames join their neighbours
        one = (lab[1:-1] != lab[:-2]) & (lab[1:-1] != lab[2:]) & (lab[:-2] == lab[2:]); lab[1:-1][one] = lab[:-2][one]
    return lab, band - np.percentile(band, 95)


def runs(lab):
    e = np.flatnonzero(np.diff(lab)) + 1; e = np.r_[0, e, len(lab)]
    return [(lab[a], b - a, a) for a, b in zip(e[:-1], e[1:])]


def spread(v, few=5):
    """middle, width and skew of the logarithm of durations"""
    if len(v) < few: return [np.nan] * 6
    v = np.log(np.asarray(v, float)); q = np.percentile(v, [10, 25, 50, 75, 90]); return [v.mean(), v.std(), *q[[0, 1, 3, 4]] - q[2]]


def features(x): return features2(*frames(x))


def features2(lab, band):
    R = runs(lab); out = []
    dur = {k: np.array([d for l, d, _ in R if l == k]) for k in range(3)}
    pause = dur[0][dur[0] >= 15]; closure = dur[0][dur[0] < 15]
    speech = len(lab) - pause.sum(); sec = speech / 100
    # sounds: voiced, unvoiced, closures, pauses, phrases between pauses
    phr = []; p = 0; nph = 0
    for l, d, _ in R:
        if l == 0 and d >= 15: phr += [p] if p > 20 else []; p = 0
        else: p += d
    for v in (dur[2], dur[1], closure, pause, phr): out += spread(v)
    out += [np.log(len(dur[2]) / sec), np.log((len(dur[1]) + 1) / sec), np.log((len(closure) + 1) / sec), np.log((len(pause) + 1) / sec), dur[2].sum() / speech, closure.sum() / speech, np.log(pause.sum() / len(lab) + 0.02)]
    # syllables: peaks of the smoothed loudness
    e = np.maximum(band, -35); g = np.hanning(13); g /= g.sum(); s = np.convolve(e, g, "same")
    pk = [i for i in range(2, len(s) - 2) if s[i] == s[max(0, i - 5):i + 6].max() and s[i] > -22]; keep = []
    for i in pk:
        if keep and s[i] - s[keep[-1]:i + 1].min() < 1.5: keep[-1] = i if s[i] > s[keep[-1]] else keep[-1]; continue
        keep.append(i)
    gap = np.diff(keep); inp = gap[gap < 60]; out += spread(inp) + [np.log(len(keep) / sec)]
    # how neighbours relate: long after short, or even (pairwise variability)
    pvi = lambda v: np.nanmean(np.abs(np.diff(v)) / (v[1:] + v[:-1])) if len(v) > 5 else np.nan
    vv = dur[2].astype(float); out += [pvi(vv), pvi(inp.astype(float)), np.corrcoef(np.log(inp[1:]), np.log(inp[:-1]))[0, 1] if len(inp) > 9 else np.nan]
    # last voiced sound before a pause against the others, sounds after a pause
    last = [R[i - k][1] for i in range(3, len(R)) if R[i][0] == 0 and R[i][1] >= 15 for k in (1, 2) if R[i - k][0] == 2][:]
    out += [np.log(np.mean(last) / vv.mean()) if len(last) > 3 else np.nan]
    # rhythm of the loudness: share of each modulation frequency
    m = 512; h = np.hanning(m); seg = [e[a:a + m] - e[a:a + m].mean() for a in range(0, len(e) - m, m // 2)] or [np.r_[e - e.mean(), np.zeros(m)][:m]]
    P = np.mean([np.abs(np.fft.rfft(v * h)) ** 2 for v in seg], 0); f = np.fft.rfftfreq(m, 0.01)
    b = [0.3, 0.8, 1.5, 2.2, 3, 3.8, 4.7, 5.7, 7, 8.5, 10.5, 13, 17, 24]; M = np.log([P[(f >= a) & (f < z)].mean() for a, z in zip(b, b[1:])]); out += list(M - M.mean())
    return np.array(out, float)


def feat(folder, conds):
    from concurrent.futures import ThreadPoolExecutor
    for c in conds:
        fs = sorted(glob.glob(f"{folder}/{c}/*.wav")); one = lambda f: features(wav(f))
        with ThreadPoolExecutor(3) as ex: X = np.array(list(ex.map(one, fs)))
        np.savez(f"{folder}/{c}.npz", X=X, name=[os.path.basename(f)[:-4] for f in fs]); print(c, X.shape, "missing", int(np.isnan(X).sum()))


def load(folder, c):
    d = np.load(f"{folder}/{c}.npz"); S = sorted({n.split("_")[0] for n in d["name"]}); X = d["X"].reshape(len(S), K, -1)
    return X


def attack(E, T, lam=0.5):
    """E: speakers x sessions x features the attacker knows, T: the same speakers' unknown sessions. Closest speaker, measured by how much people vary within themselves"""
    mu = np.nanmean(E, (0, 1)); sd = np.nanstd(E, (0, 1)) + 1e-9; E = np.nan_to_num((E - mu) / sd); T = np.nan_to_num((T - mu) / sd)
    m = E.mean(1); D = (E - m[:, None]).reshape(-1, E.shape[2]); W = D.T @ D / (E.shape[0] * (E.shape[1] - 1)); B = np.cov(m.T)
    W = (1 - lam) * W + lam * np.diag(np.diag(W)) + 0.05 * np.eye(len(W))
    v, U = np.linalg.eigh(W); A = U / np.sqrt(v); m = m @ A; t = T.mean(1) @ A
    v, U = np.linalg.eigh(np.cov(m.T)); U = U[:, ::-1][:, :20]; m = m @ U; t = t @ U; g = np.clip(v[::-1][:20] - 1 / E.shape[1], 0.05, None)
    s = -(((t[:, None] - m[None]) ** 2) / (1 + 1 / E.shape[1])).sum(2)
    return s


def rates(s):
    n = len(s); top = np.mean(s.argmax(1) == np.arange(n)); z = (s - s.mean(1, keepdims=True)) / s.std(1, keepdims=True)
    g = np.sort(np.diag(z)); i = np.sort(z[~np.eye(n, dtype=bool)]); th = np.r_[g, i]; fr = np.searchsorted(g, th) / n; fa = 1 - np.searchsorted(i, th) / len(i); k = np.abs(fr - fa).argmin()
    return top, (fr[k] + fa[k]) / 2


def score(folder, conds):
    O = load(folder, "in"); half = list(itertools.combinations(range(K), K // 2))
    print("%-26s | %-22s | %-22s | %-22s" % ("condition", "knows the real voice", "knows the changed one", "changed, one session"))
    for c in conds:
        X = load(folder, c); row = []
        for E, T, one in ((O, X, 0), (X, X, 0), (X, X, 1)):
            r = np.array([rates(attack(E[:, list(h)], T[:, [k] if one else [k for k in range(K) if k not in h]])) for h in half for k in ([k for k in range(K) if k not in h] if one else [0])])
            row.append("%3.0f ± %2.0f %%  EER %4.1f %%" % (100 * r[:, 0].mean(), 100 * r[:, 0].std(), 100 * r[:, 1].mean()))
        print("%-26s | %s" % (c, " | ".join(row)))


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "prep": prep(a[1], a[2])
    if a[0] == "feat": feat(a[1], a[2].split(","))
    if a[0] == "score": score(a[1], a[2].split(",") if len(a) > 2 else sorted(os.path.basename(f)[:-4] for f in glob.glob(a[1] + "/*.npz")))
