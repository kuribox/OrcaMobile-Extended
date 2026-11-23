'use strict';

/* Translations for the local server page. Keep the keys in sync with the `data-i18n` attributes in
 * index.html: a missing key falls back to the Spanish text baked into the page. */

const I18N = {
  es: {
    'app.title': 'OrcaM — Servidor local',
    'preset.printer': 'Impresora',
    'preset.process': 'Proceso',
    'preset.filament': 'Filamento',
    'conn.connecting': 'conectando…',
    'conn.ready': '{n} objeto · listo',
    'conn.empty': 'cama vacía',
    'conn.noProfiles': 'sin perfiles en el móvil',
    'conn.closed': 'app cerrada',
    'conn.offline': 'sin conexión: {msg}',
    'action.slice': 'Laminar',
    'action.slicing': 'Laminando…',
    'action.add': 'Añadir piezas',
    'action.send': 'Enviar',
    'action.print': 'Imprimir',
    'action.loadGcode': 'Cargar G-code',
    'action.reload': 'Recargar',
    'panel.objects': 'Objetos',
    'panel.settings': 'Ajustes',
    'panel.preview': 'Vista del G-code',
    'panel.job': 'Trabajo',
    'panel.layers': 'Capas',
    'panel.log': 'Registro',
    'cfg.print': 'Impresión',
    'cfg.filament': 'Filamento',
    'cfg.printer': 'Impresora',
    'cfg.search': 'Buscar…',
    'cfg.loading': 'Cargando ajustes…',
    'cfg.noResults': 'Sin resultados para «{q}» en {tab}.',
    'cfg.moreResults': '… y {n} más: afina la búsqueda.',
    'cfg.inTab': '{n} en {tab}',
    'cfg.error': 'No se pudieron cargar los ajustes: {msg}',
    'tool.move': 'Mover',
    'tool.rotate': 'Girar',
    'tool.scale': 'Escalar',
    'tool.orient': 'Orientar',
    'tool.center': 'Centrar',
    'tool.split': 'Dividir',
    'tool.cut': 'Cortar',
    'tool.arrange': 'Organizar',
    'tool.delete': 'Eliminar',
    'view.top': 'Vista superior',
    'view.front': 'Vista frontal',
    'view.iso': 'Isométrica',
    'hint.bed': 'Arrastra una pieza para moverla · clic derecho para el menú · Supr borra · rueda para zoom',
    'hint.drop': 'Suelta los archivos para añadirlos a la cama',
    'objects.empty': 'Arrastra un STL/3MF a la ventana o pulsa +',
    'objects.noSelection': 'Selecciona una pieza primero',
    'objects.deleted': 'Pieza eliminada',
    'objects.deleteFailed': 'No se pudo eliminar: {msg}',
    'objects.added': '{name} añadido',
    'upload.sending': 'Subiendo {name}',
    'upload.processing': 'Procesando {name} en el servidor…',
    'upload.count': '{i} de {n}',
    'handoff.send': 'Enviar al móvil',
    'handoff.sendHint': 'Copia esta cama y los ajustes a la app del móvil',
    'handoff.sent': 'Enviado. El móvil te preguntará si reemplaza su cama.',
    'handoff.sendFailed': 'No se pudo enviar: {msg}',
    'handoff.empty': 'La cama está vacía: añade un modelo primero.',
    'handoff.offer': 'El móvil te envió su cama y sus ajustes.',
    'handoff.load': 'Cargar',
    'handoff.dismiss': 'Descartar',
    'handoff.loaded': 'Cama y ajustes del móvil cargados.',
    'handoff.loadFailed': 'No se pudo cargar lo del móvil: {msg}',
    'handoff.confirm': 'Esto reemplaza la cama y los ajustes de la web por los del móvil. ¿Continuar?',
    'objects.uploading': 'Subiendo {name}…',
    'objects.uploadFailed': 'Error con {name}: {msg}',
    'job.idle': 'Sin trabajo',
    'job.slicing': 'Laminando… {p}%',
    'job.done': 'Terminado',
    'job.error': 'Error: {msg}',
    'job.timeout': 'Pasó del tiempo y el motor se reinició. Inténtalo otra vez.',
    'job.time': 'Tiempo',
    'job.weight': 'Material',
    'job.layers': 'Capas',
    'job.speed': 'Velocidad',
    'job.layerHeight': 'Capa media',
    'job.size': 'Tamaño',
    'job.sliced': 'Laminado terminado',
    'job.sliceFailed': 'No se pudo laminar: {msg}',
    'job.sending': 'Enviando…',
    'job.sent': 'Enviado',
    'job.sendError': 'Error: {msg}',
    'plate.bed': 'Cama {w} × {d} mm',
    'ctx.orient': 'Orientar plano',
    'ctx.center': 'Centrar en la cama',
    'ctx.split': 'Dividir en partes',
    'ctx.cut': 'Cortar por Z…',
    'ctx.delete': 'Eliminar',
    'ctx.arrange': 'Organizar la cama',
    'ctx.top': 'Vista superior',
    'ctx.iso': 'Vista isométrica',
    'toast.arranged': 'Cama organizada',
    'toast.toolOk': 'Listo: {tool}',
    'toast.toolFailed': 'No se pudo {tool}: {msg}',
    'toast.transformFailed': 'No se pudo transformar: {msg}',
    'toast.settingsSaved': 'Ajustes aplicados',
    'toast.settingsFailed': 'No se pudieron guardar: {msg}',
    'toast.presetFailed': 'No se pudo cambiar el perfil: {msg}',
    'toast.cutInvalid': 'Altura no válida',
    'toast.cutDone': 'Cortado a {z} mm',
    'toast.gcodeFailed': 'No se pudo cargar el G-code: {msg}',
    'toast.logFailed': 'No se pudo leer el registro: {msg}',
    'cut.prompt': 'Altura de corte en Z (mm desde la cama):',
    'token.prompt': 'Token de acceso (Ajustes → Servidor local, en el móvil)',
    'gcode.downloading': 'descargando…',
    'gcode.parsing': 'analizando {size}…',
    'gcode.empty': 'el G-code no tiene extrusión',
    'gcode.none': 'no hay G-code laminado',
    'gcode.summary': '{layers} capas · {segments} segmentos',
    'gcode.layer': 'capa {n}/{total} · z {z} mm',
    'error.badResponse': 'respuesta inválida: {msg}',
    'error.notReady': 'no está listo'
  },
  en: {
    'app.title': 'OrcaM — Local server',
    'preset.printer': 'Printer',
    'preset.process': 'Process',
    'preset.filament': 'Filament',
    'conn.connecting': 'connecting…',
    'conn.ready': '{n} object · ready',
    'conn.empty': 'empty plate',
    'conn.noProfiles': 'no profiles on the phone',
    'conn.closed': 'app closed',
    'conn.offline': 'offline: {msg}',
    'action.slice': 'Slice',
    'action.slicing': 'Slicing…',
    'action.add': 'Add models',
    'action.send': 'Send',
    'action.print': 'Print',
    'action.loadGcode': 'Load G-code',
    'action.reload': 'Reload',
    'panel.objects': 'Objects',
    'panel.settings': 'Settings',
    'panel.preview': 'G-code view',
    'panel.job': 'Job',
    'panel.layers': 'Layers',
    'panel.log': 'Log',
    'cfg.print': 'Print',
    'cfg.filament': 'Filament',
    'cfg.printer': 'Printer',
    'cfg.search': 'Search…',
    'cfg.loading': 'Loading settings…',
    'cfg.noResults': 'No results for “{q}” in {tab}.',
    'cfg.moreResults': '… and {n} more: narrow the search.',
    'cfg.inTab': '{n} in {tab}',
    'cfg.error': 'Could not load the settings: {msg}',
    'tool.move': 'Move',
    'tool.rotate': 'Rotate',
    'tool.scale': 'Scale',
    'tool.orient': 'Lay flat',
    'tool.center': 'Center',
    'tool.split': 'Split',
    'tool.cut': 'Cut',
    'tool.arrange': 'Arrange',
    'tool.delete': 'Delete',
    'view.top': 'Top view',
    'view.front': 'Front view',
    'view.iso': 'Isometric',
    'hint.bed': 'Drag a part to move it · right click for the menu · Del deletes · wheel zooms',
    'hint.drop': 'Drop the files to add them to the plate',
    'objects.empty': 'Drag an STL/3MF into the window or press +',
    'objects.noSelection': 'Select a part first',
    'objects.deleted': 'Part removed',
    'objects.deleteFailed': 'Could not delete: {msg}',
    'objects.added': '{name} added',
    'upload.sending': 'Uploading {name}',
    'upload.processing': 'Processing {name} on the server…',
    'upload.count': '{i} of {n}',
    'handoff.send': 'Send to phone',
    'handoff.sendHint': 'Copies this plate and the settings to the phone app',
    'handoff.sent': 'Sent. The phone will ask whether to replace its plate.',
    'handoff.sendFailed': 'Could not send: {msg}',
    'handoff.empty': 'The plate is empty: add a model first.',
    'handoff.offer': 'The phone sent you its plate and settings.',
    'handoff.load': 'Load',
    'handoff.dismiss': 'Dismiss',
    'handoff.loaded': 'Plate and settings from the phone loaded.',
    'handoff.loadFailed': 'Could not load what the phone sent: {msg}',
    'handoff.confirm': 'This replaces the web plate and settings with the phone\'s. Continue?',
    'objects.uploading': 'Uploading {name}…',
    'objects.uploadFailed': 'Failed with {name}: {msg}',
    'job.idle': 'No job',
    'job.slicing': 'Slicing… {p}%',
    'job.done': 'Finished',
    'job.error': 'Error: {msg}',
    'job.timeout': 'It took too long and the engine restarted. Try again.',
    'job.time': 'Time',
    'job.weight': 'Material',
    'job.layers': 'Layers',
    'job.speed': 'Speed',
    'job.layerHeight': 'Avg. layer',
    'job.size': 'Size',
    'job.sliced': 'Slice finished',
    'job.sliceFailed': 'Could not slice: {msg}',
    'job.sending': 'Sending…',
    'job.sent': 'Sent',
    'job.sendError': 'Error: {msg}',
    'plate.bed': 'Bed {w} × {d} mm',
    'ctx.orient': 'Lay flat',
    'ctx.center': 'Center on bed',
    'ctx.split': 'Split into parts',
    'ctx.cut': 'Cut at Z…',
    'ctx.delete': 'Delete',
    'ctx.arrange': 'Arrange the plate',
    'ctx.top': 'Top view',
    'ctx.iso': 'Isometric view',
    'toast.arranged': 'Plate arranged',
    'toast.toolOk': 'Done: {tool}',
    'toast.toolFailed': 'Could not {tool}: {msg}',
    'toast.transformFailed': 'Could not transform: {msg}',
    'toast.settingsSaved': 'Settings applied',
    'toast.settingsFailed': 'Could not save: {msg}',
    'toast.presetFailed': 'Could not switch the profile: {msg}',
    'toast.cutInvalid': 'Invalid height',
    'toast.cutDone': 'Cut at {z} mm',
    'toast.gcodeFailed': 'Could not load the G-code: {msg}',
    'toast.logFailed': 'Could not read the log: {msg}',
    'cut.prompt': 'Cut height in Z (mm from the bed):',
    'token.prompt': 'Access token (Settings → Local server on the phone)',
    'gcode.downloading': 'downloading…',
    'gcode.parsing': 'parsing {size}…',
    'gcode.empty': 'the G-code has no extrusion',
    'gcode.none': 'there is no sliced G-code',
    'gcode.summary': '{layers} layers · {segments} segments',
    'gcode.layer': 'layer {n}/{total} · z {z} mm',
    'error.badResponse': 'bad response: {msg}',
    'error.notReady': 'not ready'
  }
};

