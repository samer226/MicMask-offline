"""Turn the output of `run.sh presets` into the app's data and the docs' tables.

usage: python tools/anoneval/presets_fill.py <presets output.txt>
  - writes VoicePresets.SHIELDS in app/src/main/kotlin/com/taocrypt/micmask/inject/VoicePresets.kt
  - prints a Markdown table of every row (for tools/anoneval/README.md) with the English names from en.json
"""
import io
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ROW = re.compile(r"^(\d+)\s+(\S+)\s+(light|medium|strong)\s+(\d+)\s+(\d+)\s+(\d+)\s+(\d+)\s*$")


def main(path):
    rows = {}
    for line in io.open(path, encoding="utf-8"):
        m = ROW.match(line.rstrip())
        if m:
            i, name, lv, top1, undo, sh, wer = m.groups()
            rows.setdefault((int(i), name), {})[lv] = (int(top1), int(undo), int(sh), int(wer))
    done = {k: v for k, v in rows.items() if len(v) == 3}
    en = json.load(io.open(os.path.join(ROOT, "app/src/main/assets/i18n/en.json"), encoding="utf-8"))

    # VoicePresets.SHIELDS
    kt = os.path.join(ROOT, "app/src/main/kotlin/com/taocrypt/micmask/inject/VoicePresets.kt")
    src = io.open(kt, encoding="utf-8").read()
    body = "".join('        "%s" to intArrayOf(%s),\n' % (n, ", ".join(str(v[lv][2]) for lv in ("light", "medium", "strong")))
                   for (i, n), v in sorted(done.items()))
    new, k = re.subn(r"val SHIELDS: Map<String, IntArray> = mapOf\([^)]*\)",
                     "val SHIELDS: Map<String, IntArray> = mapOf(\n" + body + "    )", src, flags=re.S)
    assert k == 1, "SHIELDS map not found"
    io.open(kt, "w", encoding="utf-8", newline="").write(new)
    print("SHIELDS: %d profiles written (%d rows incomplete)" % (len(done), len(rows) - len(done)), file=sys.stderr)

    sh = lambda n: "○" if n == 0 else "🛡" * n
    print("| profile | Light: plain / undo | Medium: plain / undo | Strong: plain / undo | shields L / M / S | words misheard L / M / S |")
    print("|---|---|---|---|---|---|")
    for (i, n), v in sorted(done.items()):
        L, M, S = v["light"], v["medium"], v["strong"]
        print("| %s | %d / %d %% | %d / %d %% | %d / %d %% | %s / %s / %s | %d / %d / %d %% |" % (
            en.get(n, n), L[0], L[1], M[0], M[1], S[0], S[1], sh(L[2]), sh(M[2]), sh(S[2]), L[3], M[3], S[3]))


if __name__ == "__main__":
    main(sys.argv[1])
