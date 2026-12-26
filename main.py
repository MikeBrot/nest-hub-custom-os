#!/usr/bin/env python3
"""Entry point for Nest Hub Custom OS Desktop Application."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

APP_ROOT = Path(__file__).resolve().parent
SRC_DIR = APP_ROOT / "src"
if str(SRC_DIR) not in sys.path:
    sys.path.insert(0, str(SRC_DIR))

from nest_hub_os import REPO_BRANCH, REPO_NAME, REPO_OWNER, __version__
from nest_hub_os.cast_manager import NestHubCastManager
from nest_hub_os.config import AppConfig
from nest_hub_os.dashhub_server import DashHubServer
from nest_hub_os.logger import DebugLogger
from nest_hub_os.script_runner import OmachiScriptRunner
from nest_hub_os.updater import GitHubSelfUpdater


def run_self_check() -> int:
    """Validate all real modules, pychromecast imports, DashHub server, and OMACHI script."""
    logger = DebugLogger(APP_ROOT / "debug.log")
    logger.log(f"Starte Selbstprüfung (v{__version__})...", level="INFO", source="CHECK")

    cfg = AppConfig.load(APP_ROOT / "settings.json")
    updater = GitHubSelfUpdater(
        app_root=APP_ROOT,
        logger=logger,
        repo_owner=cfg.repo_owner or REPO_OWNER,
        repo_name=cfg.repo_name or REPO_NAME,
        branch=cfg.repo_branch or REPO_BRANCH,
    )
    cast_mgr = NestHubCastManager(logger=logger)
    dash_srv = DashHubServer(logger=logger, port=0)
    url = dash_srv.start(port=0)
    dash_srv.stop()

    runner = OmachiScriptRunner(app_root=APP_ROOT, logger=logger)
    rc = runner.run_sync(action="check")
    if rc != 0:
        logger.log(f"OMACHI check fehlgeschlagen (RC={rc}).", level="ERROR", source="CHECK")
        return rc

    logger.log(
        f"Selbstprüfung erfolgreich: CastManager={type(cast_mgr).__name__}, "
        f"DashHub={url}, UpdaterSHA={updater.get_local_sha()[:8] or 'none'}.",
        level="INFO",
        source="CHECK",
    )
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Nest Hub Custom OS — Desktop-Anwendung (Software-Modus: DashHub / Python-Cast)"
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Führt eine nicht-interaktive Funktionsprüfung aller Module aus und beendet sich.",
    )
    parser.add_argument(
        "--no-update",
        action="store_true",
        help="Überspringt die automatische GitHub-Update-Prüfung beim Start.",
    )
    args = parser.parse_args(argv)

    if args.check:
        return run_self_check()

    import tkinter as tk
    from nest_hub_os.gui import NestHubDesktopApp

    root = tk.Tk()
    NestHubDesktopApp(root=root, app_root=APP_ROOT, skip_startup_update=args.no_update)
    root.mainloop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
