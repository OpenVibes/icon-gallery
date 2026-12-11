"""Settings, all from environment variables (see server/.env.example)."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Settings:
    data: Path = Path("/data")          # database, originals, previews
    port: int = 8870
    bind: str = "0.0.0.0"
    registration: str = "closed"        # "open" lets anyone with the address make an account
    max_file_mb: int = 80               # largest picture accepted
    public_url: str | None = None       # base URL put in links for agents (default: the request's)
    session_days: int = 30
    trash_days: int = 30

    @classmethod
    def from_env(cls) -> "Settings":
        e = os.environ.get
        return cls(
            data=Path(e("ICON_GALLERY_DATA", "/data")),
            port=int(e("ICON_GALLERY_PORT", "8870")),
            bind=e("ICON_GALLERY_BIND", "0.0.0.0"),
            registration=(e("ICON_GALLERY_REGISTRATION") or "closed").lower(),
            max_file_mb=int(e("ICON_GALLERY_MAX_FILE_MB", "80")),
            public_url=(e("ICON_GALLERY_PUBLIC_URL") or "").rstrip("/") or None,
            session_days=int(e("ICON_GALLERY_SESSION_DAYS", "30")),
            trash_days=int(e("ICON_GALLERY_TRASH_DAYS", "30")),
        )
