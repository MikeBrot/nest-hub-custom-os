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

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, `v1.4.5`, Android 8.0+ / API 26–35) mit **linker Navigationsleiste (3-Balken-Icon)**, **kontextbezogener GUI-Hilfe & Benutzerhandbuch**, **1024×600 Landscape Drag-and-Drop-Vorschau**, **WLAN-OS-Backup**, **Skript-Engine** und **responsivem Hoch-/Querformat-Layout**:

- **Linke Navigationsleiste (`☰`) & Benutzerhandbuch (`v1.4.5`, `HelpGuideCatalog`):**
  - 3-Balken-Menü-Icon oben links: öffnet im Hochformat den linken `DrawerLayout`-Navigationsbereich und klappt im Querformat die linke Navigations-Seitenleiste ein oder aus
  - **Kontextbezogene Hilfe in jeder Ansicht (`? Hilfe`):** Über den `? Hilfe`-Button oben rechts lässt sich in jeder einzelnen Ansicht eine Funktions- und Button-Erklärung direkt innerhalb der GUI ein- oder ausblenden (Zustand wird gespeichert)
  - **Integriertes Benutzerhandbuch:** Eigene Handbuch-Ansicht mit Live-Suchfilter und Direkt-Sprung zu jeder Ansicht
- **Visueller Landscape-Editor & Drag-and-Drop-Preview (`v1.4.0`, Tab „Preview“ + `/editor`):**
  - Simuliert das Google Nest Hub (2. Gen.) 1024×600-Display nativ im Querformat-Rahmen, mit Touch/Maus Drag & Drop, Größenanpassung (`colSpan 1–4`, `rowSpan 1–2`) und sofortiger Live-Synchronisation (1,5s-Polling + direkter Cast-Push)
- **WLAN-Betriebssystem-Backup (`v1.4.0`, `NestHubBackupManager` + „Backup“):**
  - **WLAN OS-Snapshot (Stock Nest Hub Port 8008/8009 → `.zip`)** & **Custom-OS Image-Stream (LAN-URL → `.img`/`.tar.gz`)** mit Fortschrittsbalken, MB/s-Anzeige und SHA-256-Prüfsumme
- **Responsives Hoch-/Querformat-System (`ResponsiveLayoutPolicy` + `layout-land/` + `dimens`)**, **mDNS/NSD-Gerätesuche**, **Natives Google Cast V2 TLS / DashCast (`84912283`)**, **Skript-/Makro-Engine (`scripts.json`)**, **GitHub-Selbst-Update** & **Live-`debug.log`**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.4.5`, Linke Navigation + GUI-Hilfe + Benutzerhandbuch):** [`releases/nest-hub-custom-os-v1.4.5.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.5.apk)
- **Ältere Versionen:** [`v1.4.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk) · [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```



