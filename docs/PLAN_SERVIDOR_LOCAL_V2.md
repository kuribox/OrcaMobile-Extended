# Plan v2 — servidor local: manejar el laminador desde la PC con el motor del móvil

Estado: **propuesta** (sustituye a la rama `feature/local-server`, que crashea).

Objetivo: activar un servidor en el teléfono, abrir `http://<ip-del-movil>:8080` en la PC y hacer
todo el flujo de laminado desde el navegador: piezas, cama 3D, transformaciones, todos los ajustes,
laminar, ver el G-code, descargar y enviar a la impresora. El motor (`libslic3r`) sigue corriendo en
el móvil.

## 1. Por qué crashea la v1 (y qué regla lo evita en la v2)

| # | Causa en la v1 | Prueba en el código | Regla v2 |
|---|---|---|---|
| 1 | El servidor modifica el `Model` nativo **desde su propio hilo** (`deleteObject`, `arrange`, `loadModel`) mientras el hilo GL lo está dibujando → uso de memoria liberada → `SIGSEGV`. | `BedPlateBridge.removePart/arrange/addPart` (rama). `master` arregló este mismo fallo en la UI con `68a0f2c` "mutate the model on the GL thread"; la rama es anterior. | El servidor **no comparte** ningún `Model` con la UI. |
| 2 | Un crash nativo no deja rastro: `CrashLog` y `catch (Throwable)` solo ven excepciones Java. Por eso "crashea" sin log. | `utils/CrashLog.java` (rama) solo instala `setDefaultUncaughtExceptionHandler`. | Motor en **proceso aparte**; el motivo de salida se lee con `ApplicationExitInfo` (API 30+). |
| 3 | Cualquier excepción Java no capturada mata **toda la app**: el handler global abre `SafeStartActivity` y hace `exit(0)`. | `SliceBeam.java:97-106`. | En el proceso del motor ese handler no se instala. |
| 4 | El servidor depende de que exista el `BedFragment` (`WeakReference`): si sales de Vista, el servidor no sirve. | `LocalServerService.currentBed()` (rama). | El motor del servidor tiene su **propia placa**, independiente de la UI. |
| 5 | El watchdog de 3 min marca el trabajo como fallido, pero el laminado nativo sigue. Un segundo laminado corre a la vez sobre el mismo `Model`. Además el laminado del teléfono (`BedFragment.java:738-759`) no comparte cerrojo con el del servidor. | `LocalHttpServer`/`SliceJob` (rama). | Un solo hilo de motor. Si se pasa del tiempo, se **mata el proceso** del motor y se rearranca. |

Se aprovecha de la rama, revisado: la capa HTTP (token, subida por streaming con
`Content-Length`, nombres saneados, "no cerrar el `InputStream` de la sesión"), el banco de pruebas
JVM y la base de la web. Los bugs no estaban ahí, sino en el puente con la UI y en el ciclo de vida.

## 2. Arquitectura

```
PC (navegador)                          Teléfono
──────────────                          ─────────────────────────────────────────────────
index.html + three.js  ──HTTP/LAN──►   proceso ":engine"  (EngineService, primer plano)
                                         ├─ HttpApi        (NanoHTTPD, Java puro, sin android.*)
                                         ├─ EngineThread   (1 hilo: TODA llamada nativa pasa aquí)
                                         │    └─ RemotePlate: Model propio + Bed3D sin GL
                                         └─ ProfileStore   (lee slic3r.ini del disco)

                                        proceso principal (la app de siempre, sin cambios en Vista)
                                         └─ Ajustes → "Servidor local" (arrancar/parar, URL+token)
```

Reglas:

1. **Proceso aparte** (`android:process=":engine"`). Un `SIGSEGV` del motor mata solo ese proceso;
   la app sigue viva y el servicio se puede rearrancar. `libslic3r` se carga una segunda vez
   (~decenas de MB, a medir en F0).
