"""The FastAPI app: REST API under /api/v1, the web app at /app/, MCP at /mcp."""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager, suppress
from pathlib import Path
from typing import AsyncIterator

import anyio
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from starlette.routing import Route

from . import __version__
from .auth import Auth
from .config import Settings
from .db import DB, GalleryError
from .guard import Guard
from .links import LinkSigner
from .mcp_tools import create_mcp
from .routes_auth import router as auth_router
from .routes_gallery import router as gallery_router
from .store import Store

WEB = Path(__file__).parent / "web"


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    settings.data.mkdir(parents=True, exist_ok=True)
    db = DB(settings.data / "gallery.sqlite")

    @asynccontextmanager
    async def lifespan(a: FastAPI) -> AsyncIterator[None]:
        async def sweep() -> None:
            while True:
                await anyio.to_thread.run_sync(a.state.store.purge_trash)
                await asyncio.sleep(3600)

        task = asyncio.create_task(sweep())
        async with a.state.mcp.session_manager.run():
            yield
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task

    app = FastAPI(title="Icon Gallery", version=__version__, docs_url="/api/docs", redoc_url=None,
                  openapi_url="/api/openapi.json", lifespan=lifespan)
    app.state.settings = settings
    app.state.db = db
    app.state.auth = Auth(db, settings.registration, settings.session_days)
    app.state.store = Store(db, settings.data, settings.max_file_mb, settings.trash_days)
    app.state.links = LinkSigner(db)
    app.include_router(auth_router)
    app.include_router(gallery_router)
    app.state.mcp, mcp_asgi = create_mcp(app)
    for path in ("/mcp", "/mcp/"):
        app.router.routes.append(Route(path, endpoint=mcp_asgi, methods=["GET", "POST", "DELETE"], include_in_schema=False))

    @app.exception_handler(GalleryError)
    async def _err(_: Request, e: GalleryError) -> JSONResponse:
        return JSONResponse({"error": {"code": e.code, "message": e.message, **e.extra}}, status_code=e.status)

    app.add_middleware(Guard, fastapi_app=app)

    @app.middleware("http")
    async def _headers(request: Request, call_next):  # type: ignore[no-untyped-def]
        r = await call_next(request)
        r.headers.setdefault("X-Content-Type-Options", "nosniff")
        r.headers.setdefault("Referrer-Policy", "no-referrer")
        if request.url.path.startswith("/app"):
            r.headers.setdefault("Cache-Control", "no-cache")
        if not request.url.path.startswith("/api/docs"):
            r.headers.setdefault("Content-Security-Policy",
                                 "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                                 "img-src 'self' data: blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        return r

    @app.get("/api/v1/health")
    def health() -> dict:
        return {"status": "ok", "app": "icon-gallery", "version": __version__}

    @app.get("/", include_in_schema=False)
    @app.get("/app", include_in_schema=False)
    def home() -> RedirectResponse:
        return RedirectResponse("/app/")

    app.mount("/app", StaticFiles(directory=WEB, html=True), name="web")
    return app
