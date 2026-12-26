"""Built-in LAN DashHub HTTP server optimized for Google Nest Hub (2nd Gen) 1024x600."""

from __future__ import annotations

import html
import json
import os
import platform
import shutil
import socket
import threading
import time
from dataclasses import dataclass
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

from .logger import DebugLogger


def detect_lan_ip() -> str:
    """Detect the primary LAN IPv4 address reachable by a Nest Hub on the same network."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("8.8.8.8", 80))
        ip = sock.getsockname()[0]
        if ip and not ip.startswith("127."):
            return ip
    except OSError:
        pass
    finally:
        sock.close()

    try:
        hostname_ip = socket.gethostbyname(socket.gethostname())
        if hostname_ip and not hostname_ip.startswith("127."):
            return hostname_ip
    except OSError:
        pass

    return "127.0.0.1"


def collect_host_stats() -> dict[str, Any]:
    """Read real Linux/POSIX host telemetry for display on DashHub."""
    now = datetime.now()
    stats: dict[str, Any] = {
        "hostname": socket.gethostname(),
        "os": f"{platform.system()} {platform.release()}",
        "time": now.strftime("%H:%M:%S"),
        "date": now.strftime("%A, %d.%m.%Y"),
        "cpu_load_1m": None,
        "cpu_load_5m": None,
        "cpu_load_15m": None,
        "ram_total_mb": None,
        "ram_used_mb": None,
        "ram_percent": None,
        "disk_total_gb": None,
        "disk_used_gb": None,
        "disk_percent": None,
        "uptime_seconds": None,
    }

    try:
        load1, load5, load15 = os.getloadavg()
        stats["cpu_load_1m"] = round(load1, 2)
        stats["cpu_load_5m"] = round(load5, 2)
        stats["cpu_load_15m"] = round(load15, 2)
    except OSError:
        pass

    try:
        meminfo: dict[str, int] = {}
        with open("/proc/meminfo", "r", encoding="utf-8") as fh:
            for line in fh:
                parts = line.split(":")
                if len(parts) == 2:
                    key = parts[0].strip()
                    val_kb = int(parts[1].strip().split()[0])
                    meminfo[key] = val_kb
        total_kb = meminfo.get("MemTotal", 0)
        avail_kb = meminfo.get("MemAvailable", meminfo.get("MemFree", 0))
        if total_kb > 0:
            used_kb = max(total_kb - avail_kb, 0)
            stats["ram_total_mb"] = round(total_kb / 1024, 1)
            stats["ram_used_mb"] = round(used_kb / 1024, 1)
            stats["ram_percent"] = round((used_kb / total_kb) * 100.0, 1)
    except (OSError, ValueError):
        pass

    try:
        usage = shutil.disk_usage("/")
        if usage.total > 0:
            stats["disk_total_gb"] = round(usage.total / (1024**3), 1)
            stats["disk_used_gb"] = round(usage.used / (1024**3), 1)
            stats["disk_percent"] = round((usage.used / usage.total) * 100.0, 1)
    except OSError:
        pass

    try:
        with open("/proc/uptime", "r", encoding="utf-8") as fh:
            stats["uptime_seconds"] = int(float(fh.read().split()[0]))
    except (OSError, ValueError):
        pass

    return stats


@dataclass
class DashHubState:
    """Mutable runtime settings served by the local DashHub HTTP server."""

    title: str = "Nest Hub DashHub"
    iframe_url: str = ""
    refresh_seconds: int = 30


def render_dashhub_html(state: DashHubState) -> str:
    """Render the responsive 1024x600 DashHub interface for Google Nest Hub (2nd Gen)."""
    safe_title = html.escape(state.title)
    safe_iframe = html.escape(state.iframe_url.strip())
    refresh_ms = max(state.refresh_seconds, 5) * 1000

    if safe_iframe:
        main_section = f"""
        <div class="iframe-wrap">
          <iframe src="{safe_iframe}" title="{safe_title}" frameborder="0" allowfullscreen></iframe>
        </div>
        """
    else:
        main_section = """
        <main class="grid">
          <section class="card clock-card">
            <div class="label">UHRZEIT &amp; DATUM</div>
            <div id="clock" class="clock">--:--:--</div>
            <div id="date" class="date">Lädt...</div>
          </section>
          <section class="card">
            <div class="label">HOST-SYSTEM</div>
            <div id="hostname" class="metric-lg">--</div>
            <div id="os" class="sub">--</div>
            <div id="uptime" class="sub">Uptime: --</div>
          </section>
          <section class="card">
            <div class="label">CPU-LAST (1m / 5m / 15m)</div>
            <div id="cpu" class="metric-lg">--</div>
            <div class="sub">Live /proc/loadavg</div>
          </section>
          <section class="card">
            <div class="label">ARBEITSSPEICHER (RAM)</div>
            <div id="ram" class="metric-lg">--</div>
            <div class="bar"><div id="ram-bar" class="bar-fill"></div></div>
          </section>
          <section class="card">
            <div class="label">SPEICHERPLATZ (/)</div>
            <div id="disk" class="metric-lg">--</div>
            <div class="bar"><div id="disk-bar" class="bar-fill"></div></div>
          </section>
          <section class="card status-card">
            <div class="label">MODUS</div>
            <div class="metric-lg accent">Software-Modus</div>
            <div class="sub">DashHub / Python-Cast (1024×600)</div>
          </section>
        </main>
        """

    return f"""<!DOCTYPE html>
