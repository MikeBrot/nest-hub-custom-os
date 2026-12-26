"""Streaming subprocess runner for the OMACHI-Linux script with live debug.log capture."""

from __future__ import annotations

import os
import subprocess
import threading
from pathlib import Path
from typing import Callable

from .logger import DebugLogger

CompletionCallback = Callable[[int], None]


class OmachiScriptRunner:
    """Executes scripts/omachi_linux_setup.sh and streams stdout/stderr to debug.log & GUI."""

    VALID_ACTIONS = (
        "full",
        "check",
        "setup-venv",
        "setup-avahi",
        "install-desktop",
        "diagnostics",
    )

    def __init__(self, app_root: Path, logger: DebugLogger) -> None:
        self.app_root = app_root.resolve()
        self.script_path = self.app_root / "scripts" / "omachi_linux_setup.sh"
        self.logger = logger
        self._lock = threading.Lock()
        self._process: subprocess.Popen[str] | None = None
        self._thread: threading.Thread | None = None

    @property
    def is_running(self) -> bool:
        with self._lock:
            return self._process is not None and self._process.poll() is None

    def run_sync(self, action: str = "check", extra_args: list[str] | None = None) -> int:
        """Run the OMACHI-Linux script synchronously, logging every line to debug.log."""
        if action not in self.VALID_ACTIONS:
            raise ValueError(f"Unbekannte Skript-Aktion: {action}")
        if not self.script_path.exists():
            raise FileNotFoundError(f"OMACHI-Linux-Skript nicht gefunden: {self.script_path}")

        cmd = ["bash", str(self.script_path), action, *(extra_args or [])]
        self.logger.log(
            f"Starte OMACHI-Linux-Skript: {' '.join(cmd)}",
            level="CMD",
            source="OMACHI",
        )

        env = os.environ.copy()
        env["OMACHI_PROJECT_ROOT"] = str(self.app_root)
        env["PYTHONUNBUFFERED"] = "1"

        proc = subprocess.Popen(
            cmd,
            cwd=str(self.app_root),
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1,
            env=env,
        )
        with self._lock:
            self._process = proc

        try:
            assert proc.stdout is not None
            for raw_line in proc.stdout:
                line = raw_line.rstrip("\r\n")
                level = "ERROR" if "[ERROR]" in line or "[FAIL]" in line else "INFO"
                self.logger.log(line, level=level, source="OMACHI")
            returncode = proc.wait()
        finally:
            with self._lock:
                self._process = None

        self.logger.log(
            f"OMACHI-Linux-Skript beendet mit Rückgabewert {returncode}.",
            level="INFO" if returncode == 0 else "ERROR",
            source="OMACHI",
        )
        return returncode

    def run_async(
        self,
        action: str = "check",
        extra_args: list[str] | None = None,
        on_complete: CompletionCallback | None = None,
    ) -> None:
        """Run the OMACHI-Linux script in a background thread."""
        if self.is_running:
            raise RuntimeError("Ein OMACHI-Linux-Skript läuft bereits.")

        def _worker() -> None:
            rc = 1
            try:
                rc = self.run_sync(action=action, extra_args=extra_args)
            except Exception as exc:
                self.logger.log(
                    f"Fehler bei Skript-Ausführung: {exc}",
                    level="ERROR",
                    source="OMACHI",
                )
            finally:
                if on_complete is not None:
                    on_complete(rc)

        self._thread = threading.Thread(
            target=_worker, name=f"omachi-script-{action}", daemon=True
        )
        self._thread.start()

    def terminate(self) -> None:
        """Stop the currently running script process if active."""
        with self._lock:
            proc = self._process
        if proc is not None and proc.poll() is None:
            self.logger.log("Breche laufendes OMACHI-Linux-Skript ab...", level="WARN", source="OMACHI")
            proc.terminate()
            try:
                proc.wait(timeout=3.0)
            except subprocess.TimeoutExpired:
                proc.kill()
