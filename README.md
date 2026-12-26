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

## Android-App (APK)

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, `v1.4.0`, Android 8.0+ / API 26–35) mit **Software-Modus (DashHub / Cast V2)**, **Visueller 1024×600 Landscape-Vorschau (Drag & Drop)**, **WLAN-OS-Backup**, **Skript-Engine** und **responsivem Hoch-/Querformat-Layout**:

- **Visueller Landscape-Editor & Drag-and-Drop-Preview (`v1.4.0`, Tab „Preview“ + `/editor`):**
  - Simuliert das Google Nest Hub (2. Gen.) 1024×600-Display nativ im Querformat-Rahmen
  - Kacheln frei per Touch/Maus Drag & Drop anordnen, per Eck-Griff `◢` oder `-W/+W/-H/+H` (`colSpan 1–4`, `rowSpan 1–2`) skalieren und schnell neue Kacheln hinzufügen
  - Sofortige Live-Synchronisation (`POST /api/layout`, 1,5s Live-Polling auf `/`) und direkter Cast-Push auf den per WLAN verbundenen Nest Hub
- **WLAN-Betriebssystem-Backup (`v1.4.0`, `NestHubBackupManager` + Tab „Backup“):**
  - **WLAN OS-Snapshot (Stock Nest Hub Port 8008/8009 → `.zip`):** Liest reale lokale Cast/Eureka-Systemendpunkte (`eureka_info`, `ssdp/device-desc.xml`, Zeitzonen, Alarme, Cast-V2-Status) sowie lokale Custom-OS-Konfigurationen (`dashboard_layout.json`, `scripts.json`, `debug.log`) aus und erstellt ein `.zip`-Archiv inkl. `manifest.json` & SHA-256-Prüfsummen
  - **Custom-OS Image-Stream (LAN HTTP/HTTPS URL → `.img`/`.tar.gz`):** Streamt vollständige OS-Images von einem benutzerdefinierten LAN-Endpunkt mit Live-Fortschrittsbalken, MB/s-Anzeige, SHA-256-Hash und Abbruchfunktion
- **Responsives Hoch-/Querformat-System (`ResponsiveLayoutPolicy` + `layout-land/` + `dimens`):**
  - 4 Breakpoints (`COMPACT_PORTRAIT`, `MEDIUM_PORTRAIT`, `COMPACT_LANDSCAPE`, `NEST_HUB_LANDSCAPE`), Portrait- & Landscape-Split-Pane-UI und rotationssicherer Runtime-State (`NestHubAppState`)
- **mDNS/NSD-Gerätesuche**, **Natives Google Cast V2 TLS / DashCast (`84912283`)**, **Skript-/Makro-Engine (`scripts.json`)**, **GitHub-Selbst-Update** & **Live-`debug.log`**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.4.0`, Landscape Drag&Drop Preview + WLAN-OS-Backup):** [`releases/nest-hub-custom-os-v1.4.0.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk)
- **Ältere Versionen:** [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```



