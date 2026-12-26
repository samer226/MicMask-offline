#!/usr/bin/env python3
"""Check the UI translations: scan all tr("…") literal keys in the source and compare them with app/src/main/assets/i18n/en.json.

Usage: python3 tools/i18n_check.py [--dump keys.json]
Reports keys missing from en.json (must be 0), extra keys, and entries with inconsistent placeholders; exits with code 1 when there are missing keys or inconsistent placeholders.

Besides tr("…") literals, it also collects the "data-type" Chinese keys that are only passed to tr() at run time:
voice / scene preset names (VoicePreset / cardPresets), effect knob names (FxCtl), TTS mood names (RefFeatureStore.LABELS),
notification channel names (CH_NAME), titles of the module cards (ModCard), notes on the kX plugins (note / SKIP_NOTE / DEFAULTS_NOTE),
why importing a skin failed (SkinError("…")), and the keys listed by hand in DYNAMIC.
Names of the kX plugins' parameters (Chinese literals in kx/KxPlugins.kt) are collected by the rule the UI uses: numbers and $it / ${…} become {0}{1}… in turn (see KxUi.template).
"""
import json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'app/src/main/kotlin')
EN = os.path.join(ROOT, 'app/src/main/assets/i18n/en.json')

LIT = r'"((?:[^"\\\n]|\\.)*)"'
TR = re.compile(r'(?<![\w.])tr\(\s*' + LIT)
DATA = [
    re.compile(r'\bVoicePreset\(\s*' + LIT),
    re.compile(r'\bFxCtl\(\s*' + LIT),
    re.compile(r'\bSpec\(\s*F\.\w+(?:\s*\+\s*\w+)*\s*,\s*' + LIT),               # FxSpec labels
    re.compile(r'\bExpr\(\s*' + LIT),                              # emotion / style / condition names
    re.compile(r'^\s*' + LIT + r'\s+to\s+fx\(', re.M),               # cardPresets
    re.compile(r'\bCH_NAME\s*=\s*' + LIT),
    # help keys ("area:label" or just the label): the part after ':' is the dialog / row title
    re.compile(r'\b(?:ControlHead|HelpIcon|HelpTitle|SectionHead|LabeledSlider|HzSlider|Head)\(\s*"(?:[a-z]+:)?((?:[^"\\\n]|\\.)*)"'),
    re.compile(r'\bhelp\s*=\s*"(?:[a-z]+:)?((?:[^"\\\n]|\\.)*)"'),
    re.compile(r'\b(?:specSection|SpecExpander)\([^"\n]*' + LIT),
    re.compile(r'\bModCard\(\s*' + LIT),                             # titles of the module cards (tr inside ModCard)
    re.compile(r'\boverride val note\s*=\s*' + LIT),                 # notes on the kX plugins (kx/KxPlugins.kt, shown with tr(note))
    re.compile(r'\b(?:SKIP_NOTE|DEFAULTS_NOTE|VARIANT_NOTE)\s*=\s*' + LIT),
    re.compile(r'\bSkinError\(\s*' + LIT),                           # why importing a skin failed (shown with tr(key, *args))
    re.compile(r'\bMkxError\(\s*' + LIT),                            # why importing a preset package failed
]
KX_PLUGINS = os.path.join(SRC, 'com/taocrypt/micmask/kx/KxPlugins.kt')
KX_INTERP = re.compile(r'\$\{[^}]*\}|\$[A-Za-z_]\w*|\d+')


def kx_template(lit):
    n = [0]
    def rep(_m):
        k = n[0]; n[0] += 1
        return '{%d}' % k
    return KX_INTERP.sub(rep, lit)
# files whose Chinese texts are all shown with tr() at run time (JamesDSP import report, room names, icon / colour names, plugin types)
ALL_TEXTS = {'JdspPresetImport.kt', 'JamesDsp.kt', 'SkinIcons.kt', 'SkinPalette.kt', 'KxSearch.kt'}
LABELS = re.compile(r'val LABELS\s*=\s*mapOf\((.*?)\n\s*\)|val [A-Z]+_NAMES\s*=\s*listOf\(([^\n]*)\)', re.S)   # _NAMES: shown with tr(list[i])
DYNAMIC = ['模拟麦克风', '自定义',  # special value of fxPreset; displayed with tr(st.fxPreset)
           # OutFilter.PROFILES, shown with tr(list[i])
           '电话（300–3400 Hz）', '窄带电话（300–3000 Hz）', '最窄（250–2600 Hz）']
