package de.mikebrot.nesthubos

data class ButtonGuideItem(
    val control: String,
    val explanation: String,
)

data class ViewHelpGuide(
    val viewIndex: Int,
    val key: String,
    val title: String,
    val summary: String,
    val controls: List<ButtonGuideItem>,
) {
    fun formatForContextBox(): String = buildString {
        append(summary)
        append("\n\n")
        controls.forEachIndexed { idx, item ->
            append("• ").append(item.control).append(": ").append(item.explanation)
            if (idx < controls.lastIndex) append("\n")
        }
    }
}

data class ContextualHelpTip(
    val key: String,
    val title: String,
    val tooltip: String,
    val details: String,
    val codeSnippet: String,
)

/**
 * Central offline User Manual, per-view interactive GUI help, and contextual Info-Icon tips
 * with copyable code snippets for Nest Hub Custom OS v1.7.0.
 */
object HelpGuideCatalog {

    const val VIEW_SOFTWARE = 0
    const val VIEW_PREVIEW = 1
    const val VIEW_EDITOR = 2
    const val VIEW_SMARTHOME_AI = 3
    const val VIEW_BACKUP = 4
    const val VIEW_SCRIPTS = 5
    const val VIEW_DIAGNOSTICS = 6
    const val VIEW_UPDATE = 7
    const val VIEW_MANUAL = 8
    const val VIEW_APP_DRAWER = 9

