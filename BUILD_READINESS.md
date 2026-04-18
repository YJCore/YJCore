# Build / Run Readiness

## Current readiness layer

YJCore now includes:

- static preflight checks before build
- runtime readiness reporting after startup
- `/yjcore validate` and `/yjcore health`
- `runtime-readiness.txt` written into the plugin data folder

## Static checks

- `scripts/source_sanity.py`
- `scripts/check_lang_consistency.py`
- `scripts/check_lang_usage.py`
- `scripts/check_plugin_structure.py`
- `scripts/preflight.py`

## Runtime checks

At startup YJCore now records:

- config presence
- lang file presence in the data folder
- command registration availability
- module enable state
- module failures

The latest runtime report is written to:

```text
plugins/YJCore/runtime-readiness.txt
```

## Admin validation command

Use:

```text
/yjcore validate
```

or:

```text
/yjcore health
```

to regenerate the runtime report and print the summary in chat.

## What this still does not guarantee

This is still not a replacement for:

- a real Gradle build in a proper API-enabled environment
- dropping the jar into a real Paper/Spigot server
- runtime smoke testing every module flow
- true confirmed compatibility from 1.8.9 to 1.21.11