2. **Un hilo de motor.** `EngineThread` es un `ExecutorService` de un hilo. `HttpApi` nunca toca
   `Model`/`Bed3D`, solo encola tareas y espera el `Future` con tiempo máximo. Si ya hay un trabajo
   largo, responde `409 busy`.
3. **Placa propia.** El servidor no ve ni toca la placa de la pantalla. Opción posterior: "Abrir en el
   móvil" exporta un `.3mf` (`Model.export3mf`) y la app lo carga por intent.
4. **IDs estables.** Las piezas se identifican por un id propio, no por índice: `deleteObject(i)`
   desplaza los índices y dos pestañas del navegador acabarían borrando la pieza equivocada.
5. **Perfiles desde disco.** `SliceBeam.CONFIG` es estático por proceso, así que el motor lo recarga
   desde `slic3r.ini` antes de cada laminado si cambió el `mtime`. Escribir perfiles (F4) pasa por
   `FileLock` y un aviso al proceso principal para que recargue.
6. **Arranque mínimo en `:engine`.** En `SliceBeam.onCreate`, si el proceso es `:engine`, solo se
   cargan Prefs y la config de slic3r. Se saltan Cloud, actualizaciones, TrueTime y el handler que
   abre `SafeStartActivity`.
7. **`HttpApi` no importa `android.*`.** Se prueba en la JVM con un `FakeEngine` y `curl`.

## 3. API

Token en la cabecera `X-Orca-Token` (o `?t=` solo para la primera carga de la página).

| Ruta | Qué hace |
|---|---|
| `GET /api/status` | versión, estado del motor, perfiles activos, piezas `{id,name,bbox}`, trabajo en curso |
| `PUT /api/parts/{name}` | sube STL/3MF/STEP por streaming → `{ids:[…]}` |
| `DELETE /api/parts/{id}` | borra |
| `POST /api/parts/{id}/transform` | `{translate, rotate, scale}` absolutos |
| `POST /api/parts/{id}/{orient\|flatten\|split\|cut}` | herramientas (F5) |
| `POST /api/arrange` | organizar |
| `GET /api/plate.3mf` | la placa entera para la cama 3D del navegador |
| `GET /api/config/schema` | `ConfigOptionDef` → JSON (tipo, etiqueta traducida, categoría, min/max, unidad, modo) |
| `GET/PUT /api/config/{printer\|print\|filament}` | valores efectivos / cambios |
| `POST /api/presets/select`, `POST /api/presets/save` | elegir y guardar perfiles |
| `POST /api/slice` → `GET /api/job` | `202` + polling (progreso real del motor) |
| `GET /api/gcode`, `GET /api/package` | `.gcode` / `.gcode.3mf` (`GCode3mfPackager`) |
| `POST /api/send?print=0\|1&format=gcode\|3mf` | `HostTransfer` |
| `GET /api/log` | último motivo de salida del proceso (`ApplicationExitInfo`) + log propio |

## 4. Fases con criterio de salida

