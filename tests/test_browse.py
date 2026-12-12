"""The channel grid: links, tabs and background listing, without reaching YouTube."""
import os
import tempfile
import time

os.environ.setdefault("TRANSCRIPTRICK_DATA", tempfile.mkdtemp())

from fastapi.testclient import TestClient  # noqa: E402

from app import browse, main  # noqa: E402


def test_channel_links_and_tabs():
    assert browse.channel_parts("https://www.youtube.com/@saintdemiana/videos") == ("@saintdemiana", "videos")
    assert browse.channel_parts("https://youtube.com/@x") == ("@x", "videos")
    assert browse.channel_parts("https://www.youtube.com/channel/UC123/shorts") == ("channel/UC123", "shorts")
    assert browse.channel_parts("https://www.youtube.com/watch?v=abc") is None
    assert browse.channel_parts("https://vimeo.com/@x") is None
    assert browse.tab_url("https://www.youtube.com/@x/featured", "streams") == ("https://www.youtube.com/@x/streams", "streams")
    assert browse.tab_url("https://www.youtube.com/@x", None) == ("https://www.youtube.com/@x/videos", "videos")


def test_walk_streams_entries_and_skips_private():
    session = {"items": [], "stop": False}

    def entries():
        yield {"id": "aaaaaaaaaaa", "title": "One", "duration": 61, "view_count": 3200}
        yield {"id": "bbbbbbbbbbb", "title": "[Private video]"}
        yield {"_type": "playlist", "entries": [{"id": "ccccccccccc", "title": "Nested"}]}
        yield None

    browse._walk(entries(), session, "youtube", "Chan")
    titles = [i["title"] for i in session["items"]]
    assert titles == ["One", "Nested"]
    first = session["items"][0]
    assert first["url"] == "https://www.youtube.com/watch?v=aaaaaaaaaaa"
    assert first["thumbnail"] == "https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg"
    assert first["views"] == 3200 and first["author"] == "Chan"


def test_browse_api_reports_errors_and_pages(monkeypatch):
    def fake_run(session, settings):
        session["title"] = "Fake channel"
        for n in range(5):
            session["items"].append({"url": f"https://www.youtube.com/watch?v={n:011d}", "title": f"V{n}", "source": "youtube"})
        session["done"] = True

    monkeypatch.setattr(browse, "_run", fake_run)
    # No "with": the app's background workers stay off, so other test files keep the queue to themselves.
    c = TestClient(main.app, base_url="http://127.0.0.1")
    if True:
        res = c.post("/api/browse", json={"url": "https://www.youtube.com/@fake"}).json()
        assert res["is_channel"] and res["tab"] == "videos"
        for _ in range(50):
            page = c.get(f"/api/browse/{res['id']}?offset=2").json()
            if page["done"]:
                break
            time.sleep(0.05)
        assert page["title"] == "Fake channel" and page["total"] == 5 and len(page["items"]) == 3
        assert c.get("/api/browse/nope").status_code == 404
        assert c.post("/api/browse", json={"url": "hello"}).status_code == 400
