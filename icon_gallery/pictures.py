"""Reading pictures: what they are, previews, colours, and a first guess at which kind they belong to."""

from __future__ import annotations

import colorsys
import io
import re
import threading
import warnings
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

from PIL import Image, ImageOps

from .db import Invalid

try:
    import pillow_heif

    pillow_heif.register_heif_opener()
except ImportError:  # HEIC photos just aren't accepted then
    pass

MAX_PIXELS = 120_000_000
Image.MAX_IMAGE_PIXELS = MAX_PIXELS
PREVIEWS = {"s": 560, "l": 1800}
_FORMATS = {
    "PNG": ("png", "image/png"), "JPEG": ("jpg", "image/jpeg"), "MPO": ("jpg", "image/jpeg"),
    "WEBP": ("webp", "image/webp"), "GIF": ("gif", "image/gif"), "AVIF": ("avif", "image/avif"),
    "HEIF": ("heic", "image/heic"), "ICO": ("ico", "image/x-icon"), "ICNS": ("icns", "image/icns"),
    "BMP": ("bmp", "image/bmp"), "TIFF": ("tif", "image/tiff"),
}
# big pictures take a lot of memory, so only a couple are decoded at once
_decode = threading.BoundedSemaphore(2)


@dataclass
class Picture:
    ext: str
    mime: str
    width: int
    height: int
    alpha: bool = False
    hole: bool = False            # see-through in the middle: something to put a picture behind
    animated: bool = False
    palette: list[tuple[str, float]] = field(default_factory=list)
    colors: list[str] = field(default_factory=list)


# ------------------------------------------------------------------ SVG

_NUM = re.compile(r"^\s*([\d.]+)")


def check_svg(data: bytes) -> tuple[str, int, int]:
    """(text, width, height) for a safe SVG, or Invalid. Nothing that runs, loads or links is let in."""
    try:
        text = data.decode("utf-8-sig")
    except UnicodeDecodeError:
        raise Invalid("That SVG isn't saved as UTF-8.") from None
    if "<!entity" in text.lower():
        raise Invalid("SVGs with entities aren't accepted.")
    try:
        root = ET.fromstring(text)
    except ET.ParseError as e:
        raise Invalid(f"That SVG is broken: {e}") from None
    if root.tag.rsplit("}", 1)[-1] != "svg":
        raise Invalid("That isn't an SVG picture.")
    for el in root.iter():
        tag = str(el.tag).rsplit("}", 1)[-1].lower()
        if tag in ("script", "foreignobject", "iframe", "embed", "object", "handler"):
            raise Invalid(f"That SVG contains <{tag}>, which isn't accepted.")
        if tag == "style" and re.search(r"@import|url\(\s*['\"]?(?!#)", el.text or "", re.I):
            raise Invalid("That SVG's styles load something from elsewhere.")
        for k, v in el.attrib.items():
            name, val = k.rsplit("}", 1)[-1].lower(), v.strip()
            if name.startswith("on"):
                raise Invalid("That SVG contains scripts, which aren't accepted.")
            if name in ("href", "src") and not val.startswith("#") and tag != "a" and \
                    not re.match(r"data:image/(png|jpe?g|webp|gif);base64,", val, re.I):
                raise Invalid("That SVG loads something from elsewhere.")
            if name == "href" and tag == "a":
                raise Invalid("That SVG contains links, which aren't accepted.")
            if re.search(r"url\(\s*['\"]?(?!#)", val, re.I):
                raise Invalid("That SVG loads something from elsewhere.")
    w = h = 0.0
    vb = re.split(r"[\s,]+", (root.get("viewBox") or "").strip())
    try:
        if len(vb) == 4:
            w, h = float(vb[2]), float(vb[3])
        else:
            w, h = (float(_NUM.match(root.get(k) or "").group(1)) for k in ("width", "height"))  # type: ignore[union-attr]
    except (AttributeError, ValueError):
        w = h = 512.0
    if not (0 < w < 1e6 and 0 < h < 1e6) or not 1 / 20 <= w / h <= 20:
        raise Invalid("That SVG's size doesn't make sense.")
    return text, max(1, round(w)), max(1, round(h))


