#!/usr/bin/env bash
# ==============================================================================
# OMACHI / Omarchy Linux Setup & Diagnostics Script for Nest Hub Custom OS
# Supports Software-Modus (DashHub / Python-Cast) with sequential RC validation.
# ==============================================================================

set -u
set -o pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="${OMACHI_PROJECT_ROOT:-$(cd "${SCRIPT_DIR}/.." && pwd)}"
VENV_DIR="${PROJECT_ROOT}/.venv"
ACTION="${1:-check}"
shift || true

LOG_FILE=""
APPLY_SYSTEM=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --log)
      LOG_FILE="${2:-${PROJECT_ROOT}/debug.log}"
      shift 2
      ;;
    --apply-system)
      APPLY_SYSTEM=1
      shift
      ;;
    *)
      shift
      ;;
  esac
done

# When invoked standalone with --log <file>, tee all output to debug.log as well.
if [[ -n "${LOG_FILE}" ]]; then
  mkdir -p "$(dirname "${LOG_FILE}")"
  exec > >(tee -a "${LOG_FILE}") 2>&1
fi

log_step() {
  printf "[OMACHI] [STEP] %s\n" "$1"
}

log_ok() {
  printf "[OMACHI] [OK]   %s\n" "$1"
}

log_warn() {
  printf "[OMACHI] [WARN] %s\n" "$1"
}

log_err() {
  printf "[OMACHI] [FAIL] %s\n" "$1"
}

detect_os() {
  log_step "Erkenne Linux-Distribution..."
  if [[ -f /etc/os-release ]]; then
    # shellcheck disable=SC1091
    source /etc/os-release
    log_ok "System: ${PRETTY_NAME:-Unknown Linux} (ID=${ID:-unknown})"
    if [[ "${ID:-}" == "arch" || "${PRETTY_NAME:-}" == *Omarchy* || -d "${HOME}/.local/share/omarchy" ]]; then
      log_ok "OMACHI / Omarchy / Arch-Basis erkannt."
    else
      log_ok "Standard-Linux erkannt (kompatibler Software-Modus aktiv)."
    fi
  else
    log_warn "/etc/os-release nicht gefunden — generisches POSIX-System."
  fi
  return 0
}

step_check() {
  log_step "=== Schritt 1: System- und Abhängigkeitsprüfung ==="
  detect_os || return 1

  local missing=0
  for bin in python3 git bash; do
    if command -v "${bin}" >/dev/null 2>&1; then
      log_ok "Tool gefunden: ${bin} ($(command -v "${bin}"))"
    else
      log_err "Pflicht-Tool fehlt: ${bin}"
      missing=1
    fi
  done

  if python3 -c "import tkinter" >/dev/null 2>&1; then
    log_ok "Python Tkinter (GUI) verfügbar."
  else
    log_warn "Python Tkinter fehlt. Auf Arch/Omarchy: sudo pacman -S tk | Debian/Ubuntu: sudo apt install python3-tk"
  fi

  local py_bin="python3"
  if [[ -x "${VENV_DIR}/bin/python" ]]; then
    py_bin="${VENV_DIR}/bin/python"
  fi

  if "${py_bin}" -c "import pychromecast; from pychromecast.controllers.dashcast import DashCastController" >/dev/null 2>&1; then
    log_ok "pychromecast + DashCastController einsatzbereit (${py_bin})."
  else
    log_warn "pychromecast noch nicht installiert — führe 'setup-venv' aus."
  fi

  if [[ ${missing} -ne 0 ]]; then
    return 1
  fi
  log_ok "Systemprüfung erfolgreich abgeschlossen (RC=0)."
  return 0
}

step_setup_venv() {
  log_step "=== Schritt 2: Python-Umgebung & Cast-Module einrichten ==="
  if [[ ! -d "${VENV_DIR}" ]]; then
    log_step "Erstelle virtuelle Umgebung in ${VENV_DIR}..."
    python3 -m venv "${VENV_DIR}" || {
      log_err "python3 -m venv fehlgeschlagen."
      return 1
    }
  else
    log_ok "Virtuelle Umgebung existiert bereits: ${VENV_DIR}"
  fi

  log_step "Installiere Anforderungen aus ${PROJECT_ROOT}/requirements.txt..."
  "${VENV_DIR}/bin/python" -m pip install --upgrade pip --quiet || log_warn "pip-Upgrade übersprungen."
  "${VENV_DIR}/bin/python" -m pip install -r "${PROJECT_ROOT}/requirements.txt" || {
    log_err "Installation von requirements.txt fehlgeschlagen."
    return 1
  }

  log_step "Validiere pychromecast & DashCastController Import..."
  "${VENV_DIR}/bin/python" -c "import pychromecast; from pychromecast.controllers.dashcast import DashCastController; print('DashCastController OK:', DashCastController.__name__)" || {
    log_err "Import-Validierung fehlgeschlagen."
    return 1
  }

  log_ok "Python-Umgebung validiert (RC=0)."
  return 0
}

