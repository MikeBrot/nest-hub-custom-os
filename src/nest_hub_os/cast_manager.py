"""Real Software-Modus controller using pychromecast & DashCastController."""

from __future__ import annotations

import threading
import uuid
from dataclasses import dataclass
from typing import Any

import pychromecast
from pychromecast.controllers.dashcast import DashCastController
from pychromecast.discovery import stop_discovery

from .logger import DebugLogger


@dataclass
class CastDeviceInfo:
    """Metadata of a discovered Google Cast / Nest Hub device."""

    friendly_name: str
    model_name: str
    host: str
    port: int
    device_uuid: str
    manufacturer: str
    cast_type: str

    @property
    def is_nest_hub(self) -> bool:
        haystack = f"{self.model_name} {self.friendly_name}".lower()
        return "nest hub" in haystack or "home hub" in haystack or "elaine" in haystack


class NestHubCastManager:
    """Manages real pychromecast discovery, DashCast URL casting, and keep-alive."""

    def __init__(self, logger: DebugLogger) -> None:
        self.logger = logger
        self._lock = threading.Lock()
        self._cast: pychromecast.Chromecast | None = None
        self._dashcast: DashCastController | None = None
        self._keep_alive_stop = threading.Event()
        self._keep_alive_thread: threading.Thread | None = None
        self._active_url: str = ""
        self._discovered_casts: dict[str, CastDeviceInfo] = {}

    @property
    def is_connected(self) -> bool:
        with self._lock:
            return self._cast is not None

    @property
    def connected_device_label(self) -> str:
        with self._lock:
            if self._cast is None:
                return "Nicht verbunden"
            info = self._cast.cast_info
            name = info.friendly_name or info.host
            model = info.model_name or "Cast"
            return f"{name} ({model} @ {info.host}:{info.port})"

    @property
    def keep_alive_active(self) -> bool:
        return self._keep_alive_thread is not None and self._keep_alive_thread.is_alive()

    def discover_devices(
        self,
        timeout: float = 6.0,
        known_hosts: list[str] | None = None,
    ) -> list[CastDeviceInfo]:
        """Discover Google Cast / Nest Hub devices on the local network via mDNS."""
        self.logger.log(
            f"Starte mDNS-Gerätesuche (Timeout: {timeout:.1f}s)...",
            level="INFO",
            source="CAST",
        )
        chromecasts, browser = pychromecast.get_chromecasts(
            timeout=timeout,
            known_hosts=known_hosts,
        )
        devices: list[CastDeviceInfo] = []
        try:
            for cc in chromecasts:
                info = cc.cast_info
                device = CastDeviceInfo(
                    friendly_name=info.friendly_name or info.host,
                    model_name=info.model_name or "Unknown Cast Device",
                    host=info.host,
                    port=int(info.port),
                    device_uuid=str(info.uuid),
                    manufacturer=info.manufacturer or "Google Inc.",
                    cast_type=info.cast_type or "cast",
                )
                devices.append(device)
                # Release discovery socket immediately; connect_by_host opens a dedicated session.
                try:
                    cc.disconnect(timeout=1.0, blocking=False)
                except Exception:
                    pass
        finally:
            stop_discovery(browser)

        with self._lock:
            self._discovered_casts = {f"{d.host}:{d.port}": d for d in devices}

        self.logger.log(
            f"Gerätesuche abgeschlossen: {len(devices)} Cast-Gerät(e) gefunden.",
            level="INFO",
            source="CAST",
        )
        return devices

    def connect_by_host(
        self,
        host: str,
        port: int = 8009,
        device_uuid: str | None = None,
        model_name: str | None = "Google Nest Hub",
        friendly_name: str | None = None,
        timeout: float = 10.0,
    ) -> dict[str, Any]:
        """Connect directly to a Google Nest Hub (2nd Gen) via IP/hostname and port."""
        clean_host = host.strip()
        if not clean_host:
            raise ValueError("Host/IP-Adresse darf nicht leer sein.")

        self.disconnect()
        parsed_uuid = uuid.UUID(device_uuid) if device_uuid else uuid.uuid4()
        self.logger.log(
            f"Verbinde mit Google Cast Gerät {clean_host}:{port}...",
            level="INFO",
            source="CAST",
        )
        cast = pychromecast.get_chromecast_from_host(
            (clean_host, int(port), parsed_uuid, model_name, friendly_name),
            timeout=timeout,
        )
        cast.wait(timeout=timeout)
        dashcast = DashCastController()
        cast.register_handler(dashcast)

        with self._lock:
            self._cast = cast
            self._dashcast = dashcast

        status = self.get_status()
        self.logger.log(
            f"Verbunden mit {self.connected_device_label} (App: {status.get('display_name') or 'Idle'}).",
            level="INFO",
            source="CAST",
        )
        return status

    def disconnect(self) -> None:
        """Stop keep-alive and disconnect from the active Nest Hub cleanly."""
        self.stop_keep_alive()
        with self._lock:
            cast = self._cast
            self._cast = None
            self._dashcast = None
            self._active_url = ""

        if cast is not None:
            try:
                cast.disconnect(timeout=3.0)
            except Exception as exc:
                self.logger.log(f"Warnung beim Trennen: {exc}", level="WARN", source="CAST")
            self.logger.log("Verbindung zum Nest Hub getrennt.", level="INFO", source="CAST")

    def cast_dashboard_url(
        self,
        url: str,
        force: bool = True,
        reload_seconds: float = 0.0,
    ) -> None:
        """Cast a web dashboard URL (DashHub / Home Assistant) via DashCastController."""
        clean_url = url.strip()
        if not (clean_url.startswith("http://") or clean_url.startswith("https://")):
            raise ValueError("Dashboard-URL muss mit http:// oder https:// beginnen.")

        with self._lock:
            cast = self._cast
            dashcast = self._dashcast

        if cast is None or dashcast is None:
            raise RuntimeError("Kein Nest Hub verbunden. Bitte zuerst ein Gerät verbinden.")

        self.logger.log(
            f"Sende DashHub-URL via DashCast: {clean_url} (force={force}, reload={reload_seconds}s)",
            level="INFO",
            source="CAST",
        )
        dashcast.load_url(clean_url, force=force, reload_seconds=reload_seconds)
        with self._lock:
            self._active_url = clean_url
        self.logger.log("DashCast-Aufruf erfolgreich übermittelt.", level="INFO", source="CAST")

    def start_keep_alive(self, url: str, interval_seconds: int = 480) -> None:
        """Periodically re-cast DashHub URL so Nest Hub stays out of Ambient Mode."""
        self.stop_keep_alive()
        interval = max(30, int(interval_seconds))
        self._keep_alive_stop.clear()

        def _loop() -> None:
            self.logger.log(
                f"Keep-Alive gestartet (Intervall: {interval}s, URL: {url}).",
                level="INFO",
                source="CAST",
            )
            while not self._keep_alive_stop.wait(interval):
                if not self.is_connected:
                    break
                try:
                    self.cast_dashboard_url(url, force=True, reload_seconds=0)
                except Exception as exc:
                    self.logger.log(
                        f"Keep-Alive Fehler beim erneuten Casten: {exc}",
                        level="WARN",
                        source="CAST",
                    )
            self.logger.log("Keep-Alive gestoppt.", level="INFO", source="CAST")

        self._keep_alive_thread = threading.Thread(
            target=_loop, name="nesthub-keep-alive", daemon=True
        )
        self._keep_alive_thread.start()

    def stop_keep_alive(self) -> None:
        """Stop background keep-alive thread."""
        self._keep_alive_stop.set()
        if self._keep_alive_thread and self._keep_alive_thread.is_alive():
            self._keep_alive_thread.join(timeout=2.0)
        self._keep_alive_thread = None

    def play_media(self, media_url: str, content_type: str = "video/mp4") -> None:
        """Play a media stream or image directly on the connected Nest Hub."""
        with self._lock:
            cast = self._cast
        if cast is None:
            raise RuntimeError("Kein Nest Hub verbunden.")
        mc = cast.media_controller
        self.logger.log(
            f"Starte Media-Cast: {media_url} ({content_type})", level="INFO", source="CAST"
        )
        mc.play_media(media_url, content_type)
        mc.block_until_active(timeout=10.0)

    def set_volume(self, level: float) -> float:
        """Set Nest Hub output volume (0.0 .. 1.0)."""
        clamped = max(0.0, min(1.0, float(level)))
        with self._lock:
            cast = self._cast
        if cast is None:
            raise RuntimeError("Kein Nest Hub verbunden.")
        result = cast.set_volume(clamped)
        self.logger.log(f"Lautstärke gesetzt auf {int(clamped * 100)}%.", level="INFO", source="CAST")
        return float(result) if result is not None else clamped

    def set_muted(self, muted: bool) -> None:
        """Mute or unmute the connected Nest Hub."""
        with self._lock:
            cast = self._cast
        if cast is None:
            raise RuntimeError("Kein Nest Hub verbunden.")
        cast.set_volume_muted(bool(muted))
        self.logger.log(
            f"Stummschaltung {'aktiviert' if muted else 'deaktiviert'}.",
            level="INFO",
            source="CAST",
        )

    def quit_app(self) -> None:
        """Close the currently running Cast/DashCast app on the Nest Hub."""
        self.stop_keep_alive()
        with self._lock:
            cast = self._cast
        if cast is None:
            raise RuntimeError("Kein Nest Hub verbunden.")
        cast.quit_app()
        self.logger.log("Aktive Cast-Anwendung auf dem Nest Hub beendet.", level="INFO", source="CAST")

    def get_status(self) -> dict[str, Any]:
        """Return live status details of the connected Nest Hub."""
        with self._lock:
            cast = self._cast
            active_url = self._active_url

        if cast is None:
            return {"connected": False}

        info = cast.cast_info
        status = cast.status
        return {
            "connected": True,
            "friendly_name": info.friendly_name or info.host,
            "model_name": info.model_name or "Unknown",
            "host": info.host,
            "port": info.port,
            "app_id": getattr(status, "app_id", None) if status else None,
            "display_name": getattr(status, "display_name", None) if status else None,
            "status_text": getattr(status, "status_text", "") if status else "",
            "volume_level": getattr(status, "volume_level", None) if status else None,
            "volume_muted": getattr(status, "volume_muted", None) if status else None,
            "active_url": active_url,
            "keep_alive": self.keep_alive_active,
        }
