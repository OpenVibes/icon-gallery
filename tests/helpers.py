from __future__ import annotations

from fastapi.testclient import TestClient

OWNER = ("owner@example.com", "correct horse battery")


def register(client: TestClient, email: str = OWNER[0], password: str = OWNER[1], **extra) -> dict:
    r = client.post("/api/v1/auth/register", json={"email": email, "password": password, **extra})
    assert r.status_code == 201, r.text
    return r.json()


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}


def owner(client: TestClient) -> str:
    """Registers the owner and returns a session token."""
    return register(client)["token"]


def picture(w=64, h=64, colour="#f2b632", fmt="PNG", mode="RGB", hole=False) -> bytes:
    import io

    from PIL import Image, ImageDraw

    im = Image.new("RGBA" if hole else mode, (w, h), colour)
    if hole:
        ImageDraw.Draw(im).rectangle((w // 8, h // 8, w - w // 8, h - h // 8), fill=(0, 0, 0, 0))
    out = io.BytesIO()
    im.save(out, fmt)
    return out.getvalue()


def add(client: TestClient, token: str, name="pic.png", data: bytes | None = None, status=201, **form) -> dict:
    r = client.post("/api/v1/items", files={"file": (name, data if data is not None else picture())}, data=form, headers=auth(token))
    assert r.status_code == status, r.text
    return r.json()