step_setup_avahi() {
  log_step "=== Schritt 3: mDNS / Avahi-Daemon Prüfung (für Nest Hub Erkennung) ==="
  if command -v systemctl >/dev/null 2>&1; then
    if systemctl is-active --quiet avahi-daemon 2>/dev/null; then
      log_ok "avahi-daemon ist aktiv (mDNS-Erkennung bereit)."
    else
      log_warn "avahi-daemon ist nicht aktiv."
      if [[ ${APPLY_SYSTEM} -eq 1 ]] && command -v sudo >/dev/null 2>&1; then
        log_step "Aktiviere avahi-daemon via systemctl..."
        sudo systemctl enable --now avahi-daemon || {
          log_err "Konnte avahi-daemon nicht aktivieren."
          return 1
        }
        log_ok "avahi-daemon erfolgreich aktiviert."
      else
        log_warn "Hinweis für Arch/Omarchy: sudo pacman -S avahi nss-mdns && sudo systemctl enable --now avahi-daemon"
      fi
    fi
  else
    log_warn "systemctl nicht verfügbar (z. B. Container/VM) — Python Zeroconf nutzt direktes UDP-Multicast (Port 5353)."
  fi
  return 0
}

step_install_desktop() {
  log_step "=== Schritt 4: Desktop-Starter für Omarchy / Linux installieren ==="
  local apps_dir="${HOME}/.local/share/applications"
  local desktop_file="${apps_dir}/nest-hub-custom-os.desktop"
  mkdir -p "${apps_dir}" || return 1

  local py_exec="python3"
  if [[ -x "${VENV_DIR}/bin/python" ]]; then
    py_exec="${VENV_DIR}/bin/python"
  fi

  cat > "${desktop_file}" <<EOF
[Desktop Entry]
Type=Application
Name=Nest Hub Custom OS (DashHub)
Comment=Google Nest Hub (2. Gen.) Software-Modus (DashHub / Python-Cast)
Exec=${py_exec} ${PROJECT_ROOT}/main.py
Path=${PROJECT_ROOT}
Terminal=false
Categories=Utility;Network;
EOF

  chmod 644 "${desktop_file}" || return 1
  log_ok "Desktop-Starter erstellt: ${desktop_file}"
  return 0
}

step_diagnostics() {
  log_step "=== Schritt 5: Netzwerk- & Cast-Diagnose ==="
  local lan_ip
  lan_ip="$(python3 -c 'import socket; s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.connect(("8.8.8.8",80)); print(s.getsockname()[0]); s.close()' 2>/dev/null || echo '127.0.0.1')"
  log_ok "Erkannte LAN-IP für DashHub-Server: ${lan_ip}"

  if command -v avahi-browse >/dev/null 2>&1; then
    log_step "Suche kurz nach _googlecast._tcp Diensten via avahi-browse..."
    timeout 4 avahi-browse -rt _googlecast._tcp 2>/dev/null | head -n 20 || true
  else
    log_ok "avahi-browse nicht installiert — Desktop-App nutzt direkt pychromecast/zeroconf."
  fi

  if [[ -d "${PROJECT_ROOT}/.git" ]]; then
    local head_sha
    head_sha="$(git -C "${PROJECT_ROOT}" rev-parse --short HEAD 2>/dev/null || echo 'uncommitted')"
    log_ok "Git-Repository erkannt (HEAD=${head_sha})."
  fi

  log_ok "Diagnose abgeschlossen (RC=0)."
  return 0
}

case "${ACTION}" in
  check)
    step_check
    ;;
  setup-venv)
    step_setup_venv
    ;;
  setup-avahi)
    step_setup_avahi
    ;;
  install-desktop)
    step_install_desktop
    ;;
  diagnostics)
    step_diagnostics
    ;;
  full)
    step_check || exit $?
    step_setup_venv || exit $?
    step_setup_avahi || exit $?
    step_diagnostics || exit $?
    log_ok "Alle OMACHI-Linux-Schritte sequentiell validiert und erfolgreich abgeschlossen."
    ;;
  *)
    log_err "Unbekannte Aktion: ${ACTION}. Erlaubt: full | check | setup-venv | setup-avahi | install-desktop | diagnostics"
    exit 2
    ;;
esac
