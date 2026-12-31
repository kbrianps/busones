/* Busones PWA: cache do shell e dos dados estáticos; /api/its sempre da rede. */
const CACHE = 'busones-shell-v2';
const PRECACHE = [
  './', 'index.html', 'style.css', 'app.js', 'core.js', 'manifest.webmanifest', 'favicon.svg',
  'icons/icon-192.png', 'icons/icon-512.png',
  'vendor/maplibre/maplibre-gl.js',
  'assets/map-style.json', 'assets/gtfs/lines.json',
];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((c) => c.addAll(PRECACHE)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return; // tiles do OpenFreeMap seguem o cache do navegador
  if (url.pathname.startsWith('/api/')) return;    // dado ao vivo nunca vem do cache

  event.respondWith((async () => {
    const cache = await caches.open(CACHE);
    const cached = await cache.match(req, { ignoreSearch: url.pathname === '/' });
    if (cached) {
      // Atualiza em segundo plano (stale-while-revalidate) para HTML/JS/CSS e GTFS.
      event.waitUntil(
        fetch(req).then((res) => { if (res && res.ok) cache.put(req, res.clone()); }).catch(() => {})
      );
      return cached;
    }
    try {
      const res = await fetch(req);
      if (res && res.ok) cache.put(req, res.clone());
      return res;
    } catch (err) {
      if (req.mode === 'navigate') {
        const fallback = await cache.match('index.html');
        if (fallback) return fallback;
      }
      throw err;
    }
  })());
});
