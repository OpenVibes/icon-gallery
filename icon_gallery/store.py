"""The gallery itself: pictures on disk, what's known about them in SQLite. Everyone sees only their own."""

from __future__ import annotations

import hashlib
import os
import re
import secrets
import shutil
import threading
from pathlib import Path
from typing import Any

from . import pictures
from .db import DB, Conflict, Invalid, NotFound, jdump, jload, now

KINDS = [("icon", "Icons", "icons"), ("wallpaper", "Wallpapers", "wide"), ("image", "Images", "wall"), ("frame", "Frames", "frames")]
LAYOUTS = ("icons", "wide", "wall", "frames")
PLATFORMS = ("", "ios", "android", "mac", "web")
SORTS = {"new": "i.created DESC, i.id", "old": "i.created, i.id", "name": "i.title COLLATE NOCASE, i.id",
         "big": "i.width*i.height DESC, i.id", "size": "i.size DESC, i.id"}
EDITABLE = ("title", "kind", "platform", "note", "source", "favorite")


def clean_tags(tags: list[str] | str | None) -> list[str]:
    if isinstance(tags, str):
        tags = tags.split(",")
    out: list[str] = []
    for t in tags or []:
        t = re.sub(r"\s+", " ", str(t)).strip().lstrip("#").lower()[:40]
        if t and "," not in t and t not in out:
            out.append(t)
    return out[:30]


