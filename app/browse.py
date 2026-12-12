"""Browse a whole channel (or playlist) as a grid, loading its videos in the background as you scroll."""
from __future__ import annotations

import re
import threading
import time
import urllib.parse as up
import uuid

from .sources import (LinkError, _entry_item, friendly_ydl_error, host_of, matches, source_of, ydl_options,
                      clean_youtube_url, YOUTUBE)

TABS = ("videos", "shorts", "streams")
MAX_ITEMS = 20000
_sessions: dict[str, dict] = {}
_lock = threading.Lock()
CHANNEL_RE = re.compile(r"^/(@[^/]+|channel/[^/]+|c/[^/]+|user/[^/]+)(?:/([^/]+))?/?$")


def channel_parts(url: str) -> tuple[str, str] | None:
    """For a YouTube channel link, its base path and which tab it points at."""
    if not matches(host_of(url), YOUTUBE):
        return None
    m = CHANNEL_RE.match(up.urlsplit(url).path)
    if not m:
        return None
    tab = (m.group(2) or "videos").lower()
    return m.group(1), (tab if tab in TABS else "videos")


def tab_url(url: str, tab: str | None) -> tuple[str, str | None]:
    parts = channel_parts(url)
    if not parts:
        return (clean_youtube_url(url) if source_of(url) == "youtube" else url), None
    base, current = parts
    tab = tab if tab in TABS else current
    return f"https://www.youtube.com/{base.lstrip('/')}/{tab}", tab


def _youtube_thumb(item: dict, entry: dict) -> str | None:
    vid = entry.get("id")
    if vid and re.fullmatch(r"[\w-]{11}", str(vid)):
        return f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg"
    return item.get("thumbnail")


def _walk(entries, session: dict, source: str, author, depth: int = 0) -> None:
    for entry in entries or []:
        if session["stop"] or len(session["items"]) >= MAX_ITEMS:
            return
        if not entry:
            continue
        if (entry.get("_type") == "playlist" or entry.get("entries")) and depth < 2:
            _walk(entry.get("entries"), session, source, author, depth + 1)
            continue
        item = _entry_item(entry, source, author)
        if not item or item["title"] in ("[Private video]", "[Deleted video]"):
            continue
        if source == "youtube":
            item["thumbnail"] = _youtube_thumb(item, entry)
        item["views"] = entry.get("view_count")
        with _lock:
            session["items"].append(item)


def _run(session: dict, settings: dict) -> None:
    import yt_dlp

    url, source = session["url"], session["source"]
    opts = ydl_options(settings, extract_flat="in_playlist", skip_download=True, noplaylist=False,
                       lazy_playlist=True)
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False, process=False)
            # A link may first point somewhere else (a channel's home page leading to its uploads).
            for _ in range(3):
                if not info or info.get("_type") not in ("url", "url_transparent") or not info.get("url"):
                    break
                info = ydl.extract_info(info["url"], download=False, process=False)
            if not info:
                raise LinkError("Nothing was found at that link.")
            author = info.get("channel") or info.get("uploader")
            title = author or info.get("title") or "Channel"
            title = re.sub(r"\s+-\s+(Videos|Shorts|Live)$", "", title)
            session["title"] = title
            if info.get("_type") in ("playlist", "multi_video") or info.get("entries") is not None:
                _walk(info.get("entries"), session, source, author)
            else:
                item = _entry_item(info, source)
                if item:
                    session["items"].append(item)
        if not session["items"] and not session["stop"]:
            session["error"] = "Nothing is listed here. The channel may have no videos in this tab."
    except LinkError as exc:
        session["error"] = str(exc)
    except Exception as exc:
        session["error"] = friendly_ydl_error(exc)
    finally:
        session["done"] = True


def start(url: str, tab: str | None, settings: dict) -> dict:
    url, tab = tab_url(url, tab)
    sid = uuid.uuid4().hex[:12]
    session = {"id": sid, "url": url, "tab": tab, "source": source_of(url) or "web", "title": None,
               "items": [], "done": False, "error": None, "stop": False, "created": time.time()}
    with _lock:
        # Keep memory in check: forget old browses.
        for old in sorted(_sessions.values(), key=lambda s: s["created"])[:-8]:
            old["stop"] = True
            _sessions.pop(old["id"], None)
        _sessions[sid] = session
    threading.Thread(target=_run, args=(session, settings), daemon=True, name=f"browse-{sid}").start()
    return {"id": sid, "url": url, "tab": tab, "source": session["source"], "is_channel": tab is not None}


def page(sid: str, offset: int = 0) -> dict | None:
    s = _sessions.get(sid)
    if not s:
        return None
    with _lock:
        items = s["items"][max(offset, 0):]
        total = len(s["items"])
    return {"id": sid, "title": s["title"], "url": s["url"], "tab": s["tab"], "source": s["source"],
            "is_channel": s["tab"] is not None, "items": items, "offset": offset, "total": total,
            "done": s["done"], "error": s["error"]}


def stop(sid: str) -> None:
    s = _sessions.get(sid)
    if s:
        s["stop"] = True
