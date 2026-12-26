"""Comprehensive unit and integration tests for Nest Hub Custom OS."""

from __future__ import annotations

import json
import subprocess
import sys
import time
import urllib.request
from pathlib import Path
from unittest.mock import MagicMock, patch

import pytest

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

from nest_hub_os.cast_manager import CastDeviceInfo, NestHubCastManager
from nest_hub_os.config import AppConfig
from nest_hub_os.dashhub_server import DashHubServer, collect_host_stats
from nest_hub_os.logger import DebugLogger, DebugLogTailer
from nest_hub_os.script_runner import OmachiScriptRunner
from nest_hub_os.updater import GitHubSelfUpdater


def test_config_save_and_load(tmp_path: Path) -> None:
    cfg_path = tmp_path / "settings.json"
    cfg = AppConfig(dashhub_port=9090, dashhub_title="Wohnzimmer Hub", last_device_host="192.168.1.42")
    cfg.save(cfg_path)

    loaded = AppConfig.load(cfg_path)
    assert loaded.dashhub_port == 9090
    assert loaded.dashhub_title == "Wohnzimmer Hub"
    assert loaded.last_device_host == "192.168.1.42"
    assert loaded.mode == "software_dashhub"


def test_debug_logger_and_external_tailer(tmp_path: Path) -> None:
    log_path = tmp_path / "debug.log"
    logger = DebugLogger(log_path)
    direct_lines: list[str] = []
    external_lines: list[str] = []

    logger.subscribe(direct_lines.append)
    tailer = DebugLogTailer(logger, external_lines.append, poll_interval=0.05)
    tailer.start()
    try:
        logger.log("Interne Nachricht", level="INFO", source="TEST")
        assert len(direct_lines) == 1
        assert "Interne Nachricht" in direct_lines[0]

        # Simulate external bash script appending directly to debug.log
        with log_path.open("a", encoding="utf-8") as fh:
            fh.write("[OMACHI] [OK] Externer Skript-Output\n")
            fh.flush()

        deadline = time.time() + 2.0
        while not external_lines and time.time() < deadline:
            time.sleep(0.05)

        assert any("Externer Skript-Output" in line for line in external_lines)
        all_lines = logger.read_all()
        assert len(all_lines) == 2
    finally:
        tailer.stop()


def test_dashhub_server_live_http_endpoints(tmp_path: Path) -> None:
    logger = DebugLogger(tmp_path / "debug.log")
    server = DashHubServer(logger=logger, host="127.0.0.1", port=0)
    server.configure(title="Nest Hub Test Dashboard", refresh_seconds=15)
    server.start(port=0)
    try:
        base = f"http://127.0.0.1:{server.port}"
        with urllib.request.urlopen(f"{base}/", timeout=5) as resp:
            assert resp.status == 200
            body = resp.read().decode("utf-8")
            assert "Nest Hub Test Dashboard" in body
            assert "LIVE DASHHUB" in body

        with urllib.request.urlopen(f"{base}/api/stats", timeout=5) as resp:
            assert resp.status == 200
            data = json.loads(resp.read().decode("utf-8"))
            assert "hostname" in data
            assert "time" in data

        with urllib.request.urlopen(f"{base}/health", timeout=5) as resp:
            assert resp.status == 200
            health = json.loads(resp.read().decode("utf-8"))
            assert health["status"] == "ok"
    finally:
        server.stop()

    stats = collect_host_stats()
    assert stats["hostname"]


