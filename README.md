# Nest Hub Custom OS (Software-Modus: DashHub / Python-Cast)

Desktop-Anwendung zur Steuerung und Dashboard-Nutzung des **Google Nest Hub (2. Gen.)** im **Software-Modus (DashHub / Python-Cast)** mit automatischem GitHub-Selbst-Update (`main`-Branch), OMACHI/Omarchy-Linux-Skript-Integration und Live-`debug.log`-Anzeige.

## Funktionen

- **Software-Modus (DashHub / Python-Cast)** via realem [`pychromecast`](https://github.com/home-assistant-libs/pychromecast) (`DashCastController` & `zeroconf`):
  - Automatische mDNS-Gerätesuche im lokalen Netzwerk sowie direkte IP/Port-Verbindung
  - Integrierter lokaler **DashHub-Webserver** (optimiert für das 1024×600-Display des Google Nest Hub 2. Gen.) mit Live-Uhr, Linux-Systemtelemetrie (`/api/stats`) und optionaler eigener Dashboard-/Home-Assistant-Iframe-URL
  - **Keep-Alive-Routine**, um das Dashboard auf dem Nest Hub dauerhaft aktiv zu halten
  - Lautstärke-, Mute-, Status- und App-Beenden-Steuerung
- **Automatisches GitHub Selbst-Update (`main`-Branch)**:
  - Prüft bei jedem Start `MikeBrot/nest-hub-custom-os` (`main`) über `git fetch`/`git pull --ff-only` (inkl. GitHub REST-API & ZIP-Fallback außerhalb von Git-Klons)
  - Aktualisiert bei Änderungen an `requirements.txt` automatisch die Python-Abhängigkeiten
- **OMACHI-Linux-Skript & Live-Logging (`debug.log`)**:
  - `scripts/omachi_linux_setup.sh` prüft System-Abhängigkeiten, richtet `.venv` ein, prüft `avahi-daemon`/mDNS, installiert optional einen `.desktop`-Starter und führt Netzwerkdiagnosen mit sequentieller Exit-Code-Validierung aus
  - Sämtliche Terminal-Ausgaben werden in Echtzeit in `debug.log` geschrieben und live in der GUI angezeigt (inkl. File-Tailer für externe Skript-Aufrufe)

## Schnellstart (OMACHI / Omarchy Linux & Linux allgemein)

```bash
git clone https://github.com/MikeBrot/nest-hub-custom-os.git
cd nest-hub-custom-os
bash scripts/omachi_linux_setup.sh full --log debug.log
.venv/bin/python main.py
```

### Nicht-interaktive Funktionsprüfung

```bash
python3 main.py --check
pytest -v
```

## Projektstruktur

- `main.py` — Einstiegspunkt (Desktop-GUI & `--check`)
- `src/nest_hub_os/gui.py` — Tkinter-Desktop-Oberfläche (Dark-Theme + Live-`debug.log`)
- `src/nest_hub_os/cast_manager.py` — Reales `pychromecast`- & `DashCastController`-Modul
- `src/nest_hub_os/dashhub_server.py` — Lokaler LAN-DashHub-HTTP-Server (`1024×600`)
- `src/nest_hub_os/updater.py` — GitHub-Selbst-Update (`main`-Branch)
- `src/nest_hub_os/script_runner.py` — Live-Streaming-Runner für das OMACHI-Linux-Skript
- `src/nest_hub_os/logger.py` — Thread-sicherer `debug.log`-Logger & Live-Tailer
- `scripts/omachi_linux_setup.sh` — OMACHI/Omarchy-Linux Setup- & Diagnose-Skript
- `tests/test_nest_hub_os.py` — Automatisierte Tests für alle Module
- `android/` — Native Android-App (Kotlin, Cast V2 TLS / DashCast, mDNS/NSD, DashHub-HTTP-Server, GitHub-Updater & Live-`debug.log`)

## Android-App (APK — `v1.8.0`)

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, **`v1.8.0`**, Android 8.0+ / API 26–35) mit **automatischem Zeitplan-Scheduler**, **`.zip`-Snapshot-Wiederherstellung**, **App-Drawer `📌 Pin` direkt als Launcher-Kachel**, **modularem Dual-Launcher-System (Nest Hub Original ↔ Custom OS ohne Neustart)** sowie allen Funktionen aus `v1.0.0`–`v1.7.0`:

- **App-Drawer `📌 Pin` direkt auf den Launcher (`v1.8.0`, `app_shortcut`):**
  - Jede lokal über den `PackageManager` erkannte Android-App kann im App-Drawer per **`📌 Pin`** als eigene Kachel auf die aktive Launcher-Seite gepinnt und direkt vom Nest Hub aus gestartet werden (`/api/apps/launch`)
- **Snapshot-Wiederherstellung aus `.zip` (`v1.8.0`, `NestHubBackupManager.restoreFromZipSnapshot`):**
  - Sichert und stellt alle Custom-OS-Konfigurationen (`dashboard_layout.json`, `layout_presets.json`, `scripts.json`, `schedules.json`, `smarthome_devices.json`, `ai_config.json`, `dual_launcher.json`) direkt aus einem Backup-ZIP per nativem File-Picker wieder her — inkl. sofortigem Live-Reload auf das Dashboard
- **Automatische Zeitpläne / Scheduler (`v1.8.0`, `ScheduleManager` + `/api/schedules`):**
  - Zeitgesteuerte Routinen (Uhrzeit `HH:mm`, Täglich / Mo–Fr / Sa–So) für Preset-Wechsel, Dual-Launcher-Wechsel (z. B. Nachtmodus), Skripte/Makros, Tuya/eWeLink-Geräte, Webradio/Media, lokale KI-Briefings oder automatische WLAN-OS-Snapshots (inkl. `▶`-Soforttest)
- **Dual-Launcher-Modus, Software-Home-Taste, Preset-Editor, SAF File-Picker & `ⓘ` Kontext-Hilfe (`v1.7.0`):**
  - `DualLauncherManager` / `DualLauncherService` / `DualLauncherHomeAlias` (`/api/launcher/switch`), Android-Navigationsleiste (`◀ Zurück · ● Home · ■ Apps`), `LocalAppDrawerManager`, `LayoutPresetManager`, nativer `OpenDocumentTree`/`OpenDocument` File-Picker, `ⓘ` Info-Buttons mit kopierbaren Code-Schnipseln und Tuya/eWeLink Direkt-Kacheln im Tile-Editor
- **Vollständig enthaltene Features aus `v1.0`–`v1.6`:**
  - Dynamischer Multi-Page-Launcher (Swipe-Gesten, `⚙` Overlay, `✎` Direkt-Bearbeitung), **Vollbild-Landscape-Vorschau (`✕`)**, **Web-/Mini-Player** (YouTube, YouTube Music, Webradio, Cast Media Receiver `CC1AD845`), **Smart-Home** (Tuya, eWeLink, Alexa, HTTP-IoT), **Lokale KI (Ollama / OpenAI) & 3D-Avatar**, **Mehrfachselektierung**, **3-Balken-Navigationsleiste (`☰`)**, **`? Hilfe`**, **WLAN-OS-Backup**, **Skript-/Makro-Engine**, **Berechtigungsmanagement** & **GitHub Update-Center**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.8.0` — App-Pin, Snapshot-Restore, Zeitpläne, Dual-Launcher, Smart-Home & KI):** [`releases/nest-hub-custom-os-v1.8.0.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.8.0.apk)
- **Ältere Versionen:** [`v1.7.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.7.0.apk) · [`v1.6.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.6.0.apk) · [`v1.4.5`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.5.apk) · [`v1.4.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk) · [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```