def render_svg(data: bytes, longest: int) -> Image.Image:
    import resvg_py

    text, w, h = check_svg(data)
    k = longest / max(w, h)
    try:
        png = resvg_py.svg_to_bytes(svg_string=text, width=max(1, round(w * k)), height=max(1, round(h * k)))
        return Image.open(io.BytesIO(bytes(png))).convert("RGBA")
    except Invalid:
        raise
    except Exception as e:
        raise Invalid(f"That SVG can't be drawn: {e}") from None


# ------------------------------------------------------------------ everything else

def is_svg(path: Path) -> bool:
    with open(path, "rb") as f:
        head = f.read(2048).lstrip(b"\xef\xbb\xbf \t\r\n").lower()
    return head.startswith(b"<svg") or (head.startswith((b"<?xml", b"<!--", b"<!doctype svg")) and b"<svg" in head)


def open_picture(path: Path, longest: int | None = None) -> Image.Image:
    """The picture, right way up, as RGB or RGBA. ``longest`` is only a hint for drawing SVGs."""
    if is_svg(path):
        return render_svg(path.read_bytes(), longest or 2048)
    try:
        with warnings.catch_warnings():
            warnings.simplefilter("error", Image.DecompressionBombWarning)
            im = Image.open(path, formats=[f for f in _FORMATS if f in Image.registered_extensions().values() or f == "MPO"])
            im.load()
    except (Image.DecompressionBombError, Image.DecompressionBombWarning):
        raise Invalid(f"That picture has more than {MAX_PIXELS // 1_000_000} million pixels.") from None
    except Invalid:
        raise
    except Exception:
        raise Invalid("That isn't a picture this gallery can read (PNG, JPEG, WebP, AVIF, HEIC, GIF, SVG, ICO, ICNS, BMP, TIFF).") from None
    im.info["_format"], im.info["_frames"] = im.format, getattr(im, "n_frames", 1)
    info = dict(im.info)
    out = ImageOps.exif_transpose(im)
    out = out.convert("RGBA" if out.mode in ("RGBA", "LA", "PA") or "transparency" in out.info else "RGB")
    out.info.update(_format=info["_format"], _frames=info["_frames"])
    return out


