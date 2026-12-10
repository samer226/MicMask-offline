#!/usr/bin/env python3
"""Inject softwareVersion into the JSON-LD of the website (round16).

Usage: python3 tools/site_version.py <version or empty> <html>...
In the SoftwareApplication JSON-LD of each html, insert (or replace) "softwareVersion" right after the "operatingSystem" line.
The version is taken by pages.yml from releases/latest of the GitHub API (stable release, Latest) with the leading v removed; if it cannot be obtained (empty string) this field is not written,
and it is no longer hard-coded in site/index.html (it used to be fixed at 2.0.0, which stayed wrong after new releases).
"""
import re
import sys


def main():
    if len(sys.argv) < 3:
        print(__doc__); sys.exit(2)
    ver = sys.argv[1].strip().lstrip('v')
    if not re.fullmatch(r'[0-9A-Za-z.+-]{1,40}', ver or ''):
        print(f'site_version: invalid version ({sys.argv[1]!r}), softwareVersion not written'); return
    for p in sys.argv[2:]:
        s = open(p, encoding='utf-8').read()
        s2 = re.sub(r'\n(\s*)"softwareVersion":\s*"[^"]*",?', '', s)
        s2, n = re.subn(r'(\n(\s*)"operatingSystem":\s*"[^"]*",)', lambda m: f'{m.group(1)}\n{m.group(2)}"softwareVersion": "{ver}",', s2, count=1)
        if n == 0:
            print(f'site_version: "operatingSystem" not found in {p}, skipping'); continue
        open(p, 'w', encoding='utf-8').write(s2)
        print(f'site_version: {p} softwareVersion = {ver}')


if __name__ == '__main__':
    main()
