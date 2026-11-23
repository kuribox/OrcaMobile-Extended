'use strict';

/* OrcaM local server page: the PC drives the slicer that runs on the phone.
 * Layout follows OrcaSlicer: presets on top, objects + settings left, plate centre, results right. */

const API = {
  token: '',
  async req(path, options) {
    const opts = options || {};
    opts.headers = Object.assign({'X-Orca-Token': API.token}, opts.headers || {});
    const response = await fetch(path, opts);
    if (response.status === 401) {
      askToken();
      throw new Error('token');
    }
    return response;
  },
  async json(path, options) {
    const response = await this.req(path, options);
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch (e) {
      throw new Error(t('error.badResponse', {msg: text.slice(0, 200)}));
    }
    if (!response.ok) {
      const message = data && (data.error || data.message) ? (data.error || data.message) : ('HTTP ' + response.status);
      throw new Error(message);
    }
    return data;
  },
  post(path, body) {
    return this.json(path, {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: body === undefined ? '' : JSON.stringify(body)
    });
  },
  del(path) {
    return this.json(path, {method: 'DELETE'});
  }
};

const State = {
  status: null,
  config: {print: null, filament: null, printer: null},
  schema: {print: null, filament: null, printer: null},
  dirty: {print: {}, filament: {}, printer: {}},
  configList: 'print',
  selected: null,
  pollTimer: null,
  syncTimer: null,
  configRender: 0,
  uploading: false,
  offerRev: 0
};

// ---------------------------------------------------------------- remembered view state
// What is on screen survives F5: selected part, tab, search text, gizmo mode and the camera.
const UiState = {
  key: 'orcam_ui',
  load() {
    try { return JSON.parse(localStorage.getItem(this.key) || '{}') || {}; } catch (e) { return {}; }
  },
  save(patch) {
    try {
      localStorage.setItem(this.key, JSON.stringify(Object.assign(this.load(), patch)));
    } catch (e) { /* storage full or blocked: the page still works */ }
  }
};

// ---------------------------------------------------------------- helpers

function $(id) { return document.getElementById(id); }

function toast(message, isError) {
  const box = $('toast');
  box.textContent = message;
  box.className = 'toast show' + (isError ? ' error' : '');
  clearTimeout(box._timer);
  box._timer = setTimeout(() => { box.className = 'toast'; }, 4000);
}

function fmtDuration(seconds) {
  if (!seconds || seconds <= 0) return '—';
  const h = Math.floor(seconds / 3600);
  const m = Math.round((seconds % 3600) / 60);
  return (h > 0 ? h + ' h ' : '') + m + ' min';
}

function fmtBytes(bytes) {
  if (!bytes) return '—';
  if (bytes > 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + ' MB';
  return Math.round(bytes / 1024) + ' KB';
}

function num(value, digits) {
  if (value === undefined || value === null || Number.isNaN(value)) return '—';
  return Number(value).toFixed(digits === undefined ? 1 : digits);
}

function escapeHtml(text) {
  return String(text).replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c]));
}

function askToken() {
  const given = window.prompt(t('token.prompt'));
  if (given) {
    API.token = given.trim();
    localStorage.setItem('orcam_token', API.token);
    location.reload();
  }
}

// ---------------------------------------------------------------- status

async function loadStatus() {
  State.status = await API.json('/api/status');
  renderStatus();
  return State.status;
}

function renderStatus() {
  const status = State.status;
  if (!status) return;
  const conn = $('connState');
  if (status.ready) {
    conn.textContent = t('conn.ready', {n: status.parts.length});
    conn.className = 'pill live';
  } else {
    const reasons = {
      no_model: t('conn.empty'),
      no_profiles: t('conn.noProfiles'),
      app_closed: t('conn.closed')
    };
    conn.textContent = reasons[status.reason] || status.reason;
    conn.className = 'pill' + (status.reason === 'no_profiles' ? ' bad' : '');
  }
  renderOffer(status);
  renderObjects(status);
  renderPresets(status);
  renderJob(status.job);
  if (Bed.ready) Bed.sync(status);
  if (State.selected !== null && !status.parts.some(p => p.id === State.selected)) {
    State.selected = null;
    $('bedSelection').textContent = '';
  }
}

function renderObjects(status) {
  const list = $('objectList');
  list.innerHTML = '';
  if (!status.parts.length) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    empty.textContent = t('objects.empty');
    list.appendChild(empty);
    return;
  }
  status.parts.forEach(part => {
    const row = document.createElement('div');
    row.className = 'object' + (State.selected === part.id ? ' selected' : '');
    const size = part.bbox
      ? num(part.bbox.max[0] - part.bbox.min[0], 0) + '×' + num(part.bbox.max[1] - part.bbox.min[1], 0)
        + '×' + num(part.bbox.max[2] - part.bbox.min[2], 0)
      : '—';
    row.innerHTML = '<span class="name">' + escapeHtml(part.name) + '</span>'
      + '<span class="meta">' + size + ' mm</span>'
      + (part.source ? '' : '<span class="meta" title="sin archivo en el servidor">·</span>');
    const kill = document.createElement('button');
    kill.className = 'kill';
    kill.innerHTML = '<svg class="i"><use href="#i-delete"/></svg>';
    kill.title = t('tool.delete');
    kill.addEventListener('click', event => {
      event.stopPropagation();
      removePart(part.id);
    });
    row.appendChild(kill);
    row.addEventListener('click', () => selectPart(part.id));
    row.addEventListener('contextmenu', event => {
      event.preventDefault();
      selectPart(part.id);
      showContext(event.clientX, event.clientY, part.id);
    });
    list.appendChild(row);
  });
}

function renderPresets(status) {
  if (!status.presets) return;
  fillSelect($('presetPrinter'), status.presets.printers, status.presets.selected.printer);
  fillSelect($('presetPrint'), status.presets.prints, status.presets.selected.print);
  fillSelect($('presetFilament'), status.presets.filaments, status.presets.selected.filament);
  const bed = status.bed || [250, 210, 250];
  $('plateInfo').textContent = t('plate.bed', {w: num(bed[0], 0), d: num(bed[1], 0)})
    + (status.lastError ? ' · ' + status.lastError : '');
}

function fillSelect(select, values, current) {
  const previous = select.value;
  select.innerHTML = '';
  (values || []).forEach(value => {
    const option = document.createElement('option');
    option.value = value;
    option.textContent = value;
    select.appendChild(option);
  });
  const wanted = current || previous;
  if (wanted && (values || []).indexOf(wanted) >= 0) select.value = wanted;
}

// ---------------------------------------------------------------- parts

