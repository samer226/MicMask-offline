#!/usr/bin/env python3
"""Makes app/src/main/assets/speech/lebanese.txt: how Lebanese words sound, most frequent first, one per line; behind the hand-written ones how people type them.
   python lebanese_words.py <apc.jsonl> <ajp.jsonl> <ar_50k.txt>
apc / ajp = kaikki.org extracts of the English Wiktionary (North / South Levantine Arabic, CC BY-SA 4.0), ar_50k = github.com/hermitdave/FrequencyWords (CC BY-SA 4.0), which only decides the order."""
import json, re, sys, unicodedata
from pathlib import Path

HERE = Path(__file__).parent
SAME = str.maketrans({'ʾ': 'ʔ', 'ʿ': 'ʕ', 'ṃ': 'm', 'ḅ': 'b', 'ḷ': 'l', 'ṗ': 'p', 'ẉ': 'w', 'á': 'a', 'í': 'i', 'ó': 'o', 'ô': 'ō', 'ž': 'j', 'ġ': 'ḡ', 'ʃ': 'š', 'ə': 'i', 'ᵊ': '', 'ᵉ': '', '’': 'ʔ', '-': '', '“': '', '”': '', '.': '', '?': ''})
OK = re.compile(r'[abtjḥḵdḏrzsšṣḍṭẓʕḡfqklmnhwyʔṯgvpciuoeāīūēō]{2,24}')
bare = lambda s: re.sub('[\u064B-\u0652\u0640]', '', s)

def main(apc, ajp, freq):
    rank = {l.split(' ')[0]: i for i, l in enumerate(open(freq, encoding='utf-8'))}
    own = [l.split() for l in (HERE / 'lebanese_words.txt').read_text(encoding='utf-8').splitlines() if l and l[0] != '#']
    best = {}
    for south, f in enumerate((apc, ajp)):
        for line in open(f, encoding='utf-8'):
            r = json.loads(line); word = bare(r['word'])
            for x in r.get('forms', []):
                tags = x.get('tags') or []; first = 'romanization' in tags
                for form in re.split(r'[,/]', x['form'] if first else x.get('roman') or ''):
                    k = unicodedata.normalize('NFC', form.strip()).lower().translate(SAME)
                    if not OK.fullmatch(k) or 'error-unrecognized-form' in tags: continue
                    # frequent in subtitles, the Lebanese entry before the Palestinian one, the word itself before its forms
                    p = rank.get(word if first else bare(x['form']), 60000) + 3000 * south + (0 if first else 4000)
                    if p < best.get(k, 1e9): best[k] = p
    mine = {w[0].lstrip('+') for w in own}
    lines = [' '.join(w) for w in own] + [k for k in sorted(best, key=lambda k: (best[k], k)) if k not in mine]
    out = HERE.parent / 'app/src/main/assets/speech/lebanese.txt'
    out.write_text('\n'.join(lines) + '\n', encoding='utf-8', newline='\n'); print(len(own), 'by hand,', len(lines), 'in all,', out.stat().st_size, 'bytes')

if __name__ == '__main__': main(*sys.argv[1:4])