| Fase | Qué entra | Tamaño | Criterio de salida (en tu móvil) |
|---|---|---|---|
| **F0 · Prueba de viabilidad** (desechable) | Servicio en `:engine` sin web: carga un STL fijo con `new Model(file)`, `Bed3D` sin GL + `configure` + `arrange`, `slice`. Un botón en Ajustes y `curl`. | ~200 | (a) `Bed3D`/`arrange` funcionan sin contexto GL; (b) el G-code sale con el mismo `sha256` que laminando el mismo STL y perfil en la app; (c) memoria del proceso anotada. **Decide si se sigue.** |
| **F1 · Motor + API base** | `EngineService`, `EngineThread`, `RemotePlate` con ids, subir/borrar/organizar/transformar, laminar + job + timeout que mata el proceso, descargas, envío, `/api/log`, arranque mínimo de `:engine`. | ~900 Java | Banco JVM verde. En el móvil: 20 ciclos subir→laminar→descargar sin crash; un laminado colgado se recupera solo; matar `:engine` a mano no cierra la app. |
| **F2 · Web básica** | Lista de piezas, arrastrar y soltar, perfiles, laminar con progreso, estadísticas, descargar/enviar. Sin build ni npm. | ~600 JS/HTML | Flujo completo desde la PC; el 3MF descargado lo acepta la AD5X. |
| **F3 · Cama 3D** | three.js + `3MFLoader` + `TransformControls` (incluidos en el APK, ~600 KB). Seleccionar, mover, girar, escalar; manda la transformación y recarga. | ~150 Java + ~700 JS | Mueves/escalas en la PC → el G-code refleja la posición/tamaño (bbox en `GCodeStats`). |
| **F4 · Todos los ajustes** | Formulario generado desde `/api/config/schema`, por categorías como en la app, guardar/duplicar perfiles con bloqueo + recarga en el proceso principal. | ~300 Java + ~500 JS | Cambias un ajuste avanzado en la web → se ve en el G-code y en la app tras volver a ella. |
| **F5 · Herramientas** | Orientar, aplanar, dividir, cortar, extrusor por pieza. | ~150 Java + ~250 JS | Mismo resultado que la herramienta de la app sobre la misma pieza. |
| **F6 · Visor de G-code** | Capas en three.js desde el `.gcode`, deslizador y colores por tipo. | ~450 JS | Coincide con la vista de la app en un Benchy. |
| **F7 · Robustez** | Apagado por inactividad, fallos de token, `WifiLock`, batería con pantalla apagada, límite de `dataSync` en Android 15 (6 h/día). | ~150 | 10 min con pantalla apagada laminando desde la PC; consumo anotado. |

Total ≈ 4.000 líneas. F0 son 1–2 sesiones; F1+F2 (lo usable) 3–4 sesiones; F3–F6, 5–7 más.

## 5. Riesgos

| Riesgo | Mitigación |
|---|---|
| `Bed3D`/`arrange` necesitan contexto GL | F0 lo decide. Si hace falta, contexto EGL pbuffer 1×1 en `EngineThread` (sin pantalla). |
| Memoria: dos copias del motor + laminado grande | Medir en F0. `:engine` solo existe con el servidor encendido. |
| Perfiles editados a la vez en la app y en la web | `FileLock` + recarga por `mtime`; gana el último en guardar, con aviso. |
| Android congela o mata el proceso en segundo plano | Servicio en primer plano + `WifiLock`/`WakeLock`; se prueba en F7. |
| Seguridad | Solo LAN, token, apagado por defecto y por inactividad. Nunca exponer a internet. |

## 6. Decisiones tomadas

1. El servidor tiene **placa propia**, separada de la que se ve en la pantalla.
2. La rama `feature/local-server` se conserva como referencia (no se fusiona).
3. Prioridad tras F2: se hicieron las dos, cama 3D y ajustes completos.

## 7. Estado de implementación

Implementado en el árbol (F1–F7), sin commit. Lo que no se puede probar aquí está al final.