async function selectPart(id) {
  State.selected = id;
  UiState.save({selected: id});
  renderObjects(State.status);
  const part = (State.status.parts || []).find(p => p.id === id);
  $('bedSelection').textContent = part ? part.name : '';
  Bed.select(id);
}

async function removePart(id) {
  try {
    await API.del('/api/parts/' + id);
    Bed.forget(id);
    if (State.selected === id) State.selected = null;
    await loadStatus();
    toast(t('objects.deleted'));
  } catch (e) {
    toast(t('objects.deleteFailed', {msg: e.message}), true);
  }
}

function showUpload(text, percent, busy) {
  const bar = $('uploadBar');
  bar.classList.remove('hidden');
  bar.classList.toggle('busy', !!busy);
  $('uploadText').textContent = text;
  $('uploadPct').textContent = busy || percent === null ? '' : Math.round(percent) + '%';
  $('uploadFill').style.width = busy ? '' : Math.max(0, Math.min(100, percent || 0)) + '%';
}

function hideUpload() {
  $('uploadBar').classList.add('hidden');
}

/** PUTs one file and reports how much has left the browser; fetch cannot do that. */
function putWithProgress(file, onProgress, onSent) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', '/api/parts/' + encodeURIComponent(file.name));
    xhr.setRequestHeader('X-Orca-Token', API.token);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = event => {
      if (event.lengthComputable) onProgress(event.loaded / event.total * 100);
    };
    // The bytes are all on the phone; the server still has to parse and place the model.
    xhr.upload.onload = () => onSent();
    xhr.onload = () => {
      let data = null;
      try { data = xhr.responseText ? JSON.parse(xhr.responseText) : null; } catch (e) { data = null; }
      if (xhr.status === 401) { askToken(); reject(new Error('token')); return; }
      if (xhr.status >= 200 && xhr.status < 300) resolve(data);
      else reject(new Error((data && (data.error || data.message)) || ('HTTP ' + xhr.status)));
    };
    xhr.onerror = () => reject(new Error(t('conn.offline', {msg: ''})));
    xhr.ontimeout = () => reject(new Error('timeout'));
    xhr.send(file);
  });
}

async function uploadFiles(files) {
  const list = Array.from(files);
  if (!list.length) return;
  State.uploading = true;
  for (let i = 0; i < list.length; i++) {
    const file = list[i];
    const prefix = list.length > 1 ? t('upload.count', {i: i + 1, n: list.length}) + ' · ' : '';
    try {
      showUpload(prefix + t('upload.sending', {name: file.name}), 0, false);
      await putWithProgress(file,
        percent => showUpload(prefix + t('upload.sending', {name: file.name}), percent, false),
        () => showUpload(prefix + t('upload.processing', {name: file.name}), null, true));
      toast(t('objects.added', {name: file.name}));
      // Show each model as soon as it is in, instead of after the whole batch.
      await loadStatus();
      await Bed.reload();
    } catch (e) {
      if (e.message === 'token') break;
      toast(t('objects.uploadFailed', {name: file.name, msg: e.message}), true);
    }
  }
  State.uploading = false;
  hideUpload();
  await loadStatus().catch(() => {});
  Bed.reload();
}

function initUpload() {
  const input = $('fileInput');
  $('addBtn').addEventListener('click', () => input.click());
  input.addEventListener('change', () => {
    if (input.files) uploadFiles(input.files);
    input.value = '';
  });

  const overlay = $('dropOverlay');
  let depth = 0;
  window.addEventListener('dragenter', event => {
    event.preventDefault();
    depth++;
    overlay.classList.remove('hidden');
  });
  window.addEventListener('dragover', event => event.preventDefault());
  window.addEventListener('dragleave', event => {
    event.preventDefault();
    if (--depth <= 0) {
      depth = 0;
      overlay.classList.add('hidden');
    }
  });
  window.addEventListener('drop', event => {
    event.preventDefault();
    depth = 0;
    overlay.classList.add('hidden');
    if (event.dataTransfer && event.dataTransfer.files) uploadFiles(event.dataTransfer.files);
  });
}

// ---------------------------------------------------------------- 3D bed

