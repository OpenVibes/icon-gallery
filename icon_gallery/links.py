"""Signed, expiring picture links, for agents and other places that can't send a session.

``/m/<user>.<expires>.<signature>/<item>/<name>``. The signature covers the account's link_epoch, so
changing the password or signing out everywhere voids old links at once.
"""

from __future__ import annotations

import base64
import hmac
import secrets
import time
from typing import Any
from urllib.parse import quote

from .db import DB, NotFound

TTL = 12 * 3600


class LinkSigner:
    def __init__(self, db: DB):
        self.db = db
        raw = db.get_meta("link_secret")
        if not raw:
            raw = secrets.token_hex(32)
            db.set_meta("link_secret", raw)
        self.secret = bytes.fromhex(raw)

    def _sig(self, uid: str, epoch: int, exp: int, item: str) -> str:
        mac = hmac.new(self.secret, f"{uid}.{epoch}.{exp}.{item}".encode(), "sha256").digest()
        return base64.urlsafe_b64encode(mac[:18]).decode().rstrip("=")

    def path(self, user: dict[str, Any], item: dict[str, Any], ttl: int = TTL) -> str:
        exp = int(time.time()) + ttl
        return f"/m/{user['id']}.{exp}.{self._sig(user['id'], user['link_epoch'], exp, item['id'])}/{item['id']}/{quote(item['filename'], safe='')}"

    def verify(self, token: str, item_id: str) -> dict[str, Any]:
        """The account a link belongs to, or NotFound."""
        try:
            uid, exp_s, sig = token.split(".")
            exp = int(exp_s)
        except ValueError:
            raise NotFound("This link isn't valid.") from None
        u = self.db.one("SELECT * FROM users WHERE id=?", (uid,))
        if not u or u["disabled"] or exp < time.time() or \
                not hmac.compare_digest(sig.encode(), self._sig(uid, u["link_epoch"], exp, item_id).encode()):
            raise NotFound("This link has expired.")
        return u
