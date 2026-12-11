"""Pictures, kinds, collections and activity."""

from __future__ import annotations

import io
import json
import os
import tempfile
import time
import zipfile
from pathlib import Path
from typing import Any
from urllib.parse import quote

import anyio
from fastapi import APIRouter, Depends, Form, Request, UploadFile
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel
from starlette.background import BackgroundTask

from . import iconsets, pictures
from .db import Gone, Invalid, NotFound, TooLarge
from .deps import current_user, require_write
from .store import Store

router = APIRouter()
API = "/api/v1"
SHOWN = {"png", "jpg", "webp", "gif", "avif"}          # what browsers can draw; the rest is shown as a preview
FOREVER = "private, max-age=31536000, immutable"


def st(request: Request) -> Store:
    return request.app.state.store


def via(request: Request) -> str:
    return "api" if request.state.token["kind"] == "key" else "web"


class ItemPatch(BaseModel):
    title: str | None = None
    kind: str | None = None
    platform: str | None = None
    note: str | None = None
    source: str | None = None
    favorite: bool | None = None
    tags: list[str] | None = None


class BulkIn(BaseModel):
    ids: list[str]
    action: str
    value: Any = None


class KindIn(BaseModel):
    name: str | None = None
    layout: str | None = None


class CollectionIn(BaseModel):
    name: str | None = None
    note: str | None = None


# ------------------------------------------------------------------ pictures

@router.get(API + "/summary")
def summary(request: Request, user: dict = Depends(current_user)) -> dict:
    return st(request).summary(user["id"])


@router.get(API + "/items")
def items(request: Request, user: dict = Depends(current_user), kind: str = "", platform: str = "", q: str = "",
          tag: str = "", color: str = "", collection: str = "", favorite: bool = False, trash: bool = False,
          sort: str = "new", limit: int = 120, offset: int = 0) -> dict:
    return st(request).browse(user["id"], kind=kind, platform=platform, q=q, tag=tag, color=color, collection=collection,
                              favorite=favorite, trash=trash, sort=sort, limit=limit, offset=offset)


@router.post(API + "/items", status_code=201)
async def add_item(request: Request, file: UploadFile, user: dict = Depends(require_write), kind: str = Form(""),
                   platform: str = Form(""), title: str = Form(""), note: str = Form(""), source: str = Form(""),
                   tags: str = Form(""), collection: str = Form("")) -> dict:
    s = st(request)
    path, size = s.new_incoming(), 0
    try:
        with open(path, "wb") as out:
            while chunk := await file.read(1 << 20):
                size += len(chunk)
                if size > s.max_file:
                    raise TooLarge(f"That's larger than {s.max_file >> 20} MB.")
                out.write(chunk)
        return await anyio.to_thread.run_sync(lambda: s.add(
            user["id"], path, file.filename or "", kind=kind, platform=platform, title=title, note=note, source=source,
            tags=tags, collection=collection, via=via(request)))
    finally:
        path.unlink(missing_ok=True)


@router.post(API + "/items/bulk")
def bulk(body: BulkIn, request: Request, user: dict = Depends(require_write)) -> dict:
    return {"changed": st(request).bulk(user["id"], body.ids, body.action, body.value, via(request))}


@router.get(API + "/items/{iid}")
def item(iid: str, request: Request, user: dict = Depends(current_user)) -> dict:
    return st(request).get(user["id"], iid)


@router.patch(API + "/items/{iid}")
def patch_item(iid: str, body: ItemPatch, request: Request, user: dict = Depends(require_write)) -> dict:
    return st(request).update(user["id"], iid, body.model_dump(), via(request))


@router.delete(API + "/items/{iid}")
def delete_item(iid: str, request: Request, user: dict = Depends(require_write)) -> dict:
    st(request).delete(user["id"], iid, via(request))
    return {"ok": True}


@router.delete(API + "/trash")
def empty_trash(request: Request, user: dict = Depends(require_write)) -> dict:
    s, n = st(request), 0
    while rows := s.browse(user["id"], trash=True, limit=500)["items"]:
        for r in rows:
            s.destroy(user["id"], r["id"])
        n += len(rows)
    return {"deleted": n}


def send(s: Store, r: dict, download: bool) -> FileResponse:
    path = s.original(r)
    if not path.exists():
        raise NotFound("The file is missing on the server.")
    # an SVG opened as a page could run things, so it's only ever downloaded; the app shows its preview
    inline = not download and r["ext"] in SHOWN
    headers = {"Cache-Control": FOREVER, "Content-Security-Policy": "default-src 'none'; sandbox"}
    if not inline:
        headers["Content-Disposition"] = f"attachment; filename*=UTF-8''{quote(r['filename'], safe='')}"
    return FileResponse(path, media_type=r["mime"], headers=headers)


@router.get(API + "/items/{iid}/file")
def original(iid: str, request: Request, download: bool = False, user: dict = Depends(current_user)) -> FileResponse:
    s = st(request)
    return send(s, s.row(user["id"], iid, trashed=True), download)


@router.get(API + "/items/{iid}/preview/{size}")
def preview(iid: str, size: str, request: Request, user: dict = Depends(current_user)) -> FileResponse:
    if size not in pictures.PREVIEWS:
        raise NotFound("No such size.")
    s = st(request)
    return FileResponse(s.preview(s.row(user["id"], iid, trashed=True), size), media_type="image/webp",
                        headers={"Cache-Control": FOREVER})


