import io
import zipfile

import pytest
from PIL import Image

from .helpers import add, auth, owner, picture, register

API = "/api/v1"


@pytest.fixture
def tok(client):
    t = owner(client)
    client.cookies.clear()      # every request below says who it is
    return t


def get(client, tok, path, status=200, **params):
    r = client.get(API + path, params=params, headers=auth(tok))
    assert r.status_code == status, r.text
    return r


def test_add_browse_download(client, tok):
    data = picture(256, 256, "#e02020")
    it = add(client, tok, "red_app icon.png", data, tags="Bold, #flat", source="made it")
    assert (it["kind"], it["width"], it["tags"], it["colors"]) == ("icon", 256, ["bold", "flat"], ["red"])
    assert it["title"] == "Red app icon"
    listed = get(client, tok, "/items").json()
    assert listed["total"] == 1 and listed["items"][0]["id"] == it["id"]
    r = get(client, tok, f"/items/{it['id']}/file", download=True)
    assert r.content == data
    assert "red_app%20icon.png" in r.headers["content-disposition"]
    prev = get(client, tok, f"/items/{it['id']}/preview/s")
    assert Image.open(io.BytesIO(prev.content)).format == "WEBP"


@pytest.mark.parametrize("name,data,kind", [
    ("a.png", dict(w=512, h=512), "icon"), ("wall.jpg", dict(w=1920, h=1080, fmt="JPEG"), "wallpaper"),
    ("phone.png", dict(w=1170, h=2532), "wallpaper"), ("photo.jpg", dict(w=1500, h=1000, fmt="JPEG"), "image"),
    ("square.jpg", dict(w=1080, h=1080, fmt="JPEG"), "image"), ("gold.png", dict(w=900, h=700, hole=True), "frame"),
    ("iphone bezel.png", dict(w=600, h=900), "frame"),
])
def test_kind_is_guessed(client, tok, name, data, kind):
    assert add(client, tok, name, picture(**data))["kind"] == kind


def test_kind_can_be_chosen_and_changed(client, tok):
    it = add(client, tok, "x.png", kind="wallpaper")
    assert it["kind"] == "wallpaper"
    r = client.patch(f"{API}/items/{it['id']}", json={"kind": "frame", "title": "Gold", "tags": ["Baroque"], "favorite": True}, headers=auth(tok))
    assert (r.json()["kind"], r.json()["title"], r.json()["tags"], r.json()["favorite"]) == ("frame", "Gold", ["baroque"], True)
    assert client.patch(f"{API}/items/{it['id']}", json={"kind": "nope"}, headers=auth(tok)).status_code == 400


def test_platform_guess_and_filter(client, tok):
    add(client, tok, "AppIcon-ios.png", picture(180, 180))
    add(client, tok, "ic_launcher.png", picture(192, 192, "#00ff00"))
    assert [i["title"] for i in get(client, tok, "/items", platform="android").json()["items"]] == ["Ic launcher"]
    assert get(client, tok, "/items", kind="icon", platform="ios").json()["total"] == 1


def test_search_colour_tag_and_sort(client, tok):
    add(client, tok, "sea.png", picture(80, 60, "#1040e0"), tags="calm", title="Sea 100%")
    add(client, tok, "fire.png", picture(80, 60, "#f01010"), note="very hot")
    total = lambda **kw: get(client, tok, "/items", **kw).json()["total"]  # noqa: E731
    assert total(q="sea") == 1 and total(q="HOT") == 1 and total(q="#calm") == 1 and total(q="100%") == 1 and total(q="1_0") == 0
    assert total(color="blue") == 1 and total(tag="calm") == 1 and total(tag="cal") == 0
    assert [i["title"] for i in get(client, tok, "/items", sort="name").json()["items"]] == ["Fire", "Sea 100%"]
    s = get(client, tok, "/summary").json()
    assert s["total"] == 2 and {c["name"] for c in s["colors"]} == {"red", "blue"} and s["tags"] == [{"tag": "calm", "count": 1}]


def test_same_file_twice_is_one_picture(client, tok):
    a, b = add(client, tok, "a.png"), add(client, tok, "b.png")
    assert a["id"] == b["id"] and b["existing"] and not a["existing"]


