#!/usr/bin/env python3
"""python pack.py <folder with fren, enfr, aren, enar> <MicMask-translation-1.zip> : the file that users import into Speech mode. Same input, same bytes."""
import hashlib, json, os, sys, zipfile

src, out = sys.argv[1:]
here = os.path.dirname(os.path.abspath(__file__))
README = """Translation models for MicMask Offline (Speech mode, "Translate into"): English, French, Arabic.
Import this file as it is, don't unpack it.

They are the translation models of Mozilla Firefox, converted to ONNX by MicMask; the weights are unchanged.
Licence: Mozilla Public License 2.0 (LICENSE-MPL-2.0.txt). Sources: see "source" in each info.json.
The conversion tool is in the folder tools/translate of https://github.com/samer226/MicMask-offline
"""
with zipfile.ZipFile(out + ".part", "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    def put(name, data):
        i = zipfile.ZipInfo(name, (2026, 12, 28, 0, 0, 0)); i.compress_type = zipfile.ZIP_DEFLATED; i.external_attr = 0o644 << 16; z.writestr(i, data)
    put("README.txt", README.encode())
    put("LICENSE-MPL-2.0.txt", open(f"{here}/../../notices/MPL-2.0.txt", "rb").read())
    for d in ("fren", "enfr", "aren", "enar"):
        info = open(f"{src}/{d}/info.json", "rb").read()
        for name, want in json.loads(info)["sha256"].items():
            data = open(f"{src}/{d}/{name}", "rb").read()
            assert hashlib.sha256(data).hexdigest() == want, f"{d}/{name} doesn't match info.json"
            put(f"{d}/{name}", data)
        put(f"{d}/info.json", info)
os.replace(out + ".part", out)
print(out, os.path.getsize(out), hashlib.sha256(open(out, "rb").read()).hexdigest())
