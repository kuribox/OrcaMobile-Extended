#!/usr/bin/env bash
# Exercises the real HttpApi on a desktop JVM (no phone, no libslic3r) with curl.
#
#   ./tools/engine-harness/run.sh
#
# Everything the routes do is asserted: token, uploads, ids, transforms, config, slicing, busy,
# downloads, traversal names and the static page.
set -u

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/orcam-harness-XXXXXX")
PORT=${PORT:-18080}
TOKEN=testtoken1234567
BASE="http://127.0.0.1:$PORT"
JAR=$(ls ~/.gradle/caches/modules-2/files-2.1/org.nanohttpd/nanohttpd/2.3.1/*/nanohttpd-2.3.1.jar 2>/dev/null | head -1)

if [ -z "$JAR" ]; then
  echo "nanohttpd jar not found in the gradle cache: build the app once first" >&2
  exit 1
fi

pass=0
fail=0
check() { # check <name> <expected> <actual>
  if [ "$2" = "$3" ]; then
    pass=$((pass + 1))
    printf '  ok   %-46s %s\n' "$1" "$3"
  else
    fail=$((fail + 1))
    printf '  FAIL %-46s expected %s got %s\n' "$1" "$2" "$3"
  fi
}

echo "compiling harness in $OUT"
SRC="$ROOT/app/src/main/java/ru/ytkab0bp/slicebeam/engine"
javac -d "$OUT" -cp "$JAR" \
  "$SRC/Json.java" "$SRC/Engine.java" "$SRC/SliceResult.java" "$SRC/SliceJob.java" \
  "$SRC/EngineQueue.java" "$SRC/HttpApi.java" \
  "$ROOT/tools/engine-harness/FakeEngine.java" "$ROOT/tools/engine-harness/Main.java" || exit 1

java -cp "$OUT:$JAR" harness.Main "$PORT" "$ROOT/app/src/main/assets/web" "$TOKEN" > "$OUT/server.log" 2>&1 &
SERVER_PID=$!

cleanup() {
  kill "$SERVER_PID" 2>/dev/null
  wait "$SERVER_PID" 2>/dev/null
  rm -rf "$OUT"
}
trap cleanup EXIT

for _ in $(seq 1 50); do
  if curl -s -o /dev/null "$BASE/"; then break; fi
  sleep 0.1
done
[ -s "$OUT/server.log" ] && head -2 "$OUT/server.log"

code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
body() { curl -s "$@" -H "X-Orca-Token: $TOKEN"; }

echo
echo "1. token and page"
check "sin token responde 401" 401 "$(code "$BASE/api/status")"
check "token incorrecto responde 401" 401 "$(code -H 'X-Orca-Token: nope' "$BASE/api/status")"
check "token en query" 200 "$(code "$BASE/api/status?t=$TOKEN")"
check "index.html se sirve sin token" 200 "$(code "$BASE/")"
check "index.html tiene el título" 1 "$(curl -s "$BASE/" | grep -c 'OrcaM — Servidor local')"
check "app.js se sirve" 200 "$(code "$BASE/app.js")"
check "three.min.js se sirve" 200 "$(code "$BASE/vendor/three.min.js")"
check "ruta fuera del directorio web" 404 "$(code "$BASE/../../AndroidManifest.xml")"

echo
echo "2. subida"
head -c 3145728 /dev/urandom > "$OUT/pieza.stl"
check "PUT sin token" 401 "$(code -X PUT --data-binary @"$OUT/pieza.stl" -H 'Content-Type: application/octet-stream' "$BASE/api/parts/pieza.stl")"
UP=$(curl -s -X PUT --data-binary @"$OUT/pieza.stl" -H "X-Orca-Token: $TOKEN" \
      -H 'Content-Type: application/octet-stream' "$BASE/api/parts/pieza.stl")
check "PUT con token" 1 "$(echo "$UP" | grep -c '"id":1')"
check "bytes informados" 1 "$(echo "$UP" | grep -c '"bytes":3145728')"
check "sin Content-Length responde 411" 411 \
  "$(curl -s -o /dev/null -w '%{http_code}' -X PUT --data-binary @"$OUT/pieza.stl" \
     -H "X-Orca-Token: $TOKEN" -H 'Transfer-Encoding: chunked' "$BASE/api/parts/otra.stl")"
check "nombre con .. se rechaza" 400 \
  "$(code -X PUT --data-binary @"$OUT/pieza.stl" -H "X-Orca-Token: $TOKEN" "$BASE/api/parts/..%2fevil.stl")"
check "status lista la pieza" 1 "$(body "$BASE/api/status" | grep -c '"name":"pieza.stl"')"
# Anything that answers /api/status has to be valid JSON: a broken array once left the browser with no
# parts at all ("the 3D does not load").
check "status es JSON válido" ok \
  "$(body "$BASE/api/status" | python3 -c 'import json,sys; json.load(sys.stdin); print("ok")' 2>/dev/null || echo bad)"

echo
echo "3. organizar y transformar"
check "arrange" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/arrange")"
check "arrange movió la pieza" 1 "$(body "$BASE/api/status" | grep -c '"translate":\[20,30,0\]')"
check "transform" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{"translate":[50,60,0],"scale":[2,2,2]}' "$BASE/api/parts/1/transform")"
check "transform aplicado" 1 "$(body "$BASE/api/status" | grep -c '"scale":\[2,2,2\]')"
check "herramienta orient" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{}' "$BASE/api/parts/1/orient")"
check "herramienta desconocida" 400 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{}' "$BASE/api/parts/1/inventada")"
check "pieza inexistente" 400 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{}' "$BASE/api/parts/99/orient")"

echo
echo "4. configuración"
check "schema" 1 "$(body "$BASE/api/config/schema?list=print" | grep -c '"layer_height"')"
check "valores" 1 "$(body "$BASE/api/config/print" | grep -c '"layer_height":"0.2"')"
check "PUT de un ajuste" 200 "$(code -X PUT -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{"layer_height":0.16}' "$BASE/api/config/print")"
check "ajuste aplicado" 1 "$(body "$BASE/api/config/print" | grep -c '"layer_height":"0.16"')"
check "reset" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/config/print/reset")"
check "ajuste deshecho" 1 "$(body "$BASE/api/config/print" | grep -c '"layer_height":"0.2"')"
check "lista inválida" 400 "$(code -H "X-Orca-Token: $TOKEN" "$BASE/api/config/color")"
check "preset válido" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{"list":"printer","title":"AD5X"}' "$BASE/api/presets/select")"
check "preset inexistente" 400 "$(code -X POST -H "X-Orca-Token: $TOKEN" -H 'Content-Type: application/json' \
  --data '{"list":"printer","title":"Nope"}' "$BASE/api/presets/select")"

echo
echo "5. laminar"
check "job inicial idle" 1 "$(body "$BASE/api/job" | grep -c '"state":"idle"')"
check "slice arranca" 202 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/slice")"
check "segundo slice: busy" 409 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/slice")"
for _ in $(seq 1 40); do
  [ "$(body "$BASE/api/job" | grep -c '"state":"done"')" = "1" ] && break
  sleep 0.2
done
JOB=$(body "$BASE/api/job")
check "job terminado" 1 "$(echo "$JOB" | grep -c '"state":"done"')"
check "tiempo del comentario" 1 "$(echo "$JOB" | grep -c '"seconds":201')"
check "gramos del comentario" 1 "$(echo "$JOB" | grep -c '"grams":12.34')"
check "sha256 en el resultado" 1 "$(echo "$JOB" | grep -c '"sha256":"[0-9a-f]\{64\}"')"
check "descarga gcode" 200 "$(code "$BASE/api/gcode?t=$TOKEN")"
check "descarga 3mf" 200 "$(code "$BASE/api/package?t=$TOKEN")"
check "gcode sin laminar tras borrar: sigue" 200 "$(code "$BASE/api/gcode?t=$TOKEN")"
check "envío sin imprimir configurada... ok" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/send?print=0&format=3mf")"
check "envío con impresión falla" 409 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/send?print=1&format=3mf")"

echo
echo "6. vista previa, registro y borrado"
check "preview" 200 "$(code "$BASE/api/preview.png?w=256&t=$TOKEN")"
check "log" 1 "$(body "$BASE/api/log" | grep -c 'fake log')"
check "descargar el archivo original" 200 "$(code "$BASE/api/parts/1/source?t=$TOKEN")"
check "borrar pieza" 200 "$(code -X DELETE -H "X-Orca-Token: $TOKEN" "$BASE/api/parts/1")"
check "cama vacía" 1 "$(body "$BASE/api/status" | grep -c '"reason":"no_model"')"
check "laminar sin piezas" 409 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/slice")"
check "ruta desconocida" 404 "$(code -H "X-Orca-Token: $TOKEN" "$BASE/api/nada")"

# --- hand-off between the two plates (nothing is synced on its own)
H=/tmp/orcam-engine-harness
echo
echo "7. envío entre las dos camas"
code -X PUT --data-binary @"$OUT/pieza.stl" -H "X-Orca-Token: $TOKEN" "$BASE/api/parts/para-enviar.stl" >/dev/null
rm -f "$H/phone_offer" "$H/browser_open"
check "sin oferta: incoming.waiting=false" 1 "$(body "$BASE/api/status" | grep -c '"incoming":{"waiting":false')"
check "aceptar sin oferta -> 409" 409 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/handoff/accept")"
check "enviar al móvil" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/handoff/send")"
touch "$H/phone_offer"
check "oferta del móvil visible" 1 "$(body "$BASE/api/status" | grep -c '"incoming":{"waiting":true')"
check "descartar la oferta" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/handoff/dismiss")"
check "oferta descartada" 1 "$(body "$BASE/api/status" | grep -c '"incoming":{"waiting":false')"
touch "$H/phone_offer"
check "cargar lo del móvil" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/handoff/accept")"
check "la placa pasó a ser la del móvil" 1 "$(body "$BASE/api/status" | grep -c '"name":"Móvil 1"')"
check "sesión web abierta" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/session")"
check "marca de sesión creada" yes "$([ -f "$H/browser_open" ] && echo yes || echo no)"
check "sesión web cerrada" 200 "$(code -X POST -H "X-Orca-Token: $TOKEN" "$BASE/api/session?bye=1")"
check "marca de sesión borrada" no "$([ -f "$H/browser_open" ] && echo yes || echo no)"

echo
echo "8. lector de 3MF (geometría para la web) y ajustes por pestaña"
for list in print filament printer; do
  keys="$(body "$BASE/api/config/schema?list=$list" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(",".join(sorted(o["key"] for c in d["categories"] for o in c["options"])))')"
  eval "KEYS_$list=\$keys"
done
check "las 3 pestañas tienen opciones distintas" 3 "$(printf '%s\n' "$KEYS_print" "$KEYS_filament" "$KEYS_printer" | sort -u | wc -l)"
check "impresión no incluye temperaturas de filamento" 0 "$(printf '%s' "$KEYS_print" | grep -c 'nozzle_temperature')"
check "filamento sí incluye la temperatura" 1 "$(printf '%s' "$KEYS_filament" | grep -c 'nozzle_temperature')"
check "impresora incluye el diámetro de boquilla" 1 "$(printf '%s' "$KEYS_printer" | grep -c 'nozzle_diameter')"

THREEMF_OUT="$OUT/threemf"
mkdir -p "$THREEMF_OUT"
javac -d "$THREEMF_OUT" "$SRC/ThreeMfReader.java" "$ROOT/tools/engine-harness/ThreeMfCheck.java" || fail=$((fail + 1))
REAL=""
[ -f "$ROOT/test_3mf/3DBenchy.3mf" ] && REAL="$ROOT/test_3mf/3DBenchy.3mf"
threemf_out="$(java -cp "$THREEMF_OUT" harness.ThreeMfCheck "$THREEMF_OUT/work" $REAL 2>&1)"
echo "$threemf_out" | sed 's/^/  /' | grep -E "^  (ok|FAIL|     caja)"
pass=$((pass + $(echo "$threemf_out" | grep -c '^ok ')))
fail=$((fail + $(echo "$threemf_out" | grep -c '^FAIL ')))

javac -d "$THREEMF_OUT" "$SRC/ConfigLists.java" "$ROOT/tools/engine-harness/ConfigListsCheck.java" || fail=$((fail + 1))
lists_out="$(java -cp "$THREEMF_OUT" harness.ConfigListsCheck 2>&1)"
echo "$lists_out" | sed 's/^/  /' | grep -E "^  (ok|FAIL)"
pass=$((pass + $(echo "$lists_out" | grep -c '^ok ')))
fail=$((fail + $(echo "$lists_out" | grep -c '^FAIL ')))

echo
echo "---------------------------------------------"
echo "  $pass ok, $fail fallos"
if [ "$fail" -ne 0 ]; then
  echo "server log:"
  tail -20 "$OUT/server.log"
  exit 1
fi
