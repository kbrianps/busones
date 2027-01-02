/* Núcleo puro do Busones web: mesmas regras do app Android.
 * Sem DOM e sem dependências: roda no navegador e nos testes do Node.
 */
(function (root, factory) {
  const api = factory();
  api.VERSION = 'busones-0.6.0';
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.BusonesCore = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  const MAX_FIX_AGE_MS = 10 * 60 * 1000;
  const SILENT_AFTER_MS = 2 * 60 * 1000;
  const ON_ROUTE_M = 150;
  const AT_TERMINAL_M = 250;
  const FAR_FROM_ROUTE_M = 1500;
  const GARAGE_STREET_M = 35;
  const PARKED_AFTER_MS = 3 * 60 * 1000;
  const STOPPED_KMH = 3;
  const ESTIMATE_MS = 90 * 1000;
  const ESTIMATE_ROUTE_M = 50;
  const GARAGES = [
    [-22.954096, -43.351612, -22.949245, -43.346931],
    [-22.816655, -43.189539, -22.81396, -43.186029],
    [-22.896425, -43.534164, -22.892652, -43.530653],
    [-22.817194, -43.283155, -22.814499, -43.279645],
    [-22.883489, -43.627195, -22.880794, -43.624854],
    [-22.93092, -43.255656, -22.928225, -43.25273],
    [-22.863008, -43.535919, -22.861391, -43.532994],
    [-22.890496, -43.293687, -22.887801, -43.291347],
    [-22.877021, -43.421239, -22.874865, -43.418314],
    [-22.818272, -43.303049, -22.816116, -43.300123],
    [-22.818811, -43.395495, -22.815577, -43.391984],
    [-22.885106, -43.496717, -22.88295, -43.493792],
    [-22.869475, -43.293687, -22.867319, -43.290177],
    [-22.902893, -43.556398, -22.900737, -43.554057],
    [-22.859774, -43.372091, -22.85654, -43.370335],
    [-22.86193, -43.356878, -22.859774, -43.354538],
    [-22.878099, -43.369165, -22.875943, -43.36741],
    [-22.881333, -43.358633, -22.879177, -43.356293],
    [-22.918523, -43.609057, -22.915828, -43.606716],
    [-22.903432, -43.298953, -22.901276, -43.297198],
    [-22.961103, -43.396665, -22.959486, -43.39491],
    [-22.897503, -43.561664, -22.895347, -43.559908],
    [-22.868397, -43.259166, -22.86678, -43.257996],
  ];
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

  function onRoute(geom, proj) {
    if (!proj) return false;
    const atEnd = proj.alongM < 1 || proj.alongM > geom.totalM - 1;
    return proj.distanceM <= (atEnd ? AT_TERMINAL_M : ON_ROUTE_M);
  }

  function inGarage(lat, lon) {
    return GARAGES.some(([south, west, north, east]) => lat >= south && lat <= north && lon >= west && lon <= east);
  }

  function restingPlace(line, fix, movedAtMs) {
    const routes = (line ? line.dirs : []).filter((d) => d.geometry && d.geometry.points.length >= 2)
      .map((d) => ({ geom: d.geometry, proj: projectOnGeometry(d.geometry, fix.lat, fix.lon, null) }));
    if (!routes.length) return null;
    const nearest = Math.min(...routes.map((r) => r.proj.distanceM));
    if (nearest > GARAGE_STREET_M && inGarage(fix.lat, fix.lon)) return 'garage';
    if (routes.some((r) => onRoute(r.geom, r.proj))) return null;
    return nearest > FAR_FROM_ROUTE_M || fix.fixAtMs - movedAtMs > PARKED_AFTER_MS ? 'away' : null;
  }

  function paceMs(fix, alongM, dirIndex, previous) {
    const now = (fix.speedKmh || 0) / 3.6;
    if (alongM == null) return 0;
    if (previous && previous.dirIndex === dirIndex && previous.alongM != null) {
      const seconds = (fix.fixAtMs - previous.fixAtMs) / 1000;
      if (seconds === 0) return previous.paceMs || 0;
      const recent = Math.max(0, alongM - previous.alongM) / seconds;
      if (seconds >= 10 && seconds <= 120 && recent <= 25) return recent * 0.6 + now * 0.3;
    }
    return now * 0.9;
  }

  function estimatePosition(line, bus, nowMs) {
    const dir = line && bus.dirIndex != null ? line.dirs[bus.dirIndex] : null;
    if (!dir || bus.idle || bus.alongM == null || bus.routeM > ESTIMATE_ROUTE_M) {
      return { lat: bus.lat, lon: bus.lon, alongM: null, headingDeg: bus.headingDeg };
    }
    const seconds = Math.max(0, Math.min(ESTIMATE_MS, nowMs - bus.fixAtMs)) / 1000;
    const alongM = Math.min(dir.geometry.totalM, bus.alongM + (bus.paceMs || 0) * seconds);
    return { ...pointAlong(dir.geometry, alongM), alongM, headingDeg: headingAlong(dir.geometry, alongM) };
  }

  function glide(shown, target) {
    if (!shown || shown.dirIndex !== target.dirIndex) return target;
    const gap = haversineM(shown, target);
    if (gap > 400) return target;
    if (shown.alongM != null && target.alongM != null && shown.alongM > target.alongM && gap < 60) return shown;
    const mix = (a, b) => a + (b - a) * 0.25;
    return {
      ...target,
      lat: mix(shown.lat, target.lat),
      lon: mix(shown.lon, target.lon),
      alongM: shown.alongM != null && target.alongM != null ? mix(shown.alongM, target.alongM) : target.alongM,
    };
  }

  const WEEKDAYS = ['domingo', 'segunda', 'terça', 'quarta', 'quinta', 'sexta', 'sábado'];
  const HOLIDAYS = ['01-01', '01-20', '04-21', '04-23', '05-01', '09-07', '10-12', '11-02', '11-15', '11-20', '12-25'];
  const DAY_MS = 24 * 60 * 60 * 1000;
  const RIO_OFFSET_MS = -3 * 60 * 60 * 1000;

  function easterMs(year) {
    const a = year % 19, b = Math.floor(year / 100), c = year % 100;
    const h = (19 * a + b - Math.floor(b / 4) - Math.floor((b - Math.floor((b + 8) / 25) + 1) / 3) + 15) % 30;
    const l = (32 + 2 * (b % 4) + 2 * Math.floor(c / 4) - h - c % 4) % 7;
    const n = h + l - 7 * Math.floor((a + 11 * h + 22 * l) / 451) + 114;
    return Date.UTC(year, Math.floor(n / 31) - 1, n % 31 + 1);
  }

  function serviceDay(rioMs) {
    const date = new Date(rioMs);
    const day = Math.floor(rioMs / DAY_MS);
    const fromEaster = day - easterMs(date.getUTCFullYear()) / DAY_MS;
    if (HOLIDAYS.includes(date.toISOString().slice(5, 10)) || [-47, -2, 60].includes(fromEaster)) return 2;
    return date.getUTCDay() === 0 ? 2 : date.getUTCDay() === 6 ? 1 : 0;
  }

  function schedule(dirs, nowMs) {
    const freq = dirs.flatMap((d) => d.freq || []);
    if (!freq.length) return null;
    const rio = nowMs + RIO_OFFSET_MS;
    const today = Math.floor(rio / DAY_MS);
    const hour = new Date(rio).getUTCHours();
    const running = (type, h) => freq.filter(([day, from, to]) => day === type && h >= from && h < to);
    const now = running(serviceDay(rio), hour);
    if (now.length) return { every: Math.min(...now.map((f) => f[3])) };
    for (let h = hour + 1; h < 24 * 8; h++) {
      const at = (today + Math.floor(h / 24)) * DAY_MS;
      if (!running(serviceDay(at), h % 24).length) continue;
      const days = Math.floor(h / 24);
      const when = days === 0 ? '' : days === 1 ? 'amanhã ' : `${WEEKDAYS[new Date(at).getUTCDay()]} `;
      return { back: `${when}${h % 24 === 1 || h % 24 === 0 ? 'à' : 'às'} ${h % 24}h` };
    }
    return null;
  }

  function whyEmpty({ code, dirs, where, resting, offline, failed, nowMs }) {
    if (offline) return 'Sem internet. Os ônibus aparecem quando a conexão voltar.';
    if (failed) return 'O GPS da Prefeitura não respondeu. Tentando de novo.';
    const plan = schedule(dirs, nowMs);
    if (plan && plan.back) return `A ${code} não roda neste horário. Volta ${plan.back}, pela tabela da Prefeitura.`;
    if (resting) return `Nenhum ônibus ${where} em viagem agora. ${restingText(resting)}`;
    return `Nenhum ônibus ${where} está transmitindo agora.${plan ? ` Pela tabela, passa um a cada ${plan.every} min.` : ''}`;
  }

  function restingText(count, more = false) {
    return count === 1
      ? `${more ? 'Mais um' : 'Um'} está na garagem ou parado fora do trajeto.`
      : `${more ? 'Mais ' : ''}${count} estão na garagem ou parados fora do trajeto.`;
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
      const prev = previousById.get(f.id);
      let alongM = null, routeM = null, nextStop = null, distanceToNextStopM = null, stopsToNext = null;
      if (dir && dir.geometry && dir.geometry.points.length >= 2) {
        const prevAlong = prev && prev.dirIndex === dirIndex && prev.alongM != null ? prev.alongM : null;
        const proj = projectOnGeometry(dir.geometry, f.lat, f.lon, prevAlong);
        if (onRoute(dir.geometry, proj)) {
          alongM = proj.alongM;
          routeM = proj.distanceM;
          const next = nextStopAlong(dir.stops, alongM);
          if (next) {
            nextStop = next.stop;
            stopsToNext = next.stopsToNext;
            distanceToNextStopM = Math.max(0, next.stop.distM - alongM);
          }
        }
      }
      const moving = f.speedKmh == null || f.speedKmh > STOPPED_KMH;
      const movedAtMs = moving ? f.fixAtMs : prev ? prev.movedAtMs || 0 : 0;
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
        idle: restingPlace(line, f, movedAtMs),
        movedAtMs, routeM,
        paceMs: paceMs(f, alongM, dirIndex, prev),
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
        if (bus.idle || nowMs - bus.fixAtMs > maxAgeMs) continue;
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
    estimatePosition,
    glide,
    schedule,
    serviceDay,
    whyEmpty,
    restingText,
    mergeBuses,
  };
});
