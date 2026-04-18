# Build Validation

Run in order:

1. `python3 scripts/preflight.py`
2. `./build.sh` or `./build.sh spigot`
3. Start the server and run:
   - `/yjcore modules`
   - `/yjcore validate`
   - `/yjcore smoke`
4. Review `runtime-readiness.txt`

A release should not be called ready unless:
- preflight passes
- build passes
- server startup passes
- runtime-readiness has no unexpected FAIL items