@router.get(API + "/items/{iid}/png")
def png(iid: str, request: Request, longest: int = 2048, user: dict = Depends(current_user)) -> Response:
    """The picture as a PNG whose longest side is at most ``longest`` (SVGs are drawn at that size)."""
    s = st(request)
    r = s.row(user["id"], iid)
    longest = max(16, min(longest, 4096))
    im = pictures.open_picture(s.original(r), longest)
    im.thumbnail((longest, longest))
    out = io.BytesIO()
    im.save(out, "PNG")
    name = quote(Path(r["filename"]).stem + ".png", safe="")
    return Response(out.getvalue(), media_type="image/png", headers={"Content-Disposition": f"attachment; filename*=UTF-8''{name}"})


@router.get(API + "/items/{iid}/iconset/{target}")
def iconset(iid: str, target: str, request: Request, user: dict = Depends(current_user)) -> Response:
    if target not in iconsets.SETS:
        raise NotFound("Icon sets: " + ", ".join(iconsets.SETS) + ".")
    s = st(request)
    r = s.row(user["id"], iid)
    data = iconsets.build(s.original(r), target)
    name = quote(f"{Path(r['filename']).stem}-{target}.zip", safe="")
    return Response(data, media_type="application/zip", headers={"Content-Disposition": f"attachment; filename*=UTF-8''{name}"})


@router.get(API + "/zip")
def zip_items(request: Request, ids: str = "", collection: str = "", kind: str = "", user: dict = Depends(current_user)) -> FileResponse:
    s = st(request)
    name = "icon-gallery"
    if ids:
        rows = [s.row(user["id"], i) for i in dict.fromkeys(ids.split(","))][:500]
    elif collection or kind:
        if collection:
            c = s.collection(user["id"], collection)
            name, collection = c["name"], c["id"]
        else:
            name = kind
        rows, page = [], None
        while page is None or len(page) == 500:
            page = s.browse(user["id"], kind=kind, collection=collection, limit=500, offset=len(rows))["items"]
            rows += [s.row(user["id"], i["id"]) for i in page]
    else:
        raise Invalid("Say which pictures: ids, collection or kind.")
    if not rows:
        raise NotFound("There's nothing to download.")
    fd, tmp = tempfile.mkstemp(suffix=".zip", dir=s.incoming)
    os.close(fd)
    used: set[str] = set()
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_STORED, allowZip64=True) as z:
        for r in rows:
            fn = Path(r["filename"])
            n, k = fn.name, 2
            while n.lower() in used:
                n, k = f"{fn.stem}-{k}{fn.suffix}", k + 1
            used.add(n.lower())
            z.write(s.original(r), n)
    return FileResponse(tmp, media_type="application/zip", background=BackgroundTask(os.unlink, tmp),
                        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{quote(name, safe='')}.zip"})


# ------------------------------------------------------------------ signed links

@router.get("/m/{token}/{iid}/{name}", include_in_schema=False)
def signed(token: str, iid: str, name: str, request: Request) -> FileResponse:
    user = request.app.state.links.verify(token, iid)
    s = st(request)
    return send(s, s.row(user["id"], iid), download=False)


@router.put("/up/{uid}/{sig}", include_in_schema=False, status_code=201)
async def receive(uid: str, sig: str, request: Request) -> dict:
    """Where an agent's one-time upload link points."""
    import hmac

    s = st(request)
    u = s.db.one("SELECT * FROM uploads WHERE id=?", (uid,))
    if not u or not hmac.compare_digest(u["sig"].encode(), sig.encode()):
        raise NotFound("No such upload link.")
    if not s.db.x("DELETE FROM uploads WHERE id=? AND expires > ?", (uid, time.time())).rowcount:
        raise Gone("This upload link has expired. Ask for a new one.")
    path, size = s.new_incoming(), 0
    try:
        with open(path, "wb") as out:
            async for chunk in request.stream():
                size += len(chunk)
                if size > s.max_file:
                    raise TooLarge(f"That's larger than {s.max_file >> 20} MB.")
                out.write(chunk)
        it = await anyio.to_thread.run_sync(lambda: s.add(u["user_id"], path, via="mcp", **json.loads(u["meta"])))
        return {k: it[k] for k in ("id", "title", "kind", "platform", "width", "height", "existing")}
    finally:
        path.unlink(missing_ok=True)


# ------------------------------------------------------------------ kinds and collections

@router.post(API + "/kinds", status_code=201)
def add_kind(body: KindIn, request: Request, user: dict = Depends(require_write)) -> dict:
    return st(request).add_kind(user["id"], body.name or "", body.layout or "wall")


@router.patch(API + "/kinds/{key}")
def edit_kind(key: str, body: KindIn, request: Request, user: dict = Depends(require_write)) -> dict:
    return st(request).edit_kind(user["id"], key, body.name, body.layout)


@router.delete(API + "/kinds/{key}")
def delete_kind(key: str, request: Request, user: dict = Depends(require_write)) -> dict:
    st(request).delete_kind(user["id"], key)
    return {"ok": True}


@router.post(API + "/collections", status_code=201)
def add_collection(body: CollectionIn, request: Request, user: dict = Depends(require_write)) -> dict:
    return st(request).add_collection(user["id"], body.name or "", body.note or "")


@router.patch(API + "/collections/{cid}")
def edit_collection(cid: str, body: CollectionIn, request: Request, user: dict = Depends(require_write)) -> dict:
    return st(request).edit_collection(user["id"], cid, body.name, body.note)


@router.delete(API + "/collections/{cid}")
def delete_collection(cid: str, request: Request, user: dict = Depends(require_write)) -> dict:
    st(request).delete_collection(user["id"], cid)
    return {"ok": True}


@router.get(API + "/activity")
def activity(request: Request, limit: int = 100, user: dict = Depends(current_user)) -> list[dict]:
    return st(request).activity(user["id"], limit)


@router.post(API + "/activity/{aid}/undo")
def undo(aid: str, request: Request, user: dict = Depends(require_write)) -> dict:
    st(request).undo(user["id"], aid, via(request))
    return {"ok": True}
