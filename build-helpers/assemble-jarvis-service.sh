#!/usr/bin/env bash
# Reconstruct JarvisService.kt from base64 chunks (run from repo root)
set -euo pipefail
OUT="app/src/main/java/com/mahady/jarvis/JarvisService.kt"
mkdir -p "$(dirname "$OUT")"
cat build-helpers/JarvisService.kt.b64.* | base64 -d > "$OUT"
echo "Wrote $OUT ($(wc -c < "$OUT") bytes)"
