#!/usr/bin/env python3
"""Mozilla's Firefox translation models (marian .bin, int8) -> enc.onnx + dec.onnx for ONNX Runtime.

    python convert.py <model.bin> <vocab.spm> <output folder> <from> <to> <version> <source address>

The int8 weights are taken over unchanged, and so are the fixed ranges of the activations ("alphas"): the
graphs calculate what Mozilla's own engine calculates. Only this family of models is supported (transformer
encoder, SSRU decoder, one embedding matrix); anything else stops with a message.
Shape of the result: see README.md. Needs numpy and onnx.
"""
import hashlib
import json
import math
import os
import shutil
import struct
import sys

import numpy as np
from onnx import TensorProto as T, checker, helper as h, numpy_helper

MS = "com.microsoft"
EXPECTED = {
    "type": "transformer", "dec-cell": "ssru", "transformer-decoder-autoreg": "rnn", "tied-embeddings-all": "true",
    "transformer-preprocess": '""', "transformer-postprocess": "dan", "transformer-postprocess-emb": "d",
    "transformer-postprocess-top": '""', "transformer-ffn-activation": "relu", "transformer-ffn-depth": "2",
    "transformer-decoder-dim-ffn": "0", "transformer-decoder-ffn-depth": "0", "layer-normalization": "false",
    "transformer-no-projection": "false", "transformer-train-position-embeddings": "false", "transformer-pool": "false",
    "transformer-tied-layers": "[]", "factors-dim-emb": "0", "input-types": "[]", "output-omit-bias": "false",
    "transformer-rnn-projection": "false", "transformer-no-affine": "false", "transformer-no-bias": "false",
}


def read(path):
    """marian's binary format 1: item headers, names, shapes, padding, data. -> {name: (array, multiplier)}, configuration"""
    b = open(path, "rb").read()
    o = 0

    def take(fmt):
        nonlocal o
        v = struct.unpack_from("<" + fmt, b, o)
        o += struct.calcsize("<" + fmt)
        return v

    version, n = take("2Q")
    assert version == 1 and 0 < n < 5000, "not a marian model file"
    heads = [take("4Q") for _ in range(n)]  # length of the name, type, number of dimensions, length of the data
    names = [take(f"{x[0]}s")[0].rstrip(b"\0").decode() for x in heads]
    shapes = [take(f"{x[2]}i") for x in heads]
    padding = take("Q")[0]
    o += padding
    w, conf = {}, None
    for (_, kind, _, size), name, shape in zip(heads, names, shapes):
        raw, o = b[o:o + size], o + size
        assert len(raw) == size, "the model file is cut off"
        count = math.prod(shape)
        if name == "special:model.yml":
            conf = dict(x.split(": ", 1) for x in raw.rstrip(b"\0").decode().splitlines() if ": " in x)
        elif kind == 0x404:  # float32
            w[name] = np.frombuffer(raw, "<f4", count).reshape(shape), None
        elif name != "Wemb_QuantMultA":  # (never used; the output layer's range is called none_QuantMultA)
            assert kind == 0x4101, f"{name}: unknown type {kind:#x}"  # intgemm8: int8 values, then the multiplier
            a = np.frombuffer(raw, "i1", count)
            # all matrices except the embedding are stored transposed, but with the shape they had before
            a = a.reshape(shape) if name == "Wemb" else a.reshape(shape[::-1]).T
            w[name] = np.ascontiguousarray(a), struct.unpack_from("<f", raw, count)[0]
    assert o == len(b) and conf, "unexpected data at the end of the model file"
    for k, v in EXPECTED.items():
        assert conf.get(k, v) == v, f"this kind of model isn't supported: {k} = {conf[k]}"
    return w, conf


