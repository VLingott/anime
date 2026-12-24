#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

APP="desktop/build/compose/binaries/main/app/Anime"
WORK="$(pwd)/desktop/build/cds"
rm -rf "$WORK" "$APP/lib/app/anime.jsa"
mkdir -p "$WORK/data" "$WORK/cache"

export XDG_DATA_HOME="$WORK/data" XDG_CACHE_HOME="$WORK/cache"
JAVA_TOOL_OPTIONS="-Xshare:off -XX:DumpLoadedClassList=$WORK/classes.txt" \
  timeout -k 2 12 xvfb-run -a "$APP/bin/Anime" >"$WORK/run.log" 2>&1 || true
JAVA_TOOL_OPTIONS="-Xshare:dump -XX:SharedClassListFile=$WORK/classes.txt" \
  timeout -k 2 15 "$APP/bin/Anime" >"$WORK/dump.log" 2>&1 || true

test -s "$APP/lib/app/anime.jsa" || { tail -20 "$WORK/dump.log"; exit 1; }
