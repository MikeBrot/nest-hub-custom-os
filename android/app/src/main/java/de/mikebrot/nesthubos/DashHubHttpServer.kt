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
            val cols = layout.columns.coerceIn(1, 4)
            val refreshMs = layout.refreshSeconds.coerceIn(5, 300) * 1000

            val bodyContent = if (safeIframe.isNotEmpty()) {
                """<div class="iframe-wrap"><iframe src="$safeIframe" frameborder="0" allowfullscreen></iframe></div>"""
            } else {
                val activeWidgets = layout.widgets.filter { it.enabled }
                val cards = activeWidgets.joinToString("\n") { w ->
                    val span = w.colSpan.coerceIn(1, cols)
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
                    """<section class="card" style="grid-column: span $span; border-top: 3px solid $color">$inner</section>"""
                }
                """<main class="grid" style="grid-template-columns: repeat($cols, 1fr);">$cards</main>"""
            }

            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/>
<title>$safeTitle</title>
<style>
  :root{--bg:#0b0f17;--card:#151c28;--border:#243044;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;}
  *{box-sizing:border-box;margin:0;padding:0;}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,Roboto,sans-serif;width:100vw;height:100vh;overflow:hidden;display:flex;flex-direction:column;}
  header{display:flex;justify-content:space-between;align-items:center;padding:12px 24px;border-bottom:1px solid var(--border);background:#101622;}
  header h1{font-size:20px;font-weight:600;}
  .badge{font-size:13px;color:var(--ok);background:rgba(63,185,80,.12);border:1px solid rgba(63,185,80,.35);padding:4px 12px;border-radius:999px;}
  .grid{flex:1;display:grid;gap:14px;padding:16px 22px;overflow-y:auto;}
  .card{background:var(--card);border:1px solid var(--border);border-radius:14px;padding:16px;display:flex;flex-direction:column;justify-content:center;gap:8px;min-height:140px;}
  .label{font-size:11px;color:var(--muted);letter-spacing:1px;font-weight:600;text-transform:uppercase;}
  .clock{font-size:42px;font-weight:700;font-variant-numeric:tabular-nums;}
  .metric{font-size:24px;font-weight:700;}
  .note-text{font-size:18px;font-weight:500;line-height:1.35;white-space:pre-wrap;}
  .sub{font-size:13px;color:var(--muted);}
  .tile-frame{width:100%;flex:1;min-height:120px;border-radius:8px;background:#090c10;}
  .action-btn{border:none;color:#0b0f17;font-weight:700;font-size:15px;padding:12px 16px;border-radius:10px;cursor:pointer;}
  .action-btn:active{opacity:.85;}
  .iframe-wrap{flex:1;width:100%;height:100%;}
  .iframe-wrap iframe{width:100%;height:100%;border:none;}
</style></head>
<body>
<header><h1>$safeTitle</h1><div class="badge">LIVE DASHHUB · REV ${layout.revision}</div></header>
$bodyContent
<script>
const CURRENT_REV = ${layout.revision};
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
refreshStats();
setInterval(refreshStats, $refreshMs);
setInterval(checkLayoutRevision, 4000);
setInterval(()=>{bindAll('clock', new Date().toLocaleTimeString('de-DE'));}, 1000);
</script>
</body></html>"""
        }
    }
}