def test_cast_manager_real_pychromecast_interface(tmp_path: Path) -> None:
    logger = DebugLogger(tmp_path / "debug.log")
    mgr = NestHubCastManager(logger=logger)

    dev = CastDeviceInfo(
        friendly_name="Küche Nest Hub",
        model_name="Google Nest Hub",
        host="192.168.178.50",
        port=8009,
        device_uuid="12345678-1234-5678-1234-567812345678",
        manufacturer="Google Inc.",
        cast_type="cast",
    )
    assert dev.is_nest_hub is True

    fake_cast = MagicMock()
    fake_cast.cast_info.friendly_name = dev.friendly_name
    fake_cast.cast_info.model_name = dev.model_name
    fake_cast.cast_info.host = dev.host
    fake_cast.cast_info.port = dev.port
    fake_cast.status.display_name = "DashCast"
    fake_cast.status.app_id = "84912283"
    fake_cast.status.status_text = "Ready"
    fake_cast.status.volume_level = 0.4
    fake_cast.status.volume_muted = False

    with (
        patch("nest_hub_os.cast_manager.pychromecast.get_chromecast_from_host", return_value=fake_cast),
        patch("nest_hub_os.cast_manager.DashCastController") as mock_dc_cls,
    ):
        mock_dc = mock_dc_cls.return_value
        status = mgr.connect_by_host(dev.host, dev.port, device_uuid=dev.device_uuid)
        assert status["connected"] is True
        assert status["friendly_name"] == "Küche Nest Hub"
        fake_cast.register_handler.assert_called_once_with(mock_dc)

        mgr.cast_dashboard_url("http://192.168.178.10:8765/", force=True)
        mock_dc.load_url.assert_called_once_with(
            "http://192.168.178.10:8765/", force=True, reload_seconds=0.0
        )

        mgr.set_volume(0.6)
        fake_cast.set_volume.assert_called_once_with(0.6)

        mgr.set_muted(True)
        fake_cast.set_volume_muted.assert_called_once_with(True)

        mgr.quit_app()
        fake_cast.quit_app.assert_called_once()
        mgr.disconnect()
        assert mgr.is_connected is False


def test_omachi_script_runner_real_execution(tmp_path: Path) -> None:
    log_path = tmp_path / "debug.log"
    logger = DebugLogger(log_path)
    runner = OmachiScriptRunner(app_root=ROOT, logger=logger)

    rc_check = runner.run_sync(action="check")
    assert rc_check == 0

    rc_diag = runner.run_sync(action="diagnostics")
    assert rc_diag == 0

    log_content = log_path.read_text(encoding="utf-8")
    assert "[OMACHI]" in log_content
    assert "Systemprüfung erfolgreich abgeschlossen" in log_content
    assert "Diagnose abgeschlossen" in log_content


def test_github_self_updater_real_git_fast_forward(tmp_path: Path) -> None:
    remote_bare = tmp_path / "remote.git"
    work_a = tmp_path / "work_a"
    work_b = tmp_path / "work_b"

    subprocess.run(["git", "init", "--bare", "-b", "main", str(remote_bare)], check=True, capture_output=True)
    subprocess.run(["git", "clone", str(remote_bare), str(work_a)], check=True, capture_output=True)
    subprocess.run(["git", "-C", str(work_a), "checkout", "-b", "main"], check=True, capture_output=True)
    subprocess.run(["git", "-C", str(work_a), "config", "user.email", "test@example.com"], check=True)
    subprocess.run(["git", "-C", str(work_a), "config", "user.name", "Test"], check=True)

    (work_a / "version.txt").write_text("v1\n", encoding="utf-8")
    subprocess.run(["git", "-C", str(work_a), "add", "version.txt"], check=True)
    subprocess.run(["git", "-C", str(work_a), "commit", "-m", "Initial v1"], check=True, capture_output=True)
    subprocess.run(["git", "-C", str(work_a), "push", "-u", "origin", "main"], check=True, capture_output=True)

    # Clone second working copy (represents user's local app installation)
    subprocess.run(["git", "clone", str(remote_bare), str(work_b)], check=True, capture_output=True)

    # Push a newer commit from work_a to remote main
    (work_a / "version.txt").write_text("v2\n", encoding="utf-8")
    subprocess.run(["git", "-C", str(work_a), "add", "version.txt"], check=True)
    subprocess.run(["git", "-C", str(work_a), "commit", "-m", "Release v2"], check=True, capture_output=True)
    subprocess.run(["git", "-C", str(work_a), "push", "origin", "main"], check=True, capture_output=True)

    logger = DebugLogger(work_b / "debug.log")
    updater = GitHubSelfUpdater(app_root=work_b, logger=logger, branch="main")

    check = updater.check_for_updates(use_git_fetch=True)
    assert check.status == "update_available"
    assert check.commits_behind == 1
    assert check.remote_message == "Release v2"

    applied = updater.apply_update(check)
    assert applied.status == "updated"
    assert (work_b / "version.txt").read_text(encoding="utf-8").strip() == "v2"

    recheck = updater.check_for_updates(use_git_fetch=True)
    assert recheck.status == "up_to_date"
