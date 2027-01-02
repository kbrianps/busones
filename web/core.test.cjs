const assert = require('node:assert/strict');
const C = require('./core.js');

// polyline Google de exemplo
const pts = C.decodePolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@');
assert.equal(pts.length, 3);
assert.ok(Math.abs(pts[0].lat - 38.5) < 1e-4);
assert.ok(Math.abs(pts[2].lon - (-126.453)) < 1e-4);

// projeção
const geom = C.buildGeometry([{ lat: -22.90, lon: -43.20 }, { lat: -22.90, lon: -43.19 }]);
const on = C.projectOnGeometry(geom, -22.90, -43.195);
assert.ok(Math.abs(on.alongM - geom.totalM / 2) < 20);
assert.ok(on.distanceM < 5);
const off = C.projectOnGeometry(geom, -22.901, -43.195);
assert.ok(off.distanceM > 100);

// paradas
const stops = [
  { id: 'a', distM: 0 }, { id: 'b', distM: 500 }, { id: 'c', distM: 900 },
];
const next = C.nextStopAlong(stops, 100);
assert.equal(next.stop.id, 'b');
assert.equal(next.stopsToNext, 1);
assert.equal(C.stopsAway(stops, 2, 100), 2);
assert.equal(C.stopsAway(stops, 2, 950), null);

// direção e variantes
const dirA = { index: 0, dirId: 0, circular: false, shapeId: 'shpA', geometry: C.buildGeometry([{ lat: -22.90, lon: -43.20 }, { lat: -22.90, lon: -43.19 }]), stops: [] };
const dirB = { index: 1, dirId: 0, circular: false, shapeId: 'shpB', geometry: C.buildGeometry([{ lat: -22.91, lon: -43.20 }, { lat: -22.91, lon: -43.19 }]), stops: [] };
const line = { code: '11', name: 'Variante', color: '#1A73E8', text: '#fff', dirs: [dirA, dirB] };
assert.equal(C.lineDirForBus(line, '', 0, 'ida', -22.91, -43.195), 1);
assert.equal(C.lineDirForBus(line, '', 0, 'ida', -22.90, -43.195), 0);
assert.equal(C.lineDirForBus(line, 'shpB', 0, 'ida', -22.90, -43.195), 1);

// candidatos de código: 010 e 10 são linhas diferentes
const catalog = new Set(['010', '10', '007', '474']);
assert.deepEqual(C.serviceCodeCandidates('010', catalog), ['010']);
assert.deepEqual(C.serviceCodeCandidates('10', catalog), ['10']);
assert.deepEqual(C.serviceCodeCandidates('007', catalog), ['007', '7']);
assert.deepEqual(C.serviceCodeCandidates('7', catalog), ['7']);

// parse + higiene
const now = C.parseIsoMs('2026-12-30T12:00:00Z');
const fresh = now - 20000;
const old = now - 11 * 60000;
const page = C.parseItsPage(JSON.stringify({
  minuto_utc: '2026-12-30T12:00:00Z',
  providers_status: { zirix: 'ok' },
  data: [
    { id_veiculo: 'v1', fornecedor: 'zirix', modo: 'onibus', servico: '11', sentido: 'ida', latitude: -22.90, longitude: -43.1955, velocidade: 12, direcao: 90, shape_id: 'shpA', datetime: '2026-12-30T11:59:50Z' },
    { id_veiculo: 'v1', fornecedor: 'conecta', modo: 'onibus', servico: '11', sentido: 'ida', latitude: -22.90, longitude: -43.1955, velocidade: 14, direcao: 90, shape_id: 'shpA', datetime: '2026-12-30T11:59:55Z' },
    { id_veiculo: 'v2', fornecedor: 'zirix', modo: 'onibus', servico: '11', sentido: 'volta', latitude: -22.90, longitude: -43.195, shape_id: 'shpB', datetime: '2026-12-30T11:49:00Z' },
    { id_veiculo: 'v3', fornecedor: 'zirix', modo: 'vlt', servico: '11', sentido: 'ida', latitude: -22.90, longitude: -43.195, shape_id: 'shpA', datetime: '2026-12-30T11:59:50Z' },
  ],
}));
assert.equal(page.rows.length, 4);
assert.equal(page.providers.zirix, 'ok');
const buses = C.cleanBuses(line, ['11'], page.rows, now);
assert.equal(buses.length, 1);
assert.equal(buses[0].id, 'v1');
assert.equal(buses[0].vendor, 'conecta');
assert.ok(Math.abs(buses[0].alongM - geom.totalM / 2) < 60);