| Pieza | Archivo |
|---|---|
| Proceso aislado y arranque mínimo | `SliceBeam.java` (`ENGINE_PROCESS`, tareas reducidas, handler propio), `engine/EngineService.java`, manifest (`android:process=":engine"`) |
| Un solo hilo para todo lo nativo | `engine/EngineQueue.java` |
| Placa propia, presets y overrides | `engine/RemotePlate.java` |
| Rutas HTTP, token, subidas, job | `engine/HttpApi.java` (Java puro, sin `android.*`) |
| JSON propio (corre en la JVM) | `engine/Json.java` |
| Diagnóstico de crash nativo | `engine/EngineLog.java` (`ApplicationExitInfo` + log propio + marca de pánico) |
| Estado visible desde la app | `engine/EngineState.java` (latido en archivo, porque un `static` no cruza procesos) |
| Vista superior en PNG | `engine/PlateImage.java` |
| Ajustes → Servidor local | `fragment/SettingsFragment.java`, strings `Engine*` en `values*`. Entrada **con título** (las filas sin título solo se ven al desplegar su sección, que es por lo que no se encontraba), y dentro: estado con el **motivo del último fallo**, puerto editable, **todas** las IPv4 del móvil (WiFi primero), la URL con token y botones de **Encender/Apagar**, **Compartir**, **Copiar**, **Cambiar puerto**, **Nuevo token** y **Ver registro**. `EngineState` guarda el error del arranque para que la pantalla lo pueda explicar aunque el proceso ya haya muerto |
| Envío sin `BedFragment` | `utils/HostTransfer.java` (`sendFile` + `preparePayload` por ruta) |
| Web (sin build) | `assets/web/index.html`, `style.css`, `app.js`, `vendor/` (three r137 + STLLoader + OrbitControls + TransformControls) |
| Banco de pruebas | `tools/engine-harness/{Main,FakeEngine}.java`, `run.sh` — **49 comprobaciones, todas OK** |
| Prueba de la página | `tools/engine-harness/web-check.sh` + `web-check.py` (Chromium headless por CDP) — **16 comprobaciones, todas OK** |

Decisiones tomadas al implementar:

- **La web no reescribe los perfiles de la app.** Los ajustes y el preset elegido en el navegador se
  guardan en `files/engine_overrides.json` y solo afectan a lo que lamina el servidor. Dos procesos
  escribiendo `slic3r.ini` es justo cómo se pierden ajustes; el servidor sí *lee* el archivo (y recarga
  cuando cambia) para ver lo que se tocó en el teléfono.
- **Los ids de pieza son fijos**, no índices: borrar una pieza desplaza los índices del motor.
- **`409` antes de arrancar el trabajo** si la cama está vacía o no hay perfiles, en vez de aceptar y
  fallar después.
- **Si el laminado pasa de 3 minutos** se descarta el proceso del motor (`Engine.reboot`), porque una
  llamada nativa no se puede interrumpir; el servicio es `START_STICKY` para que vuelva solo y la web lo
  cuenta en *Registro*.
- **Aplanar queda fuera**: `flattenRotate` necesita un `GLModel` de superficie, que este proceso no
  tiene. Cortar, dividir, orientar, centrar y asignar extrusor sí están.

### Interfaz, herramientas y sincronía (segunda pasada)

- La página pasó a un layout de tres columnas como OrcaSlicer: barra de presets arriba, objetos y
  ajustes a la izquierda, cama en el centro, resultados/G-code/registro a la derecha.
