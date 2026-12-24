#!/usr/bin/env python3
"""Build the starter file: one zip with what both kinds of AI voices need, so that a phone needs one download instead of fifteen.

Usage: python3 tools/starter_pack.py <folder for the downloads and the zip>
The addresses come from model-links.md and every model is checked against its SHA-256; finished downloads in the folder are used again.
The app imports the zip as it is ("Import model"); it skips the texts in licenses/.
Left out: the speaker encoder (369 MB, only needed while making a voice, CC BY-SA 3.0).
"""
import hashlib
import http.client
import os
import re
import shutil
import sys
import time
import urllib.error
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
KT = 'app/src/main/kotlin/com/taocrypt/micmask/'
NAME = 'MicMask-starter-1.zip'   # AboutLinks.STARTER

KIARINA = 'https://huggingface.co/kiarina/MeanVC2-ONNX/raw/main/'
RMVPE = 'https://huggingface.co/NewComer00/rmvpe-quant/raw/main/'
# MIT and Apache ask for their texts to travel with the files
TEXTS = {
    'MeanVC2-NOTICE.txt': KIARINA + 'NOTICE',
    'MeanVC2-Apache-2.0.txt': KIARINA + 'licenses/Apache-2.0.txt',
    'MeanVC2-Vocos-MIT.txt': KIARINA + 'licenses/MIT-Vocos.txt',
    'RMVPE-MIT.txt': RMVPE + 'LICENSE',
    'RMVPE-NOTICE.md': RMVPE + 'NOTICE.md',
    'FCPE-MIT.txt': 'https://raw.githubusercontent.com/CNChTu/FCPE/main/LICENSE',
    'HuBERT-RVC-MIT.txt': 'https://huggingface.co/lj1995/VoiceConversionWebUI/raw/main/'
                          '%E4%BD%BF%E7%94%A8%E9%9C%80%E9%81%B5%E5%AE%88%E7%9A%84%E5%8D%8F%E8%AE%AE-LICENSE.txt',
}
README = """MicMask starter file

Do not unpack it. In MicMask: Voice > AI Voice > Import model, then pick this zip.

What is in it, and where it comes from (nothing was changed):
{}
The licence texts are in the folder licenses. HuBERT: hubert_base of the RVC project (MIT), converted by the author of MicMask.
FCPE: CNChTu/FCPE (MIT), converted by the author of MicMask. RMVPE: MIT. The other five are the real-time kit of MeanVC2 (Apache 2.0),
converted by kiarina.
"""


def read(path):
    with open(os.path.join(ROOT, path), encoding='utf-8') as f:
        return f.read()


def sha256(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        while b := f.read(1 << 20):
            h.update(b)
    return h.hexdigest()


def fetch(url, dst, sha=None):
    if os.path.exists(dst) and (sha is None or sha256(dst) == sha):
        return dst
    print('downloading', os.path.basename(dst), flush=True)
    part, total = dst + '.part', None
    for _ in range(20):   # a connection that breaks off goes on where it stopped
        have = os.path.getsize(part) if os.path.exists(part) else 0
        if have == total:
            break
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={'Range': f'bytes={have}-'}), timeout=60) as r:
                have = have if r.status == 206 else 0
                size = r.headers['Content-Length']
                with open(part, 'ab' if have else 'wb') as f:
                    shutil.copyfileobj(r, f, 1 << 16)
                total = have + int(size) if size else os.path.getsize(part)
        except (urllib.error.URLError, http.client.HTTPException, TimeoutError, ConnectionError) as e:
            print('  again:', e, flush=True)
            time.sleep(3)
    ok = os.path.exists(part) and os.path.getsize(part) == total and (sha is None or sha256(part) == sha)
    if not ok:
        if os.path.exists(part):
            os.remove(part)
        sys.exit(f'{url}: incomplete or wrong checksum, nothing was built')
    os.replace(part, dst)
    return dst


def main():
    if len(sys.argv) != 2:
        print(__doc__); sys.exit(2)
    out = sys.argv[1]
    links = [l for l in read('app/src/main/assets/model-links.md').splitlines() if l.startswith('https://')]
    # the five files of the real-time kit: their path has no folder
    sums = dict(re.findall(r'Spec\("([\w.]+)", "[\w.]+", [\d_]+L, "([0-9a-f]{64})", false\)', read(KT + 'Mv2Import.kt')))
    assert len(sums) == 5, sums
    sums['fcpe_q8.onnx'] = re.search(r'sha256 ([0-9a-f]{64})', read(KT + 'FcpeStore.kt'))[1]
    sums['rmvpe-int8-qdq-bypass.onnx'] = 'e7a08e214f35408862be97a8dbf7489fa50fe125f7b3f2049715b4b39f829bb7'   # as Hugging Face states it
    os.makedirs(os.path.join(out, 'licenses'), exist_ok=True)

    hubert, origin = os.path.join(out, 'hubert_dyn8.onnx'), []
    pieces = sorted((l for l in links if 'base__hubert_dyn8.onnx.p' in l), key=lambda l: l[-3:])
    if not os.path.exists(hubert):
        parts = [fetch(l, os.path.join(out, l.split('?name=')[1]), re.search(r'/lfs/([0-9a-f]{64})', l)[1]) for l in pieces]
        with open(hubert + '.part', 'wb') as f:
            for p in parts:
                with open(p, 'rb') as i:
                    shutil.copyfileobj(i, f, 1 << 20)
        os.replace(hubert + '.part', hubert)
        for p in parts:
            os.remove(p)
    files = [hubert]
    origin.append(('hubert_dyn8.onnx', 'https://cnb.build/taocrypt/MicMask (%d pieces, joined)' % len(pieces)))
    for name, sha in sums.items():
        url = next(l for l in links if l.endswith('/' + name))
        files.append(fetch(url, os.path.join(out, name), sha))
        origin.append((name, url))
    texts = [fetch(url, os.path.join(out, 'licenses', name)) for name, url in TEXTS.items()]

    dst = os.path.join(out, NAME)
    with zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr('README.txt', README.format(''.join(f'  {n}  {sha256(f)}\n    {u}\n' for (n, u), f in zip(origin, files))))
        for f in files:
            z.write(f, os.path.basename(f))
        for f in texts:
            z.write(f, 'licenses/' + os.path.basename(f))
    print(f'{dst}: {os.path.getsize(dst)} bytes, sha256 {sha256(dst)}')


if __name__ == '__main__':
    main()
