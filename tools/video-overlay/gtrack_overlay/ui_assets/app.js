/* G-Track overlay — prévisualisation, synchronisation, édition du preset. */

const $ = (id) => document.getElementById(id);
const video = $("video");
const overlay = $("overlay");
const stage = $("stage");
const handlesEl = $("handles");
const stageMsg = $("stage-msg");
const configJson = $("config-json");

let state = null;
let config = null;
let videoReady = false;
let videoDuration = 0;
let renderW = 1280;
let overlaySeq = 0;
let overlayKey = "";
let lastOverlayTs = 0;
let layoutMode = false;
let seekDragging = false;
let syncTimer = null;
let toastTimer = null;
let exportPoll = null;
let lastSyncJson = "";
let handleData = new Map();

const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
const round4 = (v) => Math.round(v * 10000) / 10000;

function fmtTime(seconds, decimals = 3) {
  if (seconds === null || seconds === undefined || !isFinite(seconds)) return "—";
  const s = Math.max(0, Number(seconds));
  const m = Math.floor(s / 60);
  const rest = s - m * 60;
  const fixed = rest.toFixed(decimals).padStart(decimals + 3, "0");
  return `${m}:${fixed}`;
}

function fmtInt(value) {
  if (value === null || value === undefined || !isFinite(value)) return "—";
  return Math.round(Number(value)).toLocaleString("fr-FR").replace(/\u202f/g, " ");
}

function fmtDelta(value) {
  if (value === null || value === undefined || !isFinite(value)) return "—";
  const sign = value >= 0 ? "+" : "−";
  return sign + Math.abs(value).toFixed(3);
}

function basename(path) {
  if (!path) return "";
  return String(path).split(/[\\/]/).pop();
}

function toast(message, isError = false) {
  const el = $("toast");
  el.textContent = message;
  el.classList.toggle("error", !!isError);
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), 3400);
}

async function getJSON(url) {
  const res = await fetch(url, { cache: "no-store" });
  if (!res.ok) {
    let detail = res.statusText;
    try {
      const data = await res.json();
      detail = data.error || detail;
    } catch (_) {}
    throw new Error(detail);
  }
  return res.json();
}

async function postJSON(url, body) {
  const res = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body || {}),
  });
  if (!res.ok) {
    let detail = res.statusText;
    try {
      const data = await res.json();
      detail = data.error || detail;
    } catch (_) {}
    throw new Error(detail);
  }
  return res.json();
}

/* ------------------------------------------------------------------ */
/* Démarrage                                                           */
/* ------------------------------------------------------------------ */

async function init() {
  bindUI();

  video.src = "/video";
  video.addEventListener("loadedmetadata", onMetadata);
  video.addEventListener("loadeddata", () => {
    stageMsg.classList.add("hidden");
    fitStage();
  });
  video.addEventListener("canplay", () => stageMsg.classList.add("hidden"));
  video.addEventListener("error", () => {
    const code = video.error ? video.error.code : "?";
    stageMsg.textContent =
      "Lecture impossible dans le navigateur (code " +
      code +
      "). Utilisez un MP4/H.264, ou l'export CLI.";
    stageMsg.classList.remove("hidden");
    stageMsg.classList.add("error");
  });
  video.addEventListener("play", () => {
    $("play").textContent = "❚❚";
    requestOverlay(true);
  });
  video.addEventListener("pause", () => {
    $("play").textContent = "▶";
    requestOverlay(true);
    pollValues();
  });
  video.addEventListener("seeked", () => {
    updateTimeUI();
    requestOverlay(true);
    pollValues();
  });

  requestAnimationFrame(loop);
  window.addEventListener("resize", debounce(() => {
    fitStage();
    requestOverlay(true);
  }, 140));
  setInterval(() => {
    if (!video.paused && videoReady) pollValues();
  }, 240);

  try {
    await loadConfig();
    await refreshState(true);
  } catch (err) {
    toast("Chargement impossible : " + err.message, true);
  }
}

