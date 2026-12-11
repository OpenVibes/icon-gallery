"""MCP server at /mcp: lets agents look through the gallery and hang things in it."""

from __future__ import annotations

import contextvars
import json
import secrets
import shlex
import time
from typing import Annotated, Any

import anyio
from fastapi import FastAPI
from mcp.server.fastmcp import FastMCP, Image
from mcp.server.fastmcp.exceptions import ToolError
from mcp.server.transport_security import TransportSecuritySettings
from pydantic import Field
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Receive, Scope, Send

from .db import GalleryError, jdump
from .store import Store, clean_tags

INSTRUCTIONS = """Icon Gallery is the user's private gallery of app icons, wallpapers, images and frames they like or made.

- Look: `browse` (by kind, platform, colour, tag, collection or words), then `get_picture` to see one and get a link to its file.
- Add: `start_upload` gives a curl command; run it on the computer that has the file. Give a clear title, the right kind,
  a platform for icons (ios, android, mac, web) and a few tags. Only add what the user asked you to add.
- Edits and deletions are logged; the user can undo them. Deleted pictures stay in the trash for a while.
"""

_caller: contextvars.ContextVar[tuple[dict, dict, str] | None] = contextvars.ContextVar("icon_gallery_mcp", default=None)


class McpAuth:
    """Checks the bearer token before the MCP app sees the request."""

    def __init__(self, fastapi_app: FastAPI, mcp_app: ASGIApp):
        self.fastapi_app, self.mcp_app = fastapi_app, mcp_app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        headers = {k.decode("latin1").lower(): v.decode("latin1") for k, v in scope.get("headers", [])}
        h = headers.get("authorization", "")
        got = self.fastapi_app.state.auth.check(h[7:].strip()) if h.lower().startswith("bearer ") else None
        if not got:
            resp = JSONResponse({"error": {"code": "unauthorized", "message": "Send an igk_ API key as a bearer token."}},
                                status_code=401)
            await resp(scope, receive, send)
            return
        base = self.fastapi_app.state.settings.public_url or f"{scope.get('scheme', 'http')}://{headers.get('host', 'localhost')}"
        reset = _caller.set((got[0], got[1], base))
        try:
            await self.mcp_app(dict(scope, path="/", raw_path=b"/", root_path=""), receive, send)
        finally:
            _caller.reset(reset)


def _line(i: dict[str, Any]) -> str:
    bits = [i["kind"], i["platform"], f"{i['width']}×{i['height']} {i['ext']}", "/".join(i["colors"][:3]),
            " ".join("#" + t for t in i["tags"]), "♥" if i["favorite"] else ""]
    return f"- `{i['id']}` **{i['title']}** ({', '.join(b for b in bits if b)})"


