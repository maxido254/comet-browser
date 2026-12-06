# Maxx Download Manager for Android

A fast download manager: multi-connection HTTP downloads and magnet-link torrents.

## Build

1. Open this folder in Android Studio (Ladybug or newer).
2. Let Gradle sync. Check the jlibtorrent version on Maven Central first.
3. Run on a device or emulator (Android 8.0+).

This project was written without a compiler or network access, so expect to fix a
small number of compile errors on first sync, mostly jlibtorrent method names.

## What makes it fast

- 16 parallel connections by default (slider goes to 32), each on its own TCP connection.
- Small chunks in a shared queue, so every connection stays busy until the last byte.
- Resume after pause, crash or reboot, using a `.maxx` sidecar file.
- Torrents use libtorrent with 500 peer connections and no rate limit.
- Foreground service with a wake lock keeps downloads running with the screen off.

## Limits to know about

- Nothing can exceed your connection or the server's speed. Many servers cap
  connections per IP, so more connections stops helping past a point (8 to 16 is usual).
- Files go to the app's own Downloads folder. To save to the public Downloads folder,
  copy finished files with MediaStore.
- Not included yet: queue and scheduling, browser link capture, `.torrent` files,
  per-torrent file selection, download from sites that need a login.

## Browser

Maxx is also a browser, built on Android's WebView (the same Chromium engine as Chrome).

- Tabs, an address bar that searches or opens links, and a start page.
- Tapping any file link starts a multi-connection download. The page's cookies and
  referer are passed along, so downloads from logged-in sites work.
- Magnet links start a torrent.
- Can be chosen as the default browser, opens `magnet:` links from other apps, and
  accepts links shared to it from other apps.
- Blocks a built-in list of common ad and tracking hosts (not a full filter list).
- Desktop site mode, share link, clear browsing data, fullscreen video.

Not included yet: incognito tabs, bookmarks, history screen, saved passwords,
extensions, file upload dialogs, downloads from `blob:` links.
