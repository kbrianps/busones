#!/usr/bin/env python3
"""Servidor local do Busones web (PWA) + proxy same-origin para o feed ITS.

O ITS não manda cabeçalhos CORS, então o navegador não consegue chamá-lo
direto de outro domínio. Em produção o mesmo contrato é atendido pelo Worker
em web/worker/ (Cloudflare) ou pelo backend busones.

Uso:
    python3 web/serve.py            # http://127.0.0.1:8000
    python3 web/serve.py --port 8080
"""
from __future__ import annotations

import argparse
import json
import mimetypes
import re
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
ITS_URL = "https://its.mobilidade.rio/v1/geolocalizacao/veiculos"
SERVICE_RE = re.compile(r"^[A-Za-z0-9]{1,10}$")
USER_AGENT = "Busones/0.1 (PWA; Rio de Janeiro; +https://github.com/kbrianps/busones)"

MIME = {
    ".html": "text/html; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".mjs": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".webmanifest": "application/manifest+json; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
    ".ico": "image/x-icon",
    ".txt": "text/plain; charset=utf-8",
}


class Handler(BaseHTTPRequestHandler):
    server_version = "BusonesDev/0.1"

    def log_message(self, fmt: str, *args) -> None:  # noqa: A003
        print(f"[busones] {self.address_string()} {fmt % args}")

    def _send(self, status: int, body: bytes, content_type: str, cache: str = "no-cache") -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(body)

    def _json_error(self, status: int, message: str) -> None:
        body = json.dumps({"error": message}, ensure_ascii=False).encode("utf-8")
        self._send(status, body, "application/json; charset=utf-8", "no-store")

    def do_GET(self) -> None:  # noqa: N802
        parsed = urllib.parse.urlsplit(self.path)
        if parsed.path == "/api/its":
            self._proxy_its(parsed.query)
            return
        self._serve_static(parsed.path)

    def _proxy_its(self, query: str) -> None:
        values = urllib.parse.parse_qs(query)
        service = (values.get("servico") or [""])[0].strip()
        if not SERVICE_RE.match(service):
            self._json_error(400, "servico inválido")
            return
        upstream = f"{ITS_URL}?servico={urllib.parse.quote(service)}"
        request = urllib.request.Request(
            upstream,
            headers={"Accept": "application/json", "User-Agent": USER_AGENT},
        )
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                body = response.read()
                status = response.status
        except urllib.error.HTTPError as exc:
            self._json_error(502, f"ITS respondeu {exc.code}")
            return
        except Exception as exc:  # noqa: BLE001
            self._json_error(502, f"ITS indisponível: {exc}")
            return
        # O navegador lê a idade do fix pelo cabeçalho Date desta resposta
        # (o servidor HTTP já o inclui) e o parse é feito em web/core.js.
        self._send(status, body, "application/json; charset=utf-8", "no-store")

    def _serve_static(self, raw_path: str) -> None:
        rel = urllib.parse.unquote(raw_path)
        if rel in ("", "/"):
            rel = "/index.html"
        target = (ROOT / rel.lstrip("/")).resolve()
        try:
            target.relative_to(ROOT)
        except ValueError:
            self._json_error(404, "not found")
            return
        if target.is_dir():
            target = target / "index.html"
        if not target.is_file():
            self._json_error(404, "not found")
            return
        content_type = MIME.get(target.suffix.lower()) or mimetypes.guess_type(target.name)[0] or "application/octet-stream"
        cache = "no-cache"
        if "/vendor/" in str(target) or "/assets/" in str(target):
            cache = "public, max-age=86400"
        try:
            body = target.read_bytes()
        except OSError:
            self._json_error(404, "not found")
            return
        self._send(200, body, content_type, cache)


def main() -> None:
    parser = argparse.ArgumentParser(description="Busones web dev server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Busones web: http://{args.host}:{args.port}/")
    print("Ctrl+C para parar")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
