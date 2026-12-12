"""Keep Transcriptrick itself current: check GitHub for a newer release, fetch its installer, and install it."""
from __future__ import annotations

import os
import re
import subprocess
import sys
import threading
import time

from . import __version__
from .config import DATA, FROZEN, load_settings

REPO = "rickbesada-netizen/-transcriptrick"
LATEST_API = f"https://api.github.com/repos/{REPO}/releases/latest"
RELEASES_PAGE = f"https://github.com/{REPO}/releases/latest"
ASSET = "Transcriptrick-Setup.exe"
FOLDER = DATA / "updates"
EVERY = 6 * 3600

_lock = threading.Lock()
state: dict = {"current": __version__, "latest": None, "available": False, "phase": "idle", "progress": 0.0,
               "notes": "", "error": None, "checked": None, "file": None, "page": RELEASES_PAGE,
               "can_install": sys.platform == "win32" and FROZEN}


def version_key(v: str) -> tuple:
    return tuple(int(x) for x in re.findall(r"\d+", v or "0")[:4])


def _set(**fields) -> None:
    with _lock:
        state.update(fields)


def snapshot() -> dict:
    with _lock:
        return dict(state)


def check(download: bool | None = None) -> dict:
    """Ask GitHub for the newest release. Fetch its installer too when automatic updates are on."""
    import httpx

    if state["phase"] in ("checking", "downloading", "installing"):
        return snapshot()
    _set(phase="checking", error=None)
    try:
        res = httpx.get(LATEST_API, timeout=20, follow_redirects=True,
                        headers={"Accept": "application/vnd.github+json", "User-Agent": "Transcriptrick"})
        res.raise_for_status()
        data = res.json()
        latest = str(data.get("tag_name") or "").lstrip("vV")
        asset = next((a for a in data.get("assets") or [] if a.get("name") == ASSET), None)
        newer = bool(latest) and version_key(latest) > version_key(__version__)
        ready = FOLDER / f"Transcriptrick-Setup-{latest}.exe"
        _set(latest=latest or None, available=newer, notes=(data.get("body") or "")[:1500], checked=time.time(),
             phase="ready" if newer and ready.exists() else "idle", file=str(ready) if ready.exists() else None)
        if download is None:
            download = bool(load_settings().get("auto_update", True))
        if newer and asset and download and not ready.exists() and state["can_install"]:
            fetch(asset["browser_download_url"], latest)
    except Exception as exc:
        _set(phase="idle", error=f"Couldn't check for updates: {exc}"[:200], checked=time.time())
    return snapshot()


def fetch(url: str, version: str) -> None:
    import httpx

    FOLDER.mkdir(parents=True, exist_ok=True)
    target = FOLDER / f"Transcriptrick-Setup-{version}.exe"
    tmp = target.with_suffix(".part")
    _set(phase="downloading", progress=0.0)
    try:
        with httpx.stream("GET", url, timeout=120, follow_redirects=True,
                          headers={"User-Agent": "Transcriptrick"}) as res:
            res.raise_for_status()
            total = int(res.headers.get("content-length") or 0)
            got = 0
            with open(tmp, "wb") as fh:
                for chunk in res.iter_bytes(1 << 16):
                    fh.write(chunk)
                    got += len(chunk)
                    if total:
                        _set(progress=round(got / total, 3))
        if total and got < total:
            raise RuntimeError("the download was cut short")
        tmp.replace(target)
        for old in FOLDER.glob("Transcriptrick-Setup-*.exe"):
            if old != target:
                old.unlink(missing_ok=True)
        _set(phase="ready", progress=1.0, file=str(target))
    except Exception as exc:
        tmp.unlink(missing_ok=True)
        _set(phase="idle", error=f"Couldn't download the update: {exc}"[:200])


def install() -> dict:
    """Run the downloaded installer quietly. It closes this app, updates it and opens the new version."""
    snap = snapshot()
    if not snap["can_install"]:
        raise RuntimeError("Updates install from the Windows app only.")
    if snap["phase"] != "ready" or not snap["file"] or not os.path.exists(snap["file"]):
        raise RuntimeError("The update hasn't finished downloading yet.")
    _set(phase="installing")
    flags = 0x00000008 | 0x00000200   # detached, new process group: the installer outlives this app
    subprocess.Popen([snap["file"], "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/relaunch=1"],
                     creationflags=flags, close_fds=True)
    # Leave a moment for the page to hear back, then make way for the installer.
    threading.Timer(2.5, lambda: os._exit(0)).start()
    return snapshot()


def _loop() -> None:
    time.sleep(8)
    while True:
        check()
        time.sleep(EVERY)


def start() -> None:
    if FROZEN:
        threading.Thread(target=_loop, daemon=True, name="app-updater").start()
