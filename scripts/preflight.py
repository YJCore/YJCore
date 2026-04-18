#!/usr/bin/env python3
from __future__ import annotations
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = [
    'scripts/source_sanity.py',
    'scripts/check_lang_consistency.py',
    'scripts/check_lang_usage.py',
    'scripts/check_plugin_structure.py',
    'scripts/check_api_risks.py',
    'scripts/check_build_files.py',
]
for rel in SCRIPTS:
    path = ROOT / rel
    print('Running %s...' % rel)
    result = subprocess.run([sys.executable, str(path)], cwd=str(ROOT))
    if result.returncode != 0:
        sys.exit(result.returncode)
print('Preflight checks passed.')
