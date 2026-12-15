<p align="center">
  <img src="brand/icon-gallery.svg" width="104" height="104" alt="Icon Gallery icon">
</p>

<h1 align="center">Icon Gallery</h1>

<p align="center">
  <b>Hang what you love.</b><br>
  A private gallery for app icons, wallpapers, images and frames.<br>
  One small server you run, a web app and an Android app. No cloud, no telemetry.
</p>

<p align="center">
  <a href="https://openvibes.github.io/icon-gallery/"><b>Website</b></a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#android-app">Android app</a> ·
  <a href="#let-an-agent-look-through-it">For agents</a> ·
  <a href="#security">Security</a>
</p>

<p align="center"><a href="https://github.com/OpenVibes/icon-gallery/releases/latest/download/IconGallery_demo.mp4">Watch the 62-second launch film (MP4)</a></p>

<p align="center">
  <img src="docs/images/wall.jpg" alt="The gallery's wall: landscapes, app icons and empty frames hung edge to edge on a dark page">
</p>

Pictures you like end up in a downloads folder, named `final-3.png`, and you never see them again. Icon Gallery keeps them on one wall: drop them in, see each one where it belongs, and find it again by its words or its colours.

## Features

- **Takes anything.** Drag files or folders, paste a picture, or share one from your phone. PNG, JPEG, WebP, AVIF, HEIC, GIF, SVG, ICO, ICNS, BMP and TIFF, up to 80 MB each.
- **Sorts itself.** The gallery works out which are icons, wallpapers, frames or images. You can change its mind.
- **Shows it in place.** An icon on a home screen and at every size, a wallpaper behind a lock screen's clock, and a see-through frame with one of your pictures inside.
- **Finds it again.** Search by words, tag, colour, platform or collection, and copy a picture's colours with a click.
- **Gives it back.** Download the original, a zip of what you selected, or an icon as a ready-made iOS, Android, Mac or web set.
- **Forgives.** Deleted pictures wait 30 days in the trash, and an activity log says what changed and who changed it.

| | |
|---|---|
| ![An app icon shown on a phone's home screen among others](docs/images/icon-on-a-phone.jpg) | ![The same icon at seven sizes, on black and on white](docs/images/icon-every-size.jpg) |
| An icon on a home screen | The same icon at every size |
| ![A wallpaper on a phone's lock screen, behind the clock](docs/images/wallpaper.jpg) | ![A picture frame with a sunset picture placed inside it](docs/images/frame.jpg) |
| A wallpaper on a lock screen | A frame with a picture in it |

<sub>Screenshots show a demo gallery with made-up pictures.</sub>

## Quick start

You need a Linux machine with Docker and Compose v2.

1. Get the code.

   ```bash
   git clone https://github.com/OpenVibes/icon-gallery && cd icon-gallery/server
   ```

2. Build it and start it.

   ```bash
   docker compose up -d --build
   ```

3. Open `http://<server>:8870` and make an account. The first one owns the gallery, and sign-up then closes.

Pictures and the database live in the Docker volume `icon-gallery_data`.

## Settings

Every setting is optional. Copy `server/.env.example` to `server/.env` to change one.

| Variable | Default | What it does |
|---|---|---|
| `ICON_GALLERY_PORT` | `8870` | The port it listens on |
| `ICON_GALLERY_BIND` | `0.0.0.0` | The address it listens on |
| `ICON_GALLERY_REGISTRATION` | `closed` | `open` lets anyone who can reach the server make an account |
| `ICON_GALLERY_MAX_FILE_MB` | `80` | Largest picture accepted |
| `ICON_GALLERY_TRASH_DAYS` | `30` | How long a deleted picture waits in the trash |
| `ICON_GALLERY_PUBLIC_URL` | the request's | Address put into links for agents |

## Android app

A native app for Android 10 and later: browse the wall, share pictures in from any app, save or share them, set one as your wallpaper, and see an icon on a home screen. Icon sets, zip downloads, selecting several pictures and trying a picture inside a frame are only in the web app so far.

There's no ready-made APK yet, so build it on a Mac with JDK 21 and the Android SDK:

```bash
cd android && ./make-key.sh
```

```bash
./build.sh release
```

The first makes your signing key. Keep a copy of it, because every update needs the same one. The APK lands in `android/dist/`.

## Let an agent look through it

Icon Gallery has an MCP server at `/mcp`. Make a key under **Account**, which also shows the ready-made command for Claude Code:

```bash
claude mcp add --scope user --transport http icon-gallery http://<server>:8870/mcp --header "Authorization: Bearer igk_…"
```

An agent can browse, look at a picture, add one, edit its details, sort it into collections and move it to the trash. What it changes goes in the activity log.

## Security

- It speaks plain HTTP, so keep it on a private network such as Tailscale or WireGuard, never open to the internet.
- Passwords are hashed with scrypt. Sessions (`igs_`) and API keys (`igk_`) are stored only as hashes, and a key can be read-only.
- Each account sees only its own pictures.
- Nothing leaves your server: no telemetry, no outside requests.

## Development

```bash
python3 -m venv .venv && .venv/bin/pip install -e ".[test]" && .venv/bin/pytest
```

```bash
ICON_GALLERY_DATA=./data ICON_GALLERY_BIND=127.0.0.1 .venv/bin/icon-gallery serve
```

`server/deploy.sh <ssh-host>` copies the project to a server, runs the tests in the image and restarts only if they pass.

```
icon_gallery/       the server (FastAPI, SQLite) and its MCP tools
icon_gallery/web/   the web app: plain ES modules, no build step
android/            the Android app (Kotlin, Jetpack Compose)
server/             Dockerfile, Compose file, deploy script
tests/              pytest
```

## License

[MIT](LICENSE)
