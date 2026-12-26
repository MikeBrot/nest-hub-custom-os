"""Nest Hub Custom OS — Desktop Application (Software-Modus: DashHub / Python-Cast)."""

from __future__ import annotations

__version__ = "1.0.0"

REPO_OWNER = "MikeBrot"
REPO_NAME = "nest-hub-custom-os"
REPO_BRANCH = "main"
REPO_URL = f"https://github.com/{REPO_OWNER}/{REPO_NAME}"
REPO_CLONE_URL = f"{REPO_URL}.git"
GITHUB_API_COMMIT_URL = (
    f"https://api.github.com/repos/{REPO_OWNER}/{REPO_NAME}/commits/{REPO_BRANCH}"
)
GITHUB_ZIP_URL = f"{REPO_URL}/archive/refs/heads/{REPO_BRANCH}.zip"