    val allGuides: List<ViewHelpGuide> = listOf(
        ViewHelpGuide(
            viewIndex = VIEW_SOFTWARE,
            key = "software",
            title = "Dual-Launcher, DashHub & Web-Player",
            summary = "Verwaltet den Dual-Launcher-Modus (Nest Hub Original ↔ Custom OS ohne Neustart), verbindet via Cast V2 TLS / DashCast und steuert Web-/Mini-Player inkl. lokalem File-Picker.",
            controls = listOf(
                ButtonGuideItem("Dual-Launcher & Software-Home-Taste (●)", "Tippe auf ● Home in der unteren Navigationsleiste (oder drücke die System-Home-Taste), um den Launcher-Auswahl-Dialog ('Nest Hub Original' vs. 'Nest Hub Custom OS') mit optionalem Standard-Launcher & Timeout zu öffnen."),
                ButtonGuideItem("mDNS Scannen & Verbinden", "Erkennt Nest Hub Geräte im WLAN automatisch (_googlecast._tcp.) und verbindet über Cast V2 TLS (Port 8009)."),
                ButtonGuideItem("DashHub starten & casten", "Startet den lokalen 1024×600 Launcher-Server mit Swipe-Seiten, Einstellungs-Overlay (⚙), Mini-Player, 3D-Avatar und Software-Navigationsleiste via DashCast (84912283)."),
                ButtonGuideItem("Web-Player, File-Picker & Stream-URL", "Starte YouTube, YouTube Music, Webradio, IP-Streams oder wähle über '📂 Datei wählen' lokale Medien-/Bilddateien direkt per Android File-Picker."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_PREVIEW,
            key = "preview",
            title = "Vergrößerbare Landscape-Vorschau (Drag & Drop)",
            summary = "Simuliert den Nest Hub nativ im 1024×600-Querformat mit Modus-Umschaltung (Drag&Drop-Editor vs. Live-Launcher), Presets und Vollbild-Modus (✕).",
            controls = listOf(
                ButtonGuideItem("⛶ Vergrößerte Vorschau (Vollbild)", "Öffnet die interaktive Landscape-Übersicht im Vollbild-Fenster zur komfortablen Direkt-Anpassung — mit Schließen-Button (✕) oben rechts."),
                ButtonGuideItem("Modus: Drag&Drop-Editor / Live-Launcher", "Wechselt direkt zwischen dem Kachel-Editor (/editor) und dem echten Launcher (/) inkl. Swipe-Gesten, ⚙ Overlay, Software-Home-Leiste, Mini-Player und 3D-Avatar."),
                ButtonGuideItem("Drag & Drop, ◢ Skalieren & ⬭ Form", "Ziehe Kacheln frei an ihre Position, passe Breite/Höhe an, wechsle Kachelformen (Rechteck, Abgerundet, Pill, Kreis-Icon) oder aktiviere ☑ Mehrfachauswahl."),
                ButtonGuideItem("Live auf Nest Hub senden", "Überträgt das Dashboard sofort auf den verbundenen Nest Hub; alle Änderungen synchronisieren automatisch live."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_EDITOR,
            key = "editor",
            title = "Preset-Editor, Kacheln & Smart-Home Direkt-Anbindung",
            summary = "Speichert/lädt komplette Layout-Presets, bindet Tuya- & eWeLink-Geräte direkt als Kacheln ein und konfiguriert Formen, Rahmen, Seiten & Universal-Buttons.",
            controls = listOf(
                ButtonGuideItem("Preset-Editor (Speichern / Laden / Löschen)", "Speichere komplette Layout-Konfigurationen (Kacheln, Größen, Farben, Seiten) unter eigenem Namen in layout_presets.json und lade sie mit einem Tipp."),
                ButtonGuideItem("Tuya & eWeLink Direkt-Anbindung", "Suche direkt im Tile-Editor nach lokalen & Cloud-Geräten (Tuya UDP/OpenAPI, eWeLink DIY/Cloud) und füge vorkonfigurierte Schalter-, Dimmer- oder Thermostat-Kacheln ein."),
                ButtonGuideItem("Mehrfachselektierung (☑ Auswahl)", "Markiere mehrere Kacheln gleichzeitig, um Form, Rahmen/Glas-Stil oder Ziel-Seite gesammelt anzuwenden oder mehrere Elemente auf einmal zu löschen."),
                ButtonGuideItem("Universelle Button-Konfiguration", "Der Typ 'universal_button' belegt beliebige Funktionen: Skript/Makro, Smart-Home-Gerät, Medien-Stream, lokaler KI-Befehl ('ai_prompt'), Seitenwechsel oder URL."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_SMARTHOME_AI,
            key = "smarthome_ai",
            title = "Smart-Home (Tuya / eWeLink / Alexa) & Lokale KI / 3D-Avatar",
            summary = "Verbindet lokale & Cloud-Smart-Home-Geräte sowie lokale KI-Modelle (Ollama / OpenAI-kompatibel) direkt mit Dashboard-Kacheln und dem 3D-Avatar-Fenster.",
            controls = listOf(
                ButtonGuideItem("🔍 LAN-Geräte suchen", "Sucht lokal per SSDP/UPnP und Tuya-UDP-Broadcast (Port 6666) nach Smart-Home-Geräten im WLAN."),
                ButtonGuideItem("Tuya, eWeLink & Alexa Geräte", "Unterstützt eWeLink DIY LAN (Port 8081), eWeLink Cloud v2, Tuya OpenAPI (HMAC-SHA256), Amazon Alexa Routinen (Voice Monkey / NotifyMe / Webhook) und HTTP-IoT."),
                ButtonGuideItem("+ Kachel (pro Gerät)", "Erstellt mit einem Tipp ein live synchronisiertes Smart-Home-Widget direkt auf dem Launcher."),
                ButtonGuideItem("Lokale KI & 3D-Avatar", "Anbindung an Ollama (:11434) oder OpenAI-kompatible Server (LM Studio, llama.cpp, LocalAI). Steuert das interaktive 3D-Hologramm-Avatar-Fenster inkl. Spracheingabe & TTS."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_BACKUP,
            key = "backup",
            title = "WLAN-Betriebssystem-Backup & File-Picker",
            summary = "Sichert Nest-Hub-Systemdaten und Custom-OS-Konfigurationen über WLAN mit nativem Verzeichnis-Auswahldialog (File-Picker), Live-Fortschritt und SHA-256.",
            controls = listOf(
                ButtonGuideItem("📁 Speicherort wählen (File Picker)", "Öffnet den nativen Android-Verzeichnisdialog (Storage Access Framework) statt manueller Pfad-Eingabe für Backups und OS-Snapshots."),
                ButtonGuideItem("WLAN OS-Snapshot (.zip)", "Liest Cast/Eureka-Systemendpunkte (Port 8008/8009) sowie Layout-, Preset-, Skript-, Smart-Home- und KI-Konfigurationen in ein verifiziertes ZIP-Archiv."),
                ButtonGuideItem("Custom-OS Image-Stream (.img)", "Streamt vollständige OS-Images von einer LAN-HTTP/HTTPS-URL oder einer lokal gewählten Datei mit MB/s-Anzeige und SHA-256-Verifikation."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_SCRIPTS,
            key = "scripts",
            title = "Skript- & Makro-Manager",
            summary = "Speichert und startet benutzerdefinierte Makros und lokale Shell-Skripte (/system/bin/sh) per Button, Event oder Universal-Kachel ohne Neukompilierung.",
            controls = listOf(
                ButtonGuideItem("▶ Ausführen / + Neu / Speichern", "Führt Makros oder Shell-Code sofort aus und schreibt alle Ausgaben live in debug.log."),
                ButtonGuideItem("Erweiterte Makro-Befehle", "Unterstützt LOG, SLEEP, DASHHUB_START, CONNECT, CAST, VOLUME, MUTE, STOP_APP, ADD_NOTE, HTTP_GET, HTTP_POST, MEDIA_PLAY, MEDIA_STOP, IOT_ACTION und AI_ASK."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_DIAGNOSTICS,
            key = "diagnostics",
            title = "Diagnose & Berechtigungsmanagement",
            summary = "Prüft Netzwerk/Cast-Konnektivität sequentiell und verwaltet alle erforderlichen Android-Berechtigungen.",
            controls = listOf(
                ButtonGuideItem("Berechtigungs-Status & APK-Freigabe", "Zeigt den Status von Internet, WLAN, Multicast-Suche und Paket-Installation (REQUEST_INSTALL_PACKAGES) und öffnet bei Bedarf direkt die Android-Freigabe."),
                ButtonGuideItem("Vollständige Diagnose starten", "Validiert Android-Umgebung, LAN-IPv4, Nest-Hub-Port 8009 und GitHub-Erreichbarkeit mit Rückgabewert (RC=0 = OK)."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_UPDATE,
            key = "update",
            title = "Update-Center (GitHub Selbst-Update)",
            summary = "Prüft MikeBrot/nest-hub-custom-os (main & Releases) automatisch beim Start oder manuell und installiert neue APKs.",
            controls = listOf(
                ButtonGuideItem("Auf Updates prüfen & APK installieren", "Vergleicht den lokalen Build-Commit mit GitHub main und lädt neue Release-APKs direkt über den Android FileProvider."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_MANUAL,
            key = "manual",
            title = "Offline-Benutzerhandbuch (v1.7.0)",
            summary = "Vollständiges, ohne Internetverbindung durchsuchbares Handbuch aller Funktionen aus v1.0 bis v1.7.0 inkl. Kontext-Info-Buttons (ⓘ) und Code-Schnipseln.",
            controls = listOf(
                ButtonGuideItem("☰ Linke Navigationsleiste & Software-Home-Bar", "Vereinheitlicht alle 10 Ansichten im Hoch- und Querformat; unten steuert ◀ Zurück / ● Home (Launcher-Wechsler) / ■ App-Drawer."),
                ButtonGuideItem("? Hilfe & ⓘ Kontext-Info-Buttons", "Blendet Erklärungen pro Ansicht ein oder öffnet an komplexen Bereichen direkte Tooltips und kopierbare Code-Schnipsel."),
                ButtonGuideItem("Live-Suchfeld", "Durchsucht offline alle Kapitel, Buttons, Dual-Launcher-APIs, Smart-Home-Protokolle und KI-Funktionen."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_APP_DRAWER,
            key = "app_drawer",
            title = "App-Drawer & Lokales App-Management",
            summary = "Listet alle lokal installierten Android-Apps über den Android PackageManager im Raster auf, filtert nach Namen/Paket und startet beliebige APKs direkt.",
            controls = listOf(
                ButtonGuideItem("Live-Suche & System-Apps Filter", "Filtert installierte APKs in Echtzeit nach App-Name oder Paketname; optional können System-Apps ein- oder ausgeblendet werden."),
                ButtonGuideItem("App-Raster & Direktstart", "Tippe auf eine beliebige App-Kachel, um sie sofort über den Android PackageManager aus dem Custom OS heraus zu starten."),
                ButtonGuideItem("DashHub API (/api/apps)", "Stellt die App-Liste auch dem gestreamten Nest-Hub-Launcher zur Verfügung (Swipe nach oben oder ■ Übersicht)."),
            ),
        ),
    )

    val contextualTips: Map<String, ContextualHelpTip> = listOf(
        ContextualHelpTip(
            key = "dual_launcher",
            title = "Dual-Launcher & Software-Home-Taste",
            tooltip = "Nahtloser Wechsel zwischen 'Nest Hub Original' und 'Nest Hub Custom OS' ohne App-Neustart.",
            details = "Der DualLauncherService verwaltet beide Oberflächen parallel. Ein Tipp auf ● Home öffnet den Launcher-Auswahl-Dialog mit optionalem Standard-Launcher und Timeout-Countdown. Per REST-API kann der Wechsel auch aus Skripten oder der KI ausgelöst werden.",
            codeSnippet = """# Dual-Launcher per HTTP-API umschalten:
curl -X POST http://<LAN-IP>:8765/api/launcher/switch \
  -H "Content-Type: application/json" \
  -d '{"mode":"nest_hub_original","reason":"API"}'

# Zurück zu Custom OS:
curl -X POST http://<LAN-IP>:8765/api/launcher/switch \
  -H "Content-Type: application/json" \
  -d '{"mode":"custom_os","reason":"API"}'""",
        ),
        ContextualHelpTip(
            key = "app_drawer",
            title = "App-Drawer & PackageManager",
            tooltip = "Alle lokal installierten APKs im Raster anzeigen, filtern und direkt starten.",
            details = "Der LocalAppDrawerManager nutzt den nativen Android PackageManager (ACTION_MAIN + CATEGORY_LAUNCHER). Über die lokale REST-API lassen sich Apps auch vom gestreamten Dashboard starten.",
            codeSnippet = """# Installierte Apps über DashHub API abfragen:
curl http://<LAN-IP>:8765/api/apps

# App per Paketname starten:
curl -X POST http://<LAN-IP>:8765/api/apps/launch \
  -H "Content-Type: application/json" \
  -d '{"packageName":"com.android.settings"}'""",
        ),
        ContextualHelpTip(
            key = "preset_editor",
            title = "Preset-Editor für Layout-Vorschauen",
            tooltip = "Komplette Kachelanordnungen, Widget-Größen, Formen & Farb-Schemes speichern und laden.",
            details = "Alle Presets werden lokal in layout_presets.json gesichert. Beim Laden eines Presets aktualisiert sich die Landscape-Vorschau sofort und synchronisiert live auf den Nest Hub.",
            codeSnippet = """# Presets auflisten & laden per DashHub API:
curl http://<LAN-IP>:8765/api/presets
curl -X POST http://<LAN-IP>:8765/api/presets/preset-media-cinema/load""",
        ),
        ContextualHelpTip(
            key = "file_picker",
            title = "Nativer Dateiauswahldialog (SAF File-Picker)",
            tooltip = "Verzeichnisse & Dateien bequem per Android-Dialog statt manueller Pfad-Eingabe wählen.",
            details = "Nutzt Androids Storage Access Framework (OpenDocumentTree für Backup-/Snapshot-Ordner, OpenDocument für Medien-/Bild-/Image-Dateien) mit dauerhafter URI-Freigabe.",
            codeSnippet = """// Backup-Zielverzeichnis (SAF Content-URI oder lokaler Pfad):
content://com.android.externalstorage.documents/tree/primary%3ADownload
// Lokale Medien werden automatisch über:
http://<LAN-IP>:8765/local-media/<token> bereitgestellt.""",
        ),
        ContextualHelpTip(
            key = "smarthome_tile",
            title = "Tuya & eWeLink direkt im Tile-Editor",
            tooltip = "Lokale & Cloud-Geräte suchen und vorkonfigurierte Kacheln mit einem Tipp anlegen.",
            details = "Unterstützt eWeLink/SONOFF DIY LAN (Port 8081), eWeLink Cloud v2, Tuya OpenAPI v1.0 (HMAC-SHA256) + Tuya LAN UDP Broadcast (Port 6666) sowie Amazon Alexa Routinen.",
            codeSnippet = """# Beispiel eWeLink DIY LAN (Port 8081):
POST http://192.168.178.42:8081/zeroconf/switch
{"deviceid":"1000abcdef","data":{"switch":"on"}}

# Beispiel Makro-Steuerung:
IOT_ACTION dev-sonoff toggle""",
        ),
        ContextualHelpTip(
            key = "local_ai",
            title = "Lokale KI & 3D-Avatar-Fenster",
            tooltip = "Ollama (:11434) oder OpenAI-kompatible lokale Server direkt mit dem Dashboard verbinden.",
            details = "Die KI kann über [ACTION:IOT:<id> on], [ACTION:MEDIA:<url>] oder [ACTION:LAUNCHER:original] direkt Aktionen auf dem Nest Hub auslösen.",
            codeSnippet = """# Lokaler Ollama-Test:
curl http://192.168.178.20:11434/api/chat -d '{
  "model":"llama3.2",
  "stream":false,
  "messages":[{"role":"user","content":"Hallo Nest Hub!"}]
}'""",
        ),
        ContextualHelpTip(
            key = "script_macro",
            title = "Skript- & Makro-Syntax",
            tooltip = "Eigene Automatisierungen ohne App-Neukompilierung erstellen und per Kachel starten.",
            details = "Makros steuern Cast, Medien-Player, Smart-Home und lokale KI sequentiell. Shell-Skripte laufen direkt über /system/bin/sh.",
            codeSnippet = """LOG Starte Abend-Szene
VOLUME 45
IOT_ACTION dev-tuya on
MEDIA_PLAY https://ice2.somafm.com/groovesalad-128-mp3
AI_ASK Kurze Zusammenfassung für den Abend""",
        ),
        ContextualHelpTip(
            key = "schedules",
            title = "Automatische Zeitpläne (Scheduler)",
            tooltip = "Führt Presets, Dual-Launcher-Wechsel, Skripte, Smart-Home, Radio, KI oder OS-Snapshots zeitgesteuert aus.",
            details = "Der ScheduleManager läuft im Hintergrund, speichert alle Zeitpläne in schedules.json und kann jederzeit per Button ('▶ Test') oder REST-API ausgelöst werden.",
            codeSnippet = """# Zeitpläne per DashHub API abfragen & testen:
curl http://<LAN-IP>:8765/api/schedules
curl -X POST http://<LAN-IP>:8765/api/schedules/sched-morning-hub/run""",
        ),
        ContextualHelpTip(
            key = "snapshot_restore",
            title = "Snapshot-Wiederherstellung (.zip)",
            tooltip = "Stellt Layouts, Presets, Skripte, Zeitpläne, Smart-Home, KI & Dual-Launcher aus einem Backup-ZIP wieder her.",
            details = "Wähle ein zuvor erstelltes nesthub_wlan_os_snapshot_*.zip per File-Picker oder direkt in der Backup-Liste. Das Dashboard lädt die wiederhergestellte Konfiguration sofort live neu.",
            codeSnippet = """# Gesicherte Dateien im Snapshot-ZIP:
custom_os/dashboard_layout.json
custom_os/layout_presets.json
custom_os/scripts.json
custom_os/schedules.json
custom_os/smarthome_devices.json""",
        ),
    ).associateBy { it.key }

    fun getTip(key: String): ContextualHelpTip =
        contextualTips[key] ?: contextualTips.values.first()

    fun getGuide(viewIndex: Int): ViewHelpGuide =
        allGuides.firstOrNull { it.viewIndex == viewIndex } ?: allGuides.first()

    fun searchManual(query: String): List<ViewHelpGuide> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return allGuides
        return allGuides.filter { guide ->
            guide.title.lowercase().contains(q) ||
                guide.summary.lowercase().contains(q) ||
                guide.controls.any {
                    it.control.lowercase().contains(q) || it.explanation.lowercase().contains(q)
                }
        }
    }
}