function onMetadata() {
  videoReady = true;
  videoDuration = isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
  const seek = $("seek");
  seek.max = String(videoDuration || 100);
  $("duration-display").textContent = fmtTime(videoDuration);
  $("export-duration").value = (videoDuration || 0).toFixed(1);
  const startParam = parseFloat(new URLSearchParams(location.search).get("t") || "");
  if (isFinite(startParam)) {
    video.currentTime = clamp(startParam, 0, videoDuration || startParam);
  }
  fitStage();
  updateTimeUI();
  requestOverlay(true);
  pollValues();
  refreshState(true).catch((e) => toast(e.message, true));
}

function fitStage() {
  const wrap = stage.parentElement;
  const vw = video.videoWidth || 1280;
  const vh = video.videoHeight || 720;
  const ar = vw / Math.max(1, vh);
  const maxW = Math.max(240, wrap.clientWidth);
  const maxH = Math.max(180, wrap.clientHeight || window.innerHeight - 260);
  let w = maxW;
  let h = w / ar;
  if (h > maxH) {
    h = maxH;
    w = h * ar;
  }
  stage.style.width = Math.max(200, Math.floor(w)) + "px";
  stage.style.height = Math.max(112, Math.floor(h)) + "px";

  const target = Math.max(640, Math.min(1600, Math.round(w * (window.devicePixelRatio || 1))));
  if (target !== renderW) {
    renderW = target;
    requestOverlay(true);
  }
  drawHandles();
}

/* ------------------------------------------------------------------ */
/* Etat / valeurs                                                      */
/* ------------------------------------------------------------------ */

async function loadConfig() {
  const data = await getJSON("/api/config");
  config = data.config;
  lastSyncJson = JSON.stringify(config.sync || {});
  configJson.value = JSON.stringify(config, null, 2);
  $("config-state").textContent = data.path ? basename(data.path) : "non enregistré";
}

async function refreshState(forceOverlay = false) {
  if (!state && !videoReady) return;
  const t = videoReady ? video.currentTime : 0;
  const data = await getJSON(`/api/state?t=${t.toFixed(3)}&w=${renderW}`);
  applyState(data, forceOverlay);
}

function applyState(data, forceOverlay = false) {
  state = data;

  const session = data.session || {};
  $("session-line").textContent = [
    session.vehicle || "Véhicule inconnu",
    session.track || "Circuit inconnu",
    `${session.laps || 0} tours`,
    session.duration_s ? fmtTime(session.duration_s, 1) : "",
  ].filter(Boolean).join("  ·  ");
  $("stat-vehicle").textContent = session.vehicle || "—";
  $("stat-track").textContent = session.track || "—";
  $("stat-best").textContent = session.best_lap_s ? fmtTime(session.best_lap_s) : "—";

  const sync = data.sync || {};
  const syncCfg = sync.config || {};
  $("sync-mode").textContent = String(sync.mode || "—").toUpperCase();
  if (document.activeElement !== $("sync-kind")) {
    $("sync-kind").value = sync.mode || "offset";
  }

  updateMarkerSelect(data.markers || [], syncCfg.marker_label);
  if (document.activeElement !== $("video-marker")) {
    const vm = syncCfg.video_marker_time;
    $("video-marker").value = Array.isArray(vm) ? vm[0] : (vm || 0);
  }
  if (document.activeElement !== $("offset")) {
    $("offset").value = (syncCfg.offset_s || 0).toFixed(3);
  }

  const warnings = (sync.warnings || []).join(" ");
  $("sync-warning").textContent = warnings;
  $("sync-warning").classList.toggle("warn", !!warnings);
  $("sync-warning").classList.toggle("hidden", !warnings);

  updateSyncReadout(data.time);
  updateLive(data.values || {});
  updateExportStatus(data.export || {});
  updateTimeUI();
  drawHandles();

  const syncJson = JSON.stringify(syncCfg);
  if (syncJson !== lastSyncJson) {
    lastSyncJson = syncJson;
    if (config) {
      config.sync = { ...(config.sync || {}), ...syncCfg };
      if (document.activeElement !== configJson) {
        configJson.value = JSON.stringify(config, null, 2);
      }
    }
  }

  if (forceOverlay) requestOverlay(true);
}

