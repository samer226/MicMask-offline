"""Vendor sherpa-onnx (Apache-2.0) from its release AAR into the app, without clashing with the app's own onnxruntime.

The AAR's libsherpa-onnx-jni.so needs libonnxruntime.so 1.28.2 (versioned symbols VERS_1.28.2 + the NNAPI EP), which the
app's onnxruntime-android-qnn 1.29 does not provide. So sherpa keeps its own runtime under another file name:
libonnxruntime.so -> libsherpa_ortx.so (same length), patched in place inside .dynstr only (DT_NEEDED / DT_SONAME / verneed),
so the two runtimes load side by side; symbol versions keep each caller bound to its own copy.

usage: python tools/sherpa_vendor.py path/to/sherpa-onnx-X.Y.Z.aar
"""
import os
import struct
import sys
import zipfile

OLD, NEW = b"libonnxruntime.so\0", b"libsherpa_ortx.so\0"
assert len(OLD) == len(NEW)
ABI = "arm64-v8a"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def patch_dynstr(data: bytes) -> bytes:
    """Replace OLD with NEW inside the ELF64 .dynstr section only; exactly one occurrence expected."""
    assert data[:5] == b"\x7fELF\x02", "not ELF64"
    shoff, = struct.unpack_from("<Q", data, 0x28)
    shentsize, shnum, shstrndx = struct.unpack_from("<HHH", data, 0x3A)
    def sec(i):
        name, _type, _flags, _addr, off, size = struct.unpack_from("<IIQQQQ", data, shoff + i * shentsize)
        return name, off, size
    _, stroff, _ = sec(shstrndx)
    for i in range(shnum):
        name, off, size = sec(i)
        if data[stroff + name:stroff + name + 8] == b".dynstr\0":
            body = data[off:off + size]
            # the string must start at a string boundary (preceded by NUL) so no longer name is touched
            hits = [j for j in range(len(body)) if body.startswith(OLD, j) and (j == 0 or body[j - 1] == 0)]
            assert len(hits) == 1, f"expected one {OLD!r} in .dynstr, found {len(hits)}"
            j = off + hits[0]
            return data[:j] + NEW + data[j + len(NEW):]
    raise AssertionError("no .dynstr")


def main(aar: str) -> None:
    jni_dir = os.path.join(ROOT, "app", "src", "main", "jniLibs", ABI)
    libs = os.path.join(ROOT, "app", "libs")
    os.makedirs(jni_dir, exist_ok=True)
    os.makedirs(libs, exist_ok=True)
    ver = os.path.basename(aar).removeprefix("sherpa-onnx-").removesuffix(".aar")
    with zipfile.ZipFile(aar) as z:
        with open(os.path.join(libs, f"sherpa-onnx-{ver}-classes.jar"), "wb") as f:
            f.write(z.read("classes.jar"))
        for src, dst in ((f"jni/{ABI}/libsherpa-onnx-jni.so", "libsherpa-onnx-jni.so"),
                         (f"jni/{ABI}/libonnxruntime.so", NEW[:-1].decode())):
            with open(os.path.join(jni_dir, dst), "wb") as f:
                f.write(patch_dynstr(z.read(src)))
    print("vendored sherpa-onnx", ver, "->", jni_dir)


if __name__ == "__main__":
    main(sys.argv[1])