const Bed = {
  scene: null,
  camera: null,
  renderer: null,
  controls: null,
  gizmo: null,
  meshes: new Map(),
  bedGroup: null,
  ready: false,
  mode: 'translate',
  dragging: false,
  dragPart: null,
  dragPlane: null,
  dragOffset: null,
  pending: false,

  init() {
    const host = $('bedView');
    this.scene = new THREE.Scene();
    this.scene.background = new THREE.Color(0x1b1f23);
    this.camera = new THREE.PerspectiveCamera(45, 1, 1, 5000);
    this.camera.up.set(0, 0, 1);
    this.camera.position.set(240, -240, 200);

    this.renderer = new THREE.WebGLRenderer({antialias: true});
    this.renderer.setPixelRatio(window.devicePixelRatio || 1);
    host.appendChild(this.renderer.domElement);

    this.controls = new THREE.OrbitControls(this.camera, this.renderer.domElement);
    this.controls.enableDamping = true;
    this.controls.dampingFactor = 0.15;
    this.controls.addEventListener('end', () => saveCamera());

    this.gizmo = new THREE.TransformControls(this.camera, this.renderer.domElement);
    this.gizmo.addEventListener('dragging-changed', event => {
      this.dragging = event.value;
      this.controls.enabled = !event.value;
    });
    this.gizmo.addEventListener('mouseUp', () => this.commitTransform());
    this.scene.add(this.gizmo);

    this.scene.add(new THREE.AmbientLight(0xffffff, 0.6));
    const key = new THREE.DirectionalLight(0xffffff, 0.85);
    key.position.set(140, -170, 260);
    this.scene.add(key);
    const fill = new THREE.DirectionalLight(0x9ab4ff, 0.30);
    fill.position.set(-190, 150, -70);
    this.scene.add(fill);

    this.raycaster = new THREE.Raycaster();
    this.dragOffset = new THREE.Vector3();
    const canvas = this.renderer.domElement;
    canvas.addEventListener('pointerdown', event => this.onPointerDown(event));
    canvas.addEventListener('pointermove', event => this.onPointerMove(event));
    canvas.addEventListener('pointerup', event => this.onPointerUp(event));
    canvas.addEventListener('contextmenu', event => this.onContextMenu(event));

    const loop = () => {
      requestAnimationFrame(loop);
      this.controls.update();
      this.renderer.render(this.scene, this.camera);
    };
    loop();
    this.ready = true;
    this.resize();
    window.addEventListener('resize', () => this.resize());
  },

  resize() {
    if (!this.ready) return;
    const host = $('bedView');
    const width = host.clientWidth || 800;
    const height = host.clientHeight || 420;
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(width, height, false);
  },

  buildBed(bed) {
    if (this.bedGroup) this.scene.remove(this.bedGroup);
    const group = new THREE.Group();
    const wide = bed && bed[0] > 10 ? bed[0] : 250;
    const deep = bed && bed[1] > 10 ? bed[1] : 210;

    const plate = new THREE.Mesh(
      new THREE.PlaneGeometry(wide, deep),
      new THREE.MeshStandardMaterial({color: 0x22262b, roughness: 0.96, metalness: 0})
    );
    plate.position.set(wide / 2, deep / 2, -0.3);
    plate.name = 'plate';
    group.add(plate);

    const points = [];
    const step = 10;
    for (let x = 0; x <= wide; x += step) points.push(x, 0, 0, x, deep, 0);
    for (let y = 0; y <= deep; y += step) points.push(0, y, 0, wide, y, 0);
    const grid = new THREE.BufferGeometry();
    grid.setAttribute('position', new THREE.Float32BufferAttribute(points, 3));
    group.add(new THREE.LineSegments(grid, new THREE.LineBasicMaterial({
      color: 0x343b43, transparent: true, opacity: 0.9
    })));

    this.scene.add(group);
    this.bedGroup = group;

    const span = Math.max(wide, deep);
    this.camera.position.set(span * 0.95, -span * 0.95, span * 0.78);
    this.controls.target.set(wide / 2, deep / 2, 10);
    this.controls.update();
  },

  /** Pulls the plate from the server, reusing meshes and re-applying the reported transforms. */
  async sync(status) {
    const shape = (status.bed || []).map(v => Math.round(v)).join('x');
    if (!this.bedGroup || this.bedShape !== shape) {
      this.bedShape = shape;
      this.buildBed(status.bed);
    }
    await this.reload();
    this.applyTransforms();
    // A count on screen: "0 mallas" is a clue, not a mystery.
    const withoutFile = (status.parts || []).filter(p => !p.source).length;
    const info = document.getElementById('plateInfo');
    if (info) {
      info.dataset.meshes = this.meshes.size + ' mallas' + (withoutFile ? ' · ' + withoutFile + ' sin archivo' : '');
      info.textContent = info.textContent.split(' · ')[0] + ' · ' + info.dataset.meshes;
    }
  },

  /** Calls queue up and run one after another: two overlapping reloads used to add the same part twice. */
  reload() {
    this.reloadChain = (this.reloadChain || Promise.resolve())
      .then(() => this.reloadNow())
      .catch(() => {});
    return this.reloadChain;
  },

  partSignature(part) {
    return [part.name, part.ext, part.count || 1, part.bytes || 0].join('|');
  },

  async reloadNow() {
    if (!State.status) return;
    const parts = State.status.parts || [];
    const living = new Map(parts.map(part => [part.id, this.partSignature(part)]));
    for (const [id, mesh] of Array.from(this.meshes.entries())) {
      // Gone, or the id now belongs to a different part (ids are reused after a delete).
      if (!living.has(id) || mesh.userData.signature !== living.get(id)) this.forget(id);
    }
    for (const part of parts) {
      if (!this.meshes.has(part.id)) await this.loadPart(part);
    }
  },

  forget(id) {
    const mesh = this.meshes.get(id);
    if (!mesh) return;
    if (this.gizmo.object === mesh) this.gizmo.detach();
    this.scene.remove(mesh);
    if (mesh.geometry) mesh.geometry.dispose();
    this.meshes.delete(id);
  },

  async loadPart(part) {
    let geometry = null;
    let realGeometry = false;
    if ((part.ext || '').toLowerCase() === 'stl') {
      try {
        const response = await API.req('/api/parts/' + part.id + '/source');
        if (response.ok) {
          const buffer = await response.arrayBuffer();
          geometry = new THREE.STLLoader().parse(buffer);
          realGeometry = !!geometry;
        }
      } catch (e) {
        geometry = null;
      }
    }
    if (!geometry) {
      // No file on the server side: a box the size of the part still lets you select and move it.
      const box = part.bbox || {};
      const min = Array.isArray(box.min) ? box.min : [0, 0, 0];
      const max = Array.isArray(box.max) ? box.max : [10, 10, 10];
      const size = [max[0] - min[0], max[1] - min[1], max[2] - min[2]].map(v => {
        const value = Number(v);
        return Number.isFinite(value) && value > 0.5 ? value : 10;
      });
      geometry = new THREE.BoxGeometry(size[0], size[1], size[2]);
      geometry.translate(size[0] / 2, size[1] / 2, size[2] / 2);
    }
    part.hasGeometry = realGeometry;
    // Another call may have added this part while the file was downloading: never add it twice.
    if (this.meshes.has(part.id)) {
      geometry.dispose();
      return;
    }
    const material = new THREE.MeshStandardMaterial({color: 0xf0a046, roughness: 0.55, metalness: 0.05});
    const mesh = new THREE.Mesh(geometry, material);
    mesh.userData.partId = part.id;
    mesh.userData.partName = part.name;
    mesh.userData.signature = this.partSignature(part);
    // Centre the geometry once, so mesh.position is the middle of the object.
    const box3 = new THREE.Box3().setFromBufferAttribute(geometry.attributes.position);
    const centre = box3.getCenter(new THREE.Vector3());
    geometry.translate(-centre.x, -centre.y, -centre.z);
    this.scene.add(mesh);
    this.meshes.set(part.id, mesh);
  },

  applyTransforms() {
    if (!State.status) return;
    State.status.parts.forEach(part => {
      const mesh = this.meshes.get(part.id);
      if (!mesh) return;
      if (this.dragging && this.dragPart === part.id) return;
      const box = part.bbox;
      const translate = part.translate || [0, 0, 0];
      const rotate = part.rotate || [0, 0, 0];
      const scale = part.scale || [1, 1, 1];
      const hasBox = box && Array.isArray(box.min) && Array.isArray(box.max);
      const centre = hasBox
        ? [(box.min[0] + box.max[0]) / 2, (box.min[1] + box.max[1]) / 2, (box.min[2] + box.max[2]) / 2]
        : translate;
      if (!centre.every(v => Number.isFinite(v))) return;
      mesh.scale.set(scale[0] || 1, scale[1] || 1, scale[2] || 1);
      mesh.rotation.set(THREE.MathUtils.degToRad(rotate[0]), THREE.MathUtils.degToRad(rotate[1]),
        THREE.MathUtils.degToRad(rotate[2]));
      mesh.position.set(centre[0], centre[1], centre[2]);
      mesh.updateMatrixWorld();
    });
  },

  select(id) {
    const mesh = this.meshes.get(id);
    if (!mesh) return;
    if (this.gizmo.object !== mesh) this.gizmo.attach(mesh);
  },

  pointerToRay(event) {
    const rect = this.renderer.domElement.getBoundingClientRect();
    const pointer = new THREE.Vector2(
      ((event.clientX - rect.left) / rect.width) * 2 - 1,
      -((event.clientY - rect.top) / rect.height) * 2 + 1
    );
    this.raycaster.setFromCamera(pointer, this.camera);
    return this.raycaster;
  },

  hit(event) {
    const hits = this.pointerToRay(event).intersectObjects(Array.from(this.meshes.values()), false);
    return hits.length ? hits[0] : null;
  },

  onPointerDown(event) {
    if (event.button !== 0) return;
    if (this.gizmo.axis) return;
    const hit = this.hit(event);
    if (!hit) {
      this.deselect();
      return;
    }
    const id = hit.object.userData.partId;
    selectPart(id);

    // Left-drag moves the part on the bed plane, the way OrcaSlicer does it.
    if (this.mode === 'translate') {
      const plane = new THREE.Plane(new THREE.Vector3(0, 0, 1), -hit.object.position.z);
      const point = new THREE.Vector3();
      if (!this.raycaster.ray.intersectPlane(plane, point)) return;
      this.dragging = true;
      this.dragPart = id;
      this.dragPlane = plane;
      this.dragOffset.copy(hit.object.position).sub(point);
      this.controls.enabled = false;
      this.gizmo.detach();
    }
  },

  onPointerMove(event) {
    if (!this.dragging || this.dragPart === null) return;
    const mesh = this.meshes.get(this.dragPart);
    if (!mesh) return;
    const point = new THREE.Vector3();
    if (!this.pointerToRay(event).ray.intersectPlane(this.dragPlane, point)) return;
    point.add(this.dragOffset);
    mesh.position.set(point.x, point.y, mesh.position.z);
  },

  async onPointerUp() {
    if (!this.dragging || this.dragPart === null) {
      this.dragging = false;
      return;
    }
    const id = this.dragPart;
    const mesh = this.meshes.get(id);
    this.dragging = false;
    this.dragPart = null;
    this.controls.enabled = true;
    if (!mesh) return;
    await this.pushTransform(id, {
      translate: [mesh.position.x, mesh.position.y, mesh.position.z]
    });
    this.select(id);
  },

  onContextMenu(event) {
    event.preventDefault();
    const hit = this.hit(event);
    if (hit) {
      selectPart(hit.object.userData.partId);
      showContext(event.clientX, event.clientY, hit.object.userData.partId);
    } else {
      showContext(event.clientX, event.clientY, null);
    }
  },

  deselect() {
    State.selected = null;
    this.gizmo.detach();
    $('bedSelection').textContent = '';
    renderObjects(State.status);
  },

  async pushTransform(id, transform) {
    try {
      await API.post('/api/parts/' + id + '/transform', transform);
      await loadStatus();
      this.applyTransforms();
    } catch (e) {
      toast(t('toast.transformFailed', {msg: e.message}), true);
    }
  },

  async commitTransform() {
    const mesh = this.gizmo.object;
    if (!mesh) return;
    await this.pushTransform(mesh.userData.partId, {
      translate: [mesh.position.x, mesh.position.y, mesh.position.z],
      rotate: [
        THREE.MathUtils.radToDeg(mesh.rotation.x),
        THREE.MathUtils.radToDeg(mesh.rotation.y),
        THREE.MathUtils.radToDeg(mesh.rotation.z)
      ],
      scale: [mesh.scale.x, mesh.scale.y, mesh.scale.z]
    });
  },

  setMode(mode) {
    this.mode = mode;
    UiState.save({mode});
    this.gizmo.setMode(mode);
    ['translate', 'rotate', 'scale'].forEach(name => {
      const button = $('mode' + name.charAt(0).toUpperCase() + name.slice(1));
      if (button) button.classList.toggle('active', name === mode);
    });
  }
};