def create_mcp(fastapi_app: FastAPI) -> tuple[FastMCP, ASGIApp]:
    mcp = FastMCP(name="Icon Gallery", instructions=INSTRUCTIONS, stateless_http=True, streamable_http_path="/",
                  transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=False))

    def store() -> Store:
        return fastapi_app.state.store

    def reader() -> dict:
        c = _caller.get()
        if c is None:
            raise ToolError("Not signed in.")
        return c[0]

    def writer() -> dict:
        user = reader()
        if _caller.get()[1]["scope"] != "full":  # type: ignore[index]
            raise ToolError("This API key is read-only.")
        return user

    async def run(fn, *a, **kw):  # type: ignore[no-untyped-def]
        try:
            return await anyio.to_thread.run_sync(lambda: fn(*a, **kw))
        except GalleryError as e:
            raise ToolError(e.message) from e

    @mcp.tool(description="What's in the gallery: kinds, collections, tags and colours, with counts.")
    async def overview() -> str:
        s = await run(store().summary, reader()["id"])
        return "\n".join([f"{s['total']} pictures, {s['favorites']} favourites.",
                          "Kinds: " + ", ".join(f"{k['key']} ({k['count']})" for k in s["kinds"]),
                          "Collections: " + (", ".join(f"{c['name']} ({c['count']})" for c in s["collections"]) or "none"),
                          "Tags: " + (", ".join(f"{t['tag']} ({t['count']})" for t in s["tags"][:40]) or "none"),
                          "Colours: " + (", ".join(f"{c['name']} ({c['count']})" for c in s["colors"]) or "none")])

    @mcp.tool(description="List pictures, newest first. Every filter is optional.")
    async def browse(search: Annotated[str, Field(description="Words in titles, notes, tags or collections")] = "",
                     kind: Annotated[str, Field(description="icon, wallpaper, image, frame, or another of the user's kinds")] = "",
                     platform: Annotated[str, Field(description="ios, android, mac or web")] = "", tag: str = "",
                     color: Annotated[str, Field(description="red, orange, yellow, green, teal, blue, purple, pink, brown, black, grey or white")] = "",
                     collection: str = "", favorites_only: bool = False, limit: int = 40) -> str:
        r = await run(store().browse, reader()["id"], q=search, kind=kind, platform=platform, tag=tag, color=color,
                      collection=collection, favorite=favorites_only, limit=min(limit, 200))
        if not r["items"]:
            return "Nothing matches."
        return f"{len(r['items'])} of {r['total']}:\n" + "\n".join(_line(i) for i in r["items"])

    @mcp.tool(description="See one picture: an image of it, its details, and a link to the original file (valid 12 hours).", structured_output=False)
    async def get_picture(id: str) -> list[Any]:
        user, base = reader(), _caller.get()[2]  # type: ignore[index]

        def work() -> tuple[dict, Any]:
            i = store().get(user["id"], id)
            return i, store().preview(store().row(user["id"], id), "s")

        i, path = await run(work)
        text = "\n".join([_line(i), f"file: {i['filename']} ({i['size']} bytes)", f"link: {base}{fastapi_app.state.links.path(user, i)}",
                          "colours: " + ", ".join(c for c, _ in i["palette"]), i["source"] and f"from: {i['source']}", i["note"]]).strip()
        return [text, Image(path=path, format="webp")]

    @mcp.tool(description="Add a picture that's on your computer. Returns a curl command to run there (valid 15 minutes, works once).")
    async def start_upload(filename: Annotated[str, Field(description="Path of the file, as you'd pass it to curl")],
                           kind: Annotated[str, Field(description="icon, wallpaper, image, frame… Empty to let the gallery guess")] = "",
                           title: str = "", platform: str = "", tags: list[str] | None = None, collection: str = "",
                           note: str = "", source: Annotated[str, Field(description="Where it came from: a link or a name")] = "") -> str:
        user, base = writer(), _caller.get()[2]  # type: ignore[index]

        def work() -> str:
            s = store()
            if kind:
                s.check_kind(user["id"], kind)
            if collection:
                s.collection(user["id"], collection)
            uid, sig = secrets.token_hex(8), secrets.token_urlsafe(24)
            meta = dict(filename=filename, kind=kind, title=title, platform=platform, tags=clean_tags(tags), collection=collection,
                        note=note, source=source)
            s.db.x("INSERT INTO uploads(id, user_id, sig, meta, expires) VALUES(?,?,?,?,?)", (uid, user["id"], sig, jdump(meta), time.time() + 900))
            return f"{base}/up/{uid}/{sig}"

        url = await run(work)
        shown = "~/" + shlex.quote(filename[2:]) if filename.startswith("~/") else shlex.quote(filename)
        return f"Run this where the file is; it answers with the new picture's id:\n\ncurl -fT {shown} {shlex.quote(url)}"

    @mcp.tool(description="Change a picture's title, kind, platform, note, source, tags (replaces them all) or favourite. Leave out what stays.")
    async def update_picture(id: str, title: str | None = None, kind: str | None = None, platform: str | None = None,
                             note: str | None = None, source: str | None = None, tags: list[str] | None = None,
                             favorite: bool | None = None) -> str:
        i = await run(store().update, writer()["id"], id, dict(title=title, kind=kind, platform=platform, note=note, source=source,
                                                              tags=tags, favorite=favorite), "mcp")
        return "Saved.\n" + _line(i)

    @mcp.tool(description="Move a picture to the trash. The user can bring it back.")
    async def delete_picture(id: str) -> str:
        await run(store().delete, writer()["id"], id, "mcp")
        return "Moved to the trash."

    @mcp.tool(description="Put pictures in a collection, or take them out. The collection is made if it doesn't exist.")
    async def collect(collection: str, ids: list[str], remove: bool = False) -> str:
        uid = writer()["id"]

        def work() -> None:
            s = store()
            if remove:
                return s.uncollect(uid, collection, ids)
            for i in ids:
                s.row(uid, i)
            if not any(collection.lower() == c["name"].lower() or collection == c["id"] for c in s.collections(uid)):
                s.add_collection(uid, collection)
            s.collect(uid, collection, ids)

        await run(work)
        return f"{'Took' if remove else 'Put'} {len(ids)} picture(s) {'out of' if remove else 'in'} “{collection}”."

    @mcp.tool(description="What changed in the gallery recently, and who or what did it.")
    async def recent_activity(limit: int = 20) -> str:
        rows = await run(store().activity, reader()["id"], limit)
        return json.dumps([{k: r[k] for k in ("at", "via", "action", "title", "item_id", "detail")} for r in rows], ensure_ascii=False)

    return mcp, McpAuth(fastapi_app, mcp.streamable_http_app())
