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
 * Central offline User Manual & per-view interactive GUI help catalog for Nest Hub Custom OS v1.4.5.
 */
object HelpGuideCatalog {

    const val VIEW_SOFTWARE = 0
    const val VIEW_PREVIEW = 1
    const val VIEW_EDITOR = 2
    const val VIEW_BACKUP = 3
    const val VIEW_SCRIPTS = 4
    const val VIEW_DIAGNOSTICS = 5
    const val VIEW_UPDATE = 6
    const val VIEW_MANUAL = 7

    val allGuides: List<ViewHelpGuide> = listOf(
        ViewHelpGuide(
            viewIndex = VIEW_SOFTWARE,
            key = "software",
            title = "Software-Modus (DashHub / Cast V2)",
            summary = "Steuert deinen Google Nest Hub (2. Gen.) direkt über das lokale WLAN ohne Hardware-Eingriff.",
            controls = listOf(
                ButtonGuideItem("mDNS Scannen", "Sucht automatisch nach Google Nest Hub- und Cast-Geräten im selben WLAN (_googlecast._tcp.)."),
                ButtonGuideItem("Verbinden / Trennen", "Stellt eine verschlüsselte Cast-V2-Verbindung (Port 8009) zur gewählten IP her oder trennt sie."),
                ButtonGuideItem("Status / Vol / Mute / App Stop", "Liest den aktuellen Cast-Status aus, regelt Lautstärke/Stummschaltung oder beendet die laufende App auf dem Nest Hub."),
                ButtonGuideItem("DashHub starten / stoppen", "Startet den integrierten 1024×600-Webserver auf deinem Android-Gerät. Leer gelassene Iframe-URL zeigt deine Editor-Kacheln."),
                ButtonGuideItem("Auf Nest Hub casten (DashCast)", "Sendet die angegebene Dashboard-URL per DashCast (App-ID 84912283) an den Nest Hub. 'Keep-Alive' verhindert den Rückfall in den Ambient-Modus."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_PREVIEW,
            key = "preview",
            title = "Landscape-Preview (1024×600 Drag & Drop)",
            summary = "Simuliert das Nest-Hub-Display nativ im 1024×600-Querformat und erlaubt direkte visuelle Anpassung.",
            controls = listOf(
                ButtonGuideItem("Kachel ziehen (Drag & Drop)", "Halte eine Kachel gedrückt und ziehe sie auf eine andere Position — die Reihenfolge wird sofort in dashboard_layout.json gespeichert."),
                ButtonGuideItem("Größe anpassen (◢ oder -W/+W/-H/+H)", "Ändert Breite (1–4 Spalten) und Höhe (1–2 Zeilen) jeder Kachel direkt in der Vorschau."),
                ButtonGuideItem("+ Kachel & Spalten-Auswahl", "Fügt neue Widgets direkt in die Vorschau ein und stellt die Querformat-Spaltenzahl (2–4) ein."),
                ButtonGuideItem("Vorschau neu laden", "Lädt die eingebettete Live-Vorschau (/editor) frisch vom lokalen DashHub-Server."),
                ButtonGuideItem("Live auf Nest Hub senden", "Überträgt die aktuelle DashHub-URL sofort an den verbundenen Nest Hub; spätere Editor-Änderungen synchronisieren automatisch alle 1,5 s."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_EDITOR,
            key = "editor",
            title = "Responsive Layout-Editor (Hoch-/Querformat)",
            summary = "Feinkonfiguration aller Kacheln, Farben, Widgets und responsiven Breakpoints mit dauerhafter JSON-Speicherung.",
            controls = listOf(
                ButtonGuideItem("Hoch / Quer Spalten", "Definiert getrennte Spaltenzahlen für Hochformat (1–3) und Querformat (2–4)."),
                ButtonGuideItem("Modus & Dichte", "Wechselt zwischen automatischer Ausrichtung (auto) oder festem Hoch-/Querformat sowie kompakter/komfortabler UI-Dichte."),
                ButtonGuideItem("▲ / ▼ / ✎ / ✕", "Verschiebt Kacheln in der Liste, lädt sie in das Bearbeitungsformular oder entfernt sie."),
                ButtonGuideItem("+ Kachel hinzufügen / Änderung speichern", "Speichert neue oder bearbeitete Kacheln (Uhr, Host-Info, Netzwerk, Speicher, Akku, Notiz, Iframe, Makro-Button) sofort in dashboard_layout.json."),
                ButtonGuideItem("Reset", "Stellt das Standard-Layout mit 6 DashHub-Kacheln wieder her."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_BACKUP,
            key = "backup",
            title = "WLAN-Betriebssystem-Backup",
            summary = "Erstellt lokale Sicherungen über WLAN mit Echtzeit-Fortschrittsbalken und SHA-256-Prüfsumme.",
            controls = listOf(
                ButtonGuideItem("Modus: WLAN OS-Snapshot (.zip)", "Liest lokale Nest-Hub-Cast/Eureka-Systemdaten (Port 8008/8009) sowie dashboard_layout.json, scripts.json und debug.log in ein verifiziertes .zip-Archiv."),
                ButtonGuideItem("Modus: Custom-OS Image-Stream (.img)", "Streamt ein vollständiges OS-Image über WLAN von einer benutzerdefinierten HTTP/HTTPS-URL (für Custom-OS-Geräte) inkl. MB/s-Anzeige."),
                ButtonGuideItem("WLAN-Backup starten / Abbrechen", "Startet den Sicherungsvorgang im Hintergrund (überlebt Bildschirmdrehung) oder bricht ihn sauber ab."),
                ButtonGuideItem("Gespeicherte lokale Backups", "Zeigt alle erstellten Archive mit Dateigröße und Zeitstempel an und erlaubt das Löschen alter Backups."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_SCRIPTS,
            key = "scripts",
            title = "Skript- & Makro-Manager",
            summary = "Verwaltet eigene Makros und Shell-Skripte in scripts.json und führt sie ohne Neukompilierung direkt aus.",
            controls = listOf(
                ButtonGuideItem("▶ Ausführen", "Speichert und startet das ausgewählte Skript sofort; alle Ausgaben und der Exit-Code (RC) erscheinen live in debug.log."),
                ButtonGuideItem("+ Neu / Speichern / ✕", "Erstellt neue Skripte, sichert Änderungen oder löscht das gewählte Skript."),
                ButtonGuideItem("Typ: macro vs. shell", "'macro' nutzt Nest-Hub-Befehle (LOG, SLEEP, DASHHUB_START, CONNECT, CAST \$DASHHUB_URL, VOLUME, MUTE, STOP_APP, ADD_NOTE, HTTP_GET, HTTP_POST). 'shell' führt /system/bin/sh lokal aus."),
                ButtonGuideItem("Event-Trigger", "Startet Skripte manuell (manual), beim App-Start (on_app_start), bei Nest-Hub-Verbindung (on_connect) oder beim DashHub-Start (on_server_start)."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_DIAGNOSTICS,
            key = "diagnostics",
            title = "System- & Netzwerk-Diagnose",
            summary = "Prüft Schritt für Schritt alle Voraussetzungen für den stabilen Betrieb im lokalen Netzwerk.",
            controls = listOf(
                ButtonGuideItem("Vollständige Diagnose starten", "Validiert sequentiell Android-Gerät, aktive LAN-IPv4, Erreichbarkeit des Nest-Hub-Cast-Ports (8009) sowie die GitHub-API und zeigt den Rückgabewert (RC=0 = OK) an."),
                ButtonGuideItem("Live-Log (debug.log)", "Protokolliert jeden einzelnen Prüfschritt mit Zeitstempel zur einfachen Fehlersuche."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_UPDATE,
            key = "update",
            title = "GitHub Selbst-Update",
            summary = "Hält die App über das öffentliche GitHub-Repository MikeBrot/nest-hub-custom-os (main) aktuell.",
            controls = listOf(
                ButtonGuideItem("Auf Updates prüfen", "Vergleicht den lokalen Build-Commit mit dem neuesten Commit auf GitHub (main) sowie dem aktuellen Release."),
                ButtonGuideItem("APK-Update installieren", "Lädt eine neuere Release-APK herunter und startet den Android-Installer (FileProvider) oder öffnet die Releases-Seite."),
                ButtonGuideItem("Auto-Prüfung beim Start", "Prüft bei aktiviertem Haken automatisch bei jedem App-Start nach neuen Versionen."),
            ),
        ),
        ViewHelpGuide(
            viewIndex = VIEW_MANUAL,
            key = "manual",
            title = "Benutzerhandbuch & Schnellhilfe",
            summary = "Vollständige Funktionsübersicht der gesamten App. Mit dem '? Hilfe'-Button oben rechts lassen sich kontextbezogene Erklärungen in jeder einzelnen Ansicht ein- oder ausblenden.",
            controls = listOf(
                ButtonGuideItem("☰ Linke Navigationsleiste", "Öffnet im Hochformat das linke Navigationsmenü und klappt im Querformat die linke Seitenleiste ein oder aus."),
                ButtonGuideItem("? Hilfe (Kopfzeile)", "Schaltet die Funktions- und Button-Erklärungen direkt innerhalb jeder Ansicht an oder aus (wird dauerhaft gespeichert)."),
                ButtonGuideItem("Suchfeld im Handbuch", "Filtert alle Handbuch-Kapitel und Button-Erklärungen live nach Stichwörtern wie 'DashCast', 'Backup', 'Drag', 'Makro' oder 'Spalten'."),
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