// ---------------------------------------------------------------- context menu

function showContext(x, y, partId) {
  const menu = $('contextMenu');
  menu.innerHTML = '';
  const add = (label, handler, danger) => {
    const button = document.createElement('button');
    button.textContent = label;
    if (danger) button.className = 'danger';
    button.addEventListener('click', () => {
      hideContext();
      handler();
    });
    menu.appendChild(button);
  };
  const sep = () => {
    const line = document.createElement('div');
    line.className = 'sep';
    menu.appendChild(line);
  };

  if (partId !== null) {
    add(t('ctx.orient'), () => runTool('orient', partId));
    add(t('ctx.center'), () => runTool('center', partId));
    add(t('ctx.split'), () => runTool('split', partId));
    add(t('ctx.cut'), () => cutPart(partId));
    sep();
    add(t('ctx.delete'), () => removePart(partId), true);
  } else {
    add(t('ctx.arrange'), () => runTool('arrange', null));
    add(t('ctx.top'), () => setView('top'));
    add(t('ctx.iso'), () => setView('iso'));
  }
  menu.style.left = Math.min(x, window.innerWidth - 190) + 'px';
  menu.style.top = Math.min(y, window.innerHeight - 220) + 'px';
  menu.classList.remove('hidden');
}

function hideContext() {
  $('contextMenu').classList.add('hidden');
}

// ---------------------------------------------------------------- tools

async function runTool(tool, partId) {
  const id = partId !== undefined ? partId : State.selected;
  try {
    if (tool === 'arrange') {
      await API.post('/api/arrange');
      toast(t('toast.arranged'));
    } else {
      if (id === null || id === undefined) {
        toast(t('objects.noSelection'), true);
        return;
      }
      await API.post('/api/parts/' + id + '/' + tool, {});
      toast(t('toast.toolOk', {tool: tool}));
    }
    await loadStatus();
    // Split and cut change the object count: reload the meshes, not just their transforms.
    await Bed.reload();
    Bed.applyTransforms();
  } catch (e) {
    toast(t('toast.toolFailed', {tool: tool, msg: e.message}), true);
  }
}

async function cutPart(id) {
  const value = window.prompt(t('cut.prompt'), '5');
  if (value === null) return;
  const z = parseFloat(value);
  if (Number.isNaN(z)) {
    toast(t('toast.cutInvalid'), true);
    return;
  }
  try {
    await API.post('/api/parts/' + id + '/cut', {z: z, keepUpper: 1, keepLower: 1});
    await loadStatus();
    await Bed.reload();
    Bed.applyTransforms();
    toast(t('toast.cutDone', {z: z}));
  } catch (e) {
    toast(t('toast.toolFailed', {tool: 'cut', msg: e.message}), true);
  }
}

