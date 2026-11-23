#!/usr/bin/env python3
"""Drives the real web page over CDP against the harness server (no phone needed).

Usage (from the repo root):

    tools/engine-harness/web-check.sh

The script assumes the harness server is on http://127.0.0.1:18090 and a headless Chromium with
--remote-debugging-port=9222 is already listening; `web-check.sh` starts both, runs this, and cleans up.
It clicks through the real UI and asserts the effect of each action, not just that the page loaded.
"""
import asyncio
import json
import sys
import urllib.request

import websockets

BASE = "http://127.0.0.1:18090"
TOKEN = "webtoken"


async def main():
    targets = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json"))
    page = next(t for t in targets if t["type"] == "page")
    ws_url = page["webSocketDebuggerUrl"]
    results = []

    def check(name, ok, detail=""):
        results.append((name, ok, detail))
        print(("  ok   " if ok else "  FAIL ") + name + (("  -> " + str(detail)) if detail else ""))

    async with websockets.connect(ws_url, max_size=64 * 1024 * 1024) as ws:
        counter = {"id": 0}

        async def call(method, params=None):
            counter["id"] += 1
            msg_id = counter["id"]
            await ws.send(json.dumps({"id": msg_id, "method": method, "params": params or {}}))
            while True:
                raw = await ws.recv()
                data = json.loads(raw)
                if data.get("id") == msg_id:
                    if "error" in data:
                        raise RuntimeError(data["error"])
                    return data.get("result", {})

        async def evaluate(expr, await_promise=True):
            result = await call("Runtime.evaluate", {
                "expression": expr, "awaitPromise": await_promise,
                "returnByValue": True, "userGesture": True
            })
            if "exceptionDetails" in result:
                raise RuntimeError(result["exceptionDetails"].get("text")
                                   + " " + str(result["exceptionDetails"].get("exception", {}).get("description", "")))
            return result.get("result", {}).get("value")

        await call("Page.enable")
        await call("Runtime.enable")
        await call("Page.navigate", {"url": BASE + "/?t=" + TOKEN})
        await asyncio.sleep(3)

        booted = await evaluate("typeof State !== 'undefined' && !!State.status")
        check("boot sin errores", booted, booted)
        check("barra superior con perfiles", await evaluate(
            "document.querySelectorAll('#presetPrinter option').length + document.querySelectorAll('#presetPrint option').length > 0"), True)
        columns = await evaluate("getComputedStyle(document.getElementById('app')).gridTemplateColumns.split(' ').length")
        check("layout de tres columnas", columns == 3, columns)

        icons = await evaluate("document.querySelectorAll('button svg.i, a.button svg.i').length")
        check("los botones llevan icono", icons > 10, icons)
        check("selector de idioma presente", await evaluate(
            "!!document.getElementById('langSelect')"), True)
        check("cama del perfil, no un valor inventado", await evaluate(
            "document.getElementById('plateInfo').textContent"), "Cama 220 × 220 mm")

        # --- Ajustes: pestaña, categoría y edición
        await evaluate("document.querySelector('#cfgTabs button[data-list=print]').click()")
        await asyncio.sleep(0.6)
        await evaluate("document.querySelector('#configTree details').open = true")
        await asyncio.sleep(0.4)
        fields = await evaluate("document.querySelectorAll('#configTree .field').length")
        check("los ajustes se pintan al abrir la categoría", fields > 0, fields)

        await evaluate("""(() => {
            const row = document.querySelector('#configTree .field[data-key="layer_height"]');
            const input = row.querySelector('input');
            input.value = '0.16';
            input.dispatchEvent(new Event('change'));
            return input.value;
        })()""")
        await asyncio.sleep(1.2)
        saved = await evaluate("fetch('/api/config/print',{headers:{'X-Orca-Token':'" + TOKEN + "'}}).then(r=>r.json()).then(j=>j.values.layer_height)")
        check("el ajuste editado llega al motor", saved == "0.16", saved)

        # --- Idioma: cambiar a inglés y volver
        await evaluate("document.getElementById('langSelect').value='en';"
                       "document.getElementById('langSelect').dispatchEvent(new Event('change'))")
        await asyncio.sleep(0.4)
        english = await evaluate("document.querySelector('#cfgTabs button[data-list=print]').textContent")
        check("el selector traduce la interfaz", english == "Print", english)
        await evaluate("document.getElementById('langSelect').value='es';"
                       "document.getElementById('langSelect').dispatchEvent(new Event('change'))")
        await asyncio.sleep(0.3)

        # --- Subida y lista de objetos
        await evaluate("""(async () => {
            const bytes = new Uint8Array(3000);
            for (let i = 0; i < bytes.length; i++) bytes[i] = i % 251;
            const file = new File([bytes], 'desde-web.stl', {type: 'application/octet-stream'});
            await uploadFiles([file]);
            return true;
        })()""")
        await asyncio.sleep(1.5)
        objects = await evaluate("document.querySelectorAll('#objectList .object').length")
        check("la pieza subida aparece en la lista de objetos", objects >= 1, objects)

        # --- Cama 3D: malla, selección y gizmo
        meshes = await evaluate("Bed.meshes.size")
        check("la cama 3D tiene la malla", meshes >= 1, meshes)
        await evaluate("document.querySelector('#objectList .object').click()")
        await asyncio.sleep(0.3)
        check("seleccionar en la lista engancha el gizmo", await evaluate("!!Bed.gizmo.object"), True)
        marked = await evaluate("document.querySelectorAll('#objectList .object.selected').length")
        check("la fila queda marcada como seleccionada", marked == 1, marked)

        # --- Mover la pieza (lo que hace el arrastre, por la misma ruta)
        dragged = await evaluate("""(async () => {
            const id = State.status.parts[0].id;
            await Bed.pushTransform(id, {translate: [45, 55, 0]});
            return (State.status.parts[0].translate || []).join(',');
        })()""")
        check("mover la pieza desde la cama", dragged == "45,55,0", dragged)

        # --- Menú contextual y herramientas
        await evaluate("showContext(100, 100, State.status.parts[0].id)")
        labels = await evaluate("Array.from(document.querySelectorAll('#contextMenu button')).map(b=>b.textContent).join('|')")
        check("menú contextual con herramientas", "Eliminar" in (labels or ""), labels)
        await evaluate("hideContext()")

        await evaluate("document.querySelector('#toolCenter').click()")
        await asyncio.sleep(0.8)
        moved = await evaluate("(State.status.parts[0].translate||[]).join(',')")
        check("herramienta centrar", moved == "110,110,0", moved)

        # --- Laminar desde la barra superior
        await evaluate("document.querySelector('#sliceTop').click()")
        job = None
        for _ in range(40):
            await asyncio.sleep(0.3)
            job = await evaluate("fetch('/api/job',{headers:{'X-Orca-Token':'" + TOKEN + "'}}).then(r=>r.json())")
            if job and job.get("state") in ("done", "error", "timeout"):
                break
        check("laminado terminado desde la barra", job and job.get("state") == "done",
              job and job.get("state"))
        await asyncio.sleep(1.0)
        text_time = await evaluate("document.getElementById('stTime').textContent")
        check("la tarjeta de resultado se rellena", text_time != "—", text_time)
        check("sha256 visible",
              len(await evaluate("document.getElementById('stSha').textContent") or "") > 40)

        # --- Visor de G-code en el panel derecho: se carga solo al terminar de laminar
        for _ in range(40):
            await asyncio.sleep(0.3)
            if await evaluate("Gcode.loaded"):
                break
        check("visor de G-code carga capas", bool(await evaluate("Gcode.loaded")), True)
        layers = await evaluate("document.getElementById('layerLabel').textContent")
        check("etiqueta de capa", "/" in (layers or ""), layers)

        # --- Registro
        await evaluate("document.querySelector('#reloadLog').click()")
        await asyncio.sleep(0.8)
        log_text = await evaluate("document.getElementById('logBox').textContent")
        check("registro visible", "fake log" in (log_text or ""), (log_text or "")[:30])

        # --- Ajustes: cada pestaña muestra lo suyo y la búsqueda no depende de lo desplegado
        check("el preview de la cama ya no existe", await evaluate(
            "!document.getElementById('platePreview') && !document.getElementById('tabsToggle')"), True)
        check("el visor de G-code sigue visible", await evaluate(
            "!document.getElementById('gcodeView').classList.contains('hidden')"), True)

        async def settings_tab(name):
            await evaluate("document.querySelector('#cfgTabs button[data-list=%s]').click()" % name)
            await asyncio.sleep(0.7)

        async def category_names():
            return await evaluate("Array.from(document.querySelectorAll('#configTree details summary')).map(s => s.textContent.replace(/ \\(.*/, ''))")

        await settings_tab("print")
        print_cats = await category_names()
        await settings_tab("filament")
        filament_cats = await category_names()
        await settings_tab("printer")
        printer_cats = await category_names()
        check("las pestañas cambian el contenido",
              len({tuple(print_cats), tuple(filament_cats), tuple(printer_cats)}) == 3,
              "%s | %s | %s" % (print_cats, filament_cats, printer_cats))
        check("la pestaña activa se marca", await evaluate(
            "document.querySelector('#cfgTabs button.active').dataset.list") == "printer", "printer")

        await settings_tab("print")
        await evaluate("document.querySelectorAll('#configTree details').forEach(d => d.open = false)")
        await evaluate("""(() => {
          const box = document.getElementById('configSearch');
          box.value = 'outer wall'; box.dispatchEvent(new Event('input'));
        })()""")
        await asyncio.sleep(0.8)
        found = await evaluate("Array.from(document.querySelectorAll('#configTree .field')).map(f => f.dataset.key)")
        check("buscar encuentra en categorías sin desplegar", found == ["outer_wall_speed"], found)
        check("el resultado se ve (no está oculto)", await evaluate(
            "(() => { const f = document.querySelector('#configTree .field'); return !!f && f.offsetParent !== null; })()"), True)

        await evaluate("""(() => {
          const box = document.getElementById('configSearch');
          box.value = 'bed temp'; box.dispatchEvent(new Event('input'));
        })()""")
        await asyncio.sleep(1.0)
        hint = await evaluate("Array.from(document.querySelectorAll('#configTree .cfg-suggest button')).map(b => b.textContent)")
        check("sin resultados aquí: sugiere la pestaña que sí lo tiene", len(hint or []) == 1 and "Filamento" in hint[0], hint)
        await evaluate("document.querySelector('#configTree .cfg-suggest button').click()")
        await asyncio.sleep(0.9)
        found = await evaluate("Array.from(document.querySelectorAll('#configTree .field')).map(f => f.dataset.key)")
        check("el botón lleva a la pestaña con el resultado", found == ["hot_plate_temp"], found)

        await evaluate("""(() => {
          const box = document.getElementById('configSearch');
          box.value = ''; box.dispatchEvent(new Event('input'));
        })()""")
        await asyncio.sleep(0.8)
        check("al borrar la búsqueda vuelve la lista por categorías", await evaluate(
            "document.getElementById('configTree').dataset.mode") == "tree", "tree")
        await settings_tab("print")

        # --- Sesión web: el móvil sabe que hay una pestaña abierta
        import os
        shared = "/tmp/orcam-engine-harness"
        check("la pestaña avisa de su sesión", os.path.exists(shared + "/browser_open"), "browser_open")

        # --- Subida con barra de progreso
        await evaluate("""(() => {
          window.__ups = [];
          const original = showUpload;
          showUpload = (...args) => { window.__ups.push(args.slice(0, 3)); return original(...args); };
        })()""")
        await evaluate("""(async () => {
          const body = new Uint8Array(3 * 1024 * 1024);
          const header = new TextEncoder().encode('solid big\\n');
          body.set(header, 0);
          await uploadFiles([new File([body], 'grande.stl')]);
        })()""")
        ups = await evaluate("window.__ups")
        percents = [u[1] for u in ups if u[1] is not None]
        check("la barra de subida avanza", len(ups) >= 2 and any(p and p > 0 for p in percents), "%d eventos" % len(ups))
        check("fase 'procesando' tras enviar los bytes", any(u[2] is True for u in ups), True)
        check("la barra se oculta al terminar", await evaluate(
            "document.getElementById('uploadBar').classList.contains('hidden')"), True)
        extra = await evaluate("(State.status.parts || []).map(p => p.name)")
        check("la pieza subida con barra queda en la cama", "grande.stl" in (extra or []), extra)
        await evaluate("""(async () => {
          const big = State.status.parts.find(p => p.name === 'grande.stl');
          if (big) await API.del('/api/parts/' + big.id);
          await loadStatus(); await Bed.reload();
        })()""")

        # --- El estado de la vista sobrevive a F5
        part_id = await evaluate("State.status.parts[0].id")
        await evaluate("selectPart(%d); Bed.setMode('rotate'); setView('top'); " % part_id +
                       "document.getElementById('configSearch').value = 'velocidad'; " +
                       "document.getElementById('configSearch').dispatchEvent(new Event('input'));")
        await asyncio.sleep(0.6)
        cam_before = await evaluate("Bed.camera.position.toArray()")
        await call("Page.navigate", {"url": BASE + "/?t=" + TOKEN})
        await asyncio.sleep(3.2)
        check("F5: la pieza sigue seleccionada", await evaluate("State.selected") == part_id,
              await evaluate("State.selected"))
        check("F5: el modo del gizmo se conserva", await evaluate("Bed.mode") == "rotate", await evaluate("Bed.mode"))
        check("F5: el buscador de ajustes se conserva", await evaluate(
            "document.getElementById('configSearch').value") == "velocidad", "velocidad")
        cam_after = await evaluate("Bed.camera.position.toArray()")
        check("F5: la cámara queda donde estaba",
              all(abs(a - b) < 0.5 for a, b in zip(cam_before, cam_after)), cam_after)
        check("F5: la cama sigue mostrando la pieza", await evaluate("Bed.meshes.size") == 1,
              await evaluate("Bed.meshes.size"))

        # --- El móvil envía su cama: la web pregunta, no carga sola
        offer_file = shared + "/phone_offer"
        open(offer_file, "w").close()
        shown = False
        for _ in range(25):
            await asyncio.sleep(0.3)
            shown = await evaluate("!document.getElementById('offer').classList.contains('hidden')")
            if shown:
                break
        check("aparece la pregunta cuando el móvil envía", shown, shown)
        name_before = await evaluate("State.status.parts[0].name")
        check("la cama web no cambió sola", name_before != "Móvil 1", name_before)
        await evaluate("document.getElementById('offerDismiss').click()")
        await asyncio.sleep(0.8)
        check("descartar oculta la pregunta", await evaluate(
            "document.getElementById('offer').classList.contains('hidden')"), True)
        check("descartar no cambia la cama", await evaluate("State.status.parts[0].name") == name_before,
              name_before)

        open(offer_file, "w").close()
        for _ in range(25):
            await asyncio.sleep(0.3)
            if await evaluate("!document.getElementById('offer').classList.contains('hidden')"):
                break
        await evaluate("window.confirm = () => true; document.getElementById('offerLoad').click()")
        loaded = ""
        for _ in range(20):
            await asyncio.sleep(0.3)
            loaded = await evaluate("(State.status.parts[0] || {}).name")
            if loaded == "Móvil 1":
                break
        check("cargar reemplaza la cama por la del móvil", loaded == "Móvil 1", loaded)
        check("una sola pieza, sin copias", await evaluate("State.status.parts.length") == 1,
              await evaluate("State.status.parts.length"))
        check("una sola malla en la escena", await evaluate("Bed.meshes.size") == 1,
              await evaluate("Bed.meshes.size"))

        # --- Enviar al móvil
        await evaluate("document.getElementById('toPhoneBtn').click()")
        await asyncio.sleep(0.8)
        toast_text = await evaluate("document.getElementById('toast').textContent")
        check("enviar al móvil avisa", "Enviado" in (toast_text or "") or "Sent" in (toast_text or ""), toast_text)

        # --- Borrar desde la lista de objetos
        await evaluate("document.querySelector('#objectList .object .kill').click()")
        remaining = -1
        for _ in range(20):
            await asyncio.sleep(0.3)
            remaining = await evaluate("(State.status && State.status.parts) ? State.status.parts.length : 'sin status'")
            if remaining == 0:
                break

        check("eliminar desde la lista", remaining == 0, remaining)

    failed = [r for r in results if not r[1]]
    print("\n%d ok, %d fallos" % (len(results) - len(failed), len(failed)))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
