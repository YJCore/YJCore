#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

if [[ -x "$ROOT_DIR/gradlew" ]]; then
  GRADLE_CMD=("$ROOT_DIR/gradlew")
elif command -v gradle >/dev/null 2>&1; then
  GRADLE_CMD=("gradle")
else
  echo "Gradle is required to build YJCore. Install Gradle 8+ or generate the Gradle wrapper, then run this script again." >&2
  exit 1
fi

if [[ -d /usr/lib/jvm/java-21-openjdk-amd64 ]]; then
  export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
fi

echo "Running YJCore preflight checks..."
python3 scripts/preflight.py

echo "Building YJCore with JDK 21 toolchain targeting Java 8 bytecode..."

if [[ "${1:-}" == "spigot" ]]; then
  "${GRADLE_CMD[@]}" clean build -PusePaperApi=false
else
  "${GRADLE_CMD[@]}" clean build -PusePaperApi=true
fi