class Store:
    def __init__(self, db: DB, data: Path, max_file_mb: int = 80, trash_days: int = 30):
        self.db, self.data = db, data
        self.max_file = max_file_mb * 1024 * 1024
        self.trash_days = trash_days
        self.files, self.previews, self.incoming = data / "files", data / "previews", data / "incoming"
        for d in (self.files, self.previews):
            d.mkdir(parents=True, exist_ok=True)
        shutil.rmtree(self.incoming, ignore_errors=True)   # half-sent files from before a restart
        self.incoming.mkdir()
        self._lock = threading.Lock()                      # adding or dropping files on disk

    # ------------------------------------------------------------------ files

    def new_incoming(self) -> Path:
        return self.incoming / secrets.token_hex(8)

    def original(self, it: dict[str, Any]) -> Path:
        return self.files / it["sha256"][:2] / f"{it['sha256']}.{it['ext']}"

    def preview(self, it: dict[str, Any], size: str = "s") -> Path:
        p = self.previews / it["sha256"][:2] / f"{it['sha256']}-{size}.webp"
        if not p.exists():                                 # previews can always be made again
            p.parent.mkdir(exist_ok=True)
            pictures.read(self.original(it), {size: p})
        return p

    # ------------------------------------------------------------------ kinds

    def kinds(self, uid: str) -> list[dict[str, Any]]:
        rows = self._kinds(uid)
        if not rows:
            for i, (k, n, l) in enumerate(KINDS):
                self.db.x("INSERT OR IGNORE INTO kinds(user_id, key, name, layout, pos) VALUES(?,?,?,?,?)", (uid, k, n, l, i))
            rows = self._kinds(uid)
        return rows

    def _kinds(self, uid: str) -> list[dict[str, Any]]:
        return self.db.q("SELECT k.key, k.name, k.layout, k.pos, (SELECT COUNT(*) FROM items i WHERE i.user_id=k.user_id "
                         "AND i.kind=k.key AND i.deleted IS NULL) AS count FROM kinds k WHERE k.user_id=? ORDER BY k.pos, k.key", (uid,))

    def check_kind(self, uid: str, key: str) -> str:
        if key not in {k["key"] for k in self.kinds(uid)}:
            raise Invalid(f"There's no kind called “{key}”. Yours are: " + ", ".join(k["key"] for k in self.kinds(uid)) + ".")
        return key

    def add_kind(self, uid: str, name: str, layout: str = "wall") -> dict[str, Any]:
        name = re.sub(r"\s+", " ", name or "").strip()[:40]
        key = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")
        if not key:
            raise Invalid("Give the kind a name.")
        if layout not in LAYOUTS:
            raise Invalid("layout must be one of: " + ", ".join(LAYOUTS))
        have = self.kinds(uid)
        if any(k["key"] == key or k["name"].lower() == name.lower() for k in have):
            raise Conflict("You already have a kind with that name.")
        self.db.x("INSERT INTO kinds(user_id, key, name, layout, pos) VALUES(?,?,?,?,?)",
                  (uid, key, name, layout, max(k["pos"] for k in have) + 1))
        return next(k for k in self.kinds(uid) if k["key"] == key)

    def edit_kind(self, uid: str, key: str, name: str | None = None, layout: str | None = None) -> dict[str, Any]:
        self.check_kind(uid, key)
        if layout is not None and layout not in LAYOUTS:
            raise Invalid("layout must be one of: " + ", ".join(LAYOUTS))
        if name is not None and not name.strip():
            raise Invalid("Give the kind a name.")
        self.db.x("UPDATE kinds SET name=COALESCE(?, name), layout=COALESCE(?, layout) WHERE user_id=? AND key=?",
                  (name.strip()[:40] if name else None, layout, uid, key))
        return next(k for k in self.kinds(uid) if k["key"] == key)

    def delete_kind(self, uid: str, key: str) -> None:
        self.check_kind(uid, key)
        if len(self.kinds(uid)) == 1:
            raise Invalid("Keep at least one kind.")
        if self.db.val("SELECT COUNT(*) FROM items WHERE user_id=? AND kind=?", (uid, key), 0):
            raise Conflict("There are still pictures of this kind (maybe in the trash). Move them to another kind first.")
        self.db.x("DELETE FROM kinds WHERE user_id=? AND key=?", (uid, key))

    # ------------------------------------------------------------------ adding

    def add(self, uid: str, path: Path, filename: str, *, kind: str = "", platform: str = "", title: str = "",
            note: str = "", source: str = "", tags: list[str] | str | None = None, collection: str = "",
            via: str = "web") -> dict[str, Any]:
        """Takes ``path`` (moves it). The same file again returns the one already here."""
        try:
            if kind:
                self.check_kind(uid, kind)
            if platform not in PLATFORMS:
                raise Invalid("platform must be ios, android, mac, web or empty.")
            size = path.stat().st_size
            if not size:
                raise Invalid("That file is empty.")
            with open(path, "rb") as f:
                sha = hashlib.file_digest(f, "sha256").hexdigest()
            filename = re.sub(r"[\x00-\x1f\x7f]", "", os.path.basename((filename or "").replace("\\", "/")))[:200] or "picture"
            col = self.collection(uid, collection) if collection else None

            old = self.db.one("SELECT id, deleted FROM items WHERE user_id=? AND sha256=? ORDER BY deleted IS NOT NULL", (uid, sha))
            if old:
                if old["deleted"]:
                    self.db.x("UPDATE items SET deleted=NULL, updated=? WHERE id=?", (now(), old["id"]))
                    self.log(uid, "restored", old["id"], via=via)
                if col:
                    self.collect(uid, col["id"], [old["id"]])
                return {**self.get(uid, old["id"]), "existing": True}

            tmp = {s: path.with_suffix(f".{s}.webp") for s in pictures.PREVIEWS}
            try:
                p = pictures.read(path, tmp)
                iid = secrets.token_hex(6)
                row = dict(id=iid, user_id=uid, title=title.strip()[:120] or pictures.nice_title(filename),
                           kind=kind or self._fallback(uid, pictures.guess_kind(p, filename)), platform=platform, note=note.strip()[:5000],
                           source=source.strip()[:500], filename=filename, sha256=sha, ext=p.ext, mime=p.mime, size=size,
                           width=p.width, height=p.height, alpha=int(p.alpha), animated=int(p.animated),
                           palette=jdump(p.palette), colors="," + ",".join(p.colors) + ",", via=via, created=now(), updated=now())
                if not platform and row["kind"] == "icon":
                    row["platform"] = pictures.guess_platform(filename)
                with self._lock:
                    dst = self.original(row)
                    dst.parent.mkdir(exist_ok=True)
                    (self.previews / sha[:2]).mkdir(exist_ok=True)
                    os.replace(path, dst)
                    for s, t in tmp.items():
                        os.replace(t, self.previews / sha[:2] / f"{sha}-{s}.webp")
                    self.db.x(f"INSERT INTO items({','.join(row)}) VALUES({','.join(':' + k for k in row)})", row)
            finally:
                for t in tmp.values():
                    t.unlink(missing_ok=True)
            self._set_tags(iid, clean_tags(tags))
            if col:
                self.collect(uid, col["id"], [iid])
            self.log(uid, "added", iid, via=via, undo={"delete": iid})
            return {**self.get(uid, iid), "existing": False}
        finally:
            path.unlink(missing_ok=True)

    def _fallback(self, uid: str, kind: str) -> str:
        keys = [k["key"] for k in self.kinds(uid)]
        return kind if kind in keys else "image" if "image" in keys else keys[0]

    # ------------------------------------------------------------------ looking

    def out(self, rows: list[dict[str, Any]]) -> list[dict[str, Any]]:
        if not rows:
            return []
        marks = ",".join("?" * len(rows))
        ids = [r["id"] for r in rows]
        tags: dict[str, list[str]] = {}
        for t in self.db.q(f"SELECT item_id, tag FROM item_tags WHERE item_id IN ({marks}) ORDER BY tag", ids):
            tags.setdefault(t["item_id"], []).append(t["tag"])
        cols: dict[str, list[str]] = {}
        for c in self.db.q(f"SELECT item_id, collection_id FROM collection_items WHERE item_id IN ({marks})", ids):
            cols.setdefault(c["item_id"], []).append(c["collection_id"])
        out = []
        for r in rows:
            d = {k: r[k] for k in ("id", "title", "kind", "platform", "note", "source", "filename", "ext", "mime", "size",
                                   "width", "height", "via", "created", "updated", "deleted")}
            d.update(alpha=bool(r["alpha"]), animated=bool(r["animated"]), favorite=bool(r["favorite"]),
                     palette=jload(r["palette"], []), colors=[c for c in r["colors"].split(",") if c],
                     tags=tags.get(r["id"], []), collections=cols.get(r["id"], []), v=r["sha256"][:12])
            out.append(d)
        return out

    def row(self, uid: str, iid: str, trashed: bool = False) -> dict[str, Any]:
        r = self.db.one("SELECT * FROM items WHERE id=? AND user_id=?", (iid, uid))
        if not r or (r["deleted"] and not trashed):
            raise NotFound("That picture isn't in your gallery.")
        return r

    def get(self, uid: str, iid: str) -> dict[str, Any]:
        return self.out([self.row(uid, iid)])[0]

    def browse(self, uid: str, *, kind: str = "", platform: str = "", q: str = "", tag: str = "", color: str = "",
               collection: str = "", favorite: bool = False, trash: bool = False, sort: str = "new",
               limit: int = 120, offset: int = 0) -> dict[str, Any]:
        where, args = ["i.user_id=?", "i.deleted IS NOT NULL" if trash else "i.deleted IS NULL"], [uid]
        for col, val in (("kind", kind), ("platform", platform)):
            if val:
                where.append(f"i.{col}=?")
                args.append(val)
        if favorite:
            where.append("i.favorite=1")
        if color:
            where.append("instr(i.colors, ?) > 0")
            args.append(f",{color},")
        if tag:
            where.append("EXISTS(SELECT 1 FROM item_tags t WHERE t.item_id=i.id AND t.tag=?)")
            args.append(tag.lower())
        if collection:
            where.append("EXISTS(SELECT 1 FROM collection_items c WHERE c.item_id=i.id AND c.collection_id=?)")
            args.append(self.collection(uid, collection)["id"])
        for word in q.lower().split()[:8]:
            like = "%" + word.lstrip("#").replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            where.append("(i.title LIKE ? ESCAPE '\\' OR i.filename LIKE ? ESCAPE '\\' OR i.note LIKE ? ESCAPE '\\' OR i.source LIKE ? ESCAPE '\\' "
                         "OR EXISTS(SELECT 1 FROM item_tags t WHERE t.item_id=i.id AND t.tag LIKE ? ESCAPE '\\') "
                         "OR EXISTS(SELECT 1 FROM collection_items x JOIN collections c ON c.id=x.collection_id "
                         "WHERE x.item_id=i.id AND c.name LIKE ? ESCAPE '\\'))")
            args += [like] * 6
        w = " AND ".join(where)
        total = self.db.val(f"SELECT COUNT(*) FROM items i WHERE {w}", args, 0)
        limit, offset = max(1, min(limit, 500)), max(0, offset)
        rows = self.db.q(f"SELECT i.* FROM items i WHERE {w} ORDER BY {'i.deleted DESC' if trash else SORTS.get(sort, SORTS['new'])} "
                         "LIMIT ? OFFSET ?", [*args, limit, offset])
        return {"items": self.out(rows), "total": total}

    def summary(self, uid: str) -> dict[str, Any]:
        v = lambda sql: self.db.val(sql, (uid,), 0)  # noqa: E731
        colors: dict[str, int] = {}
        for r in self.db.q("SELECT colors FROM items WHERE user_id=? AND deleted IS NULL", (uid,)):
            for c in r["colors"].split(","):
                if c:
                    colors[c] = colors.get(c, 0) + 1
        return {
            "total": v("SELECT COUNT(*) FROM items WHERE user_id=? AND deleted IS NULL"),
            "favorites": v("SELECT COUNT(*) FROM items WHERE user_id=? AND deleted IS NULL AND favorite=1"),
            "trash": v("SELECT COUNT(*) FROM items WHERE user_id=? AND deleted IS NOT NULL"),
            "bytes": v("SELECT SUM(size) FROM items WHERE user_id=? AND deleted IS NULL"),
            "kinds": self.kinds(uid), "collections": self.collections(uid),
            "colors": [{"name": c, "count": colors[c]} for c in pictures.COLORS if c in colors],
            "tags": self.db.q("SELECT t.tag, COUNT(*) AS count FROM item_tags t JOIN items i ON i.id=t.item_id "
                              "WHERE i.user_id=? AND i.deleted IS NULL GROUP BY t.tag ORDER BY count DESC, t.tag LIMIT 100", (uid,)),
        }

    # ------------------------------------------------------------------ changing

    def _set_tags(self, iid: str, tags: list[str]) -> None:
        with self.db.tx():
            self.db.x("DELETE FROM item_tags WHERE item_id=?", (iid,))
            for t in tags:
                self.db.x("INSERT OR IGNORE INTO item_tags(item_id, tag) VALUES(?,?)", (iid, t))

    def update(self, uid: str, iid: str, changes: dict[str, Any], via: str = "web", log: bool = True) -> dict[str, Any]:
        old = self.get(uid, iid)
        sets = {k: v for k, v in changes.items() if k in EDITABLE and v is not None}
        if "kind" in sets:
            self.check_kind(uid, sets["kind"])
        if sets.get("platform", "") not in PLATFORMS:
            raise Invalid("platform must be ios, android, mac, web or empty.")
        for k, n in (("title", 120), ("note", 5000), ("source", 500)):
            if k in sets:
                sets[k] = str(sets[k]).strip()[:n]
        if "title" in sets and not sets["title"]:
            sets["title"] = old["title"]
        if "favorite" in sets:
            sets["favorite"] = int(bool(sets["favorite"]))
        before = {k: old[k] for k in sets if old[k] != sets[k]}
        if changes.get("tags") is not None:
            new = clean_tags(changes["tags"])
            if sorted(new) != old["tags"]:
                before["tags"] = old["tags"]
                self._set_tags(iid, new)
        if sets:
            self.db.x(f"UPDATE items SET {', '.join(k + '=?' for k in sets)}, updated=? WHERE id=?", (*sets.values(), now(), iid))
        if log and before and set(before) != {"favorite"}:
            self.log(uid, "edited", iid, ", ".join(before), via=via, undo={"update": iid, "fields": before})
        return self.get(uid, iid)

    def delete(self, uid: str, iid: str, via: str = "web") -> None:
        self.row(uid, iid)
        self.db.x("UPDATE items SET deleted=? WHERE id=?", (now(), iid))
        self.log(uid, "moved to the trash", iid, via=via, undo={"restore": iid})

    def restore(self, uid: str, iid: str, via: str = "web") -> dict[str, Any]:
        self.row(uid, iid, trashed=True)
        self.db.x("UPDATE items SET deleted=NULL WHERE id=?", (iid,))
        self.log(uid, "restored", iid, via=via)
        return self.get(uid, iid)

    def destroy(self, uid: str, iid: str) -> None:
        r = self.row(uid, iid, trashed=True)
        if not r["deleted"]:
            raise Invalid("Move it to the trash first.")
        self._drop(r)

    def _drop(self, r: dict[str, Any]) -> None:
        with self._lock:
            self.db.x("DELETE FROM items WHERE id=?", (r["id"],))
            if not self.db.val("SELECT COUNT(*) FROM items WHERE sha256=?", (r["sha256"],), 0):
                self.original(r).unlink(missing_ok=True)
                for s in pictures.PREVIEWS:
                    (self.previews / r["sha256"][:2] / f"{r['sha256']}-{s}.webp").unlink(missing_ok=True)

    def purge_trash(self) -> int:
        rows = self.db.q("SELECT * FROM items WHERE deleted < ?", (now() - self.trash_days * 86400,))
        for r in rows:
            self._drop(r)
        self.db.x("DELETE FROM uploads WHERE expires < ?", (now(),))
        return len(rows)

    def bulk(self, uid: str, ids: list[str], action: str, value: Any = None, via: str = "web") -> int:
        ids = list(dict.fromkeys(ids))[:500]
        for i in ids:
            self.row(uid, i, trashed=action in ("restore", "destroy"))
        if action == "collect":
            self.collect(uid, str(value), ids)
        elif action == "uncollect":
            self.uncollect(uid, str(value), ids)
        else:
            for i in ids:
                if action in ("kind", "platform", "favorite"):
                    self.update(uid, i, {action: value}, via)
                elif action == "tag":
                    self.update(uid, i, {"tags": self.get(uid, i)["tags"] + clean_tags(value)}, via)
                elif action == "delete":
                    self.delete(uid, i, via)
                elif action == "restore":
                    self.restore(uid, i, via)
                elif action == "destroy":
                    self.destroy(uid, i)
                else:
                    raise Invalid("Unknown action.")
        return len(ids)

    # ------------------------------------------------------------------ collections

    def collections(self, uid: str) -> list[dict[str, Any]]:
        rows = self.db.q("SELECT c.id, c.name, c.note, c.created, COUNT(i.id) AS count FROM collections c "
                         "LEFT JOIN collection_items x ON x.collection_id=c.id LEFT JOIN items i ON i.id=x.item_id AND i.deleted IS NULL "
                         "WHERE c.user_id=? GROUP BY c.id ORDER BY c.name COLLATE NOCASE", (uid,))
        for r in rows:
            r["covers"] = [{"id": c["id"], "v": c["sha256"][:12], "kind": c["kind"]} for c in self.db.q(
                "SELECT i.id, i.sha256, i.kind FROM collection_items x JOIN items i ON i.id=x.item_id WHERE x.collection_id=? "
                "AND i.deleted IS NULL ORDER BY x.added DESC LIMIT 4", (r["id"],))]
        return rows

    def collection(self, uid: str, ref: str) -> dict[str, Any]:
        c = self.db.one("SELECT * FROM collections WHERE user_id=? AND (id=? OR name=? COLLATE NOCASE)", (uid, ref, ref))
        if not c:
            raise NotFound("No such collection.")
        return c

    def add_collection(self, uid: str, name: str, note: str = "") -> dict[str, Any]:
        name = re.sub(r"\s+", " ", name or "").strip()[:80]
        if not name:
            raise Invalid("Give the collection a name.")
        if self.db.one("SELECT 1 FROM collections WHERE user_id=? AND name=? COLLATE NOCASE", (uid, name)):
            raise Conflict("You already have a collection with that name.")
        cid = secrets.token_hex(5)
        self.db.x("INSERT INTO collections(id, user_id, name, note, created) VALUES(?,?,?,?,?)", (cid, uid, name, note.strip()[:2000], now()))
        return self.collection(uid, cid)

    def edit_collection(self, uid: str, cid: str, name: str | None, note: str | None) -> dict[str, Any]:
        c = self.collection(uid, cid)
        if name is not None:
            name = re.sub(r"\s+", " ", name).strip()[:80]
            if not name:
                raise Invalid("Give the collection a name.")
            if self.db.one("SELECT 1 FROM collections WHERE user_id=? AND name=? COLLATE NOCASE AND id!=?", (uid, name, c["id"])):
                raise Conflict("You already have a collection with that name.")
        self.db.x("UPDATE collections SET name=COALESCE(?, name), note=COALESCE(?, note) WHERE id=?",
                  (name, note.strip()[:2000] if note is not None else None, c["id"]))
        return self.collection(uid, c["id"])

    def delete_collection(self, uid: str, cid: str) -> None:
        """The pictures stay; only the grouping goes."""
        self.db.x("DELETE FROM collections WHERE id=?", (self.collection(uid, cid)["id"],))

    def collect(self, uid: str, cid: str, ids: list[str]) -> None:
        c = self.collection(uid, cid)
        for i in ids:
            self.row(uid, i)
            self.db.x("INSERT OR IGNORE INTO collection_items(collection_id, item_id, added) VALUES(?,?,?)", (c["id"], i, now()))

    def uncollect(self, uid: str, cid: str, ids: list[str]) -> None:
        c = self.collection(uid, cid)
        for i in ids:
            self.db.x("DELETE FROM collection_items WHERE collection_id=? AND item_id=?", (c["id"], i))

    # ------------------------------------------------------------------ activity

    def log(self, uid: str, action: str, iid: str | None, detail: str = "", via: str = "web", undo: dict | None = None) -> None:
        self.db.x("INSERT INTO activity(id, at, user_id, via, action, item_id, detail, undo) VALUES(?,?,?,?,?,?,?,?)",
                  (secrets.token_hex(6), now(), uid, via, action, iid, detail[:300], jdump(undo) if undo else None))

    def activity(self, uid: str, limit: int = 100) -> list[dict[str, Any]]:
        rows = self.db.q("SELECT a.id, a.at, a.via, a.action, a.item_id, a.detail, a.undone, a.undo IS NOT NULL AND a.undone IS NULL AS can_undo, "
                         "i.title, i.sha256, i.deleted FROM activity a LEFT JOIN items i ON i.id=a.item_id WHERE a.user_id=? "
                         "ORDER BY a.at DESC LIMIT ?", (uid, max(1, min(limit, 500))))
        for r in rows:
            sha = r.pop("sha256")
            r["v"] = sha[:12] if sha else None
            undo_gone = not sha or (r["action"] == "added" and r["deleted"]) or (r["action"] == "moved to the trash" and not r["deleted"]) \
                or (r["action"] == "edited" and r["deleted"])
            r["can_undo"] = bool(r["can_undo"]) and not undo_gone
        return rows

    def undo(self, uid: str, aid: str, via: str = "web") -> None:
        a = self.db.one("SELECT * FROM activity WHERE id=? AND user_id=?", (aid, uid))
        u = jload(a and a["undo"])
        if not a or not u or a["undone"]:
            raise Invalid("There's nothing to undo there.")
        if "delete" in u:
            self.delete(uid, u["delete"], via)
        elif "restore" in u:
            self.restore(uid, u["restore"], via)
        else:
            self.update(uid, u["update"], u["fields"], via)
        self.db.x("UPDATE activity SET undone=? WHERE id=?", (now(), aid))
