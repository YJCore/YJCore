YJCore Compatibility Phase 6
============================

What was improved in this phase:
- Added safer inventory creation through TextCompat.createInventory(...)
- Titles are truncated conservatively to reduce old-client / old-server GUI issues
- Reworked Bank/Home/Death admin GUIs to use custom InventoryHolder instances instead of parsing dynamic titles
- Reduced reliance on title-prefix parsing for compatibility-sensitive admin flows
- Updated additional GUI creators in Achievements/EnderChest/Portal to route through TextCompat

Why this matters:
- Older versions are stricter about inventory title size and behavior
- Parsing data from titles becomes fragile when titles are truncated
- Holder-driven GUI routing is more stable across versions