def test_trash_restore_and_delete_for_good(client, tok):
    it = add(client, tok)
    store = client.app.state.store
    path = store.original(client.app.state.db.one("SELECT * FROM items"))
    bulk = lambda action: client.post(f"{API}/items/bulk", json={"ids": [it["id"]], "action": action}, headers=auth(tok))  # noqa: E731
    assert bulk("destroy").status_code == 400           # not in the trash yet
    assert client.delete(f"{API}/items/{it['id']}", headers=auth(tok)).status_code == 200
    assert get(client, tok, "/items").json()["total"] == 0
    assert get(client, tok, "/items", trash=True).json()["total"] == 1
    get(client, tok, f"/items/{it['id']}", 404)
    assert bulk("restore").status_code == 200 and get(client, tok, "/items").json()["total"] == 1
    bulk("delete")
    assert path.exists()
    assert client.delete(f"{API}/trash", headers=auth(tok)).json() == {"deleted": 1}
    assert not path.exists()


def test_old_trash_is_emptied(client, tok):
    it = add(client, tok)
    client.delete(f"{API}/items/{it['id']}", headers=auth(tok))
    assert client.app.state.store.purge_trash() == 0
    client.app.state.db.x("UPDATE items SET deleted=1")
    assert client.app.state.store.purge_trash() == 1


def test_shared_file_survives_one_owner_deleting_it(client, tok):
    inv = client.post(f"{API}/invites", json={"email": "b@example.com"}, headers=auth(tok)).json()["token"]
    other = client.post(f"{API}/invites/use", json={"token": inv, "password": "another password"}).json()["token"]
    client.cookies.clear()
    mine, theirs = add(client, tok), add(client, other)
    assert mine["id"] != theirs["id"]
    get(client, other, f"/items/{mine['id']}", 404)
    get(client, other, f"/items/{mine['id']}/file", 404)
    get(client, other, "/zip", 404, ids=mine["id"])
    assert client.patch(f"{API}/items/{mine['id']}", json={"title": "x"}, headers=auth(other)).status_code == 404
    client.delete(f"{API}/items/{mine['id']}", headers=auth(tok))
    client.delete(f"{API}/trash", headers=auth(tok))
    get(client, other, f"/items/{theirs['id']}/file")


def test_collections(client, tok):
    it = add(client, tok)
    c = client.post(f"{API}/collections", json={"name": "Warm things"}, headers=auth(tok)).json()
    assert client.post(f"{API}/collections", json={"name": "warm THINGS"}, headers=auth(tok)).status_code == 409
    client.post(f"{API}/items/bulk", json={"ids": [it["id"]], "action": "collect", "value": c["id"]}, headers=auth(tok))
    assert get(client, tok, "/items", collection="Warm things").json()["total"] == 1
    assert get(client, tok, "/summary").json()["collections"][0]["covers"][0]["id"] == it["id"]
    z = zipfile.ZipFile(io.BytesIO(get(client, tok, "/zip", collection=c["id"]).content))
    assert z.namelist() == ["pic.png"]
    client.delete(f"{API}/collections/{c['id']}", headers=auth(tok))
    assert get(client, tok, "/items").json()["total"] == 1


def test_zip_gives_every_file_its_own_name(client, tok):
    a, b = add(client, tok, "x.png"), add(client, tok, "x.png", picture(9, 9))
    z = zipfile.ZipFile(io.BytesIO(get(client, tok, "/zip", ids=f"{a['id']},{b['id']}").content))
    assert z.namelist() == ["x.png", "x-2.png"]
    assert not list(client.app.state.store.incoming.iterdir())


def test_kinds_are_yours_to_change(client, tok):
    h = auth(tok)
    k = client.post(f"{API}/kinds", json={"name": "Film stills", "layout": "wide"}, headers=h).json()
    assert k["key"] == "film-stills"
    it = add(client, tok, kind="film-stills")
    assert client.delete(f"{API}/kinds/film-stills", headers=h).status_code == 409
    client.patch(f"{API}/kinds/film-stills", json={"name": "Stills"}, headers=h)
    client.patch(f"{API}/items/{it['id']}", json={"kind": "image"}, headers=h)
    assert client.delete(f"{API}/kinds/film-stills", headers=h).status_code == 200
    assert [x["key"] for x in get(client, tok, "/summary").json()["kinds"]] == ["icon", "wallpaper", "image", "frame"]


def test_undo(client, tok):
    it = add(client, tok, title="First")
    client.patch(f"{API}/items/{it['id']}", json={"title": "Second", "tags": ["x"]}, headers=auth(tok))
    log = get(client, tok, "/activity").json()
    assert [a["action"] for a in log] == ["edited", "added"]
    client.post(f"{API}/activity/{log[0]['id']}/undo", headers=auth(tok))
    now = get(client, tok, f"/items/{it['id']}").json()
    assert (now["title"], now["tags"]) == ("First", [])
    assert client.post(f"{API}/activity/{log[0]['id']}/undo", headers=auth(tok)).status_code == 400


