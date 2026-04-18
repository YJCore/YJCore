#!/usr/bin/env python3
from __future__ import annotations
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
errors = []
for rel in ['build.gradle.kts', 'settings.gradle.kts', 'build.sh', 'src/main/resources/plugin.yml']:
    if not (ROOT / rel).exists():
        errors.append('missing required build file: %s' % rel)
if errors:
    print('Build file check failed:')
    for e in errors:
        print('- ' + e)
    sys.exit(1)
print('Build file check passed.')
