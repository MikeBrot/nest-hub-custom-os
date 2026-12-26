"""Real GitHub self-update routine targeting the repository's `main` branch."""

from __future__ import annotations

import io
import json
import os
import shutil
import subprocess
import sys
import urllib.error
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path

from . import REPO_BRANCH, REPO_NAME, REPO_OWNER
from .logger import DebugLogger


@dataclass
class UpdateCheckResult:
    """Structured result of a GitHub update check or update execution."""

    status: str  # "up_to_date" | "update_available" | "updated" | "dirty" | "error"
    local_sha: str
    remote_sha: str
    remote_message: str
    remote_date: str
    commits_behind: int = 0
    changed_files: list[str] | None = None
    requirements_updated: bool = False
    detail: str = ""


class GitHubSelfUpdater:
    """Checks the GitHub `main` branch on startup and applies updates automatically."""

    def __init__(
        self,
        app_root: Path,
        logger: DebugLogger,
        repo_owner: str = REPO_OWNER,
        repo_name: str = REPO_NAME,
        branch: str = REPO_BRANCH,
        timeout: float = 10.0,
    ) -> None:
        self.app_root = app_root.resolve()
        self.logger = logger
        self.repo_owner = repo_owner
        self.repo_name = repo_name
        self.branch = branch
        self.timeout = timeout
        self._sha_file = self.app_root / ".last_commit_sha"

    @property
    def api_commit_url(self) -> str:
        return (
            f"https://api.github.com/repos/{self.repo_owner}/{self.repo_name}"
            f"/commits/{self.branch}"
        )

    @property
    def zip_archive_url(self) -> str:
        return (
            f"https://github.com/{self.repo_owner}/{self.repo_name}"
            f"/archive/refs/heads/{self.branch}.zip"
        )

    def _run_git(self, args: list[str]) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["git", *args],
            cwd=str(self.app_root),
            capture_output=True,
            text=True,
            timeout=max(self.timeout, 20.0),
            check=False,
        )

    def is_git_repo(self) -> bool:
        """Return True if app_root is a valid Git working tree."""
        if not (self.app_root / ".git").exists():
            return False
        res = self._run_git(["rev-parse", "--is-inside-work-tree"])
        return res.returncode == 0 and res.stdout.strip() == "true"

    def get_local_sha(self) -> str:
        """Return local commit SHA from git HEAD or fallback `.last_commit_sha` file."""
        if self.is_git_repo():
            res = self._run_git(["rev-parse", "HEAD"])
            if res.returncode == 0:
                return res.stdout.strip()
        if self._sha_file.exists():
            return self._sha_file.read_text(encoding="utf-8").strip()
        return ""

    def fetch_remote_commit_info(self) -> tuple[str, str, str]:
        """Query GitHub REST API for the latest commit on the configured branch."""
        req = urllib.request.Request(
            self.api_commit_url,
            headers={
                "Accept": "application/vnd.github+json",
                "User-Agent": f"{self.repo_name}-self-updater",
            },
        )
        with urllib.request.urlopen(req, timeout=self.timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))

        sha = str(data.get("sha", "")).strip()
        commit_obj = data.get("commit", {}) or {}
        message = str(commit_obj.get("message", "")).splitlines()[0] if commit_obj.get("message") else ""
        committer = commit_obj.get("committer", {}) or {}
        date = str(committer.get("date", ""))
        return sha, message, date

    def check_for_updates(self, use_git_fetch: bool = True) -> UpdateCheckResult:
        """Check whether newer commits exist on GitHub `main`."""
        local_sha = self.get_local_sha()
        self.logger.log(
            f"Prüfe GitHub-Repository {self.repo_owner}/{self.repo_name} ({self.branch}) auf Updates...",
            level="INFO",
            source="UPDATER",
        )

        # Prefer git fetch when inside a git repo with an origin remote.
        if use_git_fetch and self.is_git_repo():
            fetch_res = self._run_git(["fetch", "--quiet", "origin", self.branch])
            if fetch_res.returncode == 0:
                remote_res = self._run_git(["rev-parse", f"origin/{self.branch}"])
                if remote_res.returncode == 0:
                    remote_sha = remote_res.stdout.strip()
                    msg_res = self._run_git(
                        ["log", "-1", "--format=%s%n%cI", f"origin/{self.branch}"]
                    )
                    lines = msg_res.stdout.splitlines() if msg_res.returncode == 0 else []
                    remote_msg = lines[0] if len(lines) > 0 else ""
                    remote_date = lines[1] if len(lines) > 1 else ""

                    behind = 0
                    if local_sha and local_sha != remote_sha:
                        cnt_res = self._run_git(
                            ["rev-list", "--count", f"HEAD..origin/{self.branch}"]
                        )
                        if cnt_res.returncode == 0 and cnt_res.stdout.strip().isdigit():
                            behind = int(cnt_res.stdout.strip())

                    if local_sha == remote_sha or behind == 0:
                        self.logger.log(
                            f"Anwendung ist aktuell ({local_sha[:8] or 'unbekannt'}).",
                            level="INFO",
                            source="UPDATER",
                        )
                        return UpdateCheckResult(
                            status="up_to_date",
                            local_sha=local_sha,
                            remote_sha=remote_sha,
                            remote_message=remote_msg,
                            remote_date=remote_date,
                            commits_behind=0,
                            detail="Bereits auf dem neuesten Stand (origin/main).",
                        )

                    self.logger.log(
                        f"Update verfügbar: {behind} neue Commit(s) auf {self.branch} ({remote_sha[:8]}: {remote_msg}).",
                        level="INFO",
                        source="UPDATER",
                    )
                    return UpdateCheckResult(
                        status="update_available",
                        local_sha=local_sha,
                        remote_sha=remote_sha,
                        remote_message=remote_msg,
                        remote_date=remote_date,
                        commits_behind=behind,
                        detail=f"{behind} Commit(s) verfügbar: {remote_msg}",
                    )
            else:
                self.logger.log(
                    f"git fetch fehlgeschlagen ({fetch_res.stderr.strip()}), nutze GitHub REST API.",
                    level="WARN",
                    source="UPDATER",
                )

        # Fallback or non-git install: query GitHub REST API directly.
        try:
            remote_sha, remote_msg, remote_date = self.fetch_remote_commit_info()
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError) as exc:
            msg = f"Update-Prüfung fehlgeschlagen: {exc}"
            self.logger.log(msg, level="WARN", source="UPDATER")
            return UpdateCheckResult(
                status="error",
                local_sha=local_sha,
                remote_sha="",
                remote_message="",
                remote_date="",
                detail=msg,
            )

        if not remote_sha:
            msg = "GitHub API lieferte keine gültige Commit-SHA zurück."
            self.logger.log(msg, level="WARN", source="UPDATER")
            return UpdateCheckResult(
                status="error",
                local_sha=local_sha,
                remote_sha="",
                remote_message="",
                remote_date="",
                detail=msg,
            )

        if local_sha and local_sha == remote_sha:
            self.logger.log(
                f"Anwendung ist aktuell ({local_sha[:8]}).",
                level="INFO",
                source="UPDATER",
            )
            return UpdateCheckResult(
                status="up_to_date",
                local_sha=local_sha,
                remote_sha=remote_sha,
                remote_message=remote_msg,
                remote_date=remote_date,
                detail="Bereits auf dem neuesten Stand.",
            )

        self.logger.log(
            f"Neue Version auf GitHub gefunden: {remote_sha[:8]} ({remote_msg}).",
            level="INFO",
            source="UPDATER",
        )
        return UpdateCheckResult(
            status="update_available",
            local_sha=local_sha,
            remote_sha=remote_sha,
            remote_message=remote_msg,
            remote_date=remote_date,
            commits_behind=1,
            detail=f"Neue Version verfügbar: {remote_msg}",
        )

    def apply_update(self, check_result: UpdateCheckResult | None = None) -> UpdateCheckResult:
        """Apply updates from `main` via git fast-forward pull or ZIP archive sync."""
        result = check_result or self.check_for_updates()
        if result.status != "update_available":
            return result

        if self.is_git_repo():
            return self._apply_git_update(result)
        return self._apply_zip_update(result)

    def _apply_git_update(self, check_result: UpdateCheckResult) -> UpdateCheckResult:
        status_res = self._run_git(["status", "--porcelain", "--untracked-files=no"])
        if status_res.returncode == 0 and status_res.stdout.strip():
            msg = (
                "Lokale uncommittete Änderungen erkannt — automatisches git pull "
                "übersprungen, um Datenverlust zu vermeiden."
            )
            self.logger.log(msg, level="WARN", source="UPDATER")
            return UpdateCheckResult(
                status="dirty",
                local_sha=check_result.local_sha,
                remote_sha=check_result.remote_sha,
                remote_message=check_result.remote_message,
                remote_date=check_result.remote_date,
                commits_behind=check_result.commits_behind,
                detail=msg,
            )

        old_sha = self.get_local_sha()
        pull_res = self._run_git(["pull", "--ff-only", "origin", self.branch])
        if pull_res.returncode != 0:
            msg = f"git pull --ff-only fehlgeschlagen: {pull_res.stderr.strip()}"
            self.logger.log(msg, level="ERROR", source="UPDATER")
            return UpdateCheckResult(
                status="error",
                local_sha=old_sha,
                remote_sha=check_result.remote_sha,
                remote_message=check_result.remote_message,
                remote_date=check_result.remote_date,
                detail=msg,
            )

        new_sha = self.get_local_sha()
        changed_files: list[str] = []
        if old_sha and new_sha and old_sha != new_sha:
            diff_res = self._run_git(["diff", "--name-only", old_sha, new_sha])
            if diff_res.returncode == 0:
                changed_files = [
                    line.strip() for line in diff_res.stdout.splitlines() if line.strip()
                ]

        req_updated = "requirements.txt" in changed_files
        if req_updated:
            self._install_requirements()

        self.logger.log(
            f"Update erfolgreich angewendet: {old_sha[:8]} -> {new_sha[:8]} "
            f"({len(changed_files)} Datei(en) aktualisiert).",
            level="INFO",
            source="UPDATER",
        )
        return UpdateCheckResult(
            status="updated",
            local_sha=new_sha,
            remote_sha=new_sha,
            remote_message=check_result.remote_message,
            remote_date=check_result.remote_date,
            commits_behind=0,
            changed_files=changed_files,
            requirements_updated=req_updated,
            detail=f"Aktualisiert auf {new_sha[:8]} ({check_result.remote_message}).",
        )

    def _apply_zip_update(self, check_result: UpdateCheckResult) -> UpdateCheckResult:
        """Download and extract the latest `main` branch ZIP when running outside git."""
        self.logger.log(
            f"Lade GitHub-Archiv {self.zip_archive_url} herunter...",
            level="INFO",
            source="UPDATER",
        )
        preserved = {"debug.log", "settings.json", ".venv", "venv"}
        changed_files: list[str] = []
        try:
            req = urllib.request.Request(
                self.zip_archive_url,
                headers={"User-Agent": f"{self.repo_name}-self-updater"},
            )
            with urllib.request.urlopen(req, timeout=max(self.timeout, 30.0)) as resp:
                archive_bytes = resp.read()

            with zipfile.ZipFile(io.BytesIO(archive_bytes)) as zf:
                names = zf.namelist()
                if not names:
                    raise RuntimeError("Leeres ZIP-Archiv von GitHub erhalten.")
                prefix = names[0].split("/")[0] + "/"
                for member in zf.infolist():
                    if member.is_dir():
                        continue
                    rel_path = member.filename[len(prefix):] if member.filename.startswith(prefix) else member.filename
                    if not rel_path:
                        continue
                    top_part = rel_path.split("/")[0]
                    if top_part in preserved:
                        continue
                    dest = (self.app_root / rel_path).resolve()
                    if not str(dest).startswith(str(self.app_root)):
                        continue
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    with zf.open(member, "r") as src, dest.open("wb") as dst:
                        shutil.copyfileobj(src, dst)
                    changed_files.append(rel_path)

            if check_result.remote_sha:
                self._sha_file.write_text(check_result.remote_sha + "\n", encoding="utf-8")

            req_updated = "requirements.txt" in changed_files
            if req_updated:
                self._install_requirements()

            self.logger.log(
                f"ZIP-Update erfolgreich angewendet ({len(changed_files)} Dateien).",
                level="INFO",
                source="UPDATER",
            )
            return UpdateCheckResult(
                status="updated",
                local_sha=check_result.remote_sha,
                remote_sha=check_result.remote_sha,
                remote_message=check_result.remote_message,
                remote_date=check_result.remote_date,
                changed_files=changed_files,
                requirements_updated=req_updated,
                detail=f"Archiv-Update auf {check_result.remote_sha[:8]} abgeschlossen.",
            )
        except Exception as exc:
            msg = f"Archiv-Update fehlgeschlagen: {exc}"
            self.logger.log(msg, level="ERROR", source="UPDATER")
            return UpdateCheckResult(
                status="error",
                local_sha=check_result.local_sha,
                remote_sha=check_result.remote_sha,
                remote_message=check_result.remote_message,
                remote_date=check_result.remote_date,
                detail=msg,
            )

    def _install_requirements(self) -> None:
        req_file = self.app_root / "requirements.txt"
        if not req_file.exists():
            return
        self.logger.log(
            "requirements.txt wurde geändert — aktualisiere Python-Abhängigkeiten...",
            level="INFO",
            source="UPDATER",
        )
        res = subprocess.run(
            [sys.executable, "-m", "pip", "install", "-r", str(req_file)],
            cwd=str(self.app_root),
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode == 0:
            self.logger.log("Abhängigkeiten erfolgreich aktualisiert.", level="INFO", source="UPDATER")
        else:
            self.logger.log(
                f"pip install Warnung (Exit {res.returncode}): {res.stderr.strip()}",
                level="WARN",
                source="UPDATER",
            )

    def check_and_apply_on_startup(self) -> UpdateCheckResult:
        """Convenience startup routine: check `main` and apply if updates are available."""
        check = self.check_for_updates()
        if check.status == "update_available":
            return self.apply_update(check)
        return check

    @staticmethod
    def restart_application() -> None:
        """Replace current process with a fresh launch of the updated application."""
        os.execv(sys.executable, [sys.executable, *sys.argv])