function updateMarkerSelect(markers, selected) {
  const sel = $("marker-label");
  const labels = [...new Set(markers.map((m) => m.label))];
  const signature = labels.join("|");
  if (sel.dataset.signature !== signature) {
    sel.dataset.signature = signature;
    sel.innerHTML = "";
    if (!labels.length) {
      const opt = document.createElement("option");
      opt.value = "TOP_SYNCHRO";
      opt.textContent = "TOP_SYNCHRO (absent)";
      sel.appendChild(opt);
    }
    labels.forEach((label) => {
      const opt = document.createElement("option");
      opt.value = label;
      const first = markers.find((m) => m.label === label);
      opt.textContent = `${label} — ${fmtTime(first ? first.t : 0)}`;
      sel.appendChild(opt);
    });
  }
  if (selected && sel.value !== selected) sel.value = selected;
}

function updateLive(values) {
  const mph = config && config.units && config.units.speed === "mph";
  const speed = values.speed_kmh === null || values.speed_kmh === undefined
    ? null
    : mph ? values.speed_kmh * 0.621371 : values.speed_kmh;
  $("live-speed").textContent = fmtInt(speed);
  $("live-speed").nextElementSibling.textContent = mph ? "mph" : "km/h";
  $("live-rpm").textContent = fmtInt(values.rpm);
  $("live-gear").textContent = values.gear ? String(values.gear) : "N";
  $("live-lap").textContent = values.lap_number || "—";
  $("live-lap-total").textContent = "/ " + (values.lap_total || "—");
  $("live-time").textContent = fmtTime(values.lap_time);
  $("live-delta").textContent = fmtDelta(values.delta);

  const deltaTile = $("live-delta").closest(".live");
  deltaTile.classList.toggle("good", values.delta !== null && values.delta !== undefined && values.delta <= 0);
  deltaTile.classList.toggle("bad", values.delta !== null && values.delta !== undefined && values.delta > 0);

  $("sync-video").textContent = fmtTime(video.currentTime);
  updateSyncReadout({ video: video.currentTime, telemetry: mapTelemetry(video.currentTime) });
}

function mapTelemetry(v) {
  const anchors = state && state.sync ? state.sync.anchors : null;
  if (!anchors || !anchors.length) return v;
  if (anchors.length === 1) return anchors[0][1] + (v - anchors[0][0]);
  const xs = anchors.map((a) => a[0]);
  const ys = anchors.map((a) => a[1]);
  const slope = (i, bounded = false) => {
    const dx = xs[i + 1] - xs[i];
    if (!dx) return 1;
    const raw = (ys[i + 1] - ys[i]) / dx;
    return bounded ? clamp(raw, 0.9, 1.1) : raw;
  };
  if (v <= xs[0]) return ys[0] + (v - xs[0]) * slope(0, true);
  const last = xs.length - 1;
  if (v >= xs[last]) return ys[last] + (v - xs[last]) * slope(last - 1, true);
  let i = 0;
  while (i < xs.length - 2 && v > xs[i + 1]) i++;
  return ys[i] + (v - xs[i]) * slope(i, false);
}

function updateSyncReadout(time) {
  if (!time) return;
  const v = time.video !== undefined ? time.video : video.currentTime;
  const t = time.telemetry !== undefined ? time.telemetry : mapTelemetry(v);
  $("sync-video").textContent = fmtTime(v);
  $("sync-telemetry").textContent = fmtTime(t);
  $("sync-delta").textContent = fmtDelta(t - v);
}

async function pollValues() {
  if (!videoReady) return;
  try {
    const data = await getJSON(`/api/values?t=${video.currentTime.toFixed(3)}`);
    updateLive(data.values || {});
    updateSyncReadout(data.time);
  } catch (_) {
    /* silencieux : la vidéo reste utilisable */
  }
}