<html lang="de">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>{safe_title}</title>
  <style>
    :root {{
      --bg: #0b0f17;
      --card: #151c28;
      --border: #243044;
      --text: #e6edf3;
      --muted: #8b949e;
      --accent: #58a6ff;
      --ok: #3fb950;
    }}
    * {{ box-sizing: border-box; margin: 0; padding: 0; }}
    body {{
      background: var(--bg);
      color: var(--text);
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      width: 100vw;
      height: 100vh;
      overflow: hidden;
      display: flex;
      flex-direction: column;
    }}
    header {{
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 14px 24px;
      border-bottom: 1px solid var(--border);
      background: #101622;
    }}
    header h1 {{ font-size: 20px; font-weight: 600; letter-spacing: 0.3px; }}
    .badge {{
      display: inline-flex;
      align-items: center;
      gap: 8px;
      font-size: 13px;
      color: var(--ok);
      background: rgba(63, 185, 80, 0.12);
      border: 1px solid rgba(63, 185, 80, 0.35);
      padding: 4px 12px;
      border-radius: 999px;
    }}
    .dot {{
      width: 8px; height: 8px; border-radius: 50%; background: var(--ok);
    }}
    .grid {{
      flex: 1;
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      grid-template-rows: repeat(2, 1fr);
      gap: 16px;
      padding: 18px 24px;
    }}
    .card {{
      background: var(--card);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 20px;
      display: flex;
      flex-direction: column;
      justify-content: center;
      gap: 8px;
    }}
    .label {{ font-size: 12px; color: var(--muted); letter-spacing: 1px; font-weight: 600; }}
    .clock {{ font-size: 46px; font-weight: 700; color: var(--accent); font-variant-numeric: tabular-nums; }}
    .date {{ font-size: 16px; color: var(--muted); }}
    .metric-lg {{ font-size: 28px; font-weight: 700; }}
    .accent {{ color: var(--accent); }}
    .sub {{ font-size: 14px; color: var(--muted); }}
    .bar {{ width: 100%; height: 8px; background: #0b0f17; border-radius: 999px; overflow: hidden; margin-top: 6px; }}
    .bar-fill {{ height: 100%; width: 0%; background: var(--accent); transition: width 0.4s ease; }}
    .iframe-wrap {{ flex: 1; width: 100%; height: 100%; }}
    .iframe-wrap iframe {{ width: 100%; height: 100%; border: none; }}
  </style>
</head>
<body>
  <header>
    <h1>{safe_title}</h1>
    <div class="badge"><span class="dot"></span>LIVE DASHHUB</div>
  </header>
  {main_section}
  <script>
    function fmtUptime(sec) {{
      if (sec == null) return "--";
      const h = Math.floor(sec / 3600);
      const m = Math.floor((sec % 3600) / 60);
      return h + "h " + m + "m";
    }}
    async function refreshStats() {{
      try {{
        const res = await fetch("/api/stats", {{ cache: "no-store" }});
        if (!res.ok) return;
        const d = await res.json();
        const set = (id, val) => {{ const el = document.getElementById(id); if (el) el.textContent = val; }};
        set("clock", d.time || "--:--:--");
        set("date", d.date || "--");
        set("hostname", d.hostname || "--");
        set("os", d.os || "--");
        set("uptime", "Uptime: " + fmtUptime(d.uptime_seconds));
        set("cpu", d.cpu_load_1m != null ? `${{d.cpu_load_1m}} / ${{d.cpu_load_5m}} / ${{d.cpu_load_15m}}` : "n/a");
        if (d.ram_percent != null) {{
          set("ram", `${{d.ram_used_mb}} / ${{d.ram_total_mb}} MB (${{d.ram_percent}}%)`);
          const rb = document.getElementById("ram-bar");
          if (rb) rb.style.width = Math.min(d.ram_percent, 100) + "%";
        }}
        if (d.disk_percent != null) {{
          set("disk", `${{d.disk_used_gb}} / ${{d.disk_total_gb}} GB (${{d.disk_percent}}%)`);
          const db = document.getElementById("disk-bar");
          if (db) db.style.width = Math.min(d.disk_percent, 100) + "%";
        }}
      }} catch (e) {{}}
    }}
    refreshStats();
    setInterval(refreshStats, {refresh_ms});
    setInterval(() => {{
      const el = document.getElementById("clock");
      if (el) el.textContent = new Date().toLocaleTimeString("de-DE");
    }}, 1000);
  </script>
</body>
</html>
"""


class DashHubServer:
    """Thread-safe local DashHub web server ready to be cast to a Nest Hub."""

    def __init__(self, logger: DebugLogger, host: str = "0.0.0.0", port: int = 8765) -> None:
        self.logger = logger
        self.bind_host = host
        self.port = port
        self.state = DashHubState()
        self._server: ThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None
        self._lock = threading.Lock()

    @property
    def is_running(self) -> bool:
        with self._lock:
            return self._server is not None and self._thread is not None and self._thread.is_alive()

    @property
    def lan_url(self) -> str:
        actual_port = self._server.server_address[1] if self._server else self.port
        return f"http://{detect_lan_ip()}:{actual_port}/"

    def configure(
        self,
        title: str | None = None,
        iframe_url: str | None = None,
        refresh_seconds: int | None = None,
    ) -> None:
        with self._lock:
            if title is not None:
                self.state.title = title
            if iframe_url is not None:
                self.state.iframe_url = iframe_url
            if refresh_seconds is not None:
                self.state.refresh_seconds = max(5, int(refresh_seconds))

    def start(self, port: int | None = None) -> str:
        """Start the ThreadingHTTPServer in a daemon thread and return its LAN URL."""
        with self._lock:
            if self._server is not None:
                return self.lan_url
            if port is not None:
                self.port = int(port)

            parent = self

            class _Handler(BaseHTTPRequestHandler):
                def log_message(self, format: str, *args: Any) -> None:
                    parent.logger.log(
                        f"HTTP {self.address_string()} - {format % args}",
                        level="INFO",
                        source="DASHHUB",
                    )

                def _send_bytes(self, status: int, content_type: str, payload: bytes) -> None:
                    self.send_response(status)
                    self.send_header("Content-Type", content_type)
                    self.send_header("Content-Length", str(len(payload)))
                    self.send_header("Cache-Control", "no-store")
                    self.end_headers()
                    self.wfile.write(payload)

                def do_GET(self) -> None:
                    route = self.path.split("?", 1)[0]
                    if route == "/" or route == "/index.html":
                        body = render_dashhub_html(parent.state).encode("utf-8")
                        self._send_bytes(200, "text/html; charset=utf-8", body)
                    elif route == "/api/stats":
                        body = json.dumps(collect_host_stats()).encode("utf-8")
                        self._send_bytes(200, "application/json; charset=utf-8", body)
                    elif route == "/health":
                        body = json.dumps({"status": "ok", "timestamp": time.time()}).encode("utf-8")
                        self._send_bytes(200, "application/json; charset=utf-8", body)
                    else:
                        body = b"Not Found"
                        self._send_bytes(404, "text/plain; charset=utf-8", body)

            class _ReusableHTTPServer(ThreadingHTTPServer):
                allow_reuse_address = True

            self._server = _ReusableHTTPServer((self.bind_host, self.port), _Handler)
            self.port = self._server.server_address[1]
            self._thread = threading.Thread(
                target=self._server.serve_forever,
                kwargs={"poll_interval": 0.2},
                name="dashhub-http-server",
                daemon=True,
            )
            self._thread.start()
            url = self.lan_url

        self.logger.log(
            f"DashHub-Server gestartet auf {url} (Bind: {self.bind_host}:{self.port}).",
            level="INFO",
            source="DASHHUB",
        )
        return url

    def stop(self) -> None:
        """Stop the local DashHub HTTP server cleanly."""
        with self._lock:
            server = self._server
            thread = self._thread
            self._server = None
            self._thread = None

        if server is not None:
            server.shutdown()
            server.server_close()
            if thread is not None and thread.is_alive():
                thread.join(timeout=3.0)
            self.logger.log("DashHub-Server gestoppt.", level="INFO", source="DASHHUB")