// busca sem acento
const lines = [
  { code: '474', name: 'Jacaré - Copacabana' },
  { code: '010', name: 'Bairro de Fátima - Central' },
  { code: '2334', name: 'Campo Grande - Castelo' },
];
assert.equal(C.matchLines(lines, 'jaca')[0].code, '474');
assert.equal(C.matchLines(lines, 'fatima')[0].code, '010');
assert.equal(C.matchLines(lines, '2334')[0].code, '2334');

// retenção no stub do minuto aberto
const prevB = { id: 'v1', fixAtMs: now - 20000, dirIndex: 0, alongM: 10 };
const merged = C.mergeBuses([prevB], [], now);
assert.equal(merged.length, 1);
assert.equal(merged[0].id, 'v1');
assert.equal(C.mergeBuses([prevB], [], now + 700000).length, 0);
const newer = { id: 'v1', fixAtMs: now - 5000, dirIndex: 0, alongM: 30 };
assert.equal(C.mergeBuses([prevB], [newer], now)[0].alongM, 30);

// caso real da 312: shape_id de fornecedor diferente não pode trocar o sentido
const line312 = { code: '312', dirs: [
  { index: 0, dirId: 0, shapeId: 'dk5r', geometry: C.buildGeometry([{ lat: -22.90, lon: -43.25 }, { lat: -22.88, lon: -43.20 }]), stops: [] },
  { index: 1, dirId: 1, shapeId: 'v2mp', geometry: C.buildGeometry([{ lat: -22.88, lon: -43.20 }, { lat: -22.90, lon: -43.25 }]), stops: [] },
] };
assert.equal(C.lineDirForBus(line312, 'dk5r', null, 'volta', -22.89, -43.245), 1);
assert.equal(C.lineDirForBus(line312, 'v2mp', null, 'ida', -22.89, -43.245), 0);