for g in json.load(open(os.path.join(ROOT, 'app/src/main/assets/expressions/index.json'), encoding='utf-8')):   # vocal expressions: groups and names
    DYNAMIC += [g['group']] + [i['name'] for i in g['items']]
HAN = re.compile(r'[\u4e00-\u9fff]')


def unescape(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == '\\' and i + 1 < len(s):
            n = s[i + 1]
            if n == 'u':
                out.append(chr(int(s[i + 2:i + 6], 16))); i += 6; continue
            out.append({'n': '\n', 't': '\t', 'r': '\r', 'b': '\b', '"': '"', "'": "'", '\\': '\\', '$': '$'}.get(n, n))
            i += 2; continue
        out.append(c); i += 1
    return ''.join(out)


def collect():
    keys = {}
    for dp, _, fns in os.walk(SRC):
        for fn in fns:
            if not fn.endswith('.kt'):
                continue
            p = os.path.join(dp, fn)
            src = open(p, encoding='utf-8').read()
            rel = os.path.relpath(p, ROOT)
            for m in TR.finditer(src):
                keys.setdefault(unescape(m.group(1)), rel)
            for rx in DATA:
                for m in rx.finditer(src):
                    k = unescape(m.group(1))
                    if HAN.search(k):
                        keys.setdefault(k, rel)
            if fn in ALL_TEXTS:
                for m in re.finditer(LIT, re.sub(r'//[^\n]*|/\*.*?\*/', '', src, flags=re.S)):
                    if HAN.search(m.group(1)):
                        keys.setdefault(unescape(m.group(1)), rel)
            for m in LABELS.finditer(src):
                for v in re.findall(r'to\s+' + LIT, m.group(1)) if m.group(1) else filter(HAN.search, re.findall(LIT, m.group(2))):
                    keys.setdefault(unescape(v), rel)
    if os.path.exists(KX_PLUGINS):
        src = open(KX_PLUGINS, encoding='utf-8').read()
        src = re.sub(r'//[^\n]*', '', src)  # quotes in comments don't count
        src = '\n'.join(l for l in src.split('\n') if 'note' not in l)  # the notes are collected as they are (see DATA)
        for m in re.finditer(LIT, src):
            lit = m.group(1)
            if HAN.search(lit):
                keys.setdefault(kx_template(unescape(lit)), 'app/src/main/kotlin/com/taocrypt/micmask/kx/KxPlugins.kt (kX parameter)')
    for k in DYNAMIC:
        keys.setdefault(k, '(dynamic)')
    return keys


def ph(s):
    return sorted(re.findall(r'\{\d+\}', s)), sorted(re.findall(r'%[-+ 0#]*\d*(?:\.\d+)?[a-zA-Z%]', s))


def main():
    keys = collect()
    if '--dump' in sys.argv:
        out = sys.argv[sys.argv.index('--dump') + 1]
        json.dump(keys, open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    en = json.load(open(EN, encoding='utf-8')) if os.path.exists(EN) else {}
    missing = [k for k in keys if k not in en or not str(en[k]).strip()]
    extra = [k for k in en if k not in keys]
    bad = [k for k in keys if k in en and ph(k) != ph(en[k])]
    print(f'tr keys: {len(keys)}   en.json entries: {len(en)}')
    print(f'missing: {len(missing)}   extra: {len(extra)}   placeholder mismatch: {len(bad)}')
    for k in missing:
        print('  MISSING', json.dumps(k, ensure_ascii=False), '←', keys[k])
    for k in extra:
        print('  EXTRA  ', json.dumps(k, ensure_ascii=False))
    for k in bad:
        print('  PH     ', json.dumps(k, ensure_ascii=False), '→', json.dumps(en[k], ensure_ascii=False))
    sys.exit(1 if missing or bad else 0)


if __name__ == '__main__':
    main()