def test_everything_needs_signing_in(client, tok):
    it = add(client, tok)
    for p in ("/items", "/summary", "/activity", f"/items/{it['id']}", f"/items/{it['id']}/file", f"/items/{it['id']}/preview/s", "/zip?kind=icon"):
        assert client.get(API + p).status_code == 401, p
    assert client.post(f"{API}/items", files={"file": ("a.png", picture())}).status_code == 401


def test_a_read_only_key_cannot_change_anything(client, tok):
    key = client.post(f"{API}/keys", json={"name": "r", "scope": "read"}, headers=auth(tok)).json()["token"]
    add(client, key, status=403)
    it = add(client, tok)
    assert client.delete(f"{API}/items/{it['id']}", headers=auth(key)).status_code == 403
    get(client, key, f"/items/{it['id']}/file")


def test_other_sites_cannot_write_with_the_cookie(client):
    register(client)
    r = client.post(f"{API}/items", files={"file": ("a.png", picture())}, headers={"Origin": "http://evil.example"})
    assert r.status_code == 403


def test_junk_is_refused(client, tok):
    for name, data in (("a.png", b"not a picture"), ("a.html", b"<html><script>1</script></html>"), ("a.png", b"")):
        add(client, tok, name, data, status=400)
    assert get(client, tok, "/items").json()["total"] == 0
    assert not list(client.app.state.store.incoming.iterdir())
    assert not [f for f in client.app.state.store.files.rglob("*") if f.is_file()]


def test_a_path_in_the_file_name_goes_nowhere(client, tok):
    assert add(client, tok, "../../etc/passwd.png")["filename"] == "passwd.png"


def test_too_large(client, tok):
    client.app.state.store.max_file = 100
    add(client, tok, "a.png", picture(500, 500, mode="RGB") + b"0" * 200, status=413)


SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" fill="#19c37d"/>%s</svg>'


def test_svg(client, tok):
    it = add(client, tok, "leaf.svg", (SVG % "").encode())
    assert (it["ext"], it["kind"], it["width"], it["colors"]) == ("svg", "icon", 100, ["green"])
    r = get(client, tok, f"/items/{it['id']}/file")
    assert r.headers["content-disposition"].startswith("attachment") and "sandbox" in r.headers["content-security-policy"]
    assert Image.open(io.BytesIO(get(client, tok, f"/items/{it['id']}/png", longest=300).content)).size == (300, 300)


@pytest.mark.parametrize("bad", ['<script>1</script>', '<rect onclick="x()"/>', '<image href="http://evil.example/x.png"/>',
                                 '<image href="file:///etc/passwd"/>', '<foreignObject/>', '<rect fill="url(http://evil.example)"/>',
                                 '<style>@import "http://evil.example";</style>', '<use href="other.svg#a"/>'])
def test_svgs_that_load_or_run_things_are_refused(client, tok, bad):
    add(client, tok, "bad.svg", (SVG % bad).encode(), status=400)


def test_svg_entities_are_refused(client, tok):
    add(client, tok, "bomb.svg", b'<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY a "x">]>' + (SVG % "&a;").encode(), status=400)


@pytest.mark.parametrize("target,expect", [("ios", "AppIcon.appiconset/icon-1024.png"), ("android", "res/mipmap-xxxhdpi/ic_launcher.png"),
                                           ("mac", "icon.icns"), ("web", "favicon.ico")])
def test_icon_sets(client, tok, target, expect):
    it = add(client, tok, "i.png", picture(512, 512, hole=True), kind="icon")
    z = zipfile.ZipFile(io.BytesIO(get(client, tok, f"/items/{it['id']}/iconset/{target}").content))
    assert expect in z.namelist()
    if target == "ios":
        assert Image.open(z.open(expect)).mode == "RGB"
    get(client, tok, f"/items/{it['id']}/iconset/windows", 404)


def test_signed_links_die_with_the_password(client, tok):
    it = add(client, tok)
    user = client.app.state.db.one("SELECT * FROM users")
    link = client.app.state.links.path(user, it)
    assert client.get(link).content == picture()
    assert client.get(link.replace(it["id"], "0" * 12)).status_code == 404
    client.post(f"{API}/me/signout-all", headers=auth(tok))
    assert client.get(link).status_code == 404


def test_web_app_and_health(client):
    assert client.get("/").url.path == "/app/"
    assert "script-src 'self'" in client.get("/app/").headers["content-security-policy"]
    assert client.get(f"{API}/health").json()["app"] == "icon-gallery"