/* ------------------------------------------------------------------ */
/* Overlay                                                             */
/* ------------------------------------------------------------------ */

function requestOverlay(force = false) {
  if (!videoReady || !state) return;
  const t = video.currentTime || 0;
  const key = `${t.toFixed(3)}|${renderW}|${state.version || 0}`;
  if (!force && key === overlayKey) return;
  overlayKey = key;
  const seq = ++overlaySeq;
  const url = `/overlay?t=${t.toFixed(3)}&w=${renderW}&v=${state.version || 0}`;
  const preload = new Image();
  preload.onload = () => {
    if (seq === overlaySeq) {
      overlay.src = url;
      overlay.classList.add("on");
      stageMsg.classList.add("hidden");
    }
  };
  preload.onerror = () => {
    if (seq === overlaySeq) toast("Rendu overlay impossible", true);
  };
  preload.src = url;
}

function loop(ts) {
  if (videoReady && !video.paused) {
    updateTimeUI();
    if (ts - lastOverlayTs > 72) {
      lastOverlayTs = ts;
      requestOverlay();
    }
  }
  requestAnimationFrame(loop);
}

function updateTimeUI() {
  const t = video.currentTime || 0;
  $("time-display").textContent = fmtTime(t);
  if (!seekDragging) $("seek").value = String(t);
  updateSyncReadout({ video: t, telemetry: mapTelemetry(t) });
}

/* ------------------------------------------------------------------ */
/* Poignées de mise en page                                            */
/* ------------------------------------------------------------------ */

function drawHandles() {
  handlesEl.innerHTML = "";
  handleData = new Map();
  if (!layoutMode || !state) {
    handlesEl.hidden = true;
    return;
  }
  handlesEl.hidden = false;
  const rw = state.render.width || 1280;
  const rh = state.render.height || 720;
  state.boxes.forEach((box) => {
    const div = document.createElement("div");
    div.className = "handle";
    div.style.left = `${(box.x / rw) * 100}%`;
    div.style.top = `${(box.y / rh) * 100}%`;
    div.style.width = `${(box.w / rw) * 100}%`;
    div.style.height = `${(box.h / rh) * 100}%`;
    div.dataset.label = box.id || box.type;
    div.addEventListener("pointerdown", (ev) => startDrag(ev, div, box));
    handlesEl.appendChild(div);
    handleData.set(div, box);
  });
}

function startDrag(ev, div, box) {
  if (!config) return;
  ev.preventDefault();
  ev.stopPropagation();
  const widget = (config.widgets || []).find((w) => (w.id || w.type) === (box.id || box.type));
  if (!widget) return;

  const rect = stage.getBoundingClientRect();
  const startX = ev.clientX;
  const startY = ev.clientY;
  const baseLeft = parseFloat(div.style.left) || 0;
  const baseTop = parseFloat(div.style.top) || 0;
  const basePos = Array.isArray(box.pos) ? [...box.pos] : [...(widget.pos || [0.5, 0.5])];
  div.classList.add("dragging");
  try {
    div.setPointerCapture(ev.pointerId);
  } catch (_) {}

  const onMove = (moveEv) => {
    const dx = ((moveEv.clientX - startX) / rect.width) * 100;
    const dy = ((moveEv.clientY - startY) / rect.height) * 100;
    div.style.left = `${baseLeft + dx}%`;
    div.style.top = `${baseTop + dy}%`;
  };

  const onUp = async (upEv) => {
    div.removeEventListener("pointermove", onMove);
    div.removeEventListener("pointerup", onUp);
    div.removeEventListener("pointercancel", onUp);
    div.classList.remove("dragging");
    const nx = clamp(basePos[0] + (upEv.clientX - startX) / rect.width, 0, 1);
    const ny = clamp(basePos[1] + (upEv.clientY - startY) / rect.height, 0, 1);
    widget.pos = [round4(nx), round4(ny)];
    try {
      const res = await postJSON("/api/config", { config });
      config = res.config;
      setConfigText();
      await refreshState(false);
      drawHandles();
      requestOverlay(true);
    } catch (err) {
      toast("Position non enregistrée : " + err.message, true);
    }
  };

  div.addEventListener("pointermove", onMove);
  div.addEventListener("pointerup", onUp);
  div.addEventListener("pointercancel", onUp);
}