- Herramientas de escritorio: arrastrar para mover en el plano de la cama, gizmo de mover/girar/escalar
  (M/R/S), *Orientar*/*Centrar*/*Dividir*/*Cortar*, menú contextual con clic derecho, **Supr** para
  borrar y ✕ en la lista de objetos.
- **Placa compartida app ↔ servidor** (`engine/PlateSync.java`): como dos procesos no pueden compartir un
  `Model` nativo, la placa viaja como `plate.3mf` + revisión en `files/plate/plate.json`
  (`{rev, source, ts}`). El que cambia algo publica con su origen; el otro aplica la revisión más nueva.
  En la app lo hace `BedFragment` cada 2,5 s (con una huella barata: nº de objetos + bbox) y no publica
  mientras haya un laminado en curso (`BedFragment.SLICES_RUNNING`, incrementado por las dos rutas de
  laminado). En el servidor lo hace `RemotePlate` al empezar y al terminar cada operación.
- **Ajustes compartidos de verdad**: `engine/EngineConfigMirror.java` lee `engine_overrides.json` (lo que
  se tocó en la web) y lo aplica a `LIVE_DIFF_PRINT/FILAMENT/PRINTER` de la app como cambios sin guardar:
  se ven en las pantallas de ajustes, se usan al laminar desde el móvil, y guardar el perfil sigue siendo
  decisión del usuario. En el otro sentido el servidor ya recargaba `slic3r.ini` por mtime, así que un
  perfil cambiado en el móvil aparece en la web.
- `HttpApi` responde con `Cache-Control: no-store`: Chrome reutilizaba `/api/status` y la lista de
  piezas se quedaba con la versión vieja después de borrar.

### Tercera pasada (fallos reportados)

- **Pieza duplicada**: la app reexportaba la placa que acababa de recibir, el servidor la importaba como
  otra pieza y volvía a empezar. Ahora, al aplicar una placa remota la app no publica durante 6 s
  (`plateSyncQuietUntil`) y nunca mientras no haya cambios propios.
- **El movimiento no se veía, la rotación sí**: `applyRemotePlate` usaba `loadModel(f)` con
  `preserveProjectLayout=false`, que reorganiza la cama y borra las posiciones. Ahora carga con
  `preserveProjectLayout=true`.
- **Laminar desde la web**: el motor escribe `files/plate/slice.json` (`rev`, `file`, `stats`) y la app
  carga ese G-code en su visor (`loadGCode`), con la misma previsualización e información.
- **Iconos** en todos los botones de la web (sprite SVG en `index.html`, sin dependencias) y en el
  diálogo de la app (iconos del propio proyecto).
- **Idioma**: `lang.js` con es/en, `data-i18n` en el HTML y selector en la barra superior; por defecto
  el idioma del móvil (`status.language`), persistido en `localStorage`.
- **Cama de la web**: el tamaño sale de `printable_area` del perfil de impresora, no de un 250×210 fijo;
  se redibuja al cambiar de perfil.
- **Diálogo de la app**: colores del tema (`textColorPrimary` / `textColorNegative`), botones con relieve
  (BeamButton + MaterialButton con borde e icono) y se descarta el diálogo anterior antes de abrir el
  nuevo, así no se apilan.

### Cuarta pasada

- **Copias fijas en la web**: la sincronía automática app → servidor fusionaba las dos camas (el servidor
  jalaba la placa del móvil antes de cada subida), así que el mismo modelo salía dos veces. Ahora la
  placa tiene **un solo dueño**: el servidor. La app la refleja (web → app automático) y publica la suya
  solo cuando el usuario pulsa **Enviar esta cama al servidor** en Ajustes → Servidor local (con acceso
  estático a la cama visible, `BedFragment.sendCurrentPlateToServer()`).
- **Ajustes traducidos**: `schemaJson` pasa las etiquetas, categorías, ayudas y valores de enum por
  `Slic3rLocalization` con el idioma que pide la página (`?lang=`), el mismo que el selector de la web.
- **Diálogo de la app**: una acción por fila a ancho completo (antes se cortaban las etiquetas), botón
  principal de acento y el resto MaterialButton con borde e icono, y al arrancar/reiniciar se muestra un
  diálogo con barra de progreso que espera a que el puerto responda (o avisa que no respondió).

### Quinta pasada: dos camas independientes y envío explícito

Intentar que la web y la app compartieran una sola cama (primero "el servidor manda", luego "la app
manda" con órdenes por archivo) fue la fuente de los clones, de las piezas centradas y del 3D vacío.
Se abandonó la sincronía continua:

- **La web tiene su cama** (en el proceso `:engine`) y **la app tiene la suya**. Ninguna sigue a la otra.
- La cama de la web se autoguarda en `files/plate/web_plate.3mf` + `web_plate.json` (piezas, ids,
  nombres) y se restaura al reiniciar el motor. En el navegador, `localStorage` (`orcam_ui`) guarda la
  pieza seleccionada, el modo del gizmo, la pestaña/búsqueda de ajustes y la cámara: F5 no pierde nada.
- **Web → móvil** (`POST /api/handoff/send`): publica `plate.3mf` (source `engine`) y deja
  `engine_overrides.json` al día. La app lo ve (`BedFragment.checkOfferFromWeb`, cada 2 s mientras la
  pestaña Vista está viva) y **pregunta** "Reemplazar / Ignorar". Al aceptar vacía su cama, carga el 3MF
  conservando la disposición y aplica perfiles + ediciones sin guardar (`EngineConfigMirror.applyNow`).
  La revisión atendida se guarda en `SharedPreferences("engine_sync")` para no repreguntar.
- **Móvil → web** (menú Archivo → "Enviar a la web"): el botón solo existe mientras hay una
  pestaña web abierta (`FileMenu` lo comprueba cada 2 s y reconstruye la lista). La pestaña avisa con `POST /api/session` cada 5 s (`files/plate/web_session.txt`,
  caduca a los 25 s; `?bye=1` al cerrar). La app escribe `plate.3mf` (source `app`) y `app_config.json`
  (ediciones sin guardar + presets elegidos). `/api/status` expone `incoming.waiting`; la web muestra
  "Cargar / Descartar" y, al cargar, reemplaza su cama (`/api/handoff/accept`) y toma los ajustes.
- Subidas: `XMLHttpRequest` con `upload.onprogress`; al llegar al 100 % la barra pasa a "procesando en el
  servidor" (indeterminada) y la pieza aparece en cuanto está lista, no al final del lote.
- Web: `Bed.reload()` ahora es una cola (dos recargas solapadas añadían la misma malla dos veces) y cada
  malla lleva una firma (`nombre|ext|n|bytes`) para no confundir ids reutilizados tras borrar.

- **Geometría real en la web**: el nativo no expone mallas, así que `ThreeMfReader` (Java puro) lee el
  3MF que exporta la app (formato PrusaSlicer: `3D/3dmodel.model` + `<build>`), aplica las transformaciones,
  y `RemotePlate.bakeAsStl` escribe un STL por objeto y lo vuelve a cargar: toda pieza que llega de un
  3MF/STEP/OBJ o del móvil se comporta desde entonces como un STL subido (misma malla en la página,
  mismo pipeline de transformaciones). Antes eran cajas ("se vuelve un cubo"). Si algo falla se conserva
  el objeto original y la web lo dibuja como caja.
- **Colocación sin reordenar**: subir una pieza ya no relanza el autoorganizado de toda la cama; `placeNew`
  la deja donde estaba si cabe y está libre, o en el hueco libre más cercano al centro. "Organizar" sigue
  siendo una acción explícita.
- **Ajustes por pestaña**: `schemaJson` filtra con `ConfigLists` (generada por `tools/gen_config_lists.py`
  desde `Preset.cpp`: 352 opciones de impresión, 123 de filamento, 154 de impresora). La búsqueda recorre
  el esquema (no el DOM), así que funciona con las categorías cerradas y sugiere la pestaña que sí tiene
  el resultado. El panel de preview de la cama se eliminó; queda el visor de G-code, que se carga solo
  al terminar de laminar.

Pruebas: `tools/engine-harness/run.sh` (86 comprobaciones; incluye ofrecer/aceptar/descartar y la
sesión web) y `web-check.sh` (50; incluye barra de subida, F5 y la pregunta del móvil).

Pendiente de verificación en un móvil (no hay ninguno conectado aquí):

1. Que `Bed3D` sin contexto GL organice de verdad (hay una rejilla de reserva si no).
2. Que el G-code laminado desde el servidor salga con el mismo `sha256` que el mismo trabajo en la app.
3. Que el proceso `:engine` aguante con la pantalla apagada (10 minutos) y cuánto consume.
4. Que el 3MF descargado lo acepte la impresora.
5. La batería y el límite diario de `dataSync` en Android 15.

Para diagnosticar el punto 1 si falla: `GET /api/log` desde la propia página (pestaña *Registro*).

