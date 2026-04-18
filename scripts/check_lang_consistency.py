#!/usr/bin/env python3
from __future__ import annotations
import sys
from pathlib import Path
import yaml

ROOT = Path(__file__).resolve().parents[1]
AR = ROOT / 'src' / 'main' / 'resources' / 'Lang' / 'ar.yml'
EN = ROOT / 'src' / 'main' / 'resources' / 'Lang' / 'en.yml'

def load(path: Path):
    with path.open('r', encoding='utf-8') as f:
        data = yaml.safe_load(f) or {}
    return data

def flatten(node, prefix=''):
    out = {}
    if isinstance(node, dict):
        for k, v in node.items():
            key = prefix + '.' + str(k) if prefix else str(k)
            out.update(flatten(v, key))
    else:
        out[prefix] = node
    return out

ar = flatten(load(AR))
en = flatten(load(EN))
errors = []
only_ar = sorted(set(ar) - set(en))
only_en = sorted(set(en) - set(ar))
if only_ar:
    errors.append('Keys only in ar.yml: ' + ', '.join(only_ar[:20]) + (' ...' if len(only_ar) > 20 else ''))
if only_en:
    errors.append('Keys only in en.yml: ' + ', '.join(only_en[:20]) + (' ...' if len(only_en) > 20 else ''))
for key, value in ar.items():
    if value is None or (isinstance(value, str) and value.strip() == ''):
        errors.append('Empty Arabic value for key: ' + key)
for key, value in en.items():
    if value is None or (isinstance(value, str) and value.strip() == ''):
        errors.append('Empty English value for key: ' + key)
if errors:
    print('Lang consistency check failed:')
    for e in errors:
        print('- ' + e)
    sys.exit(1)
print('Lang consistency check passed.')