function saveCamera() {
  if (!Bed.camera || !Bed.controls) return;
  clearTimeout(saveCamera.timer);
  saveCamera.timer = setTimeout(() => {
    UiState.save({cam: {
      pos: Bed.camera.position.toArray(),
      target: Bed.controls.target.toArray()
    }});
  }, 250);
}

function restoreCamera(ui) {
  if (!ui.cam || !Array.isArray(ui.cam.pos) || !Array.isArray(ui.cam.target)) return;
  if (![...ui.cam.pos, ...ui.cam.target].every(v => Number.isFinite(v))) return;
  Bed.camera.position.fromArray(ui.cam.pos);
  Bed.controls.target.fromArray(ui.cam.target);
  Bed.controls.update();
}

function setView(kind) {
  const bed = (State.status && State.status.bed) || [250, 210, 250];
  const target = Bed.controls.target;
  if (kind === 'top') {
    Bed.camera.position.set(target.x, target.y, Math.max(bed[0], bed[1]) * 1.35);
  } else if (kind === 'front') {
    Bed.camera.position.set(target.x, -Math.max(bed[0], bed[1]) * 1.25, target.z + 30);
  } else {
    Bed.camera.position.set(bed[0] * 0.95, -bed[1] * 1.05, Math.max(bed[0], bed[1]) * 0.78);
  }
  Bed.controls.update();
  saveCamera();
}

function initBedUi() {
  Bed.init();
  $('modeTranslate').addEventListener('click', () => Bed.setMode('translate'));
  $('modeRotate').addEventListener('click', () => Bed.setMode('rotate'));
  $('modeScale').addEventListener('click', () => Bed.setMode('scale'));
  $('toolOrient').addEventListener('click', () => runTool('orient'));
  $('toolCenter').addEventListener('click', () => runTool('center'));
  $('toolSplit').addEventListener('click', () => runTool('split'));
  $('toolCut').addEventListener('click', () => {
    if (State.selected === null) {
      toast(t('objects.noSelection'), true);
      return;
    }
    cutPart(State.selected);
  });
  $('arrangeBtn').addEventListener('click', () => runTool('arrange'));
  $('deleteBtn').addEventListener('click', () => {
    if (State.selected === null) {
      toast(t('objects.noSelection'), true);
      return;
    }
    removePart(State.selected);
  });
  $('viewTop').addEventListener('click', () => setView('top'));
  $('viewFront').addEventListener('click', () => setView('front'));
  $('viewIso').addEventListener('click', () => setView('iso'));

  document.addEventListener('click', event => {
    if (!event.target.closest('#contextMenu')) hideContext();
  });
  document.addEventListener('keydown', event => {
    const tag = document.activeElement ? document.activeElement.tagName : '';
    if (tag === 'INPUT' || tag === 'SELECT') return;
    if (event.key === 'Delete' || event.key === 'Backspace') {
      if (State.selected !== null) {
        event.preventDefault();
        removePart(State.selected);
      }
    } else if (event.key === 'm' || event.key === 'M') {
      Bed.setMode('translate');
    } else if (event.key === 'r' || event.key === 'R') {
      Bed.setMode('rotate');
    } else if (event.key === 's' || event.key === 'S') {
      Bed.setMode('scale');
    } else if (event.key === 'Escape') {
      hideContext();
    }
  });
}

// ---------------------------------------------------------------- settings

async function loadSchema(list) {
  if (State.schema[list]) return State.schema[list];
  const [schema, values] = await Promise.all([
    API.json('/api/config/schema?list=' + list + '&lang=' + CURRENT_LANG),
    API.json('/api/config/' + list)
  ]);
  State.schema[list] = schema;
  State.config[list] = values.values;
  State.dirty[list] = {};
  return schema;
}

async function renderConfig(list) {
  State.configList = list;
  UiState.save({configList: list});
  document.querySelectorAll('#cfgTabs button').forEach(button => {
    button.classList.toggle('active', button.dataset.list === list);
  });
  const tree = $('configTree');
  // Typing in the search box repaints on every pause: only show "loading" when something is loading.
  if (!State.schema[list]) tree.innerHTML = '<div class="empty">' + t('cfg.loading') + '</div>';
  const token = ++State.configRender;
  try {
    const schema = await loadSchema(list);
    // A faster click on another tab (or a new search) already took over: do not paint over it.
    if (token !== State.configRender) return;
    const needle = searchNeedle();
    if (needle) {
      renderSearchResults(list, schema, needle);
    } else {
      renderAccordion(list, schema);
    }
  } catch (e) {
    if (token !== State.configRender) return;
    tree.innerHTML = '<div class="empty">' + escapeHtml(t('cfg.error', {msg: e.message})) + '</div>';
  }
}

function renderAccordion(list, schema) {
  const tree = $('configTree');
  tree.dataset.mode = 'tree';
  tree.innerHTML = '';
  schema.categories.forEach(category => {
    const details = document.createElement('details');
    const summary = document.createElement('summary');
    summary.textContent = category.name + ' (' + category.options.length + ')';
    details.appendChild(summary);
    let rendered = false;
    details.addEventListener('toggle', () => {
      if (!details.open || rendered) return;
      rendered = true;
      category.options.forEach(option => details.appendChild(buildField(list, option)));
    });
    tree.appendChild(details);
  });
}

function buildField(list, option) {
  const row = document.createElement('div');
  row.className = 'field';
  row.dataset.key = option.key;
  row.dataset.search = (option.key + ' ' + option.label + ' ' + option.tooltip).toLowerCase();

  const name = document.createElement('div');
  name.className = 'name';
  name.textContent = option.label || option.key;
  name.title = (option.key || '') + (option.tooltip ? ' — ' + option.tooltip : '');

  let input;
  const value = State.config[list][option.key];
  if (option.type === 'BOOL' || option.type === 'BOOLS') {
    input = document.createElement('input');
    input.type = 'checkbox';
    input.checked = value === '1' || value === 'true';
  } else if (option.enumValues && option.enumValues.length
      && (option.type === 'ENUM' || option.type === 'STRING')) {
    input = document.createElement('select');
    option.enumValues.forEach((enumValue, index) => {
      const choice = document.createElement('option');
      choice.value = enumValue;
      choice.textContent = option.enumLabels && option.enumLabels[index]
        ? option.enumLabels[index] : enumValue;
      if (enumValue === value) choice.selected = true;
      input.appendChild(choice);
    });
  } else if (option.type === 'INT' || option.type === 'FLOAT' || option.type === 'PERCENT'
      || option.type === 'FLOAT_OR_PERCENT') {
    input = document.createElement('input');
    input.type = 'number';
    input.step = option.type === 'INT' ? '1' : 'any';
    if (option.min > -1e30 && option.min < 1e30) input.min = option.min;
    if (option.max > -1e30 && option.max < 1e30) input.max = option.max;
    input.value = value === undefined ? '' : value;
  } else {
    input = document.createElement('input');
    input.type = 'text';
    input.value = value === undefined ? '' : value;
  }

  input.addEventListener('change', () => {
    const next = input.type === 'checkbox' ? (input.checked ? '1' : '0') : input.value;
    if (next === State.config[list][option.key]) {
      delete State.dirty[list][option.key];
      row.classList.remove('changed');
    } else {
      State.dirty[list][option.key] = next;
      row.classList.add('changed');
    }
    scheduleConfigSave(list);
  });

  row.appendChild(name);
  row.appendChild(input);
  return row;
}