const pinned = C.togglePinnedBus([], '474', 'A1', 2);
assert.deepEqual(pinned, [{ line: '474', id: 'A1' }]);
assert.deepEqual(C.togglePinnedBus(pinned, '474', 'A1', 2), []);
assert.equal(C.togglePinnedBus([...pinned, { line: '312', id: 'B1' }], '908', 'C1', 2), null);
assert.deepEqual(C.watchedLines(['474', '312'], pinned), ['474', '312']);
assert.deepEqual(C.watchedLines(['312'], pinned), ['312', '474']);
const ends = [{ headsign: 'Centro' }, { headsign: 'Bairro' }];
const live = new Map([
  ['474', { line: { code: '474', dirs: ends }, buses: [{ id: 'A1', fixAtMs: now }, { id: 'A2', fixAtMs: now }] }],
  ['312', { line: { code: '312', dirs: ends }, buses: [{ id: 'B1', fixAtMs: now }, { id: 'B2', fixAtMs: old }] }],
]);
const overview = C.overviewBuses(live, ['312'], pinned, {}, now);
assert.deepEqual(overview.map((o) => [o.line.code, o.bus.id, o.pinned]), [['312', 'B1', false], ['474', 'A1', true]]);
live.set('312', { line: { code: '312', dirs: ends }, buses: [{ id: 'B1', dirIndex: 0, fixAtMs: now }, { id: 'B3', dirIndex: 1, fixAtMs: now }] });
live.get('474').buses[0].dirIndex = 1;
const onlyBack = C.overviewBuses(live, ['312', '474'], pinned, { 312: 1, 474: 0 }, now);
assert.deepEqual(onlyBack.map((o) => o.bus.id), ['B3', 'A1', 'A2']);
const groups = C.stopGroups([
  ['a', -22.9, -43.2, 'Praça da Bandeira', ''], ['b', -22.901, -43.2, 'Praça da Bandeira', ''],
  ['c', -22.8, -43.3, 'Praça da Bandeira', ''], ['d', -22.9, -43.2, 'Bandeira', ''], ['e', -22.9, -43.2, 'Sem linha', ''],
], { a: ['1', '2'], b: ['2', '3'], c: ['9'], d: ['4'] });
assert.deepEqual(groups.map((g) => [g.id, g.lines]), [['a', ['1', '2', '3']], ['c', ['9']], ['d', ['4']]]);
assert.deepEqual(C.matchStops(groups, 'BANDEIRA').map((g) => g.id), ['d', 'a', 'c']);
assert.deepEqual(C.matchStops(groups, 'praca').map((g) => g.id), ['a', 'c']);
assert.deepEqual(C.matchStops(groups, 'ba'), []);
assert.deepEqual(
  C.mergeSameName([{ name: 'Central', distanceM: 5, lines: ['1'] }, { name: 'Sé', distanceM: 6, lines: ['3'] }, { name: 'CENTRAL', distanceM: 9, lines: ['1', '2'] }]),
  [{ name: 'Central', distanceM: 5, lines: ['1', '2'] }, { name: 'Sé', distanceM: 6, lines: ['3'] }],
);
assert.equal(C.stopsFirst([{ code: '474' }], '47'), false);
assert.equal(C.stopsFirst([{ code: '474' }], 'jacaré'), true);
assert.equal(C.linesPreview(['1']), 'Passa 1');
assert.equal(C.linesPreview(['1', '2', '3', '4', '5', '6']), 'Passam 1, 2, 3, 4 e mais 2');
const brt = { dirs: ['Terminal Gentileza', 'Penha', 'Penha', 'Terminal Gentileza'].map((headsign) => ({ headsign })) };
assert.deepEqual(C.destinations(brt), [{ index: 0, name: 'Term. Gentileza' }, { index: 1, name: 'Penha' }]);
assert.deepEqual([0, 1, 2, 3, null].map((i) => C.goesTo(brt, i, 1)), [false, true, true, false, true]);
assert.equal(C.goesTo(brt, 0, null), true);
assert.deepEqual(C.destinations({ dirs: [{ headsign: 'Méier', circular: true }] }), [{ index: 0, name: 'Circular' }]);

const east = C.buildGeometry([{ lat: -22.90, lon: -43.20 }, { lat: -22.90, lon: -43.19 }, { lat: -22.89, lon: -43.19 }]);
assert.ok(Math.abs(C.headingAlong(east, 300) - 90) < 1);
assert.ok(C.headingAlong(east, east.totalM) < 1);
assert.equal(C.headingAlong(east, null), null);
const colors = C.assignColors({}, ['474', '312', '908']);
assert.deepEqual(colors, { 474: 0, 312: 1, 908: 2 });
assert.deepEqual(C.assignColors(colors, ['312', '908', '410']), { 312: 1, 908: 2, 410: 0 });
assert.ok(['#E0282E', '#C5221F', '#8C1D40'].every(C.isReddish));
assert.ok(!C.LINE_PALETTE.some(C.isReddish));
assert.equal(new Set(Object.values(C.assignColors({}, 'abcdefghijkl'.split('')))).size, 12);

assert.equal(C.isSilent({ fixAtMs: 0 }, 119000), false);
assert.equal(C.isSilent({ fixAtMs: 0 }, 121000), true);
const routeLive = new Map([
  ['474', { line: { code: '474', dirs: ['ida', 'volta'] }, buses: [] }],
  ['312', { line: { code: '312', dirs: ['ida', 'volta'] }, buses: [{ id: 'P1', dirIndex: 1 }] }],
]);
const routeDirs = (choice) => C.overviewRoutes(routeLive, ['474'], [{ line: '312', id: 'P1' }], choice).map((r) => r.line.code + r.dir).sort();
assert.deepEqual(routeDirs({}), ['312volta', '474ida', '474volta']);
assert.deepEqual(routeDirs({ 474: 0 }), ['312volta', '474ida']);

const release = require('node:fs').readFileSync(`${__dirname}/sw.js`, 'utf8').match(/VERSION = '([^']+)'/)[1];
for (const file of ['index.html', 'style.css', 'app.js', 'core.js']) {
  assert.ok(require('node:fs').readFileSync(`${__dirname}/${file}`, 'utf8').includes(`busones-${release}`), `${file} sem a versão ${release}`);
}

