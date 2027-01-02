/* Núcleo puro do Busones web: mesmas regras do app Android.
 * Sem DOM e sem dependências: roda no navegador e nos testes do Node.
 */
(function (root, factory) {
  const api = factory();
  api.VERSION = 'busones-0.5.0';
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.BusonesCore = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  const MAX_FIX_AGE_MS = 10 * 60 * 1000;
  const SILENT_AFTER_MS = 2 * 60 * 1000;
  const MAX_DISTANCE_TO_SHAPE_M = 1500;
  const EARTH_M_PER_DEG = 111320;

  function decodePolyline(encoded) {
    if (!encoded) return [];
    const out = [];
    let i = 0, lat = 0, lon = 0;
    while (i < encoded.length) {
      const values = [0, 0];
      for (let k = 0; k < 2; k++) {
        let result = 0, shift = 0, b;
        do {
          if (i >= encoded.length) return out;
          b = encoded.charCodeAt(i++) - 63;
          result |= (b & 0x1f) << shift;
          shift += 5;
        } while (b >= 0x20);
        values[k] = (result & 1) ? ~(result >> 1) : (result >> 1);
      }
      lat += values[0];
      lon += values[1];
      out.push({ lat: lat / 100000, lon: lon / 100000 });
    }
    return out;
  }

  function haversineM(a, b) {
    const p = Math.PI / 180;
    const dLat = (b.lat - a.lat) * p;
    const dLon = (b.lon - a.lon) * p;
    const x = Math.sin(dLat / 2) ** 2 +
      Math.cos(a.lat * p) * Math.cos(b.lat * p) * Math.sin(dLon / 2) ** 2;
    return 2 * 6371000 * Math.atan2(Math.sqrt(x), Math.sqrt(1 - x));
  }

  function buildGeometry(points) {
    const cum = [0];
    for (let i = 1; i < points.length; i++) {
      cum[i] = cum[i - 1] + haversineM(points[i - 1], points[i]);
    }
    return { points, cum, totalM: points.length ? cum[cum.length - 1] : 0 };
  }

  function projectOnGeometry(geom, lat, lon, prevAlongM) {
    const points = geom.points;
    if (!points || points.length < 2) return null;
    const kx = EARTH_M_PER_DEG * Math.cos(lat * Math.PI / 180);
    const ky = EARTH_M_PER_DEG;
    const px = (lon - points[0].lon) * kx;
    const py = (lat - points[0].lat) * ky;
    // 1ª passada: menor distância ao traçado.
    let minDist = Infinity;
    for (let i = 1; i < points.length; i++) {
      const ax = (points[i - 1].lon - points[0].lon) * kx;
      const ay = (points[i - 1].lat - points[0].lat) * ky;
      const bx = (points[i].lon - points[0].lon) * kx;
      const by = (points[i].lat - points[0].lat) * ky;
      const dx = bx - ax, dy = by - ay;
      const len2 = dx * dx + dy * dy;
      let t = 0;
      if (len2 > 1e-9) {
        t = ((px - ax) * dx + (py - ay) * dy) / len2;
        t = Math.max(0, Math.min(1, t));
      }
      const qx = ax + t * dx, qy = ay + t * dy;
      const d = Math.hypot(px - qx, py - qy);
      if (d < minDist) minDist = d;
    }
    // 2ª passada: entre os trechos quase empatados (traçado sobreposto),
    // prefere o mais próximo do progresso anterior do veículo.
    let best = null;
    for (let i = 1; i < points.length; i++) {
      const ax = (points[i - 1].lon - points[0].lon) * kx;
      const ay = (points[i - 1].lat - points[0].lat) * ky;
      const bx = (points[i].lon - points[0].lon) * kx;
      const by = (points[i].lat - points[0].lat) * ky;
      const dx = bx - ax, dy = by - ay;
      const len2 = dx * dx + dy * dy;
      let t = 0;
      if (len2 > 1e-9) {
        t = ((px - ax) * dx + (py - ay) * dy) / len2;
        t = Math.max(0, Math.min(1, t));
      }
      const qx = ax + t * dx, qy = ay + t * dy;
      const d = Math.hypot(px - qx, py - qy);
      if (prevAlongM != null && d > minDist + 40) continue;
      const segLen = geom.cum[i] - geom.cum[i - 1];
      const along = Math.max(0, Math.min(geom.totalM, geom.cum[i - 1] + t * segLen));
      if (best == null) { best = { alongM: along, distanceM: d, gap: 0 }; continue; }
      if (prevAlongM != null) {
        const gapHere = Math.abs(along - prevAlongM);
        if (gapHere < best.gap || (gapHere === best.gap && d < best.distanceM)) best = { alongM: along, distanceM: d, gap: gapHere };
      } else if (d < best.distanceM) {
        best = { alongM: along, distanceM: d, gap: 0 };
      }
    }
    return best ? { alongM: best.alongM, distanceM: best.distanceM } : null;
  }

  function nextStopAlong(stops, alongM) {
    if (!stops || stops.length === 0) return null;
    let idx = stops.findIndex(s => s.distM >= alongM - 2);
    if (idx < 0) idx = stops.length - 1;
    const target = stops[idx];
    let count = 0;
    for (const s of stops) {
      if (s.distM > alongM + 2 && s.distM <= target.distM + 0.5) count++;
    }
    return { stop: target, stopsToNext: Math.max(1, count) };
  }

  function stopsAway(stops, targetIndex, alongM) {
    if (!stops || targetIndex < 0 || targetIndex >= stops.length) return null;
    const target = stops[targetIndex];
    if (target.distM < alongM - 2) return null;
    let count = 0;
    for (const s of stops) {
      if (s.distM > alongM + 2 && s.distM <= target.distM + 0.5) count++;
    }
    return Math.max(1, count);
  }

  function chooseNearestDir(candidates, lat, lon) {
    if (!lat || !lon) return null;
    let best = null;
    for (const dir of candidates) {
      if (!dir.geometry || dir.geometry.points.length < 2) continue;
      const proj = projectOnGeometry(dir.geometry, lat, lon);
      if (!proj) continue;
      if (!best || proj.distanceM < best.distanceM) best = { index: dir.index, distanceM: proj.distanceM };
    }
    return best ? best.index : null;
  }

  function lineDirForBus(line, shapeId, directionId, sentido, lat, lon) {
    if (!line || !line.dirs || line.dirs.length === 0) return null;
    if (line.dirs.length === 1) return 0;
    const s = String(sentido || '').toLowerCase();
    const byDirection = directionId != null ? line.dirs.filter(d => d.dirId === directionId) : [];
    const bySentido = s === 'ida' ? line.dirs.filter(d => d.dirId === 0)
      : s === 'volta' ? line.dirs.filter(d => d.dirId === 1)
      : s === 'circular' ? line.dirs.filter(d => d.circular)
      : [];
    const directional = byDirection.length ? byDirection : bySentido;
    if (directional.length) {
      // O shape_id do ITS às vezes vem de outro fornecedor com id de shape de
      // outro sentido; o sentido do feed manda, e o shape_id só desempata
      // variantes dentro desse sentido.
      if (shapeId) {
        const exact = directional.find(d => (d.shapeId || '').toLowerCase() === String(shapeId).toLowerCase());
        if (exact) return exact.index;
      }
      if (directional.length === 1) return directional[0].index;
      const nearest = chooseNearestDir(directional, lat, lon);
      return nearest != null ? nearest : directional[0].index;
    }
    // Sem sentido/direction_id: usa o shape_id e, se não bater, a geometria.
    if (shapeId) {
      const exact = line.dirs.find(d => (d.shapeId || '').toLowerCase() === String(shapeId).toLowerCase());
      if (exact) return exact.index;
    }
    const nearest = chooseNearestDir(line.dirs, lat, lon);
    return nearest != null ? nearest : 0;
  }

  const SAME_STOP_M = 300;

  function normalizeSearch(s) {
    return String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
  }

  function stopGroups(stops, stopLines) {
    const byName = new Map();
    for (const [id, lat, lon, name] of stops) {
      const lines = stopLines[id] || [];
      const key = normalizeSearch(name);
      if (!lines.length || !key) continue;
      const same = byName.get(key) || byName.set(key, []).get(key);
      const at = { lat: Number(lat), lon: Number(lon) };
      const group = same.find((g) => haversineM(g, at) <= SAME_STOP_M);
      if (group) lines.forEach((code) => group.lines.includes(code) || group.lines.push(code));
      else same.push({ id, key, name, ...at, lines: [...lines] });
    }
    return [...byName.values()].flat();
  }

  function mergeSameName(nearest) {
    const byName = new Map();
    for (const stop of nearest) {
      const key = normalizeSearch(stop.name);
      const first = byName.get(key);
      byName.set(key, first ? { ...first, lines: [...new Set([...first.lines, ...stop.lines])] } : stop);
    }
    return [...byName.values()];
  }

  function matchStops(groups, query, limit = 5) {
    const q = normalizeSearch(query);
    if (q.length < 3) return [];
    const rank = ({ key }) => (key === q ? 0 : key.startsWith(q) ? 1 : key.includes(` ${q}`) ? 2 : 3);
    return groups
      .filter((g) => g.key.includes(q))
      .sort((a, b) => rank(a) - rank(b) || b.lines.length - a.lines.length || a.name.localeCompare(b.name))
      .slice(0, limit);
  }

  function stopsFirst(lines, query) {
    const compact = normalizeSearch(query).replace(/\s+/g, '');
    return !lines.some((line) => normalizeSearch(line.code).startsWith(compact));
  }

  function linesPreview(lines) {
    const rest = lines.length - 4;
    return `Passam ${lines.slice(0, 4).join(', ')}${rest > 0 ? ` e mais ${rest}` : ''}`.replace(/^Passam ([^,]+)$/, 'Passa $1');
  }

  function matchLines(lines, query, limit = 25) {
    const q = normalizeSearch(query);
    if (!q) return [];
    const compact = q.replace(/\s+/g, '');
    const rank = (line) => {
      const code = normalizeSearch(line.code);
      if (code === compact) return 0;
      if (code.startsWith(compact)) return 1;
      return 2;
    };
    return lines
      .filter(l => normalizeSearch(l.code).includes(compact) || normalizeSearch(l.name).includes(q))
      .sort((a, b) => rank(a) - rank(b) || a.code.length - b.code.length || a.code.localeCompare(b.code))
      .slice(0, limit);
  }

  function parseIsoMs(raw) {
    if (!raw) return null;
    const t = Date.parse(raw);
    return Number.isFinite(t) ? t : null;
  }

  function parseItsPage(body) {
    const root = typeof body === 'string' ? JSON.parse(body) : body;
    const providers = {};
    if (root.providers_status && typeof root.providers_status === 'object') {
      for (const k of Object.keys(root.providers_status)) providers[k] = String(root.providers_status[k]);
    }
    const rows = [];
    for (const o of (Array.isArray(root.data) ? root.data : [])) {
      if (!o) continue;
      const id = String(o.id_veiculo || '').trim();
      if (!id) continue;
      const lat = Number(o.latitude), lon = Number(o.longitude);
      if (!Number.isFinite(lat) || !Number.isFinite(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180) continue;
      const fixAtMs = parseIsoMs(o.datetime);
      if (fixAtMs == null) continue;
      rows.push({
        id,
        vendor: o.fornecedor || '',
        mode: String(o.modo || '').toLowerCase(),
        service: String(o.servico || '').trim(),
        sentido: String(o.sentido || '').trim(),
        lat, lon,
        speedKmh: o.velocidade == null ? null : Number(o.velocidade),
        bearingDeg: o.direcao == null ? null : Number(o.direcao),
        shapeId: String(o.shape_id || '').trim(),
        directionId: o.direction_id == null ? null : Number(o.direction_id),
        fixAtMs,
        quality: o.qualidade_sinal || '',
      });
    }
    return {
      rows,
      minuteUtc: root.minuto_utc || null,
      providers,
      nextCursor: root.next_cursor || null,
    };
  }

  function serviceCodeCandidates(lineCode, catalogCodes) {
    const code = String(lineCode || '').trim();
    const out = [code];
    const has = (c) => catalogCodes instanceof Set ? catalogCodes.has(c) : catalogCodes.includes(c);
    if (code && /^\d+$/.test(code)) {
      const trimmed = code.replace(/^0+/, '');
      if (trimmed && trimmed !== code && !has(trimmed)) out.push(trimmed);
      const padded = code.padStart(3, '0');
      if (padded !== code && !has(padded)) out.push(padded);
    }
    return out;
  }

  function betterFix(a, b) {
    if (a.fixAtMs !== b.fixAtMs) return a.fixAtMs > b.fixAtMs;
    if (!!a.shapeId !== !!b.shapeId) return !!a.shapeId;
    return a.quality === 'NOMINAL' && b.quality !== 'NOMINAL';
  }

  function cleanBuses(line, acceptedCodes, raw, nowMs, maxAgeMs = MAX_FIX_AGE_MS, previousBuses = []) {
    const previousById = new Map();
    for (const b of previousBuses || []) previousById.set(b.id, b);
    const accepted = new Set((acceptedCodes || []).map(s => String(s).trim().toLowerCase()).filter(Boolean));
    const byVehicle = new Map();
    for (const f of raw || []) {
      if (f.mode && f.mode !== 'onibus' && f.mode !== 'brt') continue;
      if (accepted.size && !accepted.has(String(f.service || '').toLowerCase())) continue;
      const prev = byVehicle.get(f.id);
      if (!prev || betterFix(f, prev)) byVehicle.set(f.id, f);
    }
    const out = [];
    for (const f of byVehicle.values()) {
      const age = nowMs - f.fixAtMs;
      if (age > maxAgeMs) continue;
      if (age < -60000) continue;
      const dirIndex = lineDirForBus(line, f.shapeId, f.directionId, f.sentido, f.lat, f.lon);
      const dir = line && dirIndex != null ? line.dirs[dirIndex] : null;
      let alongM = null, nextStop = null, distanceToNextStopM = null, stopsToNext = null;
      if (dir && dir.geometry && dir.geometry.points.length >= 2) {
        const prev = previousById.get(f.id);
        const prevAlong = prev && prev.dirIndex === dirIndex && prev.alongM != null ? prev.alongM : null;
        const proj = projectOnGeometry(dir.geometry, f.lat, f.lon, prevAlong);
        if (proj && proj.distanceM <= MAX_DISTANCE_TO_SHAPE_M) {
          alongM = proj.alongM;
          const next = nextStopAlong(dir.stops, alongM);
          if (next) {
            nextStop = next.stop;
            stopsToNext = next.stopsToNext;
            distanceToNextStopM = Math.max(0, next.stop.distM - alongM);
          }
        }
      }
      out.push({
        id: f.id,
        lineCode: line ? line.code : f.service,
        vendor: f.vendor,
        mode: f.mode,
        sentido: f.sentido,
        lat: f.lat, lon: f.lon,
        speedKmh: f.speedKmh,
        bearingDeg: f.bearingDeg,
        shapeId: f.shapeId,
        directionId: f.directionId,
        fixAtMs: f.fixAtMs,
        headingDeg: dir ? headingAlong(dir.geometry, alongM) : null,
        dirIndex, alongM, nextStop, distanceToNextStopM, stopsToNext,
      });
    }
    out.sort((a, b) => {
      const da = a.dirIndex == null ? 99 : a.dirIndex;
      const db = b.dirIndex == null ? 99 : b.dirIndex;
      if (da !== db) return da - db;
      const aa = a.alongM == null ? Infinity : a.alongM;
      const ab = b.alongM == null ? Infinity : b.alongM;
      if (aa !== ab) return aa - ab;
      return a.id.localeCompare(b.id);
    });
    return out;
  }

  function mergeBuses(previous, latest, nowMs, maxAgeMs = MAX_FIX_AGE_MS) {
    const byId = new Map();
    for (const b of previous || []) byId.set(b.id, b);
    for (const b of latest || []) {
      const old = byId.get(b.id);
      if (!old || b.fixAtMs >= old.fixAtMs) byId.set(b.id, b);
    }
    return Array.from(byId.values())
      .filter(b => nowMs - b.fixAtMs <= maxAgeMs)
      .sort((a, b) => {
        const da = a.dirIndex == null ? 99 : a.dirIndex;
        const db = b.dirIndex == null ? 99 : b.dirIndex;
        if (da !== db) return da - db;
        const aa = a.alongM == null ? Infinity : a.alongM;
        const ab = b.alongM == null ? Infinity : b.alongM;
        if (aa !== ab) return aa - ab;
        return a.id.localeCompare(b.id);
      });
  }

  function watchedLines(favorites, pinnedBuses) {
    return Array.from(new Set([...favorites, ...pinnedBuses.map((p) => p.line)]));
  }

  function isBusPinned(pinnedBuses, id) {
    return pinnedBuses.some((p) => p.id === id);
  }

  function togglePinnedBus(pinnedBuses, line, id, max) {
    if (isBusPinned(pinnedBuses, id)) return pinnedBuses.filter((p) => p.id !== id);
    if (pinnedBuses.length >= max) return null;
    return [...pinnedBuses, { line, id }];
  }

  const LINE_PALETTE = ['#1557D6', '#0B8A3E', '#C27C00', '#7B2CBF', '#0891B2', '#C026D3', '#7A4A21', '#111827', '#6B7A00', '#5B6770', '#1E3A8A', '#0F9D76'];

  function isReddish(hex) {
    const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
    return r > 120 && g < r * 0.45 && b < r * 0.62;
  }

  function assignColors(previous, codes) {
    const next = {};
    for (const code of codes) {
      const slot = previous[code];
      if (Number.isInteger(slot) && LINE_PALETTE[slot] && !Object.values(next).includes(slot)) next[code] = slot;
    }
    for (const code of codes) {
      if (code in next) continue;
      const free = LINE_PALETTE.findIndex((_, slot) => !Object.values(next).includes(slot));
      next[code] = Math.max(0, free);
    }
    return next;
  }

  function pointAlong(geom, alongM) {
    const target = Math.max(0, Math.min(geom.totalM, alongM));
    let i = geom.cum.findIndex((c) => c >= target);
    if (i <= 0) return geom.points[0];
    const span = geom.cum[i] - geom.cum[i - 1];
    const t = span > 0 ? (target - geom.cum[i - 1]) / span : 0;
    const a = geom.points[i - 1], b = geom.points[i];
    return { lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t };
  }

  function headingAlong(geom, alongM) {
    if (!geom || geom.points.length < 2 || alongM == null) return null;
    const a = pointAlong(geom, alongM - 30);
    const b = pointAlong(geom, alongM + 60);
    const dx = (b.lon - a.lon) * Math.cos(a.lat * Math.PI / 180);
    const dy = b.lat - a.lat;
    if (Math.hypot(dx, dy) < 1e-7) return null;
    return (Math.atan2(dx, dy) * 180 / Math.PI + 360) % 360;
  }

  function isSilent(bus, nowMs) {
    return nowMs - bus.fixAtMs > SILENT_AFTER_MS;
  }

  function overviewRoutes(live, favorites, pinnedBuses, dirChoice) {
    const out = [];
    for (const code of watchedLines(favorites, pinnedBuses)) {
      const entry = live.get(code);
      if (!entry) continue;
      const pinnedDirs = entry.buses.filter((bus) => isBusPinned(pinnedBuses, bus.id)).map((bus) => bus.dirIndex);
      entry.line.dirs.forEach((dir, index) => {
        const chosen = favorites.includes(code) && (goesTo(entry.line, index, dirChoice[code]));
        if (chosen || pinnedDirs.includes(index)) out.push({ line: entry.line, dir });
      });
    }
    return out;
  }

  function destinationName(dir) {
    return dir.circular ? 'Circular' : String(dir.headsign || '').trim().replace(/^Terminal /, 'Term. ');
  }

  function destinations(line) {
    const out = [];
    line.dirs.forEach((dir, index) => {
      const name = destinationName(dir);
      if (name && !out.some((d) => d.name === name)) out.push({ index, name });
    });
    return out;
  }

  function goesTo(line, dirIndex, chosen) {
    if (chosen == null || dirIndex == null || dirIndex === chosen || !line.dirs[chosen]) return true;
    const name = destinationName(line.dirs[chosen]);
    return name !== '' && destinationName(line.dirs[dirIndex]) === name;
  }

  function overviewBuses(live, favorites, pinnedBuses, dirChoice, nowMs, maxAgeMs = MAX_FIX_AGE_MS) {
    const out = [];
    for (const code of watchedLines(favorites, pinnedBuses)) {
      const entry = live.get(code);
      if (!entry) continue;
      for (const bus of entry.buses) {
        if (nowMs - bus.fixAtMs > maxAgeMs) continue;
        const pinned = isBusPinned(pinnedBuses, bus.id);
        if (pinned || (favorites.includes(code) && goesTo(entry.line, bus.dirIndex, dirChoice[code]))) out.push({ line: entry.line, bus, pinned });
      }
    }
    return out;
  }

  return {
    MAX_FIX_AGE_MS,
    SILENT_AFTER_MS,
    isSilent,
    overviewRoutes,
    watchedLines,
    isBusPinned,
    togglePinnedBus,
    overviewBuses,
    goesTo,
    destinations,
    LINE_PALETTE,
    isReddish,
    assignColors,
    headingAlong,
    destinationName,
    decodePolyline,
    haversineM,
    buildGeometry,
    projectOnGeometry,
    nextStopAlong,
    stopsAway,
    lineDirForBus,
    normalizeSearch,
    stopGroups,
    mergeSameName,
    matchStops,
    stopsFirst,
    linesPreview,
    matchLines,
    parseIsoMs,
    parseItsPage,
    serviceCodeCandidates,
    cleanBuses,
    mergeBuses,
  };
});
