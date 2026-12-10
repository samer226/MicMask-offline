#!/usr/bin/env python3
"""Generate the English page en.html from site/index.html (run at deploy time; the live address is /en).

Only the parts of <head> that search engines read directly are changed (lang, title, description, og/twitter, canonical);
the body text is still switched to English by the i18n script in the page according to the address. The English copy is taken from the EN dictionary in index.html and is not maintained separately.
Usage: python3 tools/site_en.py site/index.html out/en.html
"""
import html, json, re, sys

SITE = "https://micmask.taocrypt.com"

def en_str(src, key):
    m = re.search(r'^\s*"' + re.escape(key) + r'":\s*("(?:[^"\\]|\\.)*")', src, re.M)
    if not m:
        sys.exit(f"site_en: not found in the EN dictionary: {key}")
    # The values of the EN dictionary are HTML fragments: first restore the entities, then escape them as attribute / text
    return html.unescape(json.loads(m.group(1)))

def sub1(pat, repl, s):
    s2, n = re.subn(pat, lambda m: repl, s, count=1)
    if n != 1:
        sys.exit(f"site_en: no match for {pat}")
    return s2

def main(src_path, dst_path):
    s = open(src_path, encoding="utf-8").read()
    head_end = s.index("</head>")
    head, rest = s[:head_end], s[head_end:]
    a = lambda k: html.escape(en_str(s, k), quote=True)
    title, desc = a("meta.title"), a("meta.desc")
    og_title, og_desc = a("meta.ogTitle"), a("meta.ogDesc")

    head = sub1(r'<html lang="zh-CN">', '<html lang="en">', head)
    head, n = re.subn(r'(<title[^>]*>)[^<]*(</title>)', lambda m: m.group(1) + title + m.group(2), head, count=1)
    if n != 1:
        sys.exit("site_en: <title> not found")
    head = sub1(r'<link rel="canonical" href="[^"]*">', f'<link rel="canonical" href="{SITE}/en">', head)
    head = sub1(r'<meta property="og:url" content="[^"]*">', f'<meta property="og:url" content="{SITE}/en">', head)
    head = sub1(r'<meta property="og:locale" content="zh_CN"', '<meta property="og:locale" content="en_US"', head)
    head = sub1(r'<meta property="og:locale:alternate" content="en_US">', '<meta property="og:locale:alternate" content="zh_CN">', head)

    def meta(attr_sel, val, h):
        # replace the content of the meta tag that carries attr_sel (the attribute order is not fixed)
        pat = r'<meta\b[^>]*' + re.escape(attr_sel) + r'[^>]*>'
        m = re.search(pat, h)
        if not m:
            sys.exit(f"site_en: not found: meta {attr_sel}")
        tag = re.sub(r'content="[^"]*"', 'content="' + val + '"', m.group(0), count=1)
        return h[:m.start()] + tag + h[m.end():]

    head = meta('name="description"', desc, head)
    head = meta('property="og:title"', og_title, head)
    head = meta('property="og:description"', og_desc, head)
    head = meta('name="twitter:title"', og_title, head)
    head = meta('name="twitter:description"', og_desc, head)
    open(dst_path, "w", encoding="utf-8").write(head + rest)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
