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

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, `v1.2.0`, Android 8.0+ / API 26–35) mit **Software-Modus (DashHub / Cast V2)**, **Live-Editor**, **Skript-Engine** und **responsivem Hoch-/Querformat-Layout**:

- **Responsives Hoch-/Querformat-System (`ResponsiveLayoutPolicy` + `layout-land/` + `dimens`):**
  - 4 explizite Breakpoints (`COMPACT_PORTRAIT`, `MEDIUM_PORTRAIT`, `COMPACT_LANDSCAPE`, `NEST_HUB_LANDSCAPE` ab `840dp` für 1024×600)
  - Natives **Hochformat-Layout** (gestapelt) & **Querformat-Split-Pane-Layout** (Steuerung links, Live-`debug.log`-Konsole rechts) mit rotationssicherem Runtime-State (`NestHubAppState` — Cast-Verbindung und DashHub-Server bleiben beim Drehen aktiv!)
  - Getrennte Spaltenzahlen für Hochformat (`1–3`) und Querformat (`2–4`), Ausrichtungs-Modus (`auto`/`portrait`/`landscape`), UI-Dichte (`auto`/`compact`/`comfortable`) sowie Persistenz von aktivem Tab & Ausrichtung in `dashboard_layout.json`
  - CSS-Media-Queries & automatisches `colSpan`-Clamping direkt im DashHub-Webserver für Google Nest Hub (2. Gen.)
- **mDNS/NSD-Gerätesuche** (`_googlecast._tcp.` via `NsdManager` + `MulticastLock`) & direkte IP/Port-Verbindung
- **Natives Google Cast V2 TLS-Protokoll** (`CastV2Proto` + `NestHubCastClient`) inkl. DashCast (`84912283`), Keep-Alive, Lautstärke/Mute und App-Stopp
- **Lokaler Live-Dashboard-Editor** (`DashboardLayoutStore` → `dashboard_layout.json`): Kacheln (`clock`, `host_info`, `network`, `memory`, `battery`, `status`, `note`, `iframe`, `action_button`) im laufenden Betrieb hinzufügen, per ▲/▼ verschieben, konfigurieren und dauerhaft speichern — automatisches Live-Reload über `/api/layout`
- **Skript- & Makro-Manager** (`ScriptManager` → `scripts.json`): Benutzerdefinierte Makros (`LOG`, `SLEEP`, `DASHHUB_START`, `CONNECT`, `CAST $DASHHUB_URL`, `VOLUME`, `MUTE`, `STOP_APP`, `ADD_NOTE`, `HTTP_GET`, `HTTP_POST`) und lokale Shell-Skripte (`/system/bin/sh`) direkt per Button, Event (`on_app_start`, `on_connect`, `on_server_start`) oder Nest-Hub-Kachel (`POST /api/scripts/{id}/run`) ausführen — ohne Neukompilierung
- **GitHub-Selbst-Update** (`main`-Branch-Prüfung & direkter Release-APK-Download/Install via `FileProvider`) & **Live-`debug.log`**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.2.0`, Responsive Hoch-/Querformat + Editor + Skripte):** [`releases/nest-hub-custom-os-v1.2.0.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk)
- **Ältere Versionen:** [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```



