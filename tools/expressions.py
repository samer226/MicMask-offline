"""Makes the vocal expressions in app/src/main/assets/expressions/ (Sounds → Expressions) from the recordings listed in tools/expressions.json, on the PC.

    python tools/expressions.py <folder for the downloads>

Needs numpy, soundfile and soxr. The list has groups of expressions; each has its loudness compared with ordinary speech (db), "noise" if no AI voice can do it (no voice in it, a scream), "word" if it is spoken,
and for women (f) and men (m) its recordings: [source, first second, last second], for a whisper with noise behind it the lowest frequency to keep, and last a speed that turns a man's voice into a woman's (1.17) or the other way round (0.84) where nobody recorded one. "Vocal expressions" in NOTICE.md says where they come from and under which licence.
Names are Chinese keys like all texts in the app: a new one needs a line in the files of app/src/main/assets/i18n/.
"""
import json, pathlib, shutil, sys, urllib.request, zlib

HF, SR, SPEECH = "https://huggingface.co/datasets/", 48000, 0.05   # SPEECH as in Said.kt


def get(url, part=None):
    head = {"User-Agent": "python"} | ({"Range": f"bytes={part[0]}-{part[0] + part[1] - 1}"} if part else {})
    return urllib.request.urlopen(urllib.request.Request(url, headers=head), timeout=60)


def download(sources, table, to):
    """Every source once. The address follows from its name"""
    file = lambda s: to / s.replace("/", "_")
    todo = sorted({s for s in sources if not file(s).exists()})
    for s in todo:
        kind, name = s.split("/", 1)
        if kind == "imitation":   # one file out of a 3 GB archive
            at, size = table["imitation"][name]; file(s).write_bytes(zlib.decompress(get("https://zenodo.org/api/records/1340763/files/VocalImitationSet_v1.1.3.zip/content", (at, size)).read(), -15)); continue
        if kind == "freesound":   # the address of a sound in the collection is only valid for a while
            split, row = table["freesound"][name]
            with get(f"https://datasets-server.huggingface.co/rows?dataset=benjamin-paine%2Ffreesound-laion-640k&config=default&split={split}&offset={row}&length=1") as r: r = get(json.load(r)["rows"][0]["row"]["audio"][0]["src"])
        elif kind == "acted": shard, at, size = table["acted"][name]; r = get(f"{HF}laion/synthetic-vocal-bursts-voice-acting/resolve/main/data/shard-{shard:04d}.tar", (at, size))
        else: r = get({"laion": f"{HF}laion/vocal-burst-db/resolve/main/audio/{name}.mp3", "fsd50k": f"{HF}Fhrozen/FSD50k/resolve/main/clips/{name}.wav",
                       "emogator": f"https://raw.githubusercontent.com/fredbuhl/EmoGator/main/data/mp3/{name}.mp3"}[kind])
        with r: file(s).write_bytes(r.read())
    return file


def cut(path, db, start, end, low=70, speed=1):
    import numpy as np, soundfile, soxr
    x, sr = soundfile.read(path, dtype="float32", always_2d=True); x = soxr.resample(x.mean(1), sr * speed, SR)
    n = 1 << (len(x) + SR // 10).bit_length(); w = np.fft.rfftfreq(n, 1 / SR) / low; x = np.fft.irfft(np.fft.rfft(x, n) * (w ** 4 / (1 + w ** 4)), n)[:len(x)]   # no rumble
    x = x[int(start / speed * SR):int(end / speed * SR)].copy()
    a, b = SR // 125, min(SR // 16, len(x) // 3); x[:a] *= np.linspace(0, 1, a); x[-b:] *= np.linspace(1, 0, b) ** 1.5
    p = (x[:len(x) // 480 * 480].reshape(-1, 480) ** 2).mean(1); rms = np.sqrt(p[p > p.max() / 1000].mean())
    return x * min(SPEECH * 10 ** (db / 20) / rms, 0.5 / np.abs(x).max())   # room for people who talk louder: Said.match


def main(folder):
    import soundfile
    here = pathlib.Path(__file__).parent; table = json.loads((here / "expressions.json").read_text(encoding="utf-8")); to = pathlib.Path(folder); to.mkdir(exist_ok=True)
    items = [i for g in table["groups"] for i in g["items"]]; file = download([s for i in items for v in "fm" for s, *_ in i[v]], table, to)
    out = here.parent / "app/src/main/assets/expressions"; shutil.rmtree(out, ignore_errors=True)
    for v in "fm": (out / v).mkdir(parents=True)
    lines, n = [], 0
    for g in table["groups"]:
        rows = []
        for i in g["items"]:
            n += 1
            for v in "fm":
                for k, (s, *part) in enumerate(i[v], 1): soundfile.write(out / v / f"{n:03d}-{k}.ogg", cut(file(s), i["db"], *part), SR, format="OGG", subtype="VORBIS")
            rows.append(json.dumps({"file": f"{n:03d}", "name": i["name"], "f": len(i["f"]), "m": len(i["m"])} | {k: True for k in ("noise", "word") if i.get(k)}, ensure_ascii=False))
        lines.append(' {"group": ' + json.dumps(g["group"], ensure_ascii=False) + ', "items": [\n  ' + ",\n  ".join(rows) + "\n ]}")
    (out / "index.json").write_text("[\n" + ",\n".join(lines) + "\n]\n", encoding="utf-8", newline="\n")
    all_ = list(out.rglob("*.ogg")); print(f"{n} expressions, {len(all_)} recordings, {sum(f.stat().st_size for f in all_) / 1e6:.1f} MB")


if __name__ == "__main__":
    main(sys.argv[1])
