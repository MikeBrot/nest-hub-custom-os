package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Built-in multi-threaded LAN HTTP server serving the dynamic 1024x600 DashHub UI
 * backed by DashboardLayoutStore and ScriptManager for live hot-reload & macro execution.
 */
class DashHubHttpServer(
    private val logger: DebugLogStore,
    private val statsProvider: () -> JSONObject = { defaultStats() },
    private val layoutStore: DashboardLayoutStore? = null,
    private val scriptManager: ScriptManager? = null,
) {
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var workers: ExecutorService? = null

    @Volatile var boundPort: Int = 8765
        private set
    @Volatile var title: String = "Nest Hub DashHub"
    @Volatile var iframeUrl: String = ""

    val isRunning: Boolean
        get() = running.get()

    val lanUrl: String
        get() = "http://${detectLanIpv4()}:$boundPort/"

    fun start(port: Int = 8765): String {
        if (running.get()) return lanUrl

        val ss = ServerSocket(port)
        ss.reuseAddress = true
        boundPort = ss.localPort
        serverSocket = ss
        workers = Executors.newCachedThreadPool()
        running.set(true)

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val client = ss.accept()
                    workers?.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "dashhub-http-accept").apply {
            isDaemon = true
            start()
        }

        val url = lanUrl
        logger.log("DashHub-Server gestartet auf $url (Port: $boundPort).", "INFO", "DASHHUB")
        return url
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        workers?.shutdownNow()
        workers = null
        acceptThread = null
        logger.log("DashHub-Server gestoppt.", "INFO", "DASHHUB")
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val raw = buf.toString(Charsets.UTF_8.name())
                return raw.trimEnd('\r')
            }
            buf.write(b)
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 10_000
            val input = BufferedInputStream(sock.getInputStream())
            val requestLine = readHttpLine(input) ?: return

            var contentLength = 0
            while (true) {
                val hdr = readHttpLine(input) ?: break
                if (hdr.isEmpty()) break
                val colon = hdr.indexOf(':')
                if (colon > 0) {
                    val key = hdr.substring(0, colon).trim().lowercase(Locale.US)
                    val value = hdr.substring(colon + 1).trim()
                    if (key == "content-length") {
                        contentLength = value.toIntOrNull()?.coerceIn(0, 1_048_576) ?: 0
                    }
                }
            }

            val bodyText = if (contentLength > 0) {
                val bodyBuf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(bodyBuf, offset, contentLength - offset)
                    if (read <= 0) break
                    offset += read
                }
                String(bodyBuf, 0, offset, Charsets.UTF_8)
            } else {
                ""
            }

            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase(Locale.US) ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"
            val path = rawPath.substringBefore("?")

            val (status, contentType, bodyBytes) = routeRequest(method, path, bodyText)

            val responseHeader = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }

            val out = sock.getOutputStream()
            out.write(responseHeader.toByteArray(Charsets.US_ASCII))
            out.write(bodyBytes)
            out.flush()
        }
    }

    private fun routeRequest(
        method: String,
        path: String,
        bodyText: String,
    ): Triple<String, String, ByteArray> {
        if (method == "GET" && (path == "/" || path == "/index.html")) {
            val layout = layoutStore?.getLayout() ?: DashboardLayoutConfig()
            val html = renderDashboardHtml(title, iframeUrl, layout)
            return Triple("200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
        }

        if (method == "GET" && path == "/editor") {
            val layout = layoutStore?.getLayout() ?: DashboardLayoutConfig()
            val html = renderVisualLandscapeEditorHtml(title, layout)
            return Triple("200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
        }

        if (method == "GET" && path == "/api/stats") {
            return Triple(
                "200 OK",
                "application/json; charset=utf-8",
                statsProvider().toString().toByteArray(Charsets.UTF_8),
            )
        }

        if (method == "GET" && path == "/health") {
            val payload = JSONObject()
                .put("status", "ok")
                .put("timestamp", System.currentTimeMillis() / 1000.0)
                .put("layoutRevision", layoutStore?.getLayout()?.revision ?: 1L)
                .toString()
            return Triple("200 OK", "application/json; charset=utf-8", payload.toByteArray(Charsets.UTF_8))
        }

        if (path == "/api/layout") {
            val store = layoutStore
                ?: return jsonError("501 Not Implemented", "LayoutStore nicht aktiviert.")
            return when (method) {
                "GET" -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    store.getLayout().toJson().toString().toByteArray(Charsets.UTF_8),
                )
                "POST" -> try {
                    val updated = store.replaceFromJson(bodyText)
                    Triple(
                        "200 OK",
                        "application/json; charset=utf-8",
                        updated.toJson().toString().toByteArray(Charsets.UTF_8),
                    )
                } catch (e: Exception) {
                    jsonError("400 Bad Request", "Ungültiges Layout-JSON: ${e.message}")
                }
                else -> jsonError("405 Method Not Allowed", "Nur GET/POST erlaubt.")
            }
        }

        if (method == "GET" && path == "/api/scripts") {
            val mgr = scriptManager
                ?: return jsonError("501 Not Implemented", "ScriptManager nicht aktiviert.")
            val arr = JSONArray()
            mgr.listScripts().forEach { arr.put(it.toJson()) }
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path.startsWith("/api/scripts/") && path.endsWith("/run")) {
            val mgr = scriptManager
                ?: return jsonError("501 Not Implemented", "ScriptManager nicht aktiviert.")
            val scriptId = path.removePrefix("/api/scripts/").removeSuffix("/run").trim('/')
            return try {
                val result = mgr.executeById(scriptId, sourceEvent = "dashhub_tile")
                Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    result.toJson().toString().toByteArray(Charsets.UTF_8),
                )
            } catch (e: IllegalArgumentException) {
                jsonError("404 Not Found", e.message ?: "Skript nicht gefunden.")
            } catch (e: Exception) {
                jsonError("500 Internal Server Error", e.message ?: "Ausführungsfehler.")
            }
        }

        return Triple("404 Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray(Charsets.UTF_8))
    }

    private fun jsonError(status: String, message: String): Triple<String, String, ByteArray> {
        val payload = JSONObject().put("error", message).toString()
        return Triple(status, "application/json; charset=utf-8", payload.toByteArray(Charsets.UTF_8))
    }

    companion object {
        fun detectLanIpv4(): String {
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress
                            if (!ip.isNullOrBlank()) return ip
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return "127.0.0.1"
        }

        fun defaultStats(): JSONObject {
            val now = Date()
            val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
            val dateFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale.GERMANY)
            val rt = Runtime.getRuntime()
            val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
            val maxMb = rt.maxMemory() / (1024 * 1024)
            return JSONObject()
                .put("hostname", "Android DashHub")
                .put("os", "${System.getProperty("os.name") ?: "Android"} ${System.getProperty("os.version") ?: ""}".trim())
                .put("time", timeFmt.format(now))
                .put("date", dateFmt.format(now))
                .put("ram_used_mb", usedMb)
                .put("ram_total_mb", maxMb)
                .put("lan_ip", detectLanIpv4())
        }

        private fun escapeHtml(raw: String): String =
            raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")

        private fun safeColor(raw: String): String {
            val cleaned = raw.trim()
            return if (Regex("^#[0-9a-fA-F]{6}$").matches(cleaned)) cleaned else "#58A6FF"
        }

        fun renderDashboardHtml(
            title: String,
            iframeUrl: String,
            layout: DashboardLayoutConfig = DashboardLayoutConfig(),
        ): String {
            val safeTitle = escapeHtml(title.ifBlank { "Nest Hub DashHub" })
            val safeIframe = escapeHtml(iframeUrl.trim())
            val portCols = layout.portraitColumns.coerceIn(1, 3)
            val landCols = layout.landscapeColumns.coerceIn(2, 4)
            val orientMode = escapeHtml(layout.orientationMode)
            val densityMode = escapeHtml(layout.densityMode)
            val refreshMs = layout.refreshSeconds.coerceIn(5, 300) * 1000

            val bodyContent = if (safeIframe.isNotEmpty()) {
                """<div class="iframe-wrap"><iframe src="$safeIframe" frameborder="0" allowfullscreen></iframe></div>"""
            } else {
                val activeWidgets = layout.widgets.filter { it.enabled }
                val cards = activeWidgets.joinToString("\n") { w ->
                    val span = w.colSpan.coerceIn(1, 4)
                    val rspan = w.rowSpan.coerceIn(1, 2)
                    val color = safeColor(w.accentColor)
                    val wTitle = escapeHtml(w.title)
                    val wSub = escapeHtml(w.subtitle)
                    val wUrl = escapeHtml(w.url)
                    val wScript = escapeHtml(w.scriptId)
                    val inner = when (w.type) {
                        "clock" -> """
                            <div class="label">$wTitle</div>
                            <div class="clock" data-bind="clock" style="color:$color">--:--:--</div>
                            <div class="sub" data-bind="date">Lädt...</div>
                        """.trimIndent()
                        "host_info" -> """
                            <div class="label">$wTitle</div>
                            <div class="metric" data-bind="hostname" style="color:$color">--</div>
                            <div class="sub" data-bind="os">--</div>
                        """.trimIndent()
                        "network" -> """
                            <div class="label">$wTitle</div>
                            <div class="metric" data-bind="lan" style="color:$color">--</div>
                            <div class="sub">${wSub.ifEmpty { "DashHub Android Server" }}</div>
                        """.trimIndent()
                        "memory" -> """
                            <div class="label">$wTitle</div>
                            <div class="metric" data-bind="ram" style="color:$color">--</div>
                            <div class="sub">${wSub.ifEmpty { "Live /api/stats" }}</div>
                        """.trimIndent()
                        "battery" -> """
                            <div class="label">$wTitle</div>
                            <div class="metric" data-bind="battery" style="color:$color">--</div>
                            <div class="sub">${wSub.ifEmpty { "Android Host" }}</div>
                        """.trimIndent()
                        "status" -> """
                            <div class="label">$wTitle</div>
                            <div class="metric" style="color:$color">Software-Modus</div>
                            <div class="sub">${wSub.ifEmpty { "DashHub / Cast V2" }}</div>
                        """.trimIndent()
                        "iframe" -> """
                            <div class="label">$wTitle</div>
                            <iframe class="tile-frame" src="$wUrl" frameborder="0"></iframe>
                        """.trimIndent()
                        "action_button" -> """
                            <div class="label">$wTitle</div>
                            <button class="action-btn" style="background:$color" onclick="runScript('$wScript', this)">▶ ${wSub.ifEmpty { "Skript ausführen" }}</button>
                            <div class="sub action-status" id="st-$wScript">Bereit</div>
                        """.trimIndent()
                        else -> """
                            <div class="label">$wTitle</div>
                            <div class="note-text" style="color:$color">${wSub.ifEmpty { "Benutzerdefinierte Kachel" }}</div>
                        """.trimIndent()
                    }
                    """<section class="card" style="--span:$span; --rspan:$rspan; border-top: 3px solid $color">$inner</section>"""
                }
                """<main class="grid">$cards</main>"""
            }

            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/>
<title>$safeTitle</title>
<style>
  :root{
    --bg:#0b0f17;--card:#151c28;--border:#243044;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;
    --cols-portrait:$portCols;--cols-landscape:$landCols;
    --cols:var(--cols-landscape);
    --pad:16px;--gap:14px;--clock-size:44px;--metric-size:24px;--label-size:12px;--min-card-h:145px;
  }
  /* Density Overrides */
  body[data-density="compact"]{--pad:10px;--gap:10px;--clock-size:34px;--metric-size:20px;--min-card-h:115px;}
  body[data-density="comfortable"]{--pad:20px;--gap:18px;--clock-size:48px;--metric-size:27px;--min-card-h:165px;}

  /* Breakpoint 1: Compact Portrait (<600px) */
  @media (orientation: portrait) and (max-width: 599px) {
    body[data-orient-mode="auto"] {
      --cols: min(var(--cols-portrait), 2);
      --pad: 12px; --gap: 10px; --clock-size: 34px; --metric-size: 20px; --label-size: 11px; --min-card-h: 125px;
    }
  }
  @media (orientation: portrait) and (max-width: 399px) {
    body[data-orient-mode="auto"] { --cols: 1; }
  }
  /* Breakpoint 2: Medium/Tablet Portrait (>=600px) */
  @media (orientation: portrait) and (min-width: 600px) {
    body[data-orient-mode="auto"] {
      --cols: var(--cols-portrait);
      --pad: 16px; --gap: 14px; --clock-size: 40px; --metric-size: 24px; --label-size: 12px; --min-card-h: 155px;
    }
  }
  /* Breakpoint 3: Compact Landscape (<840px) */
  @media (orientation: landscape) and (max-width: 839px) {
    body[data-orient-mode="auto"] {
      --cols: min(var(--cols-landscape), 3);
      --pad: 10px; --gap: 10px; --clock-size: 32px; --metric-size: 19px; --label-size: 11px; --min-card-h: 110px;
    }
  }
  /* Breakpoint 4: Nest Hub 1024x600 & Wide Landscape (>=840px) */
  @media (orientation: landscape) and (min-width: 840px) {
    body[data-orient-mode="auto"] {
      --cols: var(--cols-landscape);
      --pad: 16px; --gap: 14px; --clock-size: 44px; --metric-size: 24px; --label-size: 12px; --min-card-h: 150px;
    }
  }

  /* Explicit Orientation Pinning from Editor */
  body[data-orient-mode="portrait"] { --cols: var(--cols-portrait); }
  body[data-orient-mode="landscape"] { --cols: var(--cols-landscape); }

  *{box-sizing:border-box;margin:0;padding:0;}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,Roboto,sans-serif;width:100vw;height:100vh;overflow:hidden;display:flex;flex-direction:column;}
  header{display:flex;justify-content:space-between;align-items:center;padding:10px 20px;border-bottom:1px solid var(--border);background:#101622;gap:12px;}
  header h1{font-size:19px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .badges{display:flex;align-items:center;gap:8px;flex-shrink:0;}
  .badge{font-size:12px;color:var(--ok);background:rgba(63,185,80,.12);border:1px solid rgba(63,185,80,.35);padding:4px 10px;border-radius:999px;}
  .badge-orient{font-size:11px;color:var(--accent);background:rgba(88,166,255,.12);border:1px solid rgba(88,166,255,.35);padding:4px 10px;border-radius:999px;}
  .grid{flex:1;display:grid;grid-template-columns:repeat(var(--cols), minmax(0, 1fr));grid-auto-flow:dense;gap:var(--gap);padding:var(--gap) 18px;overflow-y:auto;align-content:stretch;}
  .card{background:var(--card);border:1px solid var(--border);border-radius:14px;padding:var(--pad);display:flex;flex-direction:column;justify-content:center;gap:8px;min-height:var(--min-card-h);grid-column:span min(var(--span, 1), var(--cols));grid-row:span var(--rspan, 1);}
  .label{font-size:var(--label-size);color:var(--muted);letter-spacing:1px;font-weight:600;text-transform:uppercase;}
  .clock{font-size:var(--clock-size);font-weight:700;font-variant-numeric:tabular-nums;line-height:1.1;}
  .metric{font-size:var(--metric-size);font-weight:700;word-break:break-word;}
  .note-text{font-size:17px;font-weight:500;line-height:1.35;white-space:pre-wrap;}
  .sub{font-size:13px;color:var(--muted);}
  .tile-frame{width:100%;flex:1;min-height:120px;border-radius:8px;background:#090c10;}
  .action-btn{border:none;color:#0b0f17;font-weight:700;font-size:15px;padding:12px 16px;min-height:48px;border-radius:10px;cursor:pointer;}
  .action-btn:active{opacity:.85;}
  .iframe-wrap{flex:1;width:100%;height:100%;}
  .iframe-wrap iframe{width:100%;height:100%;border:none;}
</style></head>
<body data-orient-mode="$orientMode" data-density="$densityMode">
<header>
  <h1>$safeTitle</h1>
  <div class="badges">
    <div id="orient-badge" class="badge-orient">AUTO</div>
    <div class="badge">LIVE · REV ${layout.revision}</div>
  </div>
</header>
$bodyContent
<script>
const CURRENT_REV = ${layout.revision};
function updateOrientBadge(){
  const el = document.getElementById('orient-badge');
  if(!el) return;
  const isLand = window.innerWidth >= window.innerHeight;
  const mode = document.body.getAttribute('data-orient-mode') || 'auto';
  const bp = isLand ? (window.innerWidth >= 840 ? 'NEST-HUB-LAND' : 'COMPACT-LAND')
                    : (window.innerWidth >= 600 ? 'TABLET-PORT' : 'COMPACT-PORT');
  el.textContent = bp + ' · ' + window.innerWidth + '×' + window.innerHeight + ' (' + mode + ')';
}
function bindAll(key, value){
  document.querySelectorAll('[data-bind="'+key+'"]').forEach(el => { el.textContent = value; });
}
async function refreshStats(){
  try{
    const r = await fetch('/api/stats',{cache:'no-store'});
    if(!r.ok) return;
    const d = await r.json();
    bindAll('clock', d.time || '--:--:--');
    bindAll('date', d.date || '--');
    bindAll('hostname', d.hostname || '--');
    bindAll('os', d.os || '--');
    bindAll('lan', d.lan_ip || '--');
    bindAll('ram', (d.ram_used_mb!=null) ? (d.ram_used_mb+' / '+d.ram_total_mb+' MB') : '--');
    bindAll('battery', (d.battery_percent!=null) ? (d.battery_percent+'%') : 'Aktiv');
  }catch(e){}
}
async function checkLayoutRevision(){
  try{
    const r = await fetch('/api/layout',{cache:'no-store'});
    if(!r.ok) return;
    const d = await r.json();
    if(d.revision && d.revision !== CURRENT_REV){
      location.reload();
    }
  }catch(e){}
}
async function runScript(scriptId, btn){
  if(!scriptId) return;
  const st = document.getElementById('st-'+scriptId);
  if(st) st.textContent = 'Läuft...';
  try{
    const r = await fetch('/api/scripts/'+encodeURIComponent(scriptId)+'/run',{method:'POST'});
    const d = await r.json();
    if(st) st.textContent = (d.exitCode===0) ? ('OK (RC=0) · ' + (d.executedAt||'')) : ('Fehler RC=' + d.exitCode);
  }catch(e){
    if(st) st.textContent = 'Netzwerkfehler';
  }
}
updateOrientBadge();
window.addEventListener('resize', updateOrientBadge);
window.addEventListener('orientationchange', updateOrientBadge);
refreshStats();
setInterval(refreshStats, $refreshMs);
setInterval(checkLayoutRevision, 1500);
setInterval(()=>{bindAll('clock', new Date().toLocaleTimeString('de-DE'));}, 1000);
</script>
</body></html>"""
        }

        /**
         * Interactive 1024x600 Landscape Preview & Touch/Mouse Drag-and-Drop / Resize Editor
         * embedded directly inside the Android Preview Tab and accessible over LAN at /editor.
         */
        fun renderVisualLandscapeEditorHtml(
            title: String,
            layout: DashboardLayoutConfig = DashboardLayoutConfig(),
        ): String {
            val safeTitle = escapeHtml(title.ifBlank { "Nest Hub DashHub" })
            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0,user-scalable=no"/>
<title>$safeTitle — Visual Landscape Editor</title>
<style>
  :root{--bg:#090c10;--panel:#161b22;--card:#151c28;--border:#30363d;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;--err:#f85149;}
  *{box-sizing:border-box;margin:0;padding:0;user-select:none;-webkit-user-select:none;}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,Roboto,sans-serif;padding:8px;display:flex;flex-direction:column;gap:8px;min-height:100vh;}
  .toolbar{display:flex;flex-wrap:wrap;align-items:center;gap:6px;background:var(--panel);border:1px solid var(--border);border-radius:10px;padding:8px;}
  .toolbar button,.toolbar select{background:#1f2633;color:var(--text);border:1px solid var(--border);border-radius:7px;padding:6px 10px;font-size:12px;font-weight:600;cursor:pointer;}
  .toolbar button.primary{background:#1f6feb;border-color:#388bfd;color:#fff;}
  .sync-pill{margin-left:auto;font-size:11px;color:var(--ok);background:rgba(63,185,80,.14);border:1px solid rgba(63,185,80,.35);padding:4px 9px;border-radius:999px;}
  /* Realistic Google Nest Hub (2nd Gen) 1024x600 Landscape Bezel */
  .bezel{width:100%;max-width:1024px;aspect-ratio:1024 / 600;margin:0 auto;background:#11151d;border:8px solid #2b313c;border-radius:18px;box-shadow:0 10px 28px rgba(0,0,0,.6);display:flex;flex-direction:column;overflow:hidden;position:relative;}
  .bezel-cam{position:absolute;top:3px;left:50%;transform:translateX(-50%);width:6px;height:6px;border-radius:50%;background:#3a4250;z-index:5;}
  .hub-hdr{display:flex;justify-content:space-between;align-items:center;padding:8px 14px;background:#101622;border-bottom:1px solid #243044;}
  .hub-hdr h2{font-size:14px;font-weight:600;}
  .hub-hdr .meta{font-size:11px;color:var(--accent);}
  .canvas-grid{flex:1;display:grid;grid-auto-flow:dense;gap:10px;padding:10px;overflow-y:auto;align-content:start;}
  .tile{background:var(--card);border:1px solid #243044;border-radius:12px;padding:10px;display:flex;flex-direction:column;justify-content:space-between;min-height:92px;position:relative;touch-action:none;transition:transform .12s,border-color .12s,opacity .12s;}
  .tile.dragging{opacity:.45;transform:scale(.97);border:2px dashed var(--accent);}
  .tile.drop-target{border:2px solid var(--ok);box-shadow:0 0 0 2px rgba(63,185,80,.28);}
  .tile-top{display:flex;align-items:center;justify-content:space-between;gap:4px;}
  .drag-handle{font-size:13px;color:var(--muted);padding:2px 5px;cursor:grab;background:#1f2633;border-radius:5px;}
  .tile-tools{display:flex;gap:3px;}
  .tile-tools button{background:#1f2633;color:var(--text);border:1px solid #30363d;border-radius:5px;padding:2px 6px;font-size:10px;font-weight:700;cursor:pointer;}
  .tile-tools button.del{color:var(--err);}
  .tile-body{margin-top:6px;}
  .tile-label{font-size:10px;color:var(--muted);text-transform:uppercase;letter-spacing:.7px;font-weight:700;}
  .tile-val{font-size:16px;font-weight:700;margin-top:2px;word-break:break-word;}
  .tile-sub{font-size:11px;color:var(--muted);margin-top:2px;}
  .resize-grip{position:absolute;right:3px;bottom:2px;font-size:12px;color:var(--muted);padding:3px;cursor:nwse-resize;touch-action:none;}
  .hint{text-align:center;font-size:11px;color:var(--muted);}
</style></head>
<body>
  <div class="toolbar">
    <select id="addType">
      <option value="note">Notiz-Kachel</option>
      <option value="clock">Uhrzeit</option>
      <option value="host_info">Host-Info</option>
      <option value="network">Netzwerk</option>
      <option value="battery">Akku</option>
      <option value="action_button">Makro-Button</option>
      <option value="iframe">Web-Iframe</option>
    </select>
    <button class="primary" onclick="addQuickTile()">+ Kachel</button>
    <select id="landCols" onchange="setLandCols(this.value)">
      <option value="2">2 Spalten</option>
      <option value="3">3 Spalten</option>
      <option value="4">4 Spalten</option>
    </select>
    <span id="syncPill" class="sync-pill">Live-Sync · Rev ${layout.revision}</span>
  </div>

  <div class="bezel" id="bezel">
    <div class="bezel-cam"></div>
    <div class="hub-hdr">
      <h2>$safeTitle (1024×600 Landscape Preview)</h2>
      <span class="meta" id="hubMeta">Drag &amp; Drop · Resize</span>
    </div>
    <div id="canvas" class="canvas-grid"></div>
  </div>
  <div class="hint">Kachel ziehen (Drag &amp; Drop) zum Anordnen · Ecke ◢ ziehen oder -W/+W/-H/+H zum Skalieren · Änderungen synchronisieren sofort mit dem Nest Hub.</div>

<script>
let layout = null;
let stats = {};
let dragIndex = -1;
let dropIndex = -1;

async function loadState(){
  const [lr, sr] = await Promise.all([
    fetch('/api/layout',{cache:'no-store'}),
    fetch('/api/stats',{cache:'no-store'}).catch(()=>null),
  ]);
  layout = await lr.json();
  if(sr && sr.ok) stats = await sr.json();
  document.getElementById('landCols').value = String(layout.landscapeColumns || layout.columns || 3);
  renderCanvas();
}

async function persistLayout(statusText){
  const pill = document.getElementById('syncPill');
  pill.textContent = 'Synchronisiere...';
  const r = await fetch('/api/layout', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify(layout),
  });
  if(r.ok){
    layout = await r.json();
    pill.textContent = (statusText || 'Live-Sync') + ' · Rev ' + layout.revision;
    renderCanvas();
  }else{
    pill.textContent = 'Sync-Fehler';
  }
}

function previewValue(w){
  switch(w.type){
    case 'clock': return stats.time || new Date().toLocaleTimeString('de-DE');
    case 'host_info': return stats.hostname || 'Android Host';
    case 'network': return stats.lan_ip || '192.168.x.x';
    case 'memory': return (stats.ram_used_mb!=null) ? (stats.ram_used_mb+'/'+stats.ram_total_mb+' MB') : 'RAM';
    case 'battery': return (stats.battery_percent!=null) ? (stats.battery_percent+'%') : 'Aktiv';
    case 'status': return 'Software-Modus';
    case 'action_button': return '▶ ' + (w.subtitle || 'Makro ausführen');
    case 'iframe': return w.url || 'https://...';
    default: return w.subtitle || 'Notiz';
  }
}

function renderCanvas(){
  const canvas = document.getElementById('canvas');
  const cols = Math.max(2, Math.min(4, layout.landscapeColumns || layout.columns || 3));
  canvas.style.gridTemplateColumns = 'repeat(' + cols + ', minmax(0, 1fr))';
  document.getElementById('hubMeta').textContent = cols + ' Spalten · ' + layout.widgets.length + ' Kacheln';
  canvas.innerHTML = '';

  layout.widgets.forEach((w, idx) => {
    const colSpan = Math.min(Math.max(1, w.colSpan || 1), cols);
    const rowSpan = Math.min(Math.max(1, w.rowSpan || 1), 2);
    const el = document.createElement('div');
    el.className = 'tile';
    el.dataset.index = String(idx);
    el.style.gridColumn = 'span ' + colSpan;
    el.style.gridRow = 'span ' + rowSpan;
    el.style.borderTop = '3px solid ' + (w.accentColor || '#58A6FF');
    el.style.opacity = w.enabled === false ? '0.45' : '1';

    el.innerHTML =
      '<div class="tile-top">' +
        '<span class="drag-handle" title="Ziehen">⋮⋮ ' + (idx+1) + '</span>' +
        '<div class="tile-tools">' +
          '<button onclick="resizeTile(' + idx + ',-1,0)">-W</button>' +
          '<button onclick="resizeTile(' + idx + ',1,0)">+W</button>' +
          '<button onclick="resizeTile(' + idx + ',0,-1)">-H</button>' +
          '<button onclick="resizeTile(' + idx + ',0,1)">+H</button>' +
          '<button class="del" onclick="deleteTile(' + idx + ')">✕</button>' +
        '</div>' +
      '</div>' +
      '<div class="tile-body">' +
        '<div class="tile-label">' + escapeHtml(w.title) + ' (' + colSpan + '×' + rowSpan + ')</div>' +
        '<div class="tile-val" style="color:' + (w.accentColor || '#58A6FF') + '">' + escapeHtml(previewValue(w)) + '</div>' +
        '<div class="tile-sub">[' + escapeHtml(w.type) + ']</div>' +
      '</div>' +
      '<div class="resize-grip" data-resize="' + idx + '" title="Größe ziehen">◢</div>';

    attachDragHandlers(el, idx);
    attachResizeHandler(el.querySelector('.resize-grip'), idx);
    canvas.appendChild(el);
  });
}

function attachDragHandlers(el, idx){
  el.addEventListener('pointerdown', (ev) => {
    if(ev.target.closest('button') || ev.target.closest('.resize-grip')) return;
    dragIndex = idx;
    dropIndex = idx;
    el.classList.add('dragging');
    el.setPointerCapture(ev.pointerId);
  });
  el.addEventListener('pointermove', (ev) => {
    if(dragIndex !== idx) return;
    el.style.pointerEvents = 'none';
    const under = document.elementFromPoint(ev.clientX, ev.clientY);
    el.style.pointerEvents = '';
    document.querySelectorAll('.tile.drop-target').forEach(t => t.classList.remove('drop-target'));
    const targetTile = under ? under.closest('.tile') : null;
    if(targetTile && targetTile !== el){
      dropIndex = Number(targetTile.dataset.index);
      targetTile.classList.add('drop-target');
    } else {
      dropIndex = idx;
    }
  });
  const finishDrag = () => {
    if(dragIndex !== idx) return;
    el.classList.remove('dragging');
    document.querySelectorAll('.tile.drop-target').forEach(t => t.classList.remove('drop-target'));
    const from = dragIndex, to = dropIndex;
    dragIndex = -1; dropIndex = -1;
    if(from >= 0 && to >= 0 && from !== to){
      const moved = layout.widgets.splice(from, 1)[0];
      layout.widgets.splice(to, 0, moved);
      persistLayout('Neu angeordnet');
    }
  };
  el.addEventListener('pointerup', finishDrag);
  el.addEventListener('pointercancel', finishDrag);
}

function attachResizeHandler(grip, idx){
  if(!grip) return;
  let startX = 0, startY = 0, origW = 1, origH = 1, active = false;
  grip.addEventListener('pointerdown', (ev) => {
    ev.stopPropagation();
    active = true;
    startX = ev.clientX; startY = ev.clientY;
    origW = layout.widgets[idx].colSpan || 1;
    origH = layout.widgets[idx].rowSpan || 1;
    grip.setPointerCapture(ev.pointerId);
  });
  grip.addEventListener('pointerup', (ev) => {
    if(!active) return;
    active = false;
    const dx = ev.clientX - startX;
    const dy = ev.clientY - startY;
    const dCol = Math.round(dx / 90);
    const dRow = Math.round(dy / 70);
    const cols = layout.landscapeColumns || layout.columns || 3;
    const nextW = Math.max(1, Math.min(cols, origW + dCol));
    const nextH = Math.max(1, Math.min(2, origH + dRow));
    if(nextW !== origW || nextH !== origH){
      layout.widgets[idx].colSpan = nextW;
      layout.widgets[idx].rowSpan = nextH;
      persistLayout('Größe ' + nextW + '×' + nextH);
    }
  });
}

function resizeTile(idx, dW, dH){
  const cols = layout.landscapeColumns || layout.columns || 3;
  const w = layout.widgets[idx];
  w.colSpan = Math.max(1, Math.min(cols, (w.colSpan || 1) + dW));
  w.rowSpan = Math.max(1, Math.min(2, (w.rowSpan || 1) + dH));
  persistLayout('Größe ' + w.colSpan + '×' + w.rowSpan);
}

function deleteTile(idx){
  layout.widgets.splice(idx, 1);
  persistLayout('Kachel entfernt');
}

function setLandCols(val){
  const c = Math.max(2, Math.min(4, Number(val) || 3));
  layout.landscapeColumns = c;
  layout.columns = c;
  persistLayout(c + ' Spalten');
}

function addQuickTile(){
  const t = document.getElementById('addType').value;
  const colors = {note:'#3FB950',clock:'#58A6FF',host_info:'#58A6FF',network:'#3FB950',battery:'#D29922',action_button:'#A371F7',iframe:'#58A6FF'};
  layout.widgets.push({
    id: 'w-' + Math.random().toString(36).slice(2, 10),
    type: t,
    title: t.toUpperCase(),
    subtitle: t === 'note' ? 'Neue Live-Notiz' : (t === 'action_button' ? 'Skript starten' : ''),
    accentColor: colors[t] || '#58A6FF',
    colSpan: 1,
    rowSpan: 1,
    url: '',
    scriptId: '',
    enabled: true,
  });
  persistLayout('Kachel hinzugefügt');
}

function escapeHtml(s){
  return String(s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

loadState();
</script>
</body></html>"""
        }
    }
}
