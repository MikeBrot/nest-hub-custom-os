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

## Android-App (APK — `v1.6.0`)

Unter `android/` befindet sich die native Android-Implementierung (`de.mikebrot.nesthubos`, **`v1.6.0`**, Android 8.0+ / API 26–35) mit **dynamischem Multi-Page-Launcher**, **vergrößerbarer Vollbild-Landscape-Vorschau (`✕`)**, **integrierten Web- & Mini-Playern**, **lokaler Interaktion & Einstellungs-Overlay (`⚙`) auf dem Nest Hub**, **Smart-Home-Integration (Tuya / eWeLink / Alexa / HTTP-IoT)** und **Lokaler KI & interaktivem 3D-Avatar-Fenster** (inkl. aller Funktionen aus `v1.0.0`–`v1.4.5`):

- **Dynamischer Launcher, Formen, Rahmen & Swipe-Gesten (`v1.6.0`, `DashboardLayoutStore`, `DashHubHttpServer`):**
  - Freies Layout mit verschiedenen Kachelformen (`rounded`, `rect`, `pill`, `circle_icon`), anpassbaren Rahmen/Glas-Effekten (`solid`, `glow`, `glass`, `dashed`, `none`), Transparenz (`opacity`) und dynamischen Icons + animierten Statusanzeigen
  - **Swipe-Gesten** auf dem Nest Hub: Seitlich zwischen Dashboard-Seiten wischen, nach oben für den **App-Auszug**, nach unten (oder `⚙`) für das **lokale Einstellungs-Overlay**
  - **Direkte lokale Interaktion (`✎ Bearbeiten`)** auf dem gestreamten Nest Hub Display (Kacheln verschieben, skalieren, Form/Rahmen wechseln) sowie **Mehrfachselektierung (`☑ Auswahl`)** für Stapel-Änderungen
- **Vergrößerbare Landscape-Vorschau (`⛶ Vollbild` & `✕ Schließen`):**
  - Interaktive 1024×600-Vorschau mit Modus-Umschaltung (*Drag&Drop-Editor* vs. *Live-Launcher*), Echtzeit-Synchronisation zum Nest Hub und Vollbild-Ansicht inklusive **Schließen-Button (`✕`)**
- **Integrierte Web-Player & Medien-Streams (`MediaStreamController` & Cast Media Receiver `CC1AD845`):**
  - Einbettung von **YouTube**, **YouTube Music**, **Webradio** und IP-/HLS-/MP3-/MP4-Streams direkt in Kacheln oder als verschiebbares **Mini-Player-Fenster** auf dem Dashboard sowie URL-/IP-Fernsteuerung
- **Smart-Home-Integration (`SmartHomeManager`):**
  - **Tuya** (OpenAPI v1.0 mit HMAC-SHA256 + lokaler UDP-Broadcast-Scan auf Port `6666`), **eWeLink / SONOFF** (lokaler DIY-LAN-Modus Port `8081` + CoolKit v2 Cloud-API), **Amazon Alexa** (Voice Monkey v2 / NotifyMe / Routine-Webhooks), **SSDP/UPnP-Gerätesuche** und universelle **HTTP/REST-IoT-Geräte** (Schalter, Dimmer, Thermostate, Routinen mit Echtzeit-Status-Sync)
- **Lokale KI, Universelle Buttons & 3D-Avatar-Fenster (`AiAssistantManager`):**
  - Anbindung lokaler KI-Server (**Ollama** `:11434` & **OpenAI-kompatible** Server wie LM Studio / llama.cpp / LocalAI), **Universelle Button-Konfiguration (`universal_button`)** für Skripte, IoT, Medien oder KI-Prompts sowie ein interaktives **3D-Hologramm-Avatar- & KI-Live-Fenster** mit Spracheingabe/-ausgabe
- **Vollständig integrierte Features aus `v1.0`–`v1.5`:**
  - Linke **3-Balken-Navigationsleiste (`☰`)**, ein-/ausblendbare kontextbezogene **`? Hilfe`** pro Ansicht und **durchsuchbares Offline-Benutzerhandbuch** (`HelpGuideCatalog`)
  - **Berechtigungsmanagement** (`PermissionHelper`), **WLAN-OS-Backup** (`NestHubBackupManager`: Snapshot `.zip` & Custom-OS `.img`-Stream), **Skript-/Makro-Engine** (`ScriptManager`), **Responsives Hoch-/Querformat-System** (`ResponsiveLayoutPolicy`), **Update-Center** (`GitHubUpdater`) & **Live-`debug.log`**

### APK direkt herunterladen

- **Signierte Android-APK (`v1.6.0` — Dynamischer Launcher, Web-Player, Smart-Home & Lokale KI/3D-Avatar):** [`releases/nest-hub-custom-os-v1.6.0.apk`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.6.0.apk)
- **Ältere Versionen:** [`v1.4.5`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.5.apk) · [`v1.4.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.4.0.apk) · [`v1.2.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.2.0.apk) · [`v1.1.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.1.0.apk) · [`v1.0.0`](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.0.0.apk)

### APK selbst bauen

```bash
cd android
gradle --no-daemon testDebugUnitTest assembleRelease
# Fertige signierte APK:
# android/app/build/outputs/apk/release/app-release.apk
```




