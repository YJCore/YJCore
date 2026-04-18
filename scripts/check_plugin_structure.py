#!/usr/bin/env python3
from __future__ import annotations
import re
import sys
from pathlib import Path
import yaml

ROOT = Path(__file__).resolve().parents[1]
PLUGIN_YML = ROOT / 'src' / 'main' / 'resources' / 'plugin.yml'
SRC = ROOT / 'src' / 'main' / 'java'

def load_yaml(path: Path):
    with path.open('r', encoding='utf-8') as f:
        return yaml.safe_load(f) or {}

plugin = load_yaml(PLUGIN_YML)
errors = []
main_class = plugin.get('main')
if not main_class:
    errors.append('plugin.yml missing main class')
else:
    main_path = SRC / Path(*main_class.split('.')).with_suffix('.java')
    if not main_path.exists():
        errors.append('main class source not found: ' + str(main_path.relative_to(ROOT)))
commands = set((plugin.get('commands') or {}).keys())
if not commands:
    errors.append('plugin.yml has no commands')
text = ''
for java in SRC.rglob('*.java'):
    text += java.read_text(encoding='utf-8') + '\n'
registered = set(re.findall(r'(?:registerCommand|bindCommand)\("([a-zA-Z0-9_:-]+)"', text))
missing_in_plugin = sorted(registered - commands - set(['balance', 'money']))
if missing_in_plugin:
    errors.append('Commands bound in source but missing in plugin.yml: ' + ', '.join(missing_in_plugin))
missing_in_source = sorted(commands - registered)
# aliases and internal root-owned commands should still be registered; warn only
warnings = []
for cmd in missing_in_source:
    warnings.append('Command in plugin.yml not directly bound in source: ' + cmd)
if errors:
    print('Plugin structure check failed:')
    for e in errors:
        print('- ' + e)
    sys.exit(1)
print('Plugin structure check passed.')
for w in warnings:
    print('WARN: ' + w)
