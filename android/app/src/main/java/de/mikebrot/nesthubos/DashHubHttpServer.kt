package de.mikebrot.nesthubos

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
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
 * Built-in multi-threaded LAN HTTP server serving the 1024x600 DashHub UI for Google Nest Hub (2nd Gen).
 */
class DashHubHttpServer(
    private val logger: DebugLogStore,
    private val statsProvider: () -> JSONObject = { defaultStats() },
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

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            // Drain headers
            while (true) {
                val hdr = reader.readLine() ?: break
                if (hdr.isEmpty()) break
            }

            val parts = requestLine.split(" ")
            val rawPath = if (parts.size >= 2) parts[1] else "/"
            val path = rawPath.substringBefore("?")

            val (status, contentType, bodyBytes) = when (path) {
                "/", "/index.html" -> Triple(
                    "200 OK",
                    "text/html; charset=utf-8",
                    renderDashboardHtml(title, iframeUrl).toByteArray(Charsets.UTF_8),
                )
                "/api/stats" -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    statsProvider().toString().toByteArray(Charsets.UTF_8),
                )
                "/health" -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    JSONObject()
                        .put("status", "ok")
                        .put("timestamp", System.currentTimeMillis() / 1000.0)
                        .toString()
                        .toByteArray(Charsets.UTF_8),
                )
                else -> Triple(
                    "404 Not Found",
                    "text/plain; charset=utf-8",
                    "Not Found".toByteArray(Charsets.UTF_8),
                )
            }

            val responseHeader = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }

            val out = sock.getOutputStream()
            out.write(responseHeader.toByteArray(Charsets.US_ASCII))
            out.write(bodyBytes)
            out.flush()
        }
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

        fun renderDashboardHtml(title: String, iframeUrl: String): String {
            val safeTitle = escapeHtml(title.ifBlank { "Nest Hub DashHub" })
            val safeIframe = escapeHtml(iframeUrl.trim())
            val bodyContent = if (safeIframe.isNotEmpty()) {
                """<div class="iframe-wrap"><iframe src="$safeIframe" frameborder="0" allowfullscreen></iframe></div>"""
            } else {
                """
                <main class="grid">
                  <section class="card"><div class="label">UHRZEIT &amp; DATUM</div><div id="clock" class="clock">--:--:--</div><div id="date" class="sub">Lädt...</div></section>
                  <section class="card"><div class="label">HOST-GERÄT</div><div id="hostname" class="metric">--</div><div id="os" class="sub">--</div></section>
                  <section class="card"><div class="label">NETZWERK (LAN)</div><div id="lan" class="metric">--</div><div class="sub">DashHub Android Server</div></section>
                  <section class="card"><div class="label">SPEICHER (APP JVM)</div><div id="ram" class="metric">--</div><div class="sub">Live /api/stats</div></section>
                  <section class="card"><div class="label">AKKU / STATUS</div><div id="battery" class="metric">--</div><div class="sub">Android Host</div></section>
                  <section class="card"><div class="label">MODUS</div><div class="metric accent">Software-Modus</div><div class="sub">DashHub / Cast V2 (1024×600)</div></section>
                </main>
                """.trimIndent()
            }

            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/>
<title>$safeTitle</title>
<style>
  :root{--bg:#0b0f17;--card:#151c28;--border:#243044;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;}
  *{box-sizing:border-box;margin:0;padding:0;}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,Roboto,sans-serif;width:100vw;height:100vh;overflow:hidden;display:flex;flex-direction:column;}
  header{display:flex;justify-content:space-between;align-items:center;padding:14px 24px;border-bottom:1px solid var(--border);background:#101622;}
  header h1{font-size:20px;font-weight:600;}
  .badge{font-size:13px;color:var(--ok);background:rgba(63,185,80,.12);border:1px solid rgba(63,185,80,.35);padding:4px 12px;border-radius:999px;}
  .grid{flex:1;display:grid;grid-template-columns:repeat(3,1fr);grid-template-rows:repeat(2,1fr);gap:16px;padding:18px 24px;}
  .card{background:var(--card);border:1px solid var(--border);border-radius:16px;padding:20px;display:flex;flex-direction:column;justify-content:center;gap:8px;}
  .label{font-size:12px;color:var(--muted);letter-spacing:1px;font-weight:600;}
  .clock{font-size:44px;font-weight:700;color:var(--accent);}
  .metric{font-size:24px;font-weight:700;}
  .accent{color:var(--accent);}
  .sub{font-size:14px;color:var(--muted);}
  .iframe-wrap{flex:1;width:100%;height:100%;}
  .iframe-wrap iframe{width:100%;height:100%;border:none;}
</style></head>
<body>
<header><h1>$safeTitle</h1><div class="badge">LIVE DASHHUB</div></header>
$bodyContent
<script>
async function refresh(){
  try{
    const r = await fetch('/api/stats',{cache:'no-store'});
    if(!r.ok) return;
    const d = await r.json();
    const set=(id,v)=>{const e=document.getElementById(id);if(e)e.textContent=v;};
    set('clock', d.time || '--:--:--');
    set('date', d.date || '--');
    set('hostname', d.hostname || '--');
    set('os', d.os || '--');
    set('lan', d.lan_ip || '--');
    set('ram', (d.ram_used_mb!=null) ? (d.ram_used_mb+' / '+d.ram_total_mb+' MB') : '--');
    set('battery', (d.battery_percent!=null) ? (d.battery_percent+'%') : 'Aktiv');
  }catch(e){}
}
refresh();
setInterval(refresh, 15000);
setInterval(()=>{const e=document.getElementById('clock');if(e)e.textContent=new Date().toLocaleTimeString('de-DE');},1000);
</script>
</body></html>"""
        }
    }
}
