#!/usr/bin/env python3
"""French and Arabic for the explanations behind the "?" buttons, and the links inside the translated manual.

Usage: python tools/translations.py [texts.json …]     (after changing a help text, a heading or a translated page)

Help: the English texts are read from ui2/HelpText.kt. Their translations come from assets/i18n/help.fr.json and help.ar.json as they are now, then from the files given:
{"English text": {"fr": "…", "ar": "…"}}. Both files are written again with exactly the texts the app has; a text without a translation is listed and the exit code is 1.
Pages (docs/manual, assets/voice-guide, assets/model-links): the headings must be the same in number and level as the English ones, because a link to an English heading
is turned into one to the translated heading at the same place. Links without a target are listed, exit code 1.
Running it twice changes nothing.
"""
import json, os, re, sys, unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, 'app/src/main/assets')
HELP = os.path.join(ROOT, 'app/src/main/kotlin/com/taocrypt/micmask/ui2/HelpText.kt')
PAGES = {'docs/manual': 'docs/manual.en.md', 'app/src/main/assets/voice-guide': 'app/src/main/assets/voice-guide.md', 'app/src/main/assets/model-links': 'app/src/main/assets/model-links.md'}
LIT = r'"((?:[^"\\\n]|\\.)*)"'
ENTRY = re.compile(LIT + r'\s*to\s*(?:Help\(\s*' + LIT + r'(?:\s*,\s*' + LIT + r')?(?:\s*,\s*' + LIT + r')?\s*,?\s*\)|' + LIT + ')')
FIXED = re.compile(r'(```.*?```|`[^`\n]*`|\]\([^)\n]*\)|<[^>\n]*>)', re.S)   # code and addresses stay as they are
LRM = '\u200e'


def read(p):
    return open(os.path.join(ROOT, p), encoding='utf-8').read().replace('\r\n', '\n')


def write(p, s):
    open(os.path.join(ROOT, p), 'w', encoding='utf-8', newline='\n').write(s)


def free(t, f):
    """f on the text between code and addresses"""
    return ''.join(x if i % 2 else f(x) for i, x in enumerate(FIXED.split(t)))


def french(t):
    """: ; ? ! % and » never start a line"""
    return free(t, lambda x: re.sub(r'(?<=\S) (?=[:;?!%»](?!-))', '\u00a0', x).replace('« ', '«\u00a0'))


def arabic(t):
    """Right to left: an arrow points left (except between Latin words), a sign stays in front of its number and a dot in front of its file type"""
    seen = FIXED.sub(lambda m: ' ' * len(m[0]), t)
    latin = lambda part: next((c < '\u0590' for c in part if c.isalpha()), False)
    out = list(t)
    for m in re.finditer('[→←]', seen):
        i = m.start()
        a = max(seen.rfind('\n', 0, i), seen.rfind('|', 0, i)) + 1
        b = min(x if x >= 0 else len(seen) for x in (seen.find('\n', i), seen.find('|', i)))
        out[i] = '→' if latin(reversed(seen[a:i])) and latin(seen[i:b]) else '←'
    mark = lambda x: re.sub(r'(?<![\w.,/\u200e])(?=[+−±-]\d|\.[a-z][a-z0-9]{1,7}\b)|(?<=[A-Z]\d\+)(?![\w\u200e])', LRM, x)
    return free(''.join(out), mark)


TIDY = {'fr': french, 'ar': arabic}


def help_texts():
    unescape = lambda s: re.sub(r'\\(.)', lambda m: {'n': '\n', 't': '\t'}.get(m[1], m[1]), s)
    src = read(HELP)
    entries = ENTRY.findall(src)
    if len(re.findall(r'\bto Help\(', src)) != sum(1 for e in entries if e[1]):
        sys.exit('HelpText.kt: an entry is not written as "key" to Help("…", "…", "…"), this script cannot read it')
    return list(dict.fromkeys(unescape(s) for e in entries for s in e[1:] if s))


def helps(files):
    texts, bad = help_texts(), 0
    new = {}
    for f in files:
        for en, t in json.load(open(f, encoding='utf-8')).items():
            new.setdefault(en, {}).update(t)
            if en not in texts:
                print(f'not in the app (text changed since?): {os.path.basename(os.path.dirname(os.path.abspath(f)))}/{os.path.basename(f)}: {en[:100]}')
    for l, tidy in TIDY.items():
        p = os.path.join(ASSETS, f'i18n/help.{l}.json')
        t = json.load(open(p, encoding='utf-8')) if os.path.exists(p) else {}
        t.update({en: v[l] for en, v in new.items() if v.get(l, '').strip()})
        missing = [en for en in texts if en not in t]
        for en in missing:
            print(f'NO TRANSLATION {l}: {en[:140]}')
        numbers = lambda s: sorted(re.findall(r'\d+', s))
        for en in new:
            if en in texts and en in t and numbers(en) != numbers(t[en]):
                print(f'other numbers {l} (only a hint): {en[:70]} -> {t[en][:70]}')
        write(p, '{\n' + ',\n'.join('  ' + json.dumps(en, ensure_ascii=False) + ': ' + json.dumps(tidy(t[en]), ensure_ascii=False) for en in texts if en in t) + '\n}\n')
        print(f'help {l}: {len(texts) - len(missing)} of {len(texts)} texts')
        bad += len(missing)
    return bad


def headings(t):
    """(level, anchor) of every heading; the anchor as Md.slug in ui2/ManualPage.kt and GitHub make it"""
    def slug(s):
        s = re.sub(r'\[([^\]]*)\]\([^)]*\)', r'\1', s).replace('`', '').replace('*', '')
        return ''.join('-' if c == ' ' else c for c in s.strip().lower() if c.isalpha() or c.isdigit() or c in '-_ ' or unicodedata.category(c) == 'Mn')
    t = re.sub(r'(?s)```.*?```|<!--.*?-->', '', t)
    return [(len(m[1]), slug(m[2])) for m in re.finditer(r'(?m)^(#{1,6})\s+(.*?)\s*#*\s*$', t)]


def pages():
    bad = 0
    for name, original in PAGES.items():
        en = headings(read(original))
        first = {}
        for i, (_, a) in enumerate(en):
            first.setdefault(a, i)
        for l, tidy in TIDY.items():
            p = f'{name}.{l}.md'
            if not os.path.exists(os.path.join(ROOT, p)):
                print(f'NO FILE {p}'); bad += 1; continue
            t = tidy(read(p))
            own = headings(t)
            if [x for x, _ in own] != [x for x, _ in en]:
                i = next((i for i, (x, y) in enumerate(zip(own, en)) if x[0] != y[0]), min(len(own), len(en)))
                print(f'HEADINGS {p}: {len(own)}, English {len(en)}; they part at number {i + 1}: {own[i:i + 1]} / {en[i:i + 1]}'); bad += 1; continue
            anchors, lost = {a for _, a in own}, []

            def link(m):
                a = m[1].lower()
                if a in first:
                    return f'](#{own[first[a]][1]})'
                if a not in anchors:
                    lost.append(m[1])
                return m[0]
            t = re.sub(r'\]\(#([^)\s]*)\)', link, t)
            for a in lost:
                print(f'NO HEADING for the link #{a} in {p}')
            bad += len(lost)
            write(p, t)
            print(f'{p}: {len(own)} headings, {len(re.findall(r"][(]#", t))} links inside the page')
    return bad


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.exit(1 if helps(sys.argv[1:]) + pages() else 0)