/* ------------------------------------------------------------------ */
/* Synchronisation                                                     */
/* ------------------------------------------------------------------ */

function setConfigText() {
  if (!config) return;
  configJson.value = JSON.stringify(config, null, 2);
}

async function postSync(payload) {
  const body = { ...payload, t: video.currentTime || 0, w: renderW };
  const data = await postJSON("/api/sync", body);
  applyState(data, true);
}

function scheduleSync(payload) {
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => {
    postSync(payload).catch((err) => toast(err.message, true));
  }, 170);
}

function selectedMarker() {
  return $("marker-label").value || "TOP_SYNCHRO";
}

/* ------------------------------------------------------------------ */
/* Export                                                              */
/* ------------------------------------------------------------------ */

async function startExport() {
  const start = Math.max(0, parseFloat($("export-start").value) || 0);
  let duration = parseFloat($("export-duration").value);
  if (!isFinite(duration) || duration <= 0) duration = null;
  const body = {
    start,
    duration,
    scale: parseFloat($("export-scale").value) || 1,
    encoder: $("export-encoder").value || "auto",
    quality: 20,
  };
  $("export-btn").disabled = true;
  $("export-link").classList.add("hidden");
  try {
    await postJSON("/api/export", body);
    $("export-pill").textContent = "EN COURS";
    $("export-pill").className = "pill amber";
    scheduleExportPoll(300);
  } catch (err) {
    $("export-btn").disabled = false;
    toast(err.message, true);
  }
}

function scheduleExportPoll(delay = 800) {
  clearTimeout(exportPoll);
  exportPoll = setTimeout(async () => {
    try {
      const status = await getJSON("/api/export/status");
      updateExportStatus(status);
      if (status.state === "running") scheduleExportPoll(800);
    } catch (err) {
      toast(err.message, true);
    }
  }, delay);
}

function updateExportStatus(status) {
  if (!status || !status.state) return;
  const pill = $("export-pill");
  if (status.state === "running") {
    pill.textContent = "EN COURS";
    pill.className = "pill amber";
    $("export-btn").disabled = true;
    $("export-bar").style.width = `${status.progress || 0}%`;
    $("export-status").textContent =
      `${status.frames || 0} / ${status.total || "?"} images · ${status.progress || 0} % · ${status.elapsed || 0} s`;
  } else if (status.state === "done") {
    pill.textContent = "TERMINÉ";
    pill.className = "pill green";
    $("export-btn").disabled = false;
    $("export-bar").style.width = "100%";
    $("export-status").textContent = `Exporté : ${status.output}`;
    $("export-link").href = "/export/file";
    $("export-link").classList.remove("hidden");
  } else if (status.state === "error") {
    pill.textContent = "ERREUR";
    pill.className = "pill red";
    $("export-btn").disabled = false;
    $("export-status").textContent = status.error || "Erreur d'export";
  } else {
    pill.textContent = "PRÊT";
    pill.className = "pill";
    $("export-btn").disabled = false;
  }
}

/* ------------------------------------------------------------------ */
/* Bindings                                                            */
/* ------------------------------------------------------------------ */

