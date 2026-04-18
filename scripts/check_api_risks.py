#!/usr/bin/env python3
from __future__ import annotations
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src' / 'main' / 'java'

RISKY_IMPORT_SNIPPETS = [
    'import org.bukkit.block.EndPortalFrame;',
    'import org.bukkit.inventory.EquipmentSlot;',
    'import org.bukkit.event.entity.EntityPickupItemEvent;',
    'import org.bukkit.event.entity.AreaEffectCloudApplyEvent;',
    'import org.bukkit.NamespacedKey;',
    'import org.bukkit.persistence.',
    'import net.kyori.adventure',
]

RISKY_MATERIALS = [
    'PLAYER_HEAD','PAPER','OAK_SIGN','COBWEB','END_PORTAL_FRAME','ENDER_PORTAL_FRAME',
    'FIRE_CHARGE','ENDER_EYE','EXPERIENCE_BOTTLE','LIME_DYE','GRAY_STAINED_GLASS_PANE',
    'BLACK_STAINED_GLASS_PANE','RED_WOOL','GREEN_WOOL','YELLOW_WOOL'
]

errors = []
warns = []
for java in SRC.rglob('*.java'):
    rel = java.relative_to(ROOT)
    text = java.read_text(encoding='utf-8')
    if 'core/compat/' in rel.as_posix():
        continue
    for snippet in RISKY_IMPORT_SNIPPETS:
        if snippet in text:
            errors.append('%s: risky import `%s`' % (rel, snippet.strip()))
    for mat in RISKY_MATERIALS:
        if ('Material.%s' % mat) in text:
            warns.append('%s: direct Material.%s usage' % (rel, mat))

if errors:
    print('API risk check failed:')
    for e in errors:
        print('- ' + e)
    sys.exit(1)
print('API risk check passed.')
for w in warns:
    print('WARN: ' + w)