function searchNeedle() {
  return $('configSearch').value.trim().toLowerCase();
}

function optionMatches(option, categoryName, needle) {
  const haystack = [option.key, option.label, option.fullLabel, option.tooltip, categoryName]
    .filter(Boolean).join(' ').toLowerCase();
  // Every word has to appear, in any order: "wall speed" finds "Outer wall speed".
  return needle.split(/\s+/).every(word => haystack.indexOf(word) >= 0);
}

const SEARCH_LIMIT = 250;

/**
 * Searches the schema, not the page: a category nobody has opened yet is searched too, and the hits are
 * shown straight away (grouped by category) instead of being hidden inside collapsed lists.
 */
function renderSearchResults(list, schema, needle) {
  const tree = $('configTree');
  tree.dataset.mode = 'search';
  tree.innerHTML = '';
  let shown = 0;
  let total = 0;
  const groups = [];
  schema.categories.forEach(category => {
    const hits = category.options.filter(option => optionMatches(option, category.name, needle));
    total += hits.length;
    if (hits.length) groups.push({name: category.name, hits});
  });
  groups.forEach(group => {
    const box = document.createElement('div');
    box.className = 'cfg-group';
    const head = document.createElement('div');
    head.className = 'cfg-group-head';
    head.textContent = group.name + ' (' + group.hits.length + ')';
    box.appendChild(head);
    group.hits.forEach(option => {
      if (shown >= SEARCH_LIMIT) return;
      shown++;
      box.appendChild(buildField(list, option));
    });
    tree.appendChild(box);
  });
  if (!total) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    empty.textContent = t('cfg.noResults', {q: $('configSearch').value.trim(), tab: t('cfg.' + list)});
    tree.appendChild(empty);
    suggestOtherTabs(list, needle, tree);
  } else if (total > shown) {
    const more = document.createElement('div');
    more.className = 'empty';
    more.textContent = t('cfg.moreResults', {n: total - shown});
    tree.appendChild(more);
  }
}

/** Nothing here: say which other tab has it, with a button to go there. */
async function suggestOtherTabs(list, needle, tree) {
  const token = State.configRender;
  const row = document.createElement('div');
  row.className = 'cfg-suggest';
  tree.appendChild(row);
  for (const other of ['print', 'filament', 'printer']) {
    if (other === list) continue;
    try {
      const schema = await loadSchema(other);
      if (token !== State.configRender) return;
      let count = 0;
      schema.categories.forEach(category => {
        count += category.options.filter(option => optionMatches(option, category.name, needle)).length;
      });
      if (!count) continue;
      const button = document.createElement('button');
      button.className = 'ghost';
      button.textContent = t('cfg.inTab', {n: count, tab: t('cfg.' + other)});
      button.addEventListener('click', () => renderConfig(other));
      row.appendChild(button);
    } catch (e) { /* the other tabs are only a hint */ }
  }
}

function applySearch() {
  // Typing is cheap, painting is not: wait for a pause.
  clearTimeout(applySearch.timer);
  applySearch.timer = setTimeout(() => renderConfig(State.configList), 120);
}

let saveTimer = null;
function scheduleConfigSave(list) {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => saveConfig(list), 600);
}

async function saveConfig(list) {
  const values = State.dirty[list];
  if (!values || !Object.keys(values).length) return;
  try {
    await API.json('/api/config/' + list, {
      method: 'PUT',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify(values)
    });
    Object.assign(State.config[list], values);
    State.dirty[list] = {};
    document.querySelectorAll('#configTree .field.changed').forEach(row => row.classList.remove('changed'));
    toast(t('toast.settingsSaved'));
  } catch (e) {
    toast(t('toast.settingsFailed', {msg: e.message}), true);
  }
}

function initConfigUi() {
  document.querySelectorAll('#cfgTabs button').forEach(button => {
    button.addEventListener('click', () => renderConfig(button.dataset.list));
  });
  $('configSearch').addEventListener('input', () => {
    UiState.save({search: $('configSearch').value});
    applySearch();
  });

  ['printer', 'print', 'filament'].forEach(kind => {
    const id = 'preset' + kind.charAt(0).toUpperCase() + kind.slice(1);
    $(id).addEventListener('change', async event => {
      try {
        await API.post('/api/presets/select', {list: kind, title: event.target.value});
        State.schema = {print: null, filament: null, printer: null};
        State.config = {print: null, filament: null, printer: null};
        await loadStatus();
        await renderConfig(State.configList);
      } catch (e) {
        toast(t('toast.presetFailed', {msg: e.message}), true);
      }
    });
  });
}

// ---------------------------------------------------------------- job

function renderJob(job) {
  if (!job) return;
  $('jobBar').style.width = Math.max(0, Math.min(100, job.progress || 0)) + '%';
  const label = $('jobState');
  if (job.state === 'slicing') {
    label.textContent = t('job.slicing', {p: job.progress || 0})
      + (job.message ? ' · ' + job.message : '');
  } else if (job.state === 'done') {
    label.textContent = t('job.done');
  } else if (job.state === 'error') {
    label.textContent = t('job.error', {msg: job.error});
  } else if (job.state === 'timeout') {
    label.textContent = t('job.timeout');
  } else {
    label.textContent = t('job.idle');
  }
  if (job.stats) renderStats(job.stats);
}

function renderStats(stats) {
  $('stTime').textContent = fmtDuration(stats.seconds);
  $('stWeight').textContent = stats.grams ? num(stats.grams, 1) + ' g' : '—';
  $('stLayers').textContent = stats.layers || '—';
  $('stSpeed').textContent = stats.averageSpeed ? num(stats.averageSpeed, 1) + ' mm/s' : '—';
  $('stHeight').textContent = stats.layerHeight ? num(stats.layerHeight, 2) + ' mm' : '—';
  $('stBytes').textContent = fmtBytes(stats.bytes);
  $('stSha').textContent = stats.sha256 ? ('sha256 ' + stats.sha256) : '';
  const token = encodeURIComponent(API.token);
  $('dlGcode').href = '/api/gcode?t=' + token;
  $('dlPackage').href = '/api/package?t=' + token;
}

