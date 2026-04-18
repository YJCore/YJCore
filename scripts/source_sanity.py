#!/usr/bin/env python3
from __future__ import annotations
import re
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src' / 'main' / 'java'

checks = [
    (re.compile(r'^\s*record\s', re.M), 'java-record', 'Java record found'),
    (re.compile(r'\bvar\s+\w+\s*='), 'java-var', 'Java var inference found'),
    (re.compile(r'\bList\.of\s*\('), 'list-of', 'List.of found'),
    (re.compile(r'\bMap\.of\s*\('), 'map-of', 'Map.of found'),
    (re.compile(r'(?<!Collectors)\.toList\s*\('), 'stream-tolist', 'Direct Stream.toList found'),
    (re.compile(r'instanceof\s+[A-Za-z0-9_$.]+\s+[a-zA-Z_][A-Za-z0-9_]*'), 'instanceof-pattern', 'Pattern matching instanceof found'),
    (re.compile(r'\bswitch\s*\([^)]*\)\s*\{[^}]*->', re.S), 'switch-arrow', 'Switch expression arrow found'),
]

api_risks = [
    re.compile(r'^import\s+org\.bukkit\.persistence\.', re.M),
    re.compile(r'^import\s+org\.bukkit\.inventory\.EquipmentSlot;', re.M),
    re.compile(r'^import\s+org\.bukkit\.block\.data\.', re.M),
    re.compile(r'^import\s+org\.bukkit\.event\.entity\.AreaEffectCloudApplyEvent;', re.M),
    re.compile(r'^import\s+org\.bukkit\.event\.entity\.EntityPickupItemEvent;', re.M),
    re.compile(r'^import\s+org\.bukkit\.NamespacedKey;', re.M),
]

issues = []
for java in SRC.rglob('*.java'):
    txt = java.read_text(encoding='utf-8')
    rel = str(java.relative_to(ROOT))
    for pat, code, desc in checks:
        for m in pat.finditer(txt):
            line = txt.count('\n', 0, m.start()) + 1
            issues.append((rel, line, code, desc))
    for pat in api_risks:
        for m in pat.finditer(txt):
            line = txt.count('\n', 0, m.start()) + 1
            issues.append((rel, line, 'api-risk', 'Potential compatibility-sensitive import: ' + m.group(0).replace('import ', '').replace(';', '')))

if issues:
    print('YJCore source sanity check found issues:')
    for path, line, code, desc in issues:
        print(f'- {path}:{line}: [{code}] {desc}')
    sys.exit(1)

print('YJCore source sanity check passed.')
