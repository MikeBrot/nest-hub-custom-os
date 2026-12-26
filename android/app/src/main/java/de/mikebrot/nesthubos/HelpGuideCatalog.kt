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

/**
 * Central offline User Manual & per-view interactive GUI help catalog for Nest Hub Custom OS v1.6.0.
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

    val allGuides: List<ViewHelpGuide> = listOf(
        ViewHelpGuide(
            viewIndex = VIEW_SOFTWARE,
            key = "software",
            title = "Software-Modus, DashHub & Web-Player",
            summary = "Verbindet den Google Nest Hub (2. Gen.) über WLAN, startet den dynamischen Launcher v1.6 und steuert Web-Player (YouTube, YouTube Music, Webradio, IP-Streams).",
            controls = listOf(
                ButtonGuideItem("mDNS Scannen & Verbinden", "Erkennt Nest Hub Geräte im WLAN automatisch (_googlecast._tcp.) und verbindet über Cast V2 TLS (Port 8009)."),
                ButtonGuideItem("DashHub starten & casten", "Startet den lokalen 1024×600 Launcher-Server mit Swipe-Seiten, Einstellungs-Overlay (⚙), Mini-Player und 3D-Avatar und überträgt ihn via DashCast (84912283) auf den Nest Hub."),
                ButtonGuideItem("Web-Player & Medien-URL Steuerung", "Wähle einen Sender (Webradio, YouTube, YouTube Music) oder gib eine IP/Stream-URL ein: 'Im Mini-Player' öffnet das schwebende Fenster auf dem Dashboard, 'Direkt-Cast' streamt via Cast Media Receiver (CC1AD845)."),
                ButtonGuideItem("Auf dem Nest Hub: Swipe & ⚙ Menü", "Wische auf dem Nest Hub seitlich für Seitenwechsel, nach oben für den App-Auszug, nach unten (oder ⚙) für das lokale Einstellungs-Overlay und tippe auf ✎ zum direkten Verschieben von Kacheln auf dem Display."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_PREVIEW,
            key = "preview",
            title = "Vergrößerbare Landscape-Vorschau (Drag & Drop)",
            summary = "Simuliert den Nest Hub nativ im 1024×600-Querformat mit Modus-Umschaltung (Drag&Drop-Editor vs. Live-Launcher) und Vollbild-Modus.",
            controls = listOf(
                ButtonGuideItem("⛶ Vergrößerte Vorschau (Vollbild)", "Öffnet die interaktive Landscape-Übersicht im großen Vollbild-Fenster zur komfortablen Direkt-Anpassung — mit Schließen-Button (✕) oben rechts zum sauberen Beenden."),
                ButtonGuideItem("Modus: Drag&Drop-Editor / Live-Launcher", "Wechselt direkt in der Vorschau zwischen dem Kachel-Editor (/editor) und dem echten Launcher (/) inkl. Swipe-Gesten, ⚙ Overlay, Mini-Player und 3D-Avatar."),
                ButtonGuideItem("Drag & Drop, ◢ Skalieren & ⬭ Form", "Ziehe Kacheln frei an ihre Position, passe Breite/Höhe an, wechsle Kachelformen (Rechteck, Abgerundet, Pill, Kreis-Icon) oder aktiviere ☑ Mehrfachauswahl."),
                ButtonGuideItem("Live auf Nest Hub senden", "Überträgt das Dashboard sofort auf den verbundenen Nest Hub; alle Änderungen synchronisieren automatisch alle 1,6 Sekunden."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_EDITOR,
            key = "editor",
            title = "Flexibler Kachel-, Seiten- & Universal-Button-Editor",
            summary = "Volle Freiheit für Kachelformen, Rahmen/Glas-Effekte, Transparenz, dynamische Icons, Dashboard-Seiten und Mehrfachselektierung.",
            controls = listOf(
                ButtonGuideItem("Mehrfachselektierung (☑ Auswahl)", "Markiere mehrere Kacheln gleichzeitig in der Liste, um Form, Rahmen/Glas-Stil oder Ziel-Seite gesammelt anzuwenden oder mehrere Elemente auf einmal zu löschen."),
                ButtonGuideItem("Formen, Rahmen & Transparenz", "Wähle zwischen 'rounded', 'rect', 'pill' und 'circle_icon' (abgerundetes Icon), Rahmen ('solid', 'glow', 'glass', 'dashed', 'none') sowie Deckkraft (35–100%)."),
                ButtonGuideItem("Dashboard-Seiten (+ Seite)", "Verteile Widgets auf mehrere Seiten (z. B. Hauptseite, Medien & Player, Smart Home & KI), zwischen denen per Swipe gewechselt wird."),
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
                ButtonGuideItem("Tuya, eWeLink & Alexa Geräte", "Unterstützt eWeLink DIY LAN (Port 8081), eWeLink Cloud v2, Tuya OpenAPI (HMAC-SHA256), Amazon Alexa Routinen (Voice Monkey / NotifyMe / Webhook) und HTTP-IoT (Shelly/Tasmota/Home Assistant) als Schalter, Dimmer, Thermostat oder Routine."),
                ButtonGuideItem("+ Kachel (pro Gerät)", "Erstellt mit einem Tipp ein live synchronisiertes Smart-Home-Widget direkt auf dem Launcher."),
                ButtonGuideItem("Lokale KI & 3D-Avatar", "Anbindung an Ollama (:11434) oder OpenAI-kompatible Server (LM Studio, llama.cpp, LocalAI). Steuert das interaktive 3D-Hologramm-Avatar-Fenster inkl. Spracheingabe & TTS-Sprachausgabe."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_BACKUP,
            key = "backup",
            title = "WLAN-Betriebssystem-Backup",
            summary = "Sichert Nest-Hub-Systemdaten und Custom-OS-Konfigurationen über WLAN mit Live-Fortschritt und SHA-256-Prüfsumme.",
            controls = listOf(
                ButtonGuideItem("WLAN OS-Snapshot (.zip)", "Liest Cast/Eureka-Systemendpunkte (Port 8008/8009) sowie alle Layout-, Skript-, Smart-Home- und KI-Konfigurationen in ein verifiziertes ZIP-Archiv."),
                ButtonGuideItem("Custom-OS Image-Stream (.img)", "Streamt vollständige OS-Images von einer LAN-HTTP/HTTPS-URL mit MB/s-Geschwindigkeit und SHA-256-Verifikation."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_SCRIPTS,
            key = "scripts",
            title = "Skript- & Makro-Manager",
            summary = "Speichert und startet benutzerdefinierte Makros und lokale Shell-Skripte (/system/bin/sh) per Button, Event oder Universal-Kachel ohne Neukompilierung.",
            controls = listOf(
                ButtonGuideItem("▶ Ausführen / + Neu / Speichern", "Führt Makros oder Shell-Code sofort aus und schreibt alle Ausgaben live in debug.log."),
                ButtonGuideItem("Erweiterte v1.6 Makro-Befehle", "Unterstützt LOG, SLEEP, DASHHUB_START, CONNECT, CAST, VOLUME, MUTE, STOP_APP, ADD_NOTE, HTTP_GET, HTTP_POST sowie neu MEDIA_PLAY <url>, MEDIA_STOP, IOT_ACTION <id> toggle und AI_ASK <prompt>."),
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
            title = "Offline-Benutzerhandbuch (v1.6.0)",
            summary = "Vollständiges, ohne Internetverbindung durchsuchbares Handbuch aller Funktionen aus v1.0 bis v1.6.0.",
            controls = listOf(
                ButtonGuideItem("☰ Linke Navigationsleiste", "Vereinheitlicht den Zugriff auf alle 9 Ansichten im Hochformat (Drawer) und Querformat (ein-/ausklappbare Seitenleiste)."),
                ButtonGuideItem("? Hilfe (Kopfzeile)", "Blendet in jeder Ansicht die kontextbezogenen Erklärungen für Funktionen und Buttons ein oder aus (wird lokal gespeichert)."),
                ButtonGuideItem("Live-Suchfeld", "Durchsucht offline alle Kapitel, Buttons, Gesten, Smart-Home-Protokolle und KI-Funktionen."),
            ),
        ),
    )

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
