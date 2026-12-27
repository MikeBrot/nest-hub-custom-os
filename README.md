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

## Android-App (APK — `v1.9.1`)

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, **`v1.9.1`**, Android 8.0+ / API 26–35) — überarbeitet auf vollständig reale, geprüfte Laufzeitfunktionen ohne Platzhalter:

- **In-App-Updater mit Release-Body- & `raw/main/releases/`-Fallback (`v1.9.1`):**
  - `GitHubUpdater` erkennt `.apk`- und `.apk.sha256`-Links automatisch auch direkt aus dem GitHub-Release-Text oder dem `raw/main/releases/`-Ordner, wenn ein Release keine separaten Upload-Assets enthält — inkl. SemVer-Vergleich, HTTP-Statusprüfung, SHA-256-Verifikation und `canRequestPackageInstalls()`-Prüfung
- **Verifizierter Snapshot-Restore & echter SAF-Export (`v1.9.0`):**
  - `NestHubBackupManager.restoreFromZipSnapshot` prüft vor dem Schreiben Dateigröße, JSON-Syntax und SHA-256-Prüfsummen aus `manifest.json` (inkl. `media_state.json`) und lädt anschließend über `reloadAllManagersAfterRestore()` **alle** Manager (Layout, Presets, Skripte, Zeitpläne, Smart-Home, KI, Dual-Launcher, Media) live neu
  - Backups werden bei gewähltem Android-SAF-Ordner über `DocumentsContract.createDocument` direkt in den ausgewählten Zielordner exportiert
- **Echter Android Foreground-Service & Cast-V2-Mediensteuerung (`v1.9.0`):**
  - `DualLauncherService` läuft als echter Foreground-Service (`dataSync`) mit Status-Benachrichtigung & Direkt-Umschalt-Aktionen, damit DashHub-Server, Keep-Alive und Zeitpläne auch unter Android 8–15 stabil weiterlaufen
  - `NestHubCastClient` parst `MEDIA_STATUS` (`mediaSessionId`, `playerState`, Titel), unterstützt echte Cast-Steuerung (`PLAY`/`PAUSE`/`STOP`/`SEEK` via `/api/cast/media`) und meldet Verbindungsabbrüche sauber an die UI zurück
  - `CastDiscoveryManager` serialisiert `NsdManager.resolveService`-Aufrufe über eine Queue (verhindert `FAILURE_ALREADY_ACTIVE` bei mehreren Cast-Geräten im WLAN)
- **HTTP-`Range`-Streaming, Live-App-Drawer, 3D-Avatar-Stile & `/health`-Sync (`v1.9.0`):**
  - `/local-media/<token>` streamt lokale Video-/Audiodateien chunked mit `206 Partial Content` & `Accept-Ranges: bytes` (kein RAM-Überlauf, volles Video-Seeking)
  - Der Nest-Hub-App-Drawer lädt real `/api/apps` inkl. Live-Filter; `showSoftwareNavBar` steuert die Navigationsleiste live; `animate3dAvatar()` rendert drei eigenständige Stile (`holo_core`, `cyber_orb`, `assistant_face`)
  - Leichtgewichtiges Revisions-Polling über `/health` statt 5 paralleler Voll-Requests, `DELETE` in CORS-Preflight erlaubt
- **Smart-Home Härtung (`v1.9.0`):**
  - Tuya-UDP-Discovery liest mehrere Geräte über Ports `6666`/`6667`, merkt sich erkannte Tuya-DP-Codes (`switch`/`switch_1`/`switch_led`), markiert nicht erreichbare Geräte real als `online = false` und unterstützt Home-Assistant-Bearer-Tokens bei `http_iot`
- **Vollständig enthaltene Features aus `v1.0`–`v1.8`:**
  - App-Drawer `📌 Pin` auf den Launcher (`app_shortcut`), automatische Zeitpläne (`ScheduleManager`), Dual-Launcher (`Nest Hub Original` ↔ `Custom OS`), Preset-Editor, Multi-Page-Launcher, Vollbild-Landscape-Vorschau, Web-/Mini-Player, lokale KI (Ollama / OpenAI), Skript-/Makro-Engine & Offline-Handbuch

### APK direkt herunterladen

- **Signierte Android-APK (`v1.9.1` — In-App-Updater-Fallback, Foreground-Service, Range-Streaming, Verifizierter Restore, Cast-Media & Smart-Home):** [`releases/nest-hub-custom-os-v1.9.1.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk)
- **Ältere Versionen:** [`v1.9.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.0.apk) · [`v1.8.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.8.0.apk) · [`v1.7.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.7.0.apk) · [`v1.6.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.6.0.apk) · [`v1.4.5`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.5.apk) · [`v1.4.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk) · [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```