function bindUI() {
  $("play").addEventListener("click", () => {
    if (video.paused) video.play().catch(() => {});
    else video.pause();
  });

  $("seek").addEventListener("input", (ev) => {
    seekDragging = true;
    video.currentTime = parseFloat(ev.target.value) || 0;
    updateTimeUI();
  });
  $("seek").addEventListener("change", () => {
    seekDragging = false;
    requestOverlay(true);
    pollValues();
  });

  $("layout-btn").addEventListener("click", async () => {
    layoutMode = !layoutMode;
    $("layout-btn").classList.toggle("accent", layoutMode);
    if (layoutMode) {
      await refreshState(false);
      drawHandles();
      toast("Faites glisser les cadres pour repositionner les calques.");
    } else {
      drawHandles();
    }
  });

  $("use-current").addEventListener("click", async () => {
    video.pause();
    const t = video.currentTime || 0;
    $("video-marker").value = t.toFixed(3);
    try {
      await postSync({ mode: "marker", marker_label: selectedMarker(), video_marker_time: t });
      toast(`Repère posé à ${fmtTime(t)}.`);
    } catch (err) {
      toast(err.message, true);
    }
  });

  $("go-marker").addEventListener("click", () => {
    const t = parseFloat($("video-marker").value) || 0;
    video.pause();
    video.currentTime = clamp(t, 0, videoDuration || t);
    requestOverlay(true);
    pollValues();
  });

  $("sync-kind").addEventListener("change", () => {
    scheduleSync({ mode: $("sync-kind").value });
  });
  $("marker-label").addEventListener("change", () => {
    scheduleSync({ mode: "marker", marker_label: selectedMarker() });
  });
  $("video-marker").addEventListener("change", () => {
    scheduleSync({ mode: "marker", marker_label: selectedMarker(), video_marker_time: parseFloat($("video-marker").value) || 0 });
  });
  $("offset").addEventListener("change", () => {
    scheduleSync({ offset_s: parseFloat($("offset").value) || 0 });
  });

  document.querySelectorAll("[data-nudge]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const delta = parseFloat(btn.dataset.nudge);
      const value = round4((parseFloat($("offset").value) || 0) + delta);
      $("offset").value = value.toFixed(3);
      scheduleSync({ offset_s: value });
    });
  });

  $("apply-config").addEventListener("click", async () => {
    try {
      const parsed = JSON.parse(configJson.value);
      const res = await postJSON("/api/config", { config: parsed });
      config = res.config;
      setConfigText();
      await refreshState(true);
      toast("Preset appliqué.");
    } catch (err) {
      toast(err.message, true);
    }
  });

  $("save-config").addEventListener("click", async () => {
    try {
      const res = await postJSON("/api/save", {});
      $("config-state").textContent = basename(res.path);
      toast("Preset enregistré : " + res.path);
    } catch (err) {
      toast(err.message, true);
    }
  });

  $("export-btn").addEventListener("click", startExport);

  document.addEventListener("keydown", (ev) => {
    const tag = (ev.target.tagName || "").toLowerCase();
    if (["input", "textarea", "select"].includes(tag)) return;
    if (ev.code === "Space") {
      ev.preventDefault();
      if (video.paused) video.play().catch(() => {});
      else video.pause();
    } else if (ev.key === "ArrowLeft" || ev.key === "ArrowRight") {
      ev.preventDefault();
      const step = ev.shiftKey ? 0.1 : ev.altKey ? 5 : 1;
      const sign = ev.key === "ArrowLeft" ? -1 : 1;
      video.currentTime = clamp((video.currentTime || 0) + sign * step, 0, videoDuration || 0);
    } else if (ev.key.toLowerCase() === "m") {
      ev.preventDefault();
      $("use-current").click();
    } else if (ev.key === "[") {
      ev.preventDefault();
      document.querySelector('[data-nudge="-0.01"]').click();
    } else if (ev.key === "]") {
      ev.preventDefault();
      document.querySelector('[data-nudge="0.01"]').click();
    }
  });

  video.addEventListener("timeupdate", () => {
    if (!video.paused) updateTimeUI();
  });
}

function debounce(fn, delay) {
  let timer = null;
  return (...args) => {
    clearTimeout(timer);
    timer = setTimeout(() => fn(...args), delay);
  };
}

document.addEventListener("DOMContentLoaded", init);
