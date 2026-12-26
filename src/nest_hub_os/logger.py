"""Thread-safe debug.log logger and live file tailer for GUI integration."""

from __future__ import annotations

import threading
import time
from datetime import datetime
from pathlib import Path
from typing import Callable

LogSubscriber = Callable[[str], None]


class DebugLogger:
    """Writes formatted log lines to debug.log and notifies live GUI subscribers."""

    def __init__(self, log_path: Path) -> None:
        self.log_path = log_path
        self.log_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._subscribers: list[LogSubscriber] = []
        self._last_written_size: int = 0
        if not self.log_path.exists():
            self.log_path.touch()
        else:
            self._last_written_size = self.log_path.stat().st_size

    def subscribe(self, callback: LogSubscriber) -> None:
        """Register a callback invoked for every newly written log line."""
        with self._lock:
            if callback not in self._subscribers:
                self._subscribers.append(callback)

    def unsubscribe(self, callback: LogSubscriber) -> None:
        """Unregister a previously added subscriber."""
        with self._lock:
            if callback in self._subscribers:
                self._subscribers.remove(callback)

    def log(self, message: str, level: str = "INFO", source: str = "APP") -> str:
        """Append a timestamped log line to debug.log and broadcast it."""
        timestamp = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        clean_msg = message.rstrip("\r\n")
        formatted = f"[{timestamp}] [{level.upper():5s}] [{source}] {clean_msg}"
        self.write_raw_line(formatted)
        return formatted

    def write_raw_line(self, line: str) -> None:
        """Append a pre-formatted line to debug.log and notify subscribers."""
        clean_line = line.rstrip("\r\n")
        with self._lock:
            with self.log_path.open("a", encoding="utf-8") as fh:
                fh.write(clean_line + "\n")
                fh.flush()
            self._last_written_size = self.log_path.stat().st_size
            subscribers = list(self._subscribers)

        for callback in subscribers:
            try:
                callback(clean_line)
            except Exception:
                # Never let a UI subscriber error break file logging.
                pass

    def read_all(self, max_lines: int = 2000) -> list[str]:
        """Return existing lines from debug.log (bounded to last max_lines)."""
        with self._lock:
            if not self.log_path.exists():
                return []
            lines = self.log_path.read_text(encoding="utf-8", errors="replace").splitlines()
            if len(lines) > max_lines:
                return lines[-max_lines:]
            return lines

    def clear(self) -> None:
        """Truncate debug.log."""
        with self._lock:
            self.log_path.write_text("", encoding="utf-8")
            self._last_written_size = 0

    @property
    def last_written_size(self) -> int:
        with self._lock:
            return self._last_written_size


class DebugLogTailer:
    """Watches debug.log for external appends (e.g. CLI script runs) and forwards lines."""

    def __init__(
        self,
        logger: DebugLogger,
        on_external_line: LogSubscriber,
        poll_interval: float = 0.25,
    ) -> None:
        self._logger = logger
        self._on_external_line = on_external_line
        self._poll_interval = poll_interval
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._offset = logger.log_path.stat().st_size if logger.log_path.exists() else 0

    def start(self) -> None:
        """Start background polling for external log writes."""
        if self._thread and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(
            target=self._run, name="debug-log-tailer", daemon=True
        )
        self._thread.start()

    def stop(self) -> None:
        """Stop background polling."""
        self._stop_event.set()
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=2.0)

    def _run(self) -> None:
        while not self._stop_event.is_set():
            try:
                path = self._logger.log_path
                if path.exists():
                    current_size = path.stat().st_size
                    if current_size < self._offset:
                        # File was truncated/cleared externally.
                        self._offset = 0
                    internal_size = self._logger.last_written_size
                    if current_size > self._offset:
                        if self._offset < internal_size <= current_size:
                            # Skip bytes already emitted directly via DebugLogger subscribers.
                            self._offset = internal_size
                        if current_size > self._offset:
                            with path.open("r", encoding="utf-8", errors="replace") as fh:
                                fh.seek(self._offset)
                                chunk = fh.read()
                                self._offset = fh.tell()
                            for line in chunk.splitlines():
                                self._on_external_line(line)
            except OSError:
                pass
            self._stop_event.wait(self._poll_interval)
