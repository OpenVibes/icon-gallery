from __future__ import annotations

from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from icon_gallery.app import create_app
from icon_gallery.config import Settings



@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings(data=tmp_path / "data")


@pytest.fixture
def client(settings: Settings) -> TestClient:
    with TestClient(create_app(settings)) as c:
        yield c
