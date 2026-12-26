"""Persistent configuration management for Nest Hub Custom OS."""

from __future__ import annotations

import json
from dataclasses import asdict, dataclass
from pathlib import Path

from . import REPO_BRANCH, REPO_NAME, REPO_OWNER


@dataclass
class AppConfig:
    """Application settings persisted as JSON."""

    mode: str = "software_dashhub"
    repo_owner: str = REPO_OWNER
    repo_name: str = REPO_NAME
    repo_branch: str = REPO_BRANCH
    auto_update_on_start: bool = True
    auto_restart_after_update: bool = False
    dashhub_port: int = 8765
    dashhub_title: str = "Nest Hub DashHub"
    dashhub_iframe_url: str = ""
    dashhub_refresh_seconds: int = 30
    last_device_host: str = ""
    last_device_port: int = 8009
    last_device_name: str = ""
    keep_alive_enabled: bool = True
    keep_alive_interval_seconds: int = 480
    log_file: str = "debug.log"

    @classmethod
    def load(cls, path: Path) -> "AppConfig":
        """Load configuration from disk, falling back to defaults if absent or invalid."""
        if not path.exists():
            return cls()
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return cls()

        valid_fields = {f for f in cls.__dataclass_fields__}
        filtered = {k: v for k, v in raw.items() if k in valid_fields}
        return cls(**filtered)

    def save(self, path: Path) -> None:
        """Persist configuration atomically to disk."""
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp_path = path.with_suffix(".json.tmp")
        tmp_path.write_text(
            json.dumps(asdict(self), indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8",
        )
        tmp_path.replace(path)
