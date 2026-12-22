#!/usr/bin/env python3
# qnntest-9: rebuilds calib_synth.npy (for dec_rewrite.py --calib; the original file from qnntest-4 no longer exists). The hubert features come from a real voice, jfk.wav (hubert_dyn8), f0 is a synthetic contour.
#   python make_calib.py <jfk.wav> <hubert_dyn8.onnx> <calib_synth.npy>
import numpy as np, wave, onnxruntime as ort, sys
src, hub, out = sys.argv[1:4]
w = wave.open(src); x = (np.frombuffer(w.readframes(w.getnframes()), np.int16) / 32768).astype(np.float32)
s = ort.InferenceSession(hub)
feeds = []
for k, i in enumerate(range(8000, len(x) - 16320, 32000)):
    f = s.run(None, {'source': x[i:i + 16320][None]})[0]          # [1, ~51, 768]
    ph = np.repeat(f, 2, axis=1)[:, :100].astype(np.float32)
    t = np.arange(100) / 100.0
    f0 = (180 + 40 * np.sin(2 * np.pi * (0.7 + 0.2 * k) * t + k)).astype(np.float32)[None]
    mel = 1127 * np.log(1 + f0 / 700); mn, mx = 1127 * np.log(1 + 50 / 700), 1127 * np.log(1 + 1100 / 700)
    coarse = np.clip(np.rint((mel - mn) * 254 / (mx - mn) + 1), 1, 255).astype(np.int64)
    feeds.append({'phone': ph, 'pitch': coarse, 'pitchf': f0})
np.save(out, np.array(feeds, dtype=object), allow_pickle=True); print(len(feeds), feeds[0]['phone'].shape)
