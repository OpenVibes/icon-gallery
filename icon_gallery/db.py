"""SQLite storage: one file, WAL mode, a connection per thread."""

from __future__ import annotations

import json
import sqlite3
import threading
import time
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator

SCHEMA_VERSION = 1

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);

CREATE TABLE IF NOT EXISTS users(
  id TEXT PRIMARY KEY,
  email TEXT UNIQUE NOT NULL,
  name TEXT NOT NULL DEFAULT '',
  password TEXT,
  role TEXT NOT NULL DEFAULT 'member',          -- owner | admin | member
  disabled INTEGER NOT NULL DEFAULT 0,
  link_epoch INTEGER NOT NULL DEFAULT 0,        -- bumping it voids every signed download link
  created REAL, last_login REAL
);

CREATE TABLE IF NOT EXISTS tokens(
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind TEXT NOT NULL,                           -- session | key
  name TEXT NOT NULL DEFAULT '',
  prefix TEXT NOT NULL,
  hash TEXT UNIQUE NOT NULL,
  scope TEXT NOT NULL DEFAULT 'full',           -- full | read
  created REAL, last_used REAL, expires REAL, ip TEXT
);
CREATE INDEX IF NOT EXISTS tokens_user ON tokens(user_id);

CREATE TABLE IF NOT EXISTS invites(
  id TEXT PRIMARY KEY,
  hash TEXT UNIQUE NOT NULL,
  kind TEXT NOT NULL,                           -- invite | reset
  email TEXT, role TEXT, user_id TEXT, created_by TEXT,
  created REAL, expires REAL, used REAL
);

CREATE TABLE IF NOT EXISTS audit(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at REAL NOT NULL, user_id TEXT, action TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '', ip TEXT
);

CREATE TABLE IF NOT EXISTS kinds(
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  key TEXT NOT NULL,
  name TEXT NOT NULL,
  layout TEXT NOT NULL DEFAULT 'wall',          -- icons | wide | wall | frames
  pos INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY(user_id, key)
);

CREATE TABLE IF NOT EXISTS items(
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title TEXT NOT NULL DEFAULT '',
  kind TEXT NOT NULL,
  platform TEXT NOT NULL DEFAULT '',            -- '' | ios | android | mac | web
  note TEXT NOT NULL DEFAULT '',
  source TEXT NOT NULL DEFAULT '',              -- where it came from: a link or a name
  filename TEXT NOT NULL,
  sha256 TEXT NOT NULL,
  ext TEXT NOT NULL, mime TEXT NOT NULL,
  size INTEGER NOT NULL, width INTEGER NOT NULL, height INTEGER NOT NULL,
  alpha INTEGER NOT NULL DEFAULT 0,
  animated INTEGER NOT NULL DEFAULT 0,
  palette TEXT NOT NULL DEFAULT '[]',           -- [["#rrggbb", share], ...], biggest first
  colors TEXT NOT NULL DEFAULT ',',             -- ",red,black," for filtering
  favorite INTEGER NOT NULL DEFAULT 0,
  via TEXT NOT NULL DEFAULT 'web',
  created REAL, updated REAL, deleted REAL
);
CREATE INDEX IF NOT EXISTS items_user ON items(user_id, deleted, created);
CREATE INDEX IF NOT EXISTS items_sha ON items(sha256);

CREATE TABLE IF NOT EXISTS item_tags(
  item_id TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  tag TEXT NOT NULL,
  PRIMARY KEY(item_id, tag)
);

CREATE TABLE IF NOT EXISTS collections(
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', created REAL,
  UNIQUE(user_id, name)
);

CREATE TABLE IF NOT EXISTS collection_items(
  collection_id TEXT NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
  item_id TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  added REAL,
  PRIMARY KEY(collection_id, item_id)
);

CREATE TABLE IF NOT EXISTS uploads(                -- one-time upload links for agents
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  sig TEXT NOT NULL, meta TEXT NOT NULL, expires REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS activity(
  id TEXT PRIMARY KEY,
  at REAL NOT NULL, user_id TEXT NOT NULL, via TEXT NOT NULL DEFAULT 'web',
  action TEXT NOT NULL, item_id TEXT, detail TEXT NOT NULL DEFAULT '',
  undo TEXT, undone REAL
);
CREATE INDEX IF NOT EXISTS activity_at ON activity(user_id, at);
"""


class GalleryError(Exception):
    status = 400
    code = "bad_request"

    def __init__(self, message: str = "", **extra: Any):
        super().__init__(message)
        self.message = message
        self.extra = extra


class Invalid(GalleryError):
    status, code = 400, "invalid"


class Unauthorized(GalleryError):
    status, code = 401, "unauthorized"


class Forbidden(GalleryError):
    status, code = 403, "forbidden"


class NotFound(GalleryError):
    status, code = 404, "not_found"


class Conflict(GalleryError):
    status, code = 409, "conflict"


class Gone(GalleryError):
    status, code = 410, "gone"


class TooLarge(GalleryError):
    status, code = 413, "too_large"


class TooMany(GalleryError):
    status, code = 429, "too_many_attempts"


def now() -> float:
    return time.time()


def jload(v: Any, default: Any = None) -> Any:
    if v is None or v == "":
        return default
    try:
        return json.loads(v)
    except (TypeError, ValueError):
        return default


def jdump(v: Any) -> str:
    return json.dumps(v, ensure_ascii=False, separators=(",", ":"))


class DB:
    def __init__(self, path: Path | str):
        self.path = str(path)
        self._local = threading.local()
        c = sqlite3.connect(self.path, timeout=30)
        c.execute("PRAGMA journal_mode=WAL")
        c.executescript(SCHEMA)
        c.execute("INSERT OR REPLACE INTO meta(key, value) VALUES('schema', ?)", (str(SCHEMA_VERSION),))
        c.commit()
        c.close()

    def conn(self) -> sqlite3.Connection:
        c = getattr(self._local, "c", None)
        if c is None:
            c = sqlite3.connect(self.path, timeout=30, isolation_level=None, check_same_thread=False)
            c.row_factory = sqlite3.Row
            c.execute("PRAGMA foreign_keys=ON")
            c.execute("PRAGMA synchronous=NORMAL")
            c.execute("PRAGMA busy_timeout=30000")
            self._local.c = c
        return c

    def q(self, sql: str, args: tuple | list | dict = ()) -> list[dict[str, Any]]:
        return [dict(r) for r in self.conn().execute(sql, args).fetchall()]

    def one(self, sql: str, args: tuple | list | dict = ()) -> dict[str, Any] | None:
        r = self.conn().execute(sql, args).fetchone()
        return dict(r) if r else None

    def val(self, sql: str, args: tuple | list | dict = (), default: Any = None) -> Any:
        r = self.conn().execute(sql, args).fetchone()
        return r[0] if r and r[0] is not None else default

    def x(self, sql: str, args: tuple | list | dict = ()) -> sqlite3.Cursor:
        return self.conn().execute(sql, args)

    @contextmanager
    def tx(self) -> Iterator[sqlite3.Connection]:
        c = self.conn()
        if c.in_transaction:
            yield c
            return
        c.execute("BEGIN IMMEDIATE")
        try:
            yield c
            c.execute("COMMIT")
        except BaseException:
            c.execute("ROLLBACK")
            raise

    def get_meta(self, key: str, default: str | None = None) -> str | None:
        return self.val("SELECT value FROM meta WHERE key=?", (key,), default)

    def set_meta(self, key: str, value: str) -> None:
        self.x("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
               (key, value))
