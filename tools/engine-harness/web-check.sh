#!/usr/bin/env bash
# Opens the real page in a headless Chromium and drives it over CDP: tabs, config editing, upload,
# 3D plate, gizmo, tools, slicing, G-code viewer and the log. Needs python "websockets".
#
#   ./tools/engine-harness/web-check.sh
set -u

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/orcam-web-XXXXXX")
PORT=18090
TOKEN=webtoken
JAR=$(ls ~/.gradle/caches/modules-2/files-2.1/org.nanohttpd/nanohttpd/2.3.1/*/nanohttpd-2.3.1.jar 2>/dev/null | head -1)
CHROME=$(command -v chromium || command -v chromium-browser || command -v google-chrome-stable)

[ -n "$JAR" ] || { echo "nanohttpd jar missing: build the app once" >&2; exit 1; }
[ -n "$CHROME" ] || { echo "no chromium found" >&2; exit 1; }

SRC="$ROOT/app/src/main/java/ru/ytkab0bp/slicebeam/engine"
javac -nowarn -d "$OUT" -cp "$JAR" \
  "$SRC/Json.java" "$SRC/Engine.java" "$SRC/SliceResult.java" "$SRC/SliceJob.java" \
  "$SRC/EngineQueue.java" "$SRC/HttpApi.java" \
  "$ROOT/tools/engine-harness/FakeEngine.java" "$ROOT/tools/engine-harness/Main.java" || exit 1

java -cp "$OUT:$JAR" harness.Main "$PORT" "$ROOT/app/src/main/assets/web" "$TOKEN" > "$OUT/server.log" 2>&1 &
SERVER=$!
"$CHROME" --headless=new --no-sandbox --enable-unsafe-swiftshader --remote-debugging-port=9222 \
  --user-data-dir="$OUT/chrome" about:blank > "$OUT/chrome.log" 2>&1 &
CHROME_PID=$!

cleanup() {
  kill "$SERVER" "$CHROME_PID" 2>/dev/null
  wait "$SERVER" 2>/dev/null
  wait "$CHROME_PID" 2>/dev/null
  rm -rf "$OUT"
}
trap cleanup EXIT

for _ in $(seq 1 60); do
  curl -s -o /dev/null "http://127.0.0.1:$PORT/" && break
  sleep 0.2
done
for _ in $(seq 1 60); do
  curl -s -o /dev/null "http://127.0.0.1:9222/json" && break
  sleep 0.2
done

python3 "$ROOT/tools/engine-harness/web-check.py"
status=$?
[ "$status" -ne 0 ] && { echo "server log:"; tail -20 "$OUT/server.log"; }
exit "$status"
