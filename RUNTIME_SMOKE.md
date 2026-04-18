# Runtime Smoke

Use these commands after startup:

- `/yjcore modules`
- `/yjcore validate`
- `/yjcore health`
- `/yjcore smoke`

Expected:
- No FAIL items for core/lang/commands
- Module states are ENABLED or only known WARN states
- `runtime-readiness.txt` is regenerated
