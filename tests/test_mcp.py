import json

from .helpers import add, auth, owner, picture


def call(client, key, tool, **args):
    r = client.post("/mcp", headers={**auth(key), "Accept": "application/json, text/event-stream"},
                    json={"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": tool, "arguments": args}})
    assert r.status_code == 200, r.text
    line = next(x for x in r.text.splitlines() if x.startswith("data:"))
    return json.loads(line[5:])["result"]


def key(client, scope="full"):
    tok = owner(client)
    k = client.post("/api/v1/keys", json={"name": "agent", "scope": scope}, headers=auth(tok)).json()["token"]
    return tok, k


def test_needs_a_key(client):
    assert client.post("/mcp", json={}).status_code == 401


def test_upload_browse_look_edit_delete(client):
    tok, k = key(client)
    text = call(client, k, "start_upload", filename="~/a b.png", kind="icon", title="Kite", tags=["sky"])["content"][0]["text"]
    url = text.split()[-1]
    path = "/up/" + url.split("/up/")[1]
    assert "~/'a b.png'" in text
    assert client.put(path + "x", content=picture()).status_code == 404
    r = client.put(path, content=picture())
    assert r.status_code == 201 and r.json()["title"] == "Kite"
    assert client.put(path, content=picture()).status_code == 404        # works once
    iid = r.json()["id"]
    assert iid in call(client, k, "browse", tag="sky")["content"][0]["text"]
    seen = call(client, k, "get_picture", id=iid)["content"]
    assert [c["type"] for c in seen] == ["text", "image"]
    link = seen[0]["text"].split("link: ")[1].split()[0]
    assert client.get("/m/" + link.split("/m/")[1]).content == picture()
    call(client, k, "collect", collection="New one", ids=[iid])
    assert "New one (1)" in call(client, k, "overview")["content"][0]["text"]
    call(client, k, "update_picture", id=iid, title="Red kite")
    call(client, k, "delete_picture", id=iid)
    assert call(client, k, "get_picture", id=iid)["isError"]
    assert "Red kite" in call(client, k, "recent_activity")["content"][0]["text"]


def test_read_only_key(client):
    tok, k = key(client, "read")
    it = add(client, tok)
    assert it["id"] in call(client, k, "browse")["content"][0]["text"]
    assert call(client, k, "delete_picture", id=it["id"])["isError"]
    assert call(client, k, "start_upload", filename="a.png")["isError"]
