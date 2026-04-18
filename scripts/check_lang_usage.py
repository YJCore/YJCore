#!/usr/bin/env python3
from __future__ import annotations
import re
import sys
from pathlib import Path
import yaml

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src' / 'main' / 'java'
AR = ROOT / 'src' / 'main' / 'resources' / 'Lang' / 'ar.yml'
EN = ROOT / 'src' / 'main' / 'resources' / 'Lang' / 'en.yml'

PATTERNS = [
    re.compile(r'Msg\.send\([^\n]*?,\s*"([a-z0-9_.-]+)"'),
    re.compile(r'lang\(\)\.tr\([^\n]*?,\s*"([a-z0-9_.-]+)"'),
    re.compile(r'langService\.tr\([^\n]*?,\s*"([a-z0-9_.-]+)"'),
]

def load(path: Path):
    with path.open('r', encoding='utf-8') as f:
        return yaml.safe_load(f) or {}

def flatten(node, prefix=''):
    out = {}
    if isinstance(node, dict):
        for k, v in node.items():
            key = prefix + '.' + str(k) if prefix else str(k)
            out.update(flatten(v, key))
    else:
        out[prefix] = node
    return out

keys = set(flatten(load(AR))) | set(flatten(load(EN)))
missing = []
used = set()
for java in SRC.rglob('*.java'):
    txt = java.read_text(encoding='utf-8')
    for pat in PATTERNS:
        for m in pat.finditer(txt):
            key = m.group(1)
            used.add(key)
            if key not in keys:
                line = txt.count('\n', 0, m.start()) + 1
                missing.append('%s:%d missing lang key %s' % (java.relative_to(ROOT), line, key))
if missing:
    print('Lang usage check failed:')
    for m in missing:
        print('- ' + m)
    sys.exit(1)
print('Lang usage check passed. %d keys referenced.' % len(used))