def read(path: Path, previews: dict[str, Path] | None = None) -> Picture:
    """Everything worth knowing about a picture; also writes its WebP previews."""
    with _decode:
        svg = is_svg(path)
        if svg:
            _, w, h = check_svg(path.read_bytes())
            p = Picture("svg", "image/svg+xml", w, h)
        im = open_picture(path, 2048)
        if not svg:
            fmt = im.info["_format"]
            if fmt not in _FORMATS:
                raise Invalid("That kind of picture isn't accepted.")
            p = Picture(*_FORMATS[fmt], im.width, im.height,
                        animated=im.info["_frames"] > 1 and fmt in ("GIF", "WEBP", "AVIF"))
        for name, dst in (previews or {}).items():
            t = im.copy()
            t.thumbnail((PREVIEWS[name], PREVIEWS[name]), Image.Resampling.LANCZOS)
            t.save(dst, "WEBP", quality=84, method=4)
        small = im.copy()
        small.thumbnail((120, 120), Image.Resampling.BOX)
        small = small.convert("RGBA")
        a = small.getchannel("A")
        p.alpha = a.getextrema()[0] < 250
        if p.alpha:
            w, h = small.size
            mid = a.crop((w * 3 // 8, h * 3 // 8, max(w * 5 // 8, w * 3 // 8 + 1), max(h * 5 // 8, h * 3 // 8 + 1)))
            p.hole = mid.getextrema()[1] < 40
        p.palette = palette(small)
        p.colors = buckets(p.palette)
        return p


def palette(small: Image.Image, n: int = 8) -> list[tuple[str, float]]:
    px = [c[:3] for c in small.get_flattened_data() if c[3] > 128] if hasattr(small, "get_flattened_data") \
        else [c[:3] for c in small.getdata() if c[3] > 128]
    if not px:
        return []
    strip = Image.new("RGB", (len(px), 1))
    strip.putdata(px)
    q = strip.quantize(n, method=Image.Quantize.MEDIANCUT)
    pal = q.getpalette() or []
    merged: list[list] = []
    for count, i in sorted(q.getcolors() or [], reverse=True):
        c = tuple(pal[i * 3:i * 3 + 3])
        near = next((m for m in merged if sum((x - y) ** 2 for x, y in zip(m[0], c)) < 900), None)
        if near:
            near[1] += count
        else:
            merged.append([c, count])
    merged.sort(key=lambda m: -m[1])
    return [("#%02x%02x%02x" % m[0], round(m[1] / len(px), 3)) for m in merged[:6]]


COLORS = ("red", "orange", "yellow", "green", "teal", "blue", "purple", "pink", "brown", "black", "grey", "white")


def bucket(hexc: str) -> str:
    r, g, b = (int(hexc[i:i + 2], 16) / 255 for i in (1, 3, 5))
    h, l, s = colorsys.rgb_to_hls(r, g, b)
    h *= 360
    chroma = max(r, g, b) - min(r, g, b)
    if l < 0.13 or (l < 0.2 and chroma < 0.12):
        return "black"
    if chroma < 0.1:
        return "white" if l > 0.82 else "grey"
    if l > 0.94:
        return "white"
    if 12 <= h < 50 and l < 0.42 and chroma < 0.6:
        return "brown"
    for top, name in ((14, "red"), (42, "orange"), (68, "yellow"), (160, "green"), (195, "teal"), (255, "blue"),
                      (295, "purple"), (342, "pink")):
        if h < top:
            return name
    return "red"


def buckets(pal: list[tuple[str, float]]) -> list[str]:
    total: dict[str, float] = {}
    for c, share in pal:
        total[bucket(c)] = total.get(bucket(c), 0) + share
    ranked = sorted(total, key=lambda k: -total[k])
    return [k for i, k in enumerate(ranked) if i == 0 or total[k] >= 0.07]


# ------------------------------------------------------------------ guessing

_ICON_SIDES = {16, 20, 24, 29, 32, 36, 40, 48, 58, 60, 64, 72, 76, 80, 87, 96, 120, 128, 144, 152, 167, 180, 192, 256, 432, 512, 1024}


def guess_kind(p: Picture, filename: str) -> str:
    name, square = filename.lower(), abs(p.width / p.height - 1) < 0.02
    if square and (p.ext in ("ico", "icns", "svg") or p.width in _ICON_SIDES or
                   re.search(r"icon|launcher|logo", name)):
        return "icon" if not p.hole or "icon" in name else "frame"
    if p.hole or re.search(r"frame|bezel|mockup|border", name):
        return "frame"
    long, short = max(p.width, p.height), min(p.width, p.height)
    ratio = long / short
    if "wallpaper" in name or (not p.alpha and long >= 1600 and short >= 800 and
                               any(abs(ratio - r) < 0.03 for r in (16 / 9, 16 / 10, 18 / 9, 19 / 9, 19.5 / 9, 20 / 9, 21 / 9))):
        return "wallpaper"
    return "image"


def guess_platform(filename: str) -> str:
    name = filename.lower()
    if re.search(r"ic_launcher|mipmap|android|play.?store", name):
        return "android"
    if re.search(r"appicon|\bios\b|iphone|ipad|[-_]ios|ios[-_]", name):
        return "ios"
    if name.endswith(".icns") or "macos" in name:
        return "mac"
    return "web" if "favicon" in name else ""


def nice_title(filename: str) -> str:
    stem = Path(filename).stem
    t = re.sub(r"[-_\s]+", " ", stem).strip()
    return (t[:1].upper() + t[1:])[:120] or "Untitled"
