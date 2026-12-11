"""Turns one icon into the sizes a platform asks for."""

from __future__ import annotations

import io
import json
import zipfile
from pathlib import Path

from PIL import Image

from . import pictures

IOS = (20, 29, 40, 58, 60, 76, 80, 87, 120, 152, 167, 180, 1024)
ANDROID = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
MAC = (16, 32, 64, 128, 256, 512, 1024)
SETS = ("ios", "android", "mac", "web")


def square(path: Path, side: int = 1024) -> Image.Image:
    im = pictures.open_picture(path, side).convert("RGBA")
    if im.width != im.height:                      # keep all of it, centred
        s = max(im.size)
        sq = Image.new("RGBA", (s, s))
        sq.paste(im, ((s - im.width) // 2, (s - im.height) // 2))
        im = sq
    return im.resize((side, side), Image.Resampling.LANCZOS) if im.width != side else im


def _solid(im: Image.Image, colour: str) -> Image.Image:
    bg = Image.new("RGBA", im.size, colour)
    bg.alpha_composite(im)
    return bg.convert("RGB")


def build(path: Path, target: str, background: str = "#ffffff") -> bytes:
    big = square(path)

    def png(side: int, solid: bool = False) -> bytes:
        im = big.resize((side, side), Image.Resampling.LANCZOS) if side != big.width else big
        out = io.BytesIO()
        (_solid(im, background) if solid else im).save(out, "PNG", optimize=side <= 512)
        return out.getvalue()

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_STORED) as z:
        if target == "ios":                        # App Store icons can't be see-through
            z.writestr("AppIcon.appiconset/icon-1024.png", png(1024, True))
            z.writestr("AppIcon.appiconset/Contents.json", json.dumps({
                "images": [{"filename": "icon-1024.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}],
                "info": {"author": "icon-gallery", "version": 1}}, indent=2))
            for s in IOS:
                z.writestr(f"sizes/icon-{s}.png", png(s, True))
        elif target == "android":
            for d, s in ANDROID.items():
                z.writestr(f"res/mipmap-{d}/ic_launcher.png", png(s))
            z.writestr("play-store-512.png", png(512))
        elif target == "mac":
            for s in MAC:
                z.writestr(f"icon-{s}.png", png(s))
            out = io.BytesIO()
            big.save(out, "ICNS")
            z.writestr("icon.icns", out.getvalue())
        else:
            for s in (16, 32, 192, 512):
                z.writestr(f"icon-{s}.png", png(s))
            z.writestr("apple-touch-icon.png", png(180, True))
            out = io.BytesIO()
            big.save(out, "ICO", sizes=[(16, 16), (32, 32), (48, 48)])
            z.writestr("favicon.ico", out.getvalue())
    return buf.getvalue()
