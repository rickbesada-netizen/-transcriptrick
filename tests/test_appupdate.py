"""App updates against a stand-in GitHub, so no network is needed."""
import os
import tempfile

os.environ.setdefault("TRANSCRIPTRICK_DATA", tempfile.mkdtemp())

import httpx  # noqa: E402

from app import __version__, appupdate  # noqa: E402


class FakeResponse:
    def __init__(self, data):
        self.data = data

    def raise_for_status(self):
        pass

    def json(self):
        return self.data


def test_version_order():
    assert appupdate.version_key("1.10.0") > appupdate.version_key("1.9.3")
    assert appupdate.version_key("v1.2.0") == appupdate.version_key("1.2.0")


def test_finds_newer_release_and_downloads_it(monkeypatch):
    payload = b"MZ fake installer" * 100
    release = {"tag_name": "v99.0.0", "body": "New things",
               "assets": [{"name": "Transcriptrick-Setup.exe", "browser_download_url": "https://example.test/s.exe"}]}
    monkeypatch.setattr(httpx, "get", lambda *a, **k: FakeResponse(release))

    class Stream:
        headers = {"content-length": str(len(payload))}

        def __enter__(self):
            return self

        def __exit__(self, *a):
            pass

        def raise_for_status(self):
            pass

        def iter_bytes(self, n):
            yield payload

    monkeypatch.setattr(httpx, "stream", lambda *a, **k: Stream())
    monkeypatch.setitem(appupdate.state, "can_install", True)
    s = appupdate.check(download=True)
    assert s["available"] and s["latest"] == "99.0.0" and s["phase"] == "ready"
    assert open(s["file"], "rb").read() == payload


def test_same_version_is_not_an_update(monkeypatch):
    monkeypatch.setattr(httpx, "get", lambda *a, **k: FakeResponse({"tag_name": f"v{__version__}", "assets": []}))
    appupdate.state["phase"] = "idle"
    s = appupdate.check(download=True)
    assert not s["available"] and s["error"] is None


def test_offline_is_reported_not_raised(monkeypatch):
    def boom(*a, **k):
        raise httpx.ConnectError("offline")
    monkeypatch.setattr(httpx, "get", boom)
    appupdate.state["phase"] = "idle"
    s = appupdate.check()
    assert "Couldn't check" in s["error"] and s["phase"] == "idle"