async function pollJob() {
  try {
    const job = await API.json('/api/job');
    renderJob(job);
    if (job.state === 'done') {
      await loadStatus();
      toast(t('job.sliced'));
      $('sliceTop').disabled = false;
      setSliceLabel();
      // The right panel is the G-code view now: show the result without another click.
      Gcode.load().catch(e => { $('gcodeStatus').textContent = e.message; });
      return;
    }
    if (job.state === 'error' || job.state === 'timeout') {
      $('sliceTop').disabled = false;
      setSliceLabel();
      loadStatus().catch(() => {});
      return;
    }
  } catch (e) {
    // keep polling: after a restart the engine answers again in a moment
  }
  State.pollTimer = setTimeout(pollJob, 800);
}

function setSliceLabel(busy) {
  const button = $('sliceTop');
  const span = button.querySelector('span');
  span.textContent = t(busy ? 'action.slicing' : 'action.slice');
}

function initJobUi() {
  $('sliceTop').addEventListener('click', async () => {
    $('sliceTop').disabled = true;
    setSliceLabel(true);
    try {
      await API.post('/api/slice');
      pollJob();
    } catch (e) {
      toast(t('job.sliceFailed', {msg: e.message}), true);
      $('sliceTop').disabled = false;
      setSliceLabel();
    }
  });

  const send = async (print) => {
    $('sendResult').textContent = t('job.sending');
    try {
      const data = await API.json('/api/send?print=' + (print ? 1 : 0) + '&format=3mf', {method: 'POST'});
      $('sendResult').textContent = data.message || t('job.sent');
    } catch (e) {
      $('sendResult').textContent = t('job.sendError', {msg: e.message});
    }
  };
  $('sendBtn').addEventListener('click', () => send(false));
  $('sendPrintBtn').addEventListener('click', () => send(true));
}

// ---------------------------------------------------------------- g-code viewer

const Gcode = {
  scene: null,
  camera: null,
  renderer: null,
  controls: null,
  dim: null,
  highlight: null,
  offsets: [],
  positions: [],
  ready: false,
  loaded: false,

  init() {
    const host = $('gcodeView');
    this.scene = new THREE.Scene();
    this.scene.background = new THREE.Color(0x1b1f23);
    this.camera = new THREE.PerspectiveCamera(45, 1, 1, 8000);
    this.camera.up.set(0, 0, 1);
    this.camera.position.set(260, -260, 220);

    this.renderer = new THREE.WebGLRenderer({antialias: true});
    this.renderer.setPixelRatio(window.devicePixelRatio || 1);
    host.appendChild(this.renderer.domElement);

    this.controls = new THREE.OrbitControls(this.camera, this.renderer.domElement);
    this.controls.enableDamping = true;

    const loop = () => {
      requestAnimationFrame(loop);
      this.controls.update();
      this.renderer.render(this.scene, this.camera);
    };
    loop();
    this.ready = true;
    this.resize();
    window.addEventListener('resize', () => this.resize());
  },

  resize() {
    if (!this.ready) return;
    const host = $('gcodeView');
    const width = host.clientWidth || 300;
    const height = host.clientHeight || 190;
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(width, height, false);
  },

  async load() {
    $('gcodeStatus').textContent = t('gcode.downloading');
    const response = await API.req('/api/gcode');
    if (!response.ok) throw new Error(t('gcode.none'));
    const text = await response.text();
    $('gcodeStatus').textContent = t('gcode.parsing', {size: fmtBytes(text.length)});
    await new Promise(resolve => setTimeout(resolve, 20));

    const positions = [];
    const colors = [];
    const layers = [];
    let layer = 0;
    let x = 0, y = 0, z = 0, e = 0;
    let type = 'perimeter';
    const palette = {
      perimeter: 0xf0a046, external: 0xffd166, infill: 0x6ba8ff, solid: 0x9b8cff,
      support: 0x6b7a8f, bridge: 0xff6b6b, skirt: 0x59c1b0, other: 0xc0c6cf
    };
    const lines = text.split('\n');
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (line.charCodeAt(0) === 59) {
        if (line.indexOf('LAYER_CHANGE') >= 0) layer++;
        else if (line.indexOf('TYPE:') >= 0) {
          const value = line.substring(line.indexOf(':') + 1).trim().toLowerCase();
          type = value.indexOf('outer') >= 0 ? 'external'
            : value.indexOf('wall') >= 0 || value.indexOf('perimeter') >= 0 ? 'perimeter'
            : value.indexOf('infill') >= 0 ? 'infill'
            : value.indexOf('solid') >= 0 ? 'solid'
            : value.indexOf('support') >= 0 ? 'support'
            : value.indexOf('bridge') >= 0 ? 'bridge'
            : value.indexOf('skirt') >= 0 || value.indexOf('brim') >= 0 ? 'skirt' : 'other';
        }
        continue;
      }
      if (line[0] !== 'G' || (line[1] !== '1' && line[1] !== '0')) continue;
      let nx = x, ny = y, nz = z, ne = e;
      const parts = line.split(' ');
      for (let p = 1; p < parts.length; p++) {
        const word = parts[p];
        if (!word) continue;
        const value = parseFloat(word.substring(1));
        switch (word[0]) {
          case 'X': nx = value; break;
          case 'Y': ny = value; break;
          case 'Z': nz = value; break;
          case 'E': ne = value; break;
          default: break;
        }
      }
      if (ne > e && (nx !== x || ny !== y)) {
        positions.push(x, y, z, nx, ny, nz);
        const colour = new THREE.Color(palette[type] || palette.other);
        colors.push(colour.r, colour.g, colour.b, colour.r, colour.g, colour.b);
        layers.push(layer);
      }
      x = nx; y = ny; z = nz; e = ne;
    }

    if (!positions.length) throw new Error(t('gcode.empty'));

    const offsets = [];
    let lastLayer = -1;
    for (let i = 0; i < layers.length; i++) {
      if (layers[i] !== lastLayer) {
        lastLayer = layers[i];
        offsets.push({layer: lastLayer, vertex: i * 2});
      }
    }

    const geometry = new THREE.BufferGeometry();
    geometry.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3));
    geometry.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3));

    if (this.dim) {
      this.scene.remove(this.dim);
      this.scene.remove(this.highlight);
      this.dim.geometry.dispose();
      this.highlight.geometry.dispose();
    }
    this.dim = new THREE.LineSegments(geometry, new THREE.LineBasicMaterial({
      vertexColors: true, transparent: true, opacity: 0.22
    }));
    this.highlight = new THREE.LineSegments(geometry, new THREE.LineBasicMaterial({vertexColors: true}));
    this.scene.add(this.dim);
    this.scene.add(this.highlight);

    this.offsets = offsets;
    this.positions = positions;
    this.loaded = true;
    $('layerSlider').max = Math.max(0, offsets.length - 1);
    $('layerSlider').value = offsets.length - 1;
    this.showLayer(offsets.length - 1);

    const box = new THREE.Box3().setFromBufferAttribute(geometry.attributes.position);
    const size = box.getSize(new THREE.Vector3());
    const centre = box.getCenter(new THREE.Vector3());
    this.camera.position.set(centre.x + size.x * 1.5, centre.y - size.y * 1.6, centre.z + size.x * 1.1);
    this.controls.target.copy(centre);
    this.controls.update();
    $('gcodeStatus').textContent = t('gcode.summary',
      {layers: offsets.length, segments: positions.length / 6});
    this.resize();
  },

  showLayer(index) {
    if (!this.loaded) return;
    const clamped = Math.max(0, Math.min(this.offsets.length - 1, index));
    const item = this.offsets[clamped];
    const next = this.offsets[clamped + 1];
    const start = item.vertex;
    const end = next ? next.vertex : this.positions.length / 3;
    this.highlight.geometry.setDrawRange(start, Math.max(0, end - start));
    $('layerLabel').textContent = t('gcode.layer', {
      n: item.layer + 1,
      total: this.offsets.length,
      z: num(this.positions[start * 3 + 2], 2)
    });
  }
};

