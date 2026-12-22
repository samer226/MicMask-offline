#!/usr/bin/env python3
"""qnntest-9: ONNX (fixed shapes, fp32) → TFLite fp32 for LiteRT CompiledModel (CPU / MediaTek NPU); compares the SNR with ORT CPU on the host.

  python onnx2tflite.py <model.onnx> <output folder> [--keep-nchw input names…] [--rename new input names,… new output names,…]

- Converter: the flatbuffer_direct backend of onnx2tf 2.6.9 (no TensorFlow needed); -nuo leaves out onnxsim.
- The vocoder (dec_rw / dec_rw_notail) takes NCW: --keep-nchw keeps the input shapes as in the ONNX file (the qnntest app writes
  the .onnx.inputs straight into the LiteRT input buffers, in the same order and shape). The ONNX inputs have names like /Mul_3_output_0; rename them to z,har with --rename first (changes only the copy used for converting).
- onnx2tf adds operator names to the input ONNX and writes them back into the file, so a copy is always converted.
- Check: runs the same inputs (<model>.onnx.inputs) through ORT CPU and the LiteRT interpreter (ai-edge-litert, CPU/XNNPACK) and reports the SNR, the largest absolute error,
  names and shapes of the tflite inputs and outputs, and an operator count (for the operators the MediaTek compiler plugin supports, see LiteRT litert/vendors/mediatek/compiler/MediaTek_Neuro_Compiler.md).
- Output: <output folder>/<name>.tflite, <name>.tflite.json (report of the check). Files made from voice models do not go into the repository.
"""
import argparse, collections, json, os, shutil, subprocess, sys, tempfile
import numpy as np, onnx, onnxruntime as ort


def rename(src, dst, ins, outs):
    m = onnx.load(src); g = m.graph; ren = {}
    for v, n in zip(g.input, ins): ren[v.name] = n
    for v, n in zip(g.output, outs): ren[v.name] = n
    for n in g.node:
        for k, x in enumerate(n.input):
            if x in ren: n.input[k] = ren[x]
        for k, x in enumerate(n.output):
            if x in ren: n.output[k] = ren[x]
    for v in list(g.input) + list(g.output): v.name = ren.get(v.name, v.name)
    onnx.save(m, dst)


def verify(onnx_path, tfl_path):
    from ai_edge_litert.interpreter import Interpreter
    s = ort.InferenceSession(onnx_path, providers=['CPUExecutionProvider'])
    raw = open(onnx_path + '.inputs', 'rb').read(); off = 0; vals = []
    for i in s.get_inputs():
        n = int(np.prod(i.shape)) * 4
        vals.append(np.frombuffer(raw[off:off + n], np.float32).reshape(i.shape)); off += n
    refs = s.run(None, {i.name: v for i, v in zip(s.get_inputs(), vals)})
    it = Interpreter(model_path=tfl_path, num_threads=4); it.allocate_tensors()
    ind, outd = it.get_input_details(), it.get_output_details()
    rep = dict(tfl_inputs=[[d['name'], d['shape'].tolist()] for d in ind], tfl_outputs=[[d['name'], d['shape'].tolist()] for d in outd])
    for d, v in zip(ind, vals):
        if tuple(d['shape']) != v.shape: raise SystemExit(f'input shapes differ: {d["name"]} {d["shape"]} vs {v.shape}')
        it.set_tensor(d['index'], v)
    it.invoke()
    ref = refs[0]
    ys = [it.get_tensor(d['index']) for d in outd]
    y = next((t for t in ys if t.shape == ref.shape), None)  # the qnntest app also picks the output by its number of elements
    if y is None: raise SystemExit(f'no tflite output has the shape of the first ONNX output, {ref.shape}')
    e = float(((ref - y) ** 2).sum()); p = float((ref ** 2).sum())
    rep['snr_db_vs_ort_cpu'] = round(10 * np.log10(p / max(e, 1e-30)), 1); rep['max_abs'] = float(np.abs(ref - y).max())
    rep['ops'] = dict(collections.Counter(o['op_name'] for o in it._get_ops_details() if o['op_name'] != 'DELEGATE').most_common())
    return rep


def main():
    ap = argparse.ArgumentParser(); ap.add_argument('model'); ap.add_argument('out')
    ap.add_argument('--keep-nchw', nargs='*', default=[]); ap.add_argument('--rename', nargs=2, metavar=('INS', 'OUTS'))
    A = ap.parse_args()
    name = os.path.basename(A.model)[:-5]; os.makedirs(A.out, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        work = os.path.join(td, name + '.onnx')
        if A.rename: rename(A.model, work, A.rename[0].split(','), A.rename[1].split(','))
        else: shutil.copy(A.model, work)
        cmd = ['onnx2tf', '-i', work, '-o', os.path.join(td, 'o'), '-nuo']
        if A.keep_nchw: cmd += ['-k'] + A.keep_nchw
        print(' '.join(cmd)); subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL)
        dst = os.path.join(A.out, name + '.tflite')
        shutil.copy(os.path.join(td, 'o', name + '_float32.tflite'), dst)
    rep = dict(model=os.path.basename(A.model), tflite=os.path.basename(dst), tflite_bytes=os.path.getsize(dst), converter='onnx2tf 2.6.9 flatbuffer_direct')
    rep.update(verify(A.model, dst))
    json.dump(rep, open(dst + '.json', 'w'), ensure_ascii=False, indent=1)
    print(json.dumps({k: v for k, v in rep.items() if k != 'ops'}, ensure_ascii=False)); print('ops', rep['ops'])


if __name__ == '__main__':
    main()
