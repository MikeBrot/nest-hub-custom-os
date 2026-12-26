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

## Android-App (APK — `v1.7.0`)

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, **`v1.7.0`**, Android 8.0+ / API 26–35) mit **modularem Dual-Launcher-System (Nest Hub Original ↔ Custom OS ohne App-Neustart)**, **Software-Home-Taste & Systemwechsler**, **App-Drawer (PackageManager)**, **Preset-Editor**, **nativem SAF File-Picker**, **Kontext-Info-Icons (`ⓘ`) mit Code-Schnipseln** sowie allen Funktionen aus `v1.0.0`–`v1.6.0`:

- **Dual-Launcher-Modus & Software-Home-Taste (`v1.7.0`, `DualLauncherManager`, `DualLauncherService`, `DualLauncherHomeAlias`):**
  - Verwaltet *Nest Hub Original* und *Nest Hub Custom OS* parallel mit nahtlosem Wechsel ohne App-Neustart (lokal + über `/api/launcher/switch` auf dem gestreamten Dashboard)
  - Android-Navigationsleiste (`◀ Zurück`, `● Home`, `■ Apps`) öffnet beim Antippen von `● Home` (oder der System-Home-Taste) den **Launcher-Auswahl-Dialog** („Nest Hub Original“ vs. „Nest Hub Custom OS“) mit einstellbarem Standard-Launcher & Timeout-Countdown
- **App-Drawer & Lokales App-Management (`LocalAppDrawerManager` + `/api/apps`):**
  - Fragt alle lokal installierten APKs über den Android `PackageManager` ab, filtert in Echtzeit (inkl. System-Apps-Schalter), zeigt sie im responsiven Raster an und startet beliebige Apps direkt aus dem Custom OS heraus
- **Preset-Editor (`LayoutPresetManager` + `/api/presets`) & Tuya/eWeLink direkt im Tile-Editor:**
  - Komplette Layout-Konfigurationen (Kachelanordnung, Größen, Formen, Farb-Schemes, Seiten) lokal speichern, benennen, umbenennen, laden und löschen
  - Direkte lokale/Cloud-Gerätesuche für **Tuya** & **eWeLink** direkt im Tile-Editor mit Ein-Tipp-Erstellung vorkonfigurierter Schalter-, Dimmer- & Thermostat-Kacheln
- **Nativer Dateiauswahldialog (SAF File-Picker) & Kontext-Info-Buttons (`ⓘ`):**
  - Verzeichnis- und Dateiauswahl (`OpenDocumentTree` / `OpenDocument`) für Backup-/OS-Snapshot-Ordner sowie lokale Medien-/Bild-Streams (`/local-media/<token>`)
  - Klickbare **`ⓘ` Info-Buttons** an komplexen Bereichen zeigen kontextbezogene Tooltips, Erklärungen und kopierbare Code-/API-Schnipsel direkt aus dem Offline-Benutzerhandbuch (`HelpGuideCatalog`)
- **Vollständig enthaltene Features aus `v1.0`–`v1.6`:**
  - Dynamischer Multi-Page-Launcher (Swipe-Gesten, `⚙` Einstellungs-Overlay, `✎` Direkt-Bearbeitung), **vergrößerbare Vollbild-Landscape-Vorschau (`✕`)**, **Web-/Mini-Player** (YouTube, YouTube Music, Webradio, Cast Media Receiver `CC1AD845`), **Smart-Home** (Tuya, eWeLink, Alexa, HTTP-IoT), **Lokale KI (Ollama / OpenAI) & 3D-Avatar-Fenster**, **Mehrfachselektierung**, **3-Balken-Navigationsleiste (`☰`)**, **`? Hilfe`**, **WLAN-OS-Backup**, **Skript-/Makro-Engine**, **Berechtigungsmanagement** & **GitHub Update-Center**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.7.0` — Dual-Launcher, App-Drawer, Presets, File-Picker, Smart-Home & KI):** [`releases/nest-hub-custom-os-v1.7.0.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.7.0.apk)
- **Ältere Versionen:** [`v1.6.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.6.0.apk) · [`v1.4.5`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.5.apk) · [`v1.4.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk) · [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```