function initGcodeUi() {
  Gcode.init();
  $('loadGcode').addEventListener('click', async () => {
    try {
      await Gcode.load();
    } catch (e) {
      $('gcodeStatus').textContent = e.message;
      toast(t('toast.gcodeFailed', {msg: e.message}), true);
    }
  });
  $('layerSlider').addEventListener('input', event => Gcode.showLayer(parseInt(event.target.value, 10)));
}

// ---------------------------------------------------------------- log

async function loadLog() {
  try {
    const data = await API.json('/api/log');
    const head = (data.panic ? 'última caída: ' + data.panic + '\n' : '')
      + (data.lastExit ? 'salida anterior: ' + data.lastExit + '\n\n' : '');
    $('logBox').textContent = head + (data.log || '(vacío)');
  } catch (e) {
    $('logBox').textContent = t('toast.logFailed', {msg: e.message});
  }
}

// ---------------------------------------------------------------- hand-off with the phone

/** Tells the phone a tab is open (it enables "send to web" only then). */
function pingSession() {
  API.req('/api/session', {method: 'POST'}).catch(() => {});
}

function leaveSession() {
  try {
    fetch('/api/session?bye=1', {
      method: 'POST', keepalive: true, headers: {'X-Orca-Token': API.token}
    });
  } catch (e) { /* closing anyway */ }
}

async function sendToPhone() {
  if (!State.status || !(State.status.parts || []).length) {
    toast(t('handoff.empty'), true);
    return;
  }
  try {
    await API.post('/api/handoff/send');
    toast(t('handoff.sent'));
  } catch (e) {
    toast(t('handoff.sendFailed', {msg: e.message}), true);
  }
}

/** Shows the question when the phone has sent its plate; nothing is loaded until the user says so. */
function renderOffer(status) {
  const offer = status && status.incoming;
  const box = $('offer');
  const waiting = !!(offer && offer.waiting);
  box.classList.toggle('hidden', !waiting);
  if (waiting) $('offerText').textContent = t('handoff.offer');
}

async function acceptOffer() {
  const hasWork = State.status && (State.status.parts || []).length > 0;
  if (hasWork && !window.confirm(t('handoff.confirm'))) return;
  try {
    await API.post('/api/handoff/accept');
    // The settings changed too: ask for them again.
    State.config = {print: null, filament: null, printer: null};
    State.schema = {print: null, filament: null, printer: null};
    await loadStatus();
    await Bed.reload();
    if (document.getElementById('configTree')) renderConfig(State.configList);
    toast(t('handoff.loaded'));
  } catch (e) {
    toast(t('handoff.loadFailed', {msg: e.message}), true);
  }
}

async function dismissOffer() {
  try { await API.post('/api/handoff/dismiss'); } catch (e) { /* the next status tells the truth */ }
  await loadStatus().catch(() => {});
}

// ---------------------------------------------------------------- boot

async function boot() {
  const params = new URLSearchParams(location.search);
  const fromUrl = params.get('t');
  if (fromUrl) localStorage.setItem('orcam_token', fromUrl);
  API.token = fromUrl || localStorage.getItem('orcam_token') || '';

  const stored = localStorage.getItem('orcam_lang');
  applyLang(stored || navigator.language);
  $('langSelect').addEventListener('change', event => {
    applyLang(event.target.value);
    // The option labels come translated from the phone: ask again in the new language.
    State.schema = {print: null, filament: null, printer: null};
    State.config = {print: null, filament: null, printer: null};
    if (State.status) renderStatus();
    if (document.getElementById('configTree')) renderConfig(State.configList);
  });

  initUpload();
  initBedUi();
  $('toPhoneBtn').addEventListener('click', sendToPhone);
  $('offerLoad').addEventListener('click', acceptOffer);
  $('offerDismiss').addEventListener('click', dismissOffer);
  const ui = UiState.load();
  if (ui.mode) Bed.setMode(ui.mode);
  if (typeof ui.search === 'string') $('configSearch').value = ui.search;
  initConfigUi();
  initJobUi();
  initGcodeUi();
  $('reloadLog').addEventListener('click', loadLog);

  try {
    await loadStatus();
    await Bed.reload();
    restoreCamera(ui);
    if (ui.selected !== undefined && ui.selected !== null
        && (State.status.parts || []).some(part => part.id === ui.selected)) {
      selectPart(ui.selected);
    }
    await renderConfig(ui.configList || 'print');
    loadLog();
  } catch (e) {
    if (e.message === 'token') return;
    $('connState').textContent = t('conn.offline', {msg: e.message});
    $('connState').className = 'pill bad';
  }

  // The web plate is its own: nothing here follows the phone. The poll only keeps the job state and
  // the "the phone sent something" question up to date.
  pingSession();
  State.sessionTimer = setInterval(pingSession, 5000);
  window.addEventListener('pagehide', leaveSession);
  State.syncTimer = setInterval(() => {
    if (State.uploading || Bed.dragging) return;
    if (State.status && State.status.job && State.status.job.state === 'slicing') return;
    loadStatus().catch(() => {});
  }, 3000);
}

document.addEventListener('DOMContentLoaded', boot);