class Graph:
    def __init__(self, w, conf, int8=True):
        self.w, self.int8 = w, int8
        self.dim, self.heads = int(conf["dim-emb"]), int(conf["transformer-heads"])
        self.nodes, self.init, self.n = [], {}, 0

    def const(self, value, dtype=None, name=None):
        a = np.asarray(value, dtype)
        name = name or f"c_{a.dtype}_{'x'.join(map(str, a.shape))}_{hashlib.sha1(a.tobytes()).hexdigest()[:10]}"
        self.init[name] = a
        return name

    def op(self, kind, *inputs, out=None, domain=None, **attrs):
        self.n += 1
        out = out or f"t{self.n}"
        self.nodes.append(h.make_node(kind, list(inputs), [out], domain=domain, **attrs))
        return out

    def f(self, name):  # float parameter
        return self.const(self.w[name][0].reshape(-1), np.float32, name)

    def matmul(self, x, weight, bias=None, alpha=None, name=None, out=None):
        """x * weight + bias, as the original engine does it: x in steps of 1/alpha, limited to 127 steps, times int8 weights"""
        a, mult = self.w[weight]
        if name:  # the output layer uses the embedding the other way round
            a = np.ascontiguousarray(a.T)
        alpha = float(self.w[alpha or weight + "_QuantMultA"][0].reshape(-1)[0])
        extra = [self.f(bias) if isinstance(bias, str) and bias in self.w else bias] if bias else []
        if not self.int8:  # for comparisons only: the same weights without rounding x
            r = self.op("MatMul", x, self.const(a * np.float32(1 / mult), np.float32, (name or weight) + "_f"), out=None if extra else out)
            return self.op("Add", r, extra[0], out=out) if extra else r
        step, zero = self.const(1 / alpha, np.float32), self.const(127, np.uint8)
        q = self.op("QuantizeLinear", x, step, zero)
        return self.op("MatMulIntegerToFloat", q, self.const(a, np.int8, name or weight), step, self.const(1 / mult, np.float32),
                       zero, "", *extra, domain=MS, out=out)

    def norm(self, x, prefix):
        return self.op("LayerNormalization", x, self.f(prefix + "_ln_scale"), self.f(prefix + "_ln_bias"), axis=-1, epsilon=1e-6)

    def split(self, x, perm):  # [1,N,D] -> [heads,N,D/heads], or [heads,D/heads,N] for the keys
        x = self.op("Reshape", x, self.const([-1, self.heads, self.dim // self.heads], np.int64))
        return self.op("Transpose", x, perm=perm)

    def keys_values(self, x, p, out=("", "")):
        k = self.split(self.matmul(x, p + "_Wk", p + "_bk"), [1, 2, 0])
        v = self.split(self.matmul(x, p + "_Wv", p + "_bv"), [1, 0, 2])
        return [self.op("Identity", t, out=o) if o else t for t, o in zip((k, v), out)]

    def attention(self, x, k, v, p):
        q = self.split(self.matmul(x, p + "_Wq", p + "_bq"), [1, 0, 2])
        z = self.op("Mul", self.op("MatMul", q, k), self.const(1 / math.sqrt(self.dim // self.heads), np.float32))
        z = self.op("MatMul", self.op("Softmax", z, axis=-1), v)
        z = self.op("Reshape", self.op("Transpose", z, perm=[1, 0, 2]), self.const([1, -1, self.dim], np.int64))
        return self.norm(self.op("Add", self.matmul(z, p + "_Wo", p + "_bo"), x), p + "_Wo")

    def ffn(self, x, p):
        y = self.op("Relu", self.matmul(x, p + "_W1", p + "_b1"))
        return self.norm(self.op("Add", self.matmul(y, p + "_W2", p + "_b2"), x), p + "_ffn")

    def place(self, x, pos):  # adds the sine and cosine of the position; pos: float [N,1]
        half = self.dim // 2
        a = self.op("Mul", pos, self.const(np.exp(np.arange(half) * -(math.log(10000.0) / (half - 1))), np.float32))
        return self.op("Add", x, self.op("Concat", self.op("Sin", a), self.op("Cos", a), axis=-1))

    def save(self, path, inputs, outputs):
        g = h.make_graph(self.nodes, "g", inputs, outputs, [numpy_helper.from_array(a, n) for n, a in self.init.items()])
        m = h.make_model(g, producer_name="micmask-translate", opset_imports=[h.make_opsetid("", 17), h.make_opsetid(MS, 1)], ir_version=8)
        checker.check_model(m)
        with open(path, "wb") as f:
            f.write(m.SerializeToString(deterministic=True))


def convert(w, conf, folder, int8=True):
    dim, heads, depth = int(conf["dim-emb"]), int(conf["transformer-heads"]), int(conf["dec-depth"])
    emb, mult = w["Wemb"]
    vocab, scale = emb.shape[0], np.float32(math.sqrt(dim) / mult)
    kv = [(f"k{i}", f"v{i}") for i in range(1, depth + 1)]
    kv_info = [h.make_tensor_value_info(n, T.FLOAT, [heads, dim // heads, "S"] if n[0] == "k" else [heads, "S", dim // heads]) for p in kv for n in p]
    val = h.make_tensor_value_info

    g = Graph(w, conf, int8)
    x = g.op("Mul", g.op("Cast", g.op("Gather", g.const(emb, np.int8, "Wemb"), "ids"), to=T.FLOAT), g.const(scale))
    length = g.op("Gather", g.op("Shape", "ids"), g.const(1, np.int64))
    pos = g.op("Cast", g.op("Range", g.const(0, np.int64), length, g.const(1, np.int64)), to=T.FLOAT)
    x = g.place(x, g.op("Unsqueeze", pos, g.const([1], np.int64)))
    for i in range(1, int(conf["enc-depth"]) + 1):
        p = f"encoder_l{i}"
        x = g.ffn(g.attention(x, *g.keys_values(x, p + "_self"), p + "_self"), p + "_ffn")
    for i, names in enumerate(kv, 1):  # needed at every step, always the same: so calculated once, here
        g.keys_values(x, f"decoder_l{i}_context", names)
    g.save(os.path.join(folder, "enc.onnx"), [val("ids", T.INT64, [1, "S"])], kv_info)

    g = Graph(w, conf, int8)
    table = g.const(np.ascontiguousarray(emb.T), np.int8, "Wemb_t")
    x = g.op("Transpose", g.op("Gather", table, "prev", axis=1), perm=[1, 2, 0])  # [dim,1,1] -> [1,1,dim]
    first = g.op("Cast", g.op("GreaterOrEqual", "prev", g.const(0, np.int64)), to=T.FLOAT)
    x = g.op("Mul", g.op("Mul", g.op("Cast", x, to=T.FLOAT), g.const(scale)), first)
    x = g.place(x, g.op("Cast", "pos", to=T.FLOAT))
    states = []
    for i, names in enumerate(kv, 1):
        p = f"decoder_l{i}_rnn"
        old = g.op("Gather", "s", g.const([i - 1], np.int64), axis=0)
        gate = g.op("Sigmoid", g.matmul(x, p + "_Wf", p + "_bf"))
        new = g.op("Add", g.op("Mul", gate, old), g.op("Mul", g.op("Sub", g.const(1, np.float32), gate), g.matmul(x, p + "_W")))
        states.append(new)
        x = g.norm(g.op("Add", g.op("Relu", new), x), p + "_ffn")
        x = g.ffn(g.attention(x, *names, f"decoder_l{i}_context"), f"decoder_l{i}_ffn")
    g.op("Concat", *states, axis=0, out="s2")
    bias = w["decoder_ff_logit_out_b"][0].reshape(-1).copy()
    bias[1] = -1e9  # the original engine never chooses "unknown" (id 1) either
    x = g.op("Reshape", x, g.const([1, dim], np.int64))
    g.matmul(x, "Wemb", g.const(bias, np.float32, "out_b"), "none_QuantMultA", "Wemb_t", out="logits")
    g.save(os.path.join(folder, "dec.onnx"),
           [val("prev", T.INT64, [1, 1]), val("pos", T.INT64, [1]), val("s", T.FLOAT, [depth, 1, dim])] + kv_info,
           [val("logits", T.FLOAT, [1, vocab]), val("s2", T.FLOAT, [depth, 1, dim])])


def main():
    model, spm, folder, src, dst, version, source = sys.argv[1:]
    os.makedirs(folder, exist_ok=True)
    convert(*read(model), folder)
    shutil.copyfile(spm, os.path.join(folder, "vocab.spm"))
    sums = {n: hashlib.sha256(open(os.path.join(folder, n), "rb").read()).hexdigest() for n in ("enc.onnx", "dec.onnx", "vocab.spm")}
    with open(os.path.join(folder, "info.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump({"from": src, "to": dst, "version": version, "source": source, "sha256": sums}, f, indent=1)
        f.write("\n")


if __name__ == "__main__":
    main()