let CURRENT_LANG = 'es';

function normalizeLang(tag) {
  if (!tag) return '';
  const lower = String(tag).toLowerCase();
  if (lower.startsWith('es')) return 'es';
  if (lower.startsWith('en')) return 'en';
  return '';
}

function t(key, params) {
  const table = I18N[CURRENT_LANG] || I18N.es;
  let text = table[key];
  if (text === undefined) text = I18N.es[key];
  if (text === undefined) return key;
  if (params) {
    Object.keys(params).forEach(name => {
      text = text.split('{' + name + '}').join(String(params[name]));
    });
  }
  return text;
}

function applyLang(lang) {
  CURRENT_LANG = normalizeLang(lang) || 'es';
  document.documentElement.lang = CURRENT_LANG;
  document.querySelectorAll('[data-i18n]').forEach(node => {
    node.textContent = t(node.dataset.i18n);
  });
  document.querySelectorAll('[data-i18n-title]').forEach(node => {
    node.title = t(node.dataset.i18nTitle);
  });
  document.querySelectorAll('[data-i18n-placeholder]').forEach(node => {
    node.placeholder = t(node.dataset.i18nPlaceholder);
  });
  const select = document.getElementById('langSelect');
  if (select) select.value = CURRENT_LANG;
  try {
    localStorage.setItem('orcam_lang', CURRENT_LANG);
  } catch (e) {
    // private mode: no persistence, the selector still works
  }
}