const street = C.buildGeometry([{ lat: -22.90, lon: -43.20 }, { lat: -22.90, lon: -43.10 }]);
const road = { code: '11', dirs: [{ index: 0, dirId: 0, shapeId: 's', geometry: street, stops: [] }] };
const seen = (lat, lon, speedKmh, secondsAgo = 10, previous = []) => C.cleanBuses(road, ['11'], [{
  id: 'x', vendor: '', mode: 'onibus', service: '11', sentido: 'ida', lat, lon, speedKmh, bearingDeg: null, shapeId: '', directionId: 0, fixAtMs: now - secondsAgo * 1000, quality: '',
}], now, undefined, previous)[0];
assert.equal(seen(-22.90, -43.15, 0).idle, null);
assert.equal(seen(-22.904, -43.15, 0).idle, 'away');
assert.equal(seen(-22.904, -43.15, 30).idle, null);
assert.equal(seen(-22.904, -43.15, 30).alongM, null);
assert.equal(seen(-22.95, -43.15, 30).idle, 'away');
assert.equal(seen(-22.902, -43.20, 0).idle, null);
assert.equal(seen(-22.904, -43.15, 0, 10, [seen(-22.904, -43.15, 30, 100)]).idle, null);
assert.equal(seen(-22.904, -43.15, 0, 10, [seen(-22.904, -43.15, 30, 300)]).idle, 'away');
assert.equal(seen(-22.952, -43.349, 0).idle, 'garage');

const rolling = seen(-22.90, -43.15, 36, 20);
assert.ok(Math.abs(C.estimatePosition(road, rolling, now).alongM - rolling.alongM - 180) < 1);
assert.ok(Math.abs(C.estimatePosition(road, rolling, now + 3600000).alongM - rolling.alongM - 810) < 1);
assert.equal(C.estimatePosition(road, seen(-22.90, -43.10, 60), now).alongM, street.totalM);
const halted = seen(-22.90, -43.15, 0, 10);
assert.equal(C.estimatePosition(road, halted, now).alongM, halted.alongM);
const ahead = { dirIndex: 0, lat: -22.90, lon: -43.1496, alongM: halted.alongM + 41 };
const behind = { dirIndex: 0, lat: -22.90, lon: -43.15, alongM: halted.alongM };
assert.equal(C.glide(ahead, behind), ahead);
assert.ok(C.glide(behind, ahead).alongM > behind.alongM && C.glide(behind, ahead).alongM < ahead.alongM);
assert.equal(C.glide(null, ahead), ahead);

const rio = (text) => Date.parse(`${text}:00-03:00`);
const day = (text) => C.serviceDay(rio(text) - 3 * 3600000);
assert.deepEqual(['2027-01-04T12:00', '2027-01-02T12:00', '2027-01-03T12:00', '2027-01-01T12:00', '2027-02-09T12:00', '2027-03-26T12:00', '2027-05-27T12:00'].map(day), [0, 1, 2, 2, 2, 2, 2]);
const night = [{ freq: [[0, 5, 23, 15], [1, 6, 22, 30]] }];
const why = (text, extra = {}) => C.whyEmpty({ code: '11', dirs: night, where: 'desta linha', resting: 0, nowMs: rio(text), ...extra });
assert.match(why('2027-01-04T04:10'), /Volta às 5h/);
assert.match(why('2027-01-04T23:10'), /Volta amanhã às 5h/);
assert.match(why('2027-01-02T23:10'), /Volta segunda às 5h/);
assert.match(why('2027-01-04T12:00'), /um a cada 15 min/);
assert.match(why('2027-01-04T12:00', { resting: 1 }), /Um está na garagem/);
assert.match(why('2027-01-04T12:00', { offline: true, failed: true }), /^Sem internet/);
assert.match(why('2027-01-04T12:00', { failed: true }), /Prefeitura não respondeu/);
assert.equal(why('2027-01-04T12:00', { dirs: [{}] }), 'Nenhum ônibus desta linha está transmitindo agora.');

console.log('core web: 12 grupos de testes OK');
