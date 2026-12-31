// Worker do Cloudflare para o Busones web: serve os arquivos estáticos de
// web/ e expõe /api/its como proxy same-origin do feed público da SMTR.
// O feed ITS não manda CORS, por isso o navegador precisa deste intermediário.

const UPSTREAM = "https://its.mobilidade.rio/v1/geolocalizacao/veiculos";
const SERVICE_RE = /^[A-Za-z0-9]{1,10}$/;
const USER_AGENT = "Busones/0.1 (PWA; Rio de Janeiro; +https://github.com/kbrianps/busones)";

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/api/its") {
      return handleIts(request, url, ctx);
    }
    return env.ASSETS.fetch(request);
  },
};

async function handleIts(request, url, ctx) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return json({ error: "method not allowed" }, 405, { Allow: "GET, HEAD" });
  }
  const service = (url.searchParams.get("servico") || "").trim();
  if (!SERVICE_RE.test(service)) {
    return json({ error: "servico inválido" }, 400);
  }
  // Cache curto por linha na borda: reduz carga no ITS sem atrasar o dado.
  const cache = caches.default;
  const cacheKey = new Request(`https://busones-its-cache.invalid/its?servico=${service}`);
  if (request.method === "GET") {
    const hit = await cache.match(cacheKey);
    if (hit) return hit;
  }
  let upstream;
  try {
    upstream = await fetch(`${UPSTREAM}?servico=${encodeURIComponent(service)}`, {
      headers: { Accept: "application/json", "User-Agent": USER_AGENT },
      signal: AbortSignal.timeout(12000),
      cf: { cacheTtl: 0, cacheEverything: false },
    });
  } catch (err) {
    return json({ error: "ITS indisponível", detail: String(err) }, 502);
  }
  if (!upstream.ok) {
    return json({ error: "ITS respondeu " + upstream.status }, 502);
  }
  const body = await upstream.text();
  const response = new Response(body, {
    status: 200,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, max-age=5",
      "X-Content-Type-Options": "nosniff",
    },
  });
  if (request.method === "GET" && ctx && ctx.waitUntil) {
    ctx.waitUntil(cache.put(cacheKey, response.clone()));
  }
  return response;
}

function json(obj, status, extra = {}) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      ...extra,
    },
  });
}
