/* Busones web (PWA): mesma base de regras do app Android (web/core.js).
 * Sem anúncios, sem rastreamento, sem dependências além do MapLibre local.
 */
(function () {
  'use strict';

  const C = window.BusonesCore;
  const APP_VERSION = '0.6.0';
  document.documentElement.dataset.app = 'busones-0.6.0';
  const MAX_FAV = 9;
  const MAX_PINNED_BUSES = 3;
  const NEARBY_RADIUS_M = 700;
  const REFRESH_MS = 10000;
  const RETRY_MS = 20000;
  const RIO = { lat: -22.9068, lon: -43.1729 };

  const state = {
    catalog: [],
    catalogByCode: new Map(),
    catalogCodes: new Set(),
    catalogReady: false,
    catalogPromise: null,
    favorites: [],
    pinnedBuses: [],
    dirChoice: {},
    colorSlots: {},
    userWatch: null,
    showRoutes: false,
    showNumbers: false,
    offline: false,
    mapItems: [],
    shownBuses: new Map(),
    drawnBuses: new Map(),
    stillMap: window.matchMedia('(prefers-reduced-motion: reduce)'),
    live: new Map(),
    overviewTimer: null,
    overviewToken: 0,
    overviewFitted: false,
    query: '',
    suggestions: [],
    selectedLine: null,
    selectedDirIndex: null,
    buses: [],
    fetching: false,
    error: null,
    serverOffsetMs: 0,
    lastFetchedAt: null,
    minuteUtc: null,
    overlay: 'none',
    details: false,
    selectedCode: null,
    selectedBusId: null,
    selectedStopId: null,
    lineTab: 0,
    nearbyStops: [],
    place: null,
    stopGroups: null,
    stopSuggestions: [],
    stopsFirst: false,
    nearbyLoading: false,
    userLocation: null,
    notice: null,
    noticeTimer: null,
    lineCache: new Map(),
    stops: null,
    stopLines: null,
    nearbyDataPromise: null,
    map: null,
    mapReady: false,
    pendingCamera: null,
    renderQueued: false,
    pollTimer: null,
    pollToken: 0,
    selectionToken: 0,
  };

  const $ = (s) => document.querySelector(s);
  const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const icon = (name, cls = '') => `<svg class="icon ${cls}"><use href="#i-${name}"/></svg>`;
  const parseColor = (raw, fallback) => {
    const s = String(raw || '').trim().replace('#', '');
    return /^[0-9a-fA-F]{6}$/.test(s) ? '#' + s.toUpperCase() : fallback;
  };
  const sizeClass = (code) => (code.length > 6 ? ' xlong' : code.length > 4 ? ' long' : '');
  const badge = (code, color, text) =>
    `<span class="line-badge${sizeClass(code)}" style="background:${color};color:${text}">${esc(code)}</span>`;
  const lineColors = (code) => {
    const line = state.catalogByCode.get(code) || { name: '', color: '#10222E', text: '#FFFFFF' };
    const own = C.LINE_PALETTE[state.colorSlots[code]];
    if (own) return { name: line.name, color: own, text: '#FFFFFF' };
    return C.isReddish(line.color) ? { name: line.name, color: C.LINE_PALETTE[0], text: '#FFFFFF' } : line;
  };
  const summaryBadge = (code) => badge(code, lineColors(code).color, lineColors(code).text);
  const pinButton = (pinned, action, attrs, what) =>
    `<button class="icon-btn pin${pinned ? ' on' : ''}" type="button" data-action="${action}" ${attrs} aria-pressed="${pinned}" aria-label="${pinned ? 'Soltar' : 'Fixar'} ${esc(what)}">${icon(pinned ? 'pushpin' : 'pushpin-empty')}</button>`;

  function formatDistance(m) {
    if (!Number.isFinite(m) || m < 0) return '—';
    return m < 1000 ? `${Math.round(m)} m` : `${(m / 1000).toFixed(1).replace('.', ',')} km`;
  }
  function formatAge(ms) {
    const sec = Math.max(0, Math.floor(ms / 1000));
    return sec < 60 ? `${sec} s` : `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, '0')}`;
  }
  function formatSpeed(v) {
    return v != null && Number.isFinite(v) ? `${Math.round(v)} km/h` : '—';
  }

  /* ---------- linhas e ônibus fixados (localStorage, nada sai do aparelho) ---------- */
  function loadLocal() {
    try {
      const fav = JSON.parse(localStorage.getItem('busones.favorites') || '[]');
      if (Array.isArray(fav)) state.favorites = fav.filter((x) => typeof x === 'string').slice(0, MAX_FAV);
      const pins = JSON.parse(localStorage.getItem('busones.pinnedBuses') || '[]');
      if (Array.isArray(pins)) {
        state.pinnedBuses = pins
          .filter((x) => x && typeof x.line === 'string' && typeof x.id === 'string')
          .slice(0, MAX_PINNED_BUSES);
      }
      state.showRoutes = localStorage.getItem('busones.showRoutes') === '1';
      state.showNumbers = localStorage.getItem('busones.showNumbers') === '1';
      state.colorSlots = JSON.parse(localStorage.getItem('busones.colors') || '{}') || {};
      const dirs = JSON.parse(localStorage.getItem('busones.directions') || '{}');
      for (const [code, index] of Object.entries(dirs || {})) if (Number.isInteger(index)) state.dirChoice[code] = index;
    } catch (_) { /* modo privado etc. */ }
    refreshColors();
  }
  function refreshColors() {
    state.colorSlots = C.assignColors(state.colorSlots, C.watchedLines(state.favorites, state.pinnedBuses));
    try { localStorage.setItem('busones.colors', JSON.stringify(state.colorSlots)); } catch (_) {}
  }
  function toggleOption(name) {
    state[name] = !state[name];
    try { localStorage.setItem(`busones.${name}`, state[name] ? '1' : '0'); } catch (_) {}
    render();
  }
  function toggleFavorite(code) {
    code = String(code || '').trim();
    if (!code) return;
    const idx = state.favorites.indexOf(code);
    if (idx >= 0) {
      state.favorites.splice(idx, 1);
    } else if (state.favorites.length >= MAX_FAV) {
      setNotice(`Você pode fixar até ${MAX_FAV} linhas.`);
      return;
    } else {
      state.favorites.push(code);
      if (state.favorites.length === 1) setNotice(`Linha ${code} fixada. Busque outras para ver todas juntas no mapa.`);
    }
    try { localStorage.setItem('busones.favorites', JSON.stringify(state.favorites)); } catch (_) {}
    pinsChanged();
  }

  function toggleBusPin(lineCode, id) {
    const next = C.togglePinnedBus(state.pinnedBuses, lineCode, id, MAX_PINNED_BUSES);
    if (!next) {
      setNotice(`Você pode fixar até ${MAX_PINNED_BUSES} ônibus. Solte um deles antes.`);
      return;
    }
    state.pinnedBuses = next;
    try { localStorage.setItem('busones.pinnedBuses', JSON.stringify(next)); } catch (_) {}
    pinsChanged();
  }

  function pinsChanged() {
    refreshColors();
    const watched = C.watchedLines(state.favorites, state.pinnedBuses);
    for (const code of Array.from(state.live.keys())) if (!watched.includes(code)) state.live.delete(code);
    renderTop();
    renderHome();
    renderLineSheet();
    renderMap();
    state.overviewFitted = false;
    if (!state.selectedLine && state.overlay !== 'line') startOverview();
  }

  function setNotice(text) {
    state.notice = text;
    clearTimeout(state.noticeTimer);
    renderTop();
    if (text) state.noticeTimer = setTimeout(() => { state.notice = null; renderTop(); }, 6000);
  }
  function clearNotice() {
    clearTimeout(state.noticeTimer);
    state.notice = null;
    renderTop();
  }

  /* ---------- catálogo offline ---------- */
  function loadCatalog() {
    if (state.catalogPromise) return state.catalogPromise;
    state.catalogPromise = fetch('assets/gtfs/lines.json')
      .then((r) => r.json())
      .then((rows) => {
        state.catalog = rows.map((row) => ({
          code: String(row[0] || ''),
          name: String(row[1] || ''),
          type: Number(row[2]) || 700,
          color: parseColor(row[5], '#1A73E8'),
          text: parseColor(row[6], '#FFFFFF'),
        })).filter((l) => l.code);
        state.catalogByCode = new Map(state.catalog.map((l) => [l.code, l]));
        state.catalogCodes = new Set(state.catalog.map((l) => l.code));
        state.catalogReady = true;
        state.suggestions = state.query.trim() ? C.matchLines(state.catalog, state.query, 25) : [];
        renderTop();
        renderHome();
        if (state.overlay === 'line') renderLineSheet();
        if (state.overlay === 'nearby') renderNearby();
      })
      .catch((err) => {
        console.error('catálogo', err);
        state.catalogReady = true;
        setNotice('Não consegui carregar o catálogo de linhas.');
      });
    return state.catalogPromise;
  }

  function parseLineDetail(raw, fallbackCode) {
    const dirs = (Array.isArray(raw.dirs) ? raw.dirs : []).map((d, index) => ({
      index,
      dirId: d.dir != null ? Number(d.dir) : index,
      circular: !!d.circular,
      headsign: String(d.headsign || ''),
      lengthM: Number(d.len) || 0,
      shapeId: String(d.shape || ''),
      plannedKmh: d.planned != null ? Number(d.planned) : null,
      geometry: C.buildGeometry(C.decodePolyline(String(d.poly || ''))),
      stops: (Array.isArray(d.stops) ? d.stops : []).map((s) => ({
        id: String(s[0] || ''),
        lat: Number(s[1]),
        lon: Number(s[2]),
        name: String(s[3] || ''),
        distM: Number(s[4]) || 0,
        note: String(s[5] || ''),
      })).sort((a, b) => a.distM - b.distM),
      freq: Array.isArray(d.freq) ? d.freq : [],
    }));
    return {
      code: String(raw.line || fallbackCode),
      name: String(raw.name || ''),
      type: Number(raw.type) || 700,
      color: parseColor(raw.color, '#1A73E8'),
      text: parseColor(raw.text, '#FFFFFF'),
      dirs,
    };
  }

  function getLineDetail(code) {
    if (state.lineCache.has(code)) return Promise.resolve(state.lineCache.get(code));
    return fetch(`assets/gtfs/lines/${encodeURIComponent(code)}.json`)
      .then((r) => (r.ok ? r.json() : null))
      .then((raw) => {
        if (!raw) return null;
        const line = parseLineDetail(raw, code);
        state.lineCache.set(code, line);
        return line;
      })
      .catch(() => null);
  }

  function loadNearbyData() {
    if (state.stops && state.stopLines) return Promise.resolve();
    if (!state.nearbyDataPromise) {
      state.nearbyDataPromise = Promise.all([
        fetch('assets/gtfs/stops.json').then((r) => r.json()),
        fetch('assets/gtfs/stop-lines.json').then((r) => r.json()),
      ]).then(([stops, stopLines]) => {
        state.stops = stops;
        state.stopLines = stopLines;
        state.stopGroups = C.stopGroups(stops, stopLines);
      }).catch((err) => {
        state.nearbyDataPromise = null;
        throw err;
      });
    }
    return state.nearbyDataPromise;
  }

  function updateSuggestions() {
    const query = state.query;
    state.suggestions = query.trim() ? C.matchLines(state.catalog, query, 25) : [];
    state.stopSuggestions = state.stopGroups ? C.matchStops(state.stopGroups, query) : [];
    state.stopsFirst = C.stopsFirst(state.suggestions, query);
    if (!state.stopGroups && query.trim().length >= 3) {
      loadNearbyData().then(() => {
        if (!state.query) return;
        updateSuggestions();
        renderTop();
      }, () => {});
    }
  }

  async function showPlace(lat, lon, name) {
    const place = { lat, lon, name };
    state.place = place;
    state.overlay = 'nearby';
    state.nearbyLoading = !state.stops;
    state.nearbyStops = [];
    state.query = '';
    state.suggestions = [];
    state.stopSuggestions = [];
    state.notice = null;
    try {
      if (!state.stops) render();
      await loadNearbyData();
      if (state.place !== place) return;
      state.nearbyStops = computeNearby(lat, lon);
    } catch (_) {
      if (state.place !== place) return;
      closeNearby();
      setNotice('Não consegui carregar os pontos próximos.');
      return;
    }
    state.nearbyLoading = false;
    render();
    centerOn(lat, lon, 14.6);
  }

  function computeNearby(lat, lon) {
    const here = { lat, lon };
    const out = [];
    for (const s of state.stops || []) {
      const id = s[0];
      const lines = state.stopLines && state.stopLines[id];
      if (!lines || !lines.length) continue;
      const slat = Number(s[1]), slon = Number(s[2]);
      if (!Number.isFinite(slat) || !Number.isFinite(slon)) continue;
      const d = C.haversineM(here, { lat: slat, lon: slon });
      if (d > NEARBY_RADIUS_M) continue;
      out.push({ id, name: String(s[3] || 'Ponto sem nome'), lat: slat, lon: slon, distanceM: d, lines });
    }
    out.sort((a, b) => a.distanceM - b.distanceM);
    return C.mergeSameName(out).slice(0, 20);
  }

  /* ---------- linha selecionada e feed ao vivo ---------- */
  function setLineParam(code) {
    try {
      const url = new URL(window.location.href);
      if (code) url.searchParams.set('linha', code); else url.searchParams.delete('linha');
      url.hash = '';
      window.history.replaceState(null, '', url.pathname + url.search);
    } catch (_) {}
  }
  function readLineParam() {
    try {
      const q = new URLSearchParams(window.location.search).get('linha');
      if (q) return q;
      const m = /^#linha=(.+)$/.exec(window.location.hash);
      return m ? decodeURIComponent(m[1]) : null;
    } catch (_) { return null; }
  }

  function searchLine(code) {
    selectLine(code);
    if (!state.favorites.includes(code)) toggleFavorite(code);
  }

  async function selectLine(code, busId = null) {
    const clean = String(code || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 10);
    if (!clean) return;
    stopPolling();
    stopOverview();
    const token = ++state.selectionToken;
    const known = state.live.get(clean);
    state.query = '';
    state.suggestions = [];
    state.selectedLine = null;
    state.selectedDirIndex = null;
    state.buses = known ? known.buses : [];
    state.lastFetchedAt = known ? known.fetchedAt : null;
    state.fetching = true;
    state.error = null;
    state.selectedBusId = null;
    state.selectedStopId = null;
    state.lineTab = 0;
    state.notice = null;
    state.overlay = 'line';
    state.details = false;
    state.selectedCode = clean;
    setLineParam(clean);
    if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
    render();
    await loadCatalog();
    const line = await getLineDetail(clean);
    if (token !== state.selectionToken) return;
    if (!line) {
      state.fetching = false;
      state.overlay = 'none';
      state.selectedCode = null;
      setNotice(`Linha ${clean} não encontrada no catálogo do Rio.`);
      render();
      startOverview();
      return;
    }
    state.selectedLine = line;
    const saved = state.dirChoice[line.code];
    state.selectedDirIndex = line.dirs[saved] ? saved : null;
    const bus = busId ? state.buses.find((b) => b.id === busId) : null;
    if (bus) {
      state.selectedBusId = bus.id;
      if (!C.goesTo(line, bus.dirIndex, state.selectedDirIndex)) state.selectedDirIndex = null;
    }
    render();
    if (bus) focusBus(bus); else fitLine(line, state.selectedDirIndex);
    startPolling(line);
  }

  function showDetails(open) {
    state.details = open;
    render();
    const bus = state.buses.find((b) => b.id === state.selectedBusId);
    if (bus) focusBus(bus);
    else if (state.selectedLine) fitLine(state.selectedLine, state.selectedDirIndex);
  }

  function closeLine() {
    stopPolling();
    state.selectionToken++;
    state.selectedLine = null;
    state.selectedDirIndex = null;
    state.buses = [];
    state.fetching = false;
    state.error = null;
    state.selectedBusId = null;
    state.selectedStopId = null;
    state.lineTab = 0;
    state.overlay = 'none';
    state.details = false;
    state.selectedCode = null;
    setLineParam(null);
    render();
    fitOverview();
    startOverview();
  }

  function stopPolling() {
    state.pollToken++;
    clearTimeout(state.pollTimer);
    state.pollTimer = null;
  }

  function stopOverview() {
    state.overviewToken++;
    clearTimeout(state.overviewTimer);
    state.overviewTimer = null;
  }

  function startOverview() {
    stopOverview();
    const token = state.overviewToken;
    const tick = async () => {
      const codes = C.watchedLines(state.favorites, state.pinnedBuses);
      if (!codes.length) return;
      await Promise.all(codes.map((code) => refreshWatched(code, token)));
      if (token !== state.overviewToken) return;
      if (!state.overviewFitted) fitOverview();
      state.overviewTimer = setTimeout(tick, REFRESH_MS);
    };
    tick();
  }

  async function refreshWatched(code, token) {
    await loadCatalog();
    const line = await getLineDetail(code);
    if (!line || token !== state.overviewToken) return;
    const previous = state.live.get(code);
    const buses = previous ? previous.buses : [];
    const snap = await fetchSnapshot(line, buses);
    if (token !== state.overviewToken) return;
    if (snap) {
      state.serverOffsetMs = snap.offset;
      state.live.set(code, {
        line,
        buses: C.mergeBuses(buses, snap.buses, snap.fetchedAt + snap.offset),
        fetchedAt: snap.fetchedAt,
        failed: false,
      });
    } else {
      state.live.set(code, { line, buses, fetchedAt: previous ? previous.fetchedAt : null, failed: true });
    }
    queueOverviewRender();
  }

  function queueOverviewRender() {
    if (state.renderQueued) return;
    state.renderQueued = true;
    requestAnimationFrame(() => {
      state.renderQueued = false;
      renderHome();
      renderMap();
    });
  }

  function startPolling(line) {
    stopPolling();
    const token = state.pollToken;
    let failures = 0;
    const tick = async () => {
      if (token !== state.pollToken || !state.selectedLine || state.selectedLine.code !== line.code) return;
      if (document.visibilityState === 'hidden') {
        state.pollTimer = setTimeout(tick, 4000);
        return;
      }
      const result = await refreshLine(line, token);
      if (token !== state.pollToken) return;
      failures = result === 'fail' ? failures + 1 : 0;
      state.pollTimer = setTimeout(
        tick,
        result === 'fail' ? RETRY_MS : result === 'stub' ? 4000 : REFRESH_MS,
      );
    };
    tick();
  }

  function applySnapshot(line, snap) {
    if (!state.selectedLine || state.selectedLine.code !== line.code) return 'ok';
    const previousCount = state.buses.length;
    const serverNow = snap.fetchedAt + snap.offset;
    const merged = C.mergeBuses(state.buses, snap.buses, serverNow);
    const stub = snap.buses.length === 0 ||
      (previousCount >= 4 && snap.buses.length * 2 < previousCount);
    state.buses = merged;
    state.fetching = false;
    state.error = null;
    state.serverOffsetMs = snap.offset;
    state.lastFetchedAt = snap.fetchedAt;
    state.minuteUtc = snap.minuteUtc;
    if (C.watchedLines(state.favorites, state.pinnedBuses).includes(line.code)) {
      state.live.set(line.code, { line, buses: merged, fetchedAt: snap.fetchedAt, failed: false });
    }
    render();
    return stub ? 'stub' : 'ok';
  }

  async function fetchSnapshot(line, previousBuses) {
    let fallback = null;
    for (const code of C.serviceCodeCandidates(line.code, state.catalogCodes)) {
      try {
        const res = await fetch(`/api/its?servico=${encodeURIComponent(code)}`, { cache: 'no-store' });
        if (!res.ok) throw new Error('ITS ' + res.status);
        const dateHeader = res.headers.get('Date');
        const parsedDate = dateHeader ? Date.parse(dateHeader) : NaN;
        const offset = Number.isFinite(parsedDate) ? parsedDate - Date.now() : 0;
        const page = C.parseItsPage(await res.text());
        const buses = C.cleanBuses(line, [line.code, code], page.rows, Date.now() + offset, C.MAX_FIX_AGE_MS, previousBuses);
        const snap = { buses, offset, minuteUtc: page.minuteUtc, fetchedAt: Date.now() };
        if (buses.length > 0) {
          state.offline = false;
          return snap;
        }
        if (!fallback) fallback = snap;
      } catch (err) {
        state.offline = !navigator.onLine || err instanceof TypeError;
      }
    }
    if (fallback) state.offline = false;
    return fallback;
  }

  async function refreshLine(line, token) {
    const snap = await fetchSnapshot(line, state.buses);
    if (token !== state.pollToken) return 'ok';
    if (snap) return applySnapshot(line, snap);
    if (!state.selectedLine || state.selectedLine.code !== line.code) return 'ok';
    const cutoff = Date.now() + state.serverOffsetMs - C.MAX_FIX_AGE_MS;
    state.buses = state.buses.filter((b) => b.fixAtMs >= cutoff);
    state.fetching = false;
    state.error = (state.offline ? 'Sem internet' : 'O GPS da Prefeitura não respondeu') +
      (state.buses.length ? ', mostrando a última leitura.' : '.');
    render();
    return 'fail';
  }

  function selectDir(index) {
    const line = state.selectedLine;
    if (!line || (index != null && !line.dirs[index])) return;
    state.selectedDirIndex = index;
    if (index == null) delete state.dirChoice[line.code]; else state.dirChoice[line.code] = index;
    try { localStorage.setItem('busones.directions', JSON.stringify(state.dirChoice)); } catch (_) {}
    state.selectedBusId = null;
    state.selectedStopId = null;
    render();
    fitLine(line, index);
  }
  function selectLineTab(tab) {
    state.lineTab = tab === 1 ? 1 : 0;
    if (state.lineTab !== 1) state.selectedStopId = null;
    renderLineSheet();
  }
  function selectBus(id) {
    state.selectedBusId = state.selectedBusId === id ? null : id;
    renderHome();
    renderLineSheet();
    renderMap();
  }
  function selectStop(id) {
    state.selectedStopId = state.selectedStopId === id ? null : id;
    renderLineSheet();
    renderMap();
  }

  /* ---------- mapa (MapLibre, carregado depois da interface) ---------- */
  function initMap() {
    const script = document.createElement('script');
    script.src = 'vendor/maplibre/maplibre-gl.js';
    script.onload = createMap;
    script.onerror = mapFailed;
    document.head.appendChild(script);
  }

  function mapFailed() {
    setNotice('O mapa não abriu neste navegador. A busca e a lista de ônibus continuam funcionando.');
  }

  function createMap() {
    let map;
    try {
      map = new window.maplibregl.Map({
        container: 'map',
        style: 'assets/map-style.json',
        center: [RIO.lon, RIO.lat],
        zoom: 11,
        minZoom: 8,
        maxZoom: 18.5,
        dragRotate: false,
        pitchWithRotate: false,
        touchPitch: false,
        attributionControl: false,
        fadeDuration: 0,
      });
    } catch (err) {
      console.error('map', err);
      mapFailed();
      return;
    }
    map.touchZoomRotate.disableRotation();
    state.map = map;
    map.on('style.load', () => {
      addLiveLayers(map);
      state.mapReady = true;
      renderMap();
      renderUser();
      renderPlace();
      if (state.pendingCamera) state.pendingCamera();
      state.pendingCamera = null;
    });
    let pressTimer = 0;
    let pressAt = null;
    let held = false;
    const canvas = map.getCanvasContainer();
    const cancelPress = () => clearTimeout(pressTimer);
    canvas.addEventListener('pointerdown', (e) => {
      cancelPress();
      if (!e.isPrimary || e.button !== 0) return;
      held = false;
      const box = canvas.getBoundingClientRect();
      pressAt = [e.clientX - box.left, e.clientY - box.top];
      const start = pressAt;
      pressTimer = setTimeout(() => {
        held = true;
        const { lat, lng } = map.unproject(start);
        showPlace(lat, lng, '');
      }, 500);
    });
    canvas.addEventListener('pointermove', (e) => {
      const box = canvas.getBoundingClientRect();
      if (pressAt && Math.hypot(e.clientX - box.left - pressAt[0], e.clientY - box.top - pressAt[1]) > 8) cancelPress();
    });
    for (const name of ['pointerup', 'pointercancel', 'pointerleave']) canvas.addEventListener(name, cancelPress);
    canvas.addEventListener('contextmenu', (e) => e.preventDefault());
    map.on('click', (e) => {
      if (held) return;
      const { x, y } = e.point;
      const hit = map.queryRenderedFeatures([[x - 10, y - 10], [x + 10, y + 10]], { layers: ['buses'] })[0];
      if (!hit) {
        if (state.overlay === 'line' && !state.details) closeLine();
        if (state.overlay === 'nearby') showPlace(e.lngLat.lat, e.lngLat.lng, '');
        return;
      }
      if (state.selectedLine) selectBus(hit.properties.bus);
      else selectLine(hit.properties.line, hit.properties.bus);
    });
    map.on('mouseenter', 'buses', () => { map.getCanvas().style.cursor = 'pointer'; });
    map.on('mouseleave', 'buses', () => { map.getCanvas().style.cursor = ''; });
  }

  function addLiveLayers(map) {
    const data = { type: 'FeatureCollection', features: [] };
    for (const id of ['route', 'stops', 'place', 'user', 'buses']) map.addSource(id, { type: 'geojson', data });
    const color = ['get', 'color'];
    map.addLayer({
      id: 'route', type: 'line', source: 'route',
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: { 'line-color': color, 'line-width': 5 },
    });
    map.addLayer({
      id: 'stops', type: 'circle', source: 'stops', minzoom: 13,
      paint: { 'circle-radius': 4, 'circle-color': '#FFFFFF', 'circle-stroke-color': color, 'circle-stroke-width': 2 },
    });
    map.addLayer({
      id: 'stop-selected', type: 'circle', source: 'stops', filter: ['==', ['get', 'selected'], true],
      paint: { 'circle-radius': 7, 'circle-color': color, 'circle-stroke-color': '#FFFFFF', 'circle-stroke-width': 3 },
    });
    map.addLayer({
      id: 'buses', type: 'symbol', source: 'buses',
      layout: {
        'icon-image': ['get', 'icon'],
        'icon-allow-overlap': true,
        'icon-ignore-placement': true,
        'symbol-sort-key': ['get', 'order'],
        'icon-rotate': ['get', 'heading'],
        'icon-rotation-alignment': 'map',
        'icon-size': ['interpolate', ['linear'], ['zoom'], 10, 0.72, 13, 0.9, 15, 1.1],
      },
    });
    map.addImage('user-pin', uprightPin('#E0282E'), { pixelRatio: 3 });
    map.addImage('place-pin', uprightPin('#10222E'), { pixelRatio: 3 });
    map.addLayer({
      id: 'place',
      type: 'symbol',
      source: 'place',
      layout: { 'icon-image': 'place-pin', 'icon-anchor': 'bottom', 'icon-allow-overlap': true, 'icon-ignore-placement': true },
    });
    map.addLayer({
      id: 'user',
      type: 'symbol',
      source: 'user',
      layout: { 'icon-image': 'user-pin', 'icon-anchor': 'bottom', 'icon-allow-overlap': true, 'icon-ignore-placement': true },
    });
  }

  function uprightPin(color) {
    const canvas = document.createElement('canvas');
    canvas.width = 108;
    canvas.height = 135;
    const ctx = canvas.getContext('2d');
    ctx.scale(3, 3);
    ctx.translate(18, 17);
    tracePointed(ctx, 13, -25);
    paintShape(ctx, color, '#FFFFFF');
    dot(ctx, 5, '#FFFFFF');
    return ctx.getImageData(0, 0, canvas.width, canvas.height);
  }

  function tracePointed(ctx, radius, tip) {
    const angle = Math.acos(radius / Math.abs(tip));
    const toTip = tip > 0 ? -Math.PI / 2 : Math.PI / 2;
    ctx.beginPath();
    ctx.moveTo(0, -tip);
    ctx.arc(0, 0, radius, toTip + angle, toTip - angle);
    ctx.closePath();
  }

  function paintShape(ctx, fill, edge) {
    ctx.lineJoin = 'round';
    ctx.lineWidth = 3.5;
    ctx.strokeStyle = edge;
    ctx.stroke();
    ctx.fillStyle = fill;
    ctx.fill();
  }

  function dot(ctx, radius, color) {
    ctx.beginPath();
    ctx.arc(0, 0, radius, 0, Math.PI * 2);
    ctx.fillStyle = color;
    ctx.fill();
  }

  function busIcon({ color, code, pointed, selected, pinned, silent }) {
    const label = state.showNumbers ? code : '';
    const name = ['bus', color, label, pointed, selected, pinned, silent].join('-');
    if (state.map.hasImage(name)) return name;
    const ratio = Math.min(3, Math.max(2, window.devicePixelRatio || 1));
    const font = '800 14px system-ui, sans-serif';
    const canvas = document.createElement('canvas');
    let ctx = canvas.getContext('2d');
    ctx.font = font;
    const plate = label ? Math.max(34, ctx.measureText(label).width + 14) : 0;
    const width = label ? plate + 12 : 48;
    const height = label ? 36 : 48;
    canvas.width = Math.ceil(width * ratio);
    canvas.height = height * ratio;
    ctx = canvas.getContext('2d');
    ctx.scale(ratio, ratio);
    ctx.translate(width / 2, height / 2);
    const radius = pinned || selected ? 11 : 9;
    if (label) {
      ctx.beginPath();
      ctx.roundRect(-plate / 2, -12, plate, 24, 8);
    } else if (pointed) {
      tracePointed(ctx, radius, radius * 1.95);
    } else {
      ctx.beginPath();
      ctx.arc(0, 0, radius, 0, Math.PI * 2);
    }
    ctx.lineJoin = 'round';
    if (selected || pinned) {
      ctx.lineWidth = 8;
      ctx.strokeStyle = selected ? '#FFC400' : '#10222E';
      ctx.stroke();
    }
    paintShape(ctx, silent ? '#FFFFFF' : color, silent ? color : '#FFFFFF');
    const inner = silent ? color : '#FFFFFF';
    if (label) {
      ctx.font = font;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillStyle = inner;
      ctx.fillText(label, 0, 1);
    } else {
      dot(ctx, radius * 0.36, inner);
    }
    state.map.addImage(name, ctx.getImageData(0, 0, canvas.width, canvas.height), { pixelRatio: ratio });
    return name;
  }

  function withMap(move) {
    if (state.mapReady) move(); else state.pendingCamera = move;
  }

  function visibleArea() {
    const wide = window.innerWidth >= 900;
    const sheet = Array.from(document.querySelectorAll('.sheet')).find((el) => !el.hidden);
    const top = $('#searchbar').hidden || wide ? 32 : $('#searchbar').getBoundingClientRect().bottom + 24;
    if (wide) return { top, bottom: 32, left: sheet ? 456 : 130, right: 40 };
    return { top, bottom: (sheet ? sheet.offsetHeight : 0) + 40, left: $('#rail').hidden ? 28 : 106, right: 28 };
  }

  function fitPoints(points, padding) {
    if (!points.length) return;
    withMap(() => {
      const bounds = new window.maplibregl.LngLatBounds();
      for (const p of points) bounds.extend([p.lon, p.lat]);
      state.map.fitBounds(bounds, { padding, maxZoom: 15, duration: 500 });
    });
  }

  function centerOn(lat, lon, zoom) {
    withMap(() => {
      const area = visibleArea();
      state.map.easeTo({
        center: [lon, lat],
        zoom,
        offset: [(area.left - area.right) / 2, (area.top - area.bottom) / 2],
        duration: 400,
      });
    });
  }

  function focusBus(bus) {
    centerOn(bus.lat, bus.lon, 14.5);
  }

  function overviewItems() {
    return C.overviewBuses(state.live, state.favorites, state.pinnedBuses, state.dirChoice, Date.now() + state.serverOffsetMs);
  }

  function fitOverview() {
    const items = overviewItems();
    if (!items.length || state.overlay !== 'none') return;
    state.overviewFitted = true;
    fitPoints(items.map(({ bus }) => bus), visibleArea());
  }

  function fitLine(line, dirIndex) {
    const points = line.dirs.filter((_, index) => C.goesTo(line, index, dirIndex)).flatMap((d) => d.geometry.points);
    const area = visibleArea();
    if (window.innerWidth < 900 && state.details) area.bottom = Math.min(window.innerHeight * 0.64, 620) + 20;
    fitPoints(points, area);
  }

  function shownDirs() {
    const line = state.selectedLine;
    if (!line) return [];
    return line.dirs.filter((_, index) => C.goesTo(line, index, state.selectedDirIndex));
  }

  function renderPlace() {
    if (!state.mapReady) return;
    const place = state.overlay === 'nearby' ? state.place : null;
    state.map.getSource('place').setData({
      type: 'FeatureCollection',
      features: place ? [{ type: 'Feature', properties: {}, geometry: { type: 'Point', coordinates: [place.lon, place.lat] } }] : [],
    });
  }

  function renderUser() {
    if (!state.mapReady || !state.userLocation) return;
    const { lat, lon } = state.userLocation;
    state.map.getSource('user').setData({ type: 'Feature', properties: {}, geometry: { type: 'Point', coordinates: [lon, lat] } });
  }

  function renderMap() {
    if (!state.mapReady) return;
    const setData = (id, features) => state.map.getSource(id).setData({ type: 'FeatureCollection', features });
    const point = (p, properties = {}) => ({ type: 'Feature', properties, geometry: { type: 'Point', coordinates: [p.lon, p.lat] } });
    const line = state.selectedLine;
    const shown = shownDirs();
    const color = line ? lineColors(line.code).color : '';
    const serverNow = Date.now() + state.serverOffsetMs;
    const items = line
      ? state.buses
        .filter((b) => (!b.idle || b.id === state.selectedBusId) && serverNow - b.fixAtMs <= C.MAX_FIX_AGE_MS && C.goesTo(state.selectedLine, b.dirIndex, state.selectedDirIndex))
        .map((bus) => ({ line, bus, pinned: C.isBusPinned(state.pinnedBuses, bus.id) }))
      : state.overlay === 'line' ? [] : overviewItems();
    const routes = line
      ? shown.map((dir) => ({ dir, color }))
      : state.showRoutes && state.overlay !== 'line'
        ? C.overviewRoutes(state.live, state.favorites, state.pinnedBuses, state.dirChoice).map((r) => ({ dir: r.dir, color: lineColors(r.line.code).color }))
        : [];
    setData('route', routes.filter(({ dir }) => dir.geometry.points.length > 1).map(({ dir, color: tone }) => ({
      type: 'Feature',
      properties: { color: tone },
      geometry: { type: 'LineString', coordinates: dir.geometry.points.map((p) => [p.lon, p.lat]) },
    })));
    setData('stops', shown.flatMap((dir) => dir.stops.map((s) => point(s, { color, selected: s.id === state.selectedStopId }))));
    state.mapItems = items;
    drawBuses(true);
  }

  function drawBuses(force) {
    const serverNow = Date.now() + state.serverOffsetMs;
    const pixelM = 78271.5 * Math.cos(RIO.lat * Math.PI / 180) / 2 ** state.map.getZoom();
    const still = state.stillMap.matches;
    const next = new Map();
    let moved = force;
    for (const { line, bus } of state.mapItems) {
      const reading = { lat: bus.lat, lon: bus.lon, alongM: null, headingDeg: bus.headingDeg };
      const target = { ...(still ? reading : C.estimatePosition(line, bus, serverNow)), dirIndex: bus.dirIndex };
      const before = state.shownBuses.get(bus.id);
      const spot = still ? target : C.glide(before, target);
      next.set(bus.id, spot);
      const drawn = state.drawnBuses.get(bus.id);
      if (!drawn || C.haversineM(drawn, spot) > pixelM / 2) moved = true;
    }
    state.shownBuses = next;
    if (!moved) return;
    state.drawnBuses = next;
    state.map.getSource('buses').setData({ type: 'FeatureCollection', features: state.mapItems.map(({ line: own, bus, pinned }) => {
      const spot = next.get(bus.id);
      const selected = bus.id === state.selectedBusId;
      const icon = busIcon({
        color: lineColors(own.code).color,
        code: own.code,
        pointed: spot.headingDeg != null,
        selected,
        pinned,
        silent: C.isSilent(bus, serverNow),
      });
      return {
        type: 'Feature',
        properties: { icon, heading: state.showNumbers ? 0 : spot.headingDeg || 0, line: own.code, bus: bus.id, order: selected ? 2 : pinned ? 1 : 0 },
        geometry: { type: 'Point', coordinates: [spot.lon, spot.lat] },
      };
    }) });
  }

  function keepMoving() {
    if (!state.mapReady || document.visibilityState === 'hidden' || state.stillMap.matches || !state.mapItems.length) return;
    drawBuses(false);
  }

  /* ---------- renderização ---------- */
  function renderTop() {
    const input = $('#search-field');
    if (input && input.value !== state.query) input.value = state.query;
    const clearBtn = $('#search-clear');
    if (clearBtn) clearBtn.hidden = !state.query;
    $('#open-settings').hidden = !!state.query;
    $('#searchbar').hidden = state.overlay === 'line' && state.details;
    const suggestions = $('#suggestions');
    if (state.query.trim()) {
      suggestions.hidden = false;
      if (!state.catalogReady) {
        suggestions.innerHTML = '<p class="message">Carregando as linhas do Rio…</p>';
      } else if (!state.suggestions.length && !state.stopSuggestions.length) {
        suggestions.innerHTML = `<p class="message">Nada com “${esc(state.query)}”. Tente o número da linha ou o nome de um ponto.</p>`;
      } else {
        const lines = state.suggestions.map((line) => {
          return `<div class="suggestion">
            <button class="suggestion-main" type="button" data-action="search-line" data-code="${esc(line.code)}">
              ${summaryBadge(line.code)}<span class="name">${esc(line.name)}</span>
            </button>
          </div>`;
        }).join('');
        const stops = state.stopSuggestions.map((stop) => `<div class="suggestion">
            <button class="suggestion-main" type="button" data-action="open-stop" data-id="${esc(stop.id)}">
              <span class="stop-mark">${icon('stop')}</span><span class="name">${esc(stop.name)}<small>${esc(C.linesPreview(stop.lines))}</small></span>
            </button>
          </div>`).join('');
        suggestions.innerHTML = state.stopsFirst ? stops + lines : lines + stops;
      }
    } else {
      suggestions.hidden = true;
      suggestions.innerHTML = '';
    }

    const notice = $('#notice');
    if (state.notice) {
      notice.hidden = false;
      notice.innerHTML = `<span>${esc(state.notice)}</span><button class="icon-btn" type="button" data-action="dismiss-notice" aria-label="Fechar aviso">${icon('close')}</button>`;
    } else {
      notice.hidden = true;
      notice.innerHTML = '';
    }
  }

  function destinationPicker(line) {
    const options = C.destinations(line);
    if (!options.length) return '';
    if (options.length === 1) return `<p class="picker"><span>${line.dirs[0].circular ? 'Circular' : `Indo para ${esc(options[0].name)}`}</span></p>`;
    const chosen = state.selectedDirIndex;
    const width = Math.min(window.innerWidth, 440) - 48 - 76;
    const stacked = options.some(({ name }) => name.length * 8 + 20 > width / options.length);
    const option = (index, name, on) => `<button type="button" data-action="select-dir" data-index="${index == null ? '' : index}" aria-pressed="${on}">${esc(name)}</button>`;
    return `<div class="picker" role="group" aria-label="Indo para">
      <span>Indo para</span>
      <div class="segments${stacked ? ' stacked' : ''}">${options.map(({ index, name }) => option(index, name, chosen != null && C.goesTo(line, index, chosen))).join('')}${option(null, options.length === 2 ? 'Ambos' : 'Todos', chosen == null)}</div>
    </div>`;
  }

  function emptyText(line, buses) {
    const dirs = shownDirs();
    return C.whyEmpty({
      code: line.code,
      dirs,
      where: dirs.length === line.dirs.length ? 'desta linha' : 'para esse destino',
      resting: buses.filter((b) => b.idle).length,
      offline: state.offline && !!state.error,
      failed: !!state.error,
      nowMs: Date.now() + state.serverOffsetMs,
    });
  }

  function busPlace(b) {
    if (b.idle === 'garage') return 'Na garagem';
    if (b.idle) return 'Fora do trajeto, sem rodar a linha';
    if (b.nextStop) return `A ${formatDistance(b.distanceToNextStopM || 0)} de ${b.nextStop.name}`;
    return b.dirIndex == null ? 'Destino ainda não confirmado' : 'Fora do trajeto';
  }

  function renderHome() {
    const home = state.overlay === 'none';
    const empty = !state.favorites.length && !state.pinnedBuses.length;
    const focused = state.overlay === 'line' && !state.details;
    $('#locate').hidden = !home && !focused;
    $('#welcome').hidden = !home || !empty;
    const rail = $('#rail');
    const card = $('#focus-card');
    card.hidden = !focused || !!state.query.trim();
    rail.hidden = !(home && !empty) && !focused || !!state.query.trim();
    if (rail.hidden) return;
    const pinnedFocus = focused && state.pinnedBuses.some((pin) => pin.line === state.selectedCode && pin.id === state.selectedBusId);
    const chip = (code, action, attrs, label, pinned, active) => {
      const { color, text } = lineColors(code);
      return `<button class="rail-chip${sizeClass(code)}" type="button" data-action="${active ? 'close-line' : action}" data-code="${esc(code)}" ${attrs} aria-label="${esc(label)}"${active ? ' aria-pressed="true"' : ''} style="--c:${color};--t:${text}">${pinned ? icon('pushpin') : '<i></i>'}${esc(code)}</button>`;
    };
    const serverNow = Date.now() + state.serverOffsetMs;
    const pinnedChip = (pin) => {
      const entry = state.live.get(pin.line);
      const silent = (home || pin.line === state.selectedCode) && entry && !entry.buses.some((b) => b.id === pin.id && !b.idle && !C.isSilent(b, serverNow));
      return chip(pin.line, 'open-pinned', `data-id="${esc(pin.id)}"${silent ? ' data-silent' : ''}`, `Ônibus ${pin.id}, linha ${pin.line}${silent ? ', fora de circulação ou sem sinal' : ''}`, true, pinnedFocus && pin.id === state.selectedBusId);
    };
    const lineChip = (code) => {
      const entry = state.live.get(code);
      const empty = home && entry && entry.fetchedAt && !entry.failed
        && !entry.buses.some((b) => !b.idle && serverNow - b.fixAtMs <= C.MAX_FIX_AGE_MS && C.goesTo(entry.line, b.dirIndex, state.dirChoice[code]));
      return chip(code, 'select-line', empty ? 'data-silent' : '', `Linha ${code}${empty ? ', nenhum ônibus agora' : ''}`, false, focused && !pinnedFocus && code === state.selectedCode);
    };
    const loose = focused && !pinnedFocus && !state.favorites.includes(state.selectedCode);
    rail.innerHTML = state.pinnedBuses.map(pinnedChip).join('')
      + state.favorites.map(lineChip).join('')
      + (loose ? lineChip(state.selectedCode) : '');
    if (focused) renderFocusCard(pinnedFocus);
    const active = focused ? rail.querySelector('[aria-pressed="true"]') : null;
    if (active && rail.dataset.shown !== state.selectedCode) active.scrollIntoView({ block: 'nearest' });
    rail.dataset.shown = active ? state.selectedCode : '';
  }

  function renderFocusCard(pinnedFocus) {
    const card = $('#focus-card');
    const line = state.selectedLine;
    const bus = state.buses.find((b) => b.id === state.selectedBusId);
    const dirs = line ? line.dirs : [];
    const headsign = (index) => (dirs[index] && dirs[index].headsign ? `Para ${dirs[index].headsign}` : '');
    const title = !line ? 'Abrindo a linha…' : (bus && headsign(bus.dirIndex)) || line.name || `Linha ${line.code}`;
    const running = line && state.buses.some((b) => !b.idle && C.goesTo(line, b.dirIndex, state.selectedDirIndex));
    const where = bus ? busPlace(bus) : pinnedFocus && !state.error ? 'Sem sinal agora' : '';
    const reason = state.error || (line && !pinnedFocus && !running && !state.fetching ? emptyText(line, state.buses) : '');
    const saved = pinnedFocus || state.favorites.includes(state.selectedCode);
    const pinAction = pinnedFocus ? `data-action="toggle-bus-pin" data-id="${esc(state.selectedBusId)}"` : 'data-action="toggle-fav"';
    card.innerHTML = `<div class="sheet-head">
        <h2>${esc(title)}${where ? `<small>${esc(where)}</small>` : ''}</h2>
        <button class="round" type="button" data-action="show-details" aria-label="Ver ônibus e paradas"${line ? '' : ' disabled'}>${icon('list')}</button>
        <button class="round" type="button" ${pinAction} data-code="${esc(state.selectedCode)}"${saved ? ' data-leave' : ''} aria-label="${saved ? 'Remover' : 'Fixar'}">${icon(saved ? 'trash' : 'pushpin-empty')}</button>
      </div>
      ${reason ? `<p class="reason">${esc(reason)}</p>` : ''}
      ${line && !pinnedFocus ? destinationPicker(line) : ''}`;
  }

  function applyInsets() {
    const wide = window.innerWidth >= 900;
    const sheet = Array.from(document.querySelectorAll('.sheet')).find((el) => !el.hidden);
    const covered = sheet && !wide ? sheet.offsetHeight : 0;
    const card = sheet && sheet.id === 'focus-card' ? sheet.offsetHeight : 0;
    document.body.style.setProperty('--covered', `${covered}px`);
    document.body.style.setProperty('--card', `${card}px`);
    const active = card ? $('#rail [aria-pressed="true"]') : null;
    if (active) active.scrollIntoView({ block: 'nearest' });
  }

  function renderLineSheet() {
    const sheet = $('#line-sheet');
    if (state.overlay !== 'line' || !state.details) {
      sheet.hidden = true;
      sheet.innerHTML = '';
      return;
    }
    const prevScroll = sheet.querySelector('.scroll');
    const prevTop = prevScroll ? prevScroll.scrollTop : 0;
    sheet.hidden = false;
    const line = state.selectedLine;
    if (!line) {
      sheet.innerHTML = '<p class="message">Abrindo a linha…</p>';
      return;
    }
    const { color, text } = lineColors(line.code);
    const shown = shownDirs();
    const showsBoth = shown.length > 1;
    const serverNow = Date.now() + state.serverOffsetMs;
    const recent = state.buses.filter((b) => serverNow - b.fixAtMs <= C.MAX_FIX_AGE_MS);
    const liveBuses = recent.filter((b) => !b.idle);
    const resting = recent.length - liveBuses.length;
    const dirBuses = liveBuses.filter((b) => C.goesTo(line, b.dirIndex, state.selectedDirIndex));
    const fav = state.favorites.includes(line.code);
    const errorHtml = state.error && dirBuses.length
      ? `<div class="error-banner"><span>${esc(state.error)}</span><button class="icon-btn" type="button" data-action="clear-error" aria-label="Fechar aviso">${icon('close')}</button></div>`
      : '';

    const tabs = `<div class="tabs">
      <button class="tab${state.lineTab === 0 ? ' selected' : ''}" type="button" data-action="select-tab" data-tab="0">${dirBuses.length} ônibus</button>
      <button class="tab${state.lineTab === 1 ? ' selected' : ''}" type="button" data-action="select-tab" data-tab="1">${shown.reduce((n, dir) => n + dir.stops.length, 0)} paradas</button>
      <span class="fresh" ${state.lastFetchedAt != null ? 'data-fetched-age' : ''}>${state.lastFetchedAt == null ? 'buscando' : ''}</span>
    </div>`;

    let content;
    if (state.lineTab === 0) {
      if (!dirBuses.length) {
        content = `<p class="message">${state.fetching ? 'Procurando ônibus na rua…' : emptyText(line, recent)}</p>`;
      } else {
        content = `<div class="scroll list">${dirBuses.map((b) => {
          const pinned = C.isBusPinned(state.pinnedBuses, b.id);
          const where = busPlace(b);
          const silent = C.isSilent(b, serverNow);
          const speed = !silent && b.speedKmh != null && Number.isFinite(b.speedKmh) ? `, ${formatSpeed(b.speedKmh)}` : '';
          const heading = showsBoth && line.dirs[b.dirIndex] && line.dirs[b.dirIndex].headsign ? `Para ${line.dirs[b.dirIndex].headsign}, ` : '';
          return `<div class="bus-row${state.selectedBusId === b.id ? ' selected' : ''}">
            <button class="row" type="button" data-action="select-bus" data-id="${esc(b.id)}">
              <span class="row-main"><span class="row-title">${esc(where)}</span><span class="row-sub">${silent ? 'Posição antiga, ônibus' : esc(heading) + (heading ? 'ônibus' : 'Ônibus')} ${esc(b.id)}${speed}</span></span>
              <span class="age" data-fix-at="${b.fixAtMs}"></span>
            </button>
            ${pinButton(pinned, 'toggle-bus-pin', `data-code="${esc(line.code)}" data-id="${esc(b.id)}"`, `ônibus ${b.id}`)}
          </div>`;
        }).join('')}${resting ? `<p class="message">${C.restingText(resting, true)}</p>` : ''}</div>`;
      }
    } else if (!shown.some((dir) => dir.stops.length)) {
      content = '<p class="message">Sem paradas cadastradas para esse destino.</p>';
    } else {
      const stopDir = shown.find((dir) => dir.stops.some((s) => s.id === state.selectedStopId));
      let arrivalsHtml = '';
      if (stopDir) {
        const stopIndex = stopDir.stops.findIndex((s) => s.id === state.selectedStopId);
        const stop = stopDir.stops[stopIndex];
        const arrivals = liveBuses.map((b) => {
          if (b.dirIndex !== stopDir.index || b.alongM == null) return null;
          const away = C.stopsAway(stopDir.stops, stopIndex, b.alongM);
          return away == null ? null : { bus: b, away, distanceM: Math.max(0, stop.distM - b.alongM) };
        }).filter(Boolean).sort((a, b) => a.away - b.away || a.distanceM - b.distanceM).slice(0, 4);
        arrivalsHtml = `<div class="arrivals"><h3>Chegando em ${esc(stop.name)}</h3>${
          arrivals.length
            ? arrivals.map((a) => `<p><b>${a.away <= 1 ? '1 parada' : a.away + ' paradas'}</b>, ${formatDistance(a.distanceM)}, ônibus ${esc(a.bus.id)} <span class="age" data-fix-at="${a.bus.fixAtMs}"></span></p>`).join('')
            : '<p>Nenhum ônibus vindo para esta parada agora.</p>'
        }</div>`;
      }
      const stopList = (dir) => `${showsBoth ? `<h3 class="stops-head">${dir.circular ? 'Circular' : `Para ${esc(dir.headsign)}`}</h3>` : ''}<div class="stops">${dir.stops.map((stop) => `<button class="row stop-row${stop.id === state.selectedStopId ? ' selected' : ''}" type="button" data-action="select-stop" data-id="${esc(stop.id)}">
          <span class="row-main"><span class="row-title">${esc(stop.name)}</span>${stop.note ? `<span class="row-sub">${esc(stop.note)}</span>` : ''}</span>
          <span class="dist">${formatDistance(stop.distM)}</span>
        </button>`).join('')}</div>`;
      content = `${arrivalsHtml}<div class="scroll list" style="--c:${color}">${shown.map(stopList).join('')}</div>`;
    }

    sheet.innerHTML = `<div class="sheet-head">
        ${badge(line.code, color, text)}
        <h2>${esc(line.name || `Linha ${line.code}`)}</h2>
        <button class="round" type="button" data-action="toggle-fav" data-code="${esc(line.code)}" aria-pressed="${fav}" aria-label="${fav ? 'Soltar' : 'Fixar'} linha ${esc(line.code)}">${icon(fav ? 'pushpin' : 'pushpin-empty')}</button>
        <button class="round" type="button" data-action="hide-details" aria-label="Fechar detalhes">${icon('close')}</button>
      </div>
      ${destinationPicker(line)}
      ${tabs}
      ${errorHtml}
      ${content}`;
    const newScroll = sheet.querySelector('.scroll');
    if (newScroll && prevTop) newScroll.scrollTop = prevTop;
    updateAges();
  }

  function renderNearby() {
    const sheet = $('#nearby-sheet');
    if (state.overlay !== 'nearby') {
      sheet.hidden = true;
      sheet.innerHTML = '';
      return;
    }
    sheet.hidden = false;
    let body;
    if (state.nearbyLoading) {
      body = '<p class="message">Procurando os pontos…</p>';
    } else if (!state.nearbyStops.length) {
      body = '<p class="message">Nenhum ponto de ônibus em até 700 m. Toque em outro lugar do mapa.</p>';
    } else {
      body = `<div class="scroll nearby">${state.nearbyStops.map((stop) => {
        const badges = stop.lines.map((code) => {
          const { color, text } = lineColors(code);
          return `<button class="line-badge${sizeClass(code)}" type="button" data-action="select-line" data-code="${esc(code)}" aria-label="Linha ${esc(code)}" style="background:${color};color:${text}">${esc(code)}</button>`;
        }).join('');
        return `<div class="nearby-item">
          <button class="nearby-stop" type="button" data-action="center-stop" data-lat="${stop.lat}" data-lon="${stop.lon}">
            <span class="name">${esc(stop.name)}</span><span class="dist">${formatDistance(stop.distanceM)}</span>
          </button>
          <div class="badges">${badges}</div>
        </div>`;
      }).join('')}</div>`;
    }
    sheet.innerHTML = `<div class="sheet-head">
        <h2>${!state.place ? 'Perto de você' : state.place.name ? `Perto de ${esc(state.place.name)}` : 'Perto deste lugar'}<small>Até 700 m. Toque no mapa para mudar.</small></h2>
        <button class="round" type="button" data-action="close-nearby" aria-label="Fechar">${icon('close')}</button>
      </div>
      ${body}`;
  }

  function renderSettings() {
    const el = $('#settings');
    if (state.overlay !== 'settings') {
      el.hidden = true;
      el.innerHTML = '';
      return;
    }
    el.hidden = false;
    const prevTop = el.scrollTop;
    const option = (name, title, detail) => `<button class="option" type="button" role="switch" aria-checked="${state[name]}" data-action="toggle-option" data-option="${name}">
        <span><strong>${title}</strong><small>${detail}</small></span><i></i>
      </button>`;
    el.innerHTML = `<div class="settings-inner">
      <div class="settings-head">
        <button class="icon-btn" type="button" data-action="close-settings" aria-label="Voltar">${icon('back')}</button>
        <h1>Ajustes</h1>
      </div>
      ${option('showRoutes', 'Mostrar o trajeto', 'Desenha no mapa o caminho das linhas fixadas.')}
      ${option('showNumbers', 'Mostrar o número da linha', 'Troca a gota, que aponta a direção, pelo número.')}
      <h2>Ônibus sem sinal</h2>
      <p>Depois de 2 minutos sem GPS, o ônibus fica vazado no mapa e aparece como sem sinal. Ele pode já ter passado do lugar mostrado ou estar atrasado. Depois de 10 minutos, sai do mapa.</p>
      <p>Entre uma leitura do GPS e outra, o mapa move o ônibus pelo trajeto na velocidade recente dele. É uma estimativa: a hora ao lado de cada ônibus é a da última leitura de verdade.</p>
      <p>Ônibus na garagem ou parado fora do trajeto não aparece no mapa.</p>
      <h2>Versão ${APP_VERSION}</h2>
      <p>Ônibus do município do Rio de Janeiro em tempo real, sem anúncios, sem cadastro e sem rastreamento.</p>
      <p>Mostramos paradas e distância, sem inventar minutos. A idade do dado aparece em cada ônibus.</p>
      <h2>Privacidade</h2>
      <p>A localização é opcional e fica no aparelho. Linhas e ônibus fixados também.</p>
      <p>A SMTR recebe a linha consultada, por meio do servidor do Busones. O OpenFreeMap recebe a área do mapa e o IP da conexão.</p>
      <h2>Dados e créditos</h2>
      <p><strong>Posições dos ônibus</strong>ITS da SMTR, Prefeitura do Rio de Janeiro</p>
      <p><strong>Linhas, traçados e paradas</strong>GTFS oficial da SMTR (CC BY 4.0)</p>
      <p><strong>Mapa</strong>© colaboradores do OpenStreetMap e OpenMapTiles, servido pelo OpenFreeMap e desenhado com MapLibre (BSD-3-Clause)</p>
      <p><strong>Código</strong>Aberto sob GPL-3.0-or-later. Projeto independente, sem vínculo com a Prefeitura.</p>
    </div>`;
    el.scrollTop = prevTop;
  }

  function render() {
    renderTop();
    renderHome();
    renderLineSheet();
    renderNearby();
    renderPlace();
    renderSettings();
    renderMap();
    updateAges();
  }

  function updateAges() {
    const serverNow = Date.now() + state.serverOffsetMs;
    document.querySelectorAll('.age[data-fix-at]').forEach((el) => {
      const fix = Number(el.dataset.fixAt);
      if (!Number.isFinite(fix)) return;
      const age = Math.max(0, serverNow - fix);
      const silent = age > C.SILENT_AFTER_MS;
      el.textContent = silent ? `sem sinal há ${Math.floor(age / 60000)} min` : 'há ' + formatAge(age);
      el.classList.toggle('silent', silent);
    });
    document.querySelectorAll('[data-fetched-age]').forEach((el) => {
      if (state.lastFetchedAt != null) el.textContent = 'atualizado há ' + formatAge(Date.now() - state.lastFetchedAt);
    });
  }

  /* ---------- localização / pontos próximos ---------- */
  function watchUser() {
    if (!navigator.geolocation || state.userWatch != null) return;
    state.userWatch = navigator.geolocation.watchPosition((pos) => {
      const first = !state.userLocation;
      state.userLocation = { lat: pos.coords.latitude, lon: pos.coords.longitude };
      renderUser();
      const idle = state.overlay === 'none' && !state.favorites.length && !state.pinnedBuses.length;
      if (first && idle) centerOn(state.userLocation.lat, state.userLocation.lon, 14);
    }, () => {}, { enableHighAccuracy: true, maximumAge: 15000 });
  }

  function stopWatchingUser() {
    if (state.userWatch != null) navigator.geolocation.clearWatch(state.userWatch);
    state.userWatch = null;
  }

  function locateAndShowNearby() {
    if (!navigator.geolocation) {
      setNotice('Geolocalização indisponível neste navegador.');
      return;
    }
    state.place = null;
    state.overlay = 'nearby';
    state.nearbyLoading = true;
    state.nearbyStops = [];
    state.notice = null;
    render();
    navigator.geolocation.getCurrentPosition(async (pos) => {
      if (state.place) return;
      const lat = pos.coords.latitude, lon = pos.coords.longitude;
      state.userLocation = { lat, lon };
      renderUser();
      watchUser();
      try {
        await loadNearbyData();
      } catch (err) {
        state.nearbyLoading = false;
        state.overlay = state.selectedLine ? 'line' : 'none';
        setNotice('Não consegui carregar os pontos próximos.');
        render();
        return;
      }
      const ageMin = Math.max(0, Math.floor((Date.now() - pos.timestamp) / 60000));
      if (ageMin >= 5) state.notice = `Usando sua última localização conhecida (há ${ageMin} min).`;
      state.nearbyStops = computeNearby(lat, lon);
      state.nearbyLoading = false;
      render();
      centerOn(lat, lon, 14.6);
    }, (err) => {
      if (state.place) return;
      state.nearbyLoading = false;
      state.overlay = state.selectedLine ? 'line' : 'none';
      setNotice(err && err.code === 1
        ? 'Sem a localização, busque um ponto pelo nome ou segure o dedo no mapa.'
        : 'Não consegui obter sua localização agora.');
      render();
    }, { enableHighAccuracy: true, timeout: 10000, maximumAge: 60000 });
  }

  function closeNearby() {
    state.place = null;
    state.overlay = state.selectedLine ? 'line' : 'none';
    render();
  }
  function openSettings() {
    state.overlay = 'settings';
    state.notice = null;
    render();
  }
  function closeSettings() {
    state.overlay = state.selectedLine ? 'line' : 'none';
    render();
  }

  /* ---------- eventos ---------- */
  function openStop(id) {
    const stop = state.stopSuggestions.find((g) => g.id === id);
    if (stop) showPlace(stop.lat, stop.lon, stop.name);
    $('#search-field').blur();
  }

  function submitSearch() {
    if (state.stopSuggestions.length && (state.stopsFirst || !state.suggestions.length)) {
      openStop(state.stopSuggestions[0].id);
    } else if (state.suggestions.length) {
      searchLine(state.suggestions[0].code);
    } else if (state.query.trim()) {
      const exact = state.catalog.find((l) => l.code.toLowerCase() === state.query.trim().toLowerCase());
      if (exact) searchLine(exact.code);
    }
  }

  function wire() {
    const field = $('#search-field');
    field.addEventListener('input', () => {
      state.query = field.value;
      updateSuggestions();
      renderTop();
    });
    field.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') { e.preventDefault(); submitSearch(); }
      if (e.key === 'Escape') { state.query = ''; state.suggestions = []; renderTop(); }
    });
    $('#search-clear').addEventListener('click', () => {
      state.query = '';
      state.suggestions = [];
      field.value = '';
      renderTop();
      field.focus();
    });

    document.addEventListener('click', (e) => {
      const target = e.target.closest('[data-action]');
      if (!target) return;
      const action = target.dataset.action;
      const code = target.dataset.code;
      switch (action) {
        case 'select-line':
          e.preventDefault();
          selectLine(code);
          break;
        case 'search-line': searchLine(code); break;
        case 'open-stop': openStop(target.dataset.id); break;
        case 'toggle-fav':
          e.preventDefault();
          e.stopPropagation();
          toggleFavorite(code);
          if ('leave' in target.dataset) closeLine();
          break;
        case 'close-line': closeLine(); break;
        case 'show-details': showDetails(true); break;
        case 'hide-details': showDetails(false); break;
        case 'select-dir': selectDir(target.dataset.index === '' ? null : Number(target.dataset.index)); break;
        case 'select-tab': selectLineTab(Number(target.dataset.tab)); break;
        case 'select-bus': selectBus(target.dataset.id); break;
        case 'select-stop': selectStop(target.dataset.id); break;
        case 'clear-error':
          state.error = null;
          renderLineSheet();
          break;
        case 'open-settings': openSettings(); break;
        case 'close-settings': closeSettings(); break;
        case 'toggle-option': toggleOption(target.dataset.option); break;
        case 'toggle-bus-pin':
          toggleBusPin(code, target.dataset.id);
          if ('leave' in target.dataset) closeLine();
          break;
        case 'open-pinned': selectLine(code, target.dataset.id); break;
        case 'locate': locateAndShowNearby(); break;
        case 'close-nearby': closeNearby(); break;
        case 'dismiss-notice': clearNotice(); break;
        case 'center-stop':
          centerOn(Number(target.dataset.lat), Number(target.dataset.lon), 15.5);
          break;
        default: break;
      }
    });

    document.addEventListener('keydown', (e) => {
      if (e.key !== 'Escape') return;
      if (state.overlay === 'settings') closeSettings();
      else if (state.overlay === 'nearby') closeNearby();
      else if (state.overlay === 'line' && state.details) showDetails(false);
      else if (state.overlay === 'line') closeLine();
    });

    const resume = () => {
      if (state.selectedLine) {
        startPolling(state.selectedLine);
      } else if (state.overlay !== 'line') {
        startOverview();
      }
    };
    window.addEventListener('online', resume);
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'hidden') {
        stopPolling();
        stopOverview();
        stopWatchingUser();
        return;
      }
      watchUser();
      resume();
    });

    if ('serviceWorker' in navigator) {
      window.addEventListener('load', () => {
        navigator.serviceWorker.register('sw.js').catch(() => {});
      });
    }
  }

  function boot() {
    loadLocal();
    wire();
    window.addEventListener('resize', applyInsets);
    const observer = new ResizeObserver(applyInsets);
    document.querySelectorAll('.sheet').forEach((el) => observer.observe(el));
    setInterval(updateAges, 1000);
    setInterval(keepMoving, 250);
    render();
    requestAnimationFrame(() => setTimeout(initMap));
    watchUser();
    loadCatalog().then(() => {
      const initial = readLineParam();
      if (initial) selectLine(initial); else startOverview();
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
