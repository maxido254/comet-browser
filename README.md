# Comet

A fast browser and download manager for Android. Created and designed by Maxx and Knight.

## Build

**On GitHub:** push to `main`. The workflow in `.github/workflows/build.yml` builds the app and
uploads `Comet-debug-apk` under the run's Artifacts. Push a tag like `v1.0` to also attach the APK
to a GitHub Release. You can also start it by hand from the Actions tab.

**Locally:** open this folder in Android Studio (Ladybug or newer), let Gradle sync, and run on a
device or emulator (Android 8.0+). The project has no Gradle wrapper; Android Studio supplies its own.

The code was written without a compiler, so expect a few fixes on the first build, mostly
jlibtorrent method names. Check the jlibtorrent version on Maven Central first.

## Search

No server is needed: Comet sends your search to an engine you pick in Settings.

- **Comet Search** (the default) is Google's web results without the extras. **Google**, **DuckDuckGo**,
  **Bing**, **Brave Search** and a **custom address** (use `%s` where the words go) are also there.
- Suggestions while you type come from Google's public suggest service, only when Google or Comet
  Search is selected, and never in incognito.
- Quick searches in the address bar: `yt lofi`, `w mars`, `gh okhttp`, `maps pizza`, `img cats`, `g`, `ddg`.
- A real search engine of your own (its own crawler and index) needs servers. Comet is the front end.

## Ad blocker

- Starts with a built-in list, then downloads EasyList, EasyPrivacy, Peter Lowe's list and the
  AdGuard DNS filter and refreshes them every 3 days (switch off in Settings, or tap Update now).
- Blocks requests to ad, tracker and malware hosts before they are sent, hides leftover empty ad
  boxes, blocks pop-ups that open without a tap, and has a per-site "Allow ads on this site" switch.
- Limits: WebView does not tell us what kind of file a request is, so Comet applies domain rules and
  generic hiding rules, not the full filter language. Ads served from the same address as the
  content (some video sites) can't be told apart and are not blocked.

## Browser

Built on Android's WebView (the Chromium engine Chrome uses).

- Tabs, an address bar that searches or opens links, a start page, desktop site mode, dark pages.
- **Bookmarks and history.** Add a bookmark from the ⋮ menu. History records normal tabs only,
  keeps the latest 500 pages, and can be cleared.
- **Incognito tabs.** No history, no cache, hidden from screenshots and recent apps. On devices
  with a recent WebView they run in their own profile, so cookies and site data are kept apart
  from normal tabs and deleted when the last incognito tab closes. If the device can't do that,
  Comet says so when you open the first one.
- **Find in page** with match count and next/previous.
- **File uploads** from sites (`<input type="file">`), including the camera option.
- **Https upgrade:** http links open as https, and fall back to http if the site has no https.
- Tapping a file link starts a multi-connection download, with the page's cookies and referer.
- Share link, fullscreen video. Opens `http(s)` links, `magnet:` links and `.torrent` files from
  other apps, so it can be set as the default browser.

## Downloads

- Up to 32 parallel connections. **Auto-tune** starts with 4 and keeps adding connections while the
  total speed is still rising, then stops at the plateau, so it finds the best count for each server.
- Chunk size scales with the file (0.5 to 8 MB), so workers stay busy to the last byte.
- Redirects are resolved once and every chunk goes straight to the final server.
- Servers that answer 429 or 503 make workers back off instead of hammering.
- Resume after pause, crash or reboot, using a `.maxx` sidecar file. The download list itself
  also survives restarts; anything that was running comes back paused.
- **Queue.** Set how many downloads run at once (1 to 8). The rest wait and start by themselves,
  oldest first. Pause all, resume all, clear finished.
- **Torrents.** Magnet links, `.torrent` links, and `.torrent` files (open one from the Downloads
  screen, or from a file manager). libtorrent with 500 peer connections and no rate limit.
- Foreground service with a wake lock keeps downloads running with the screen off.

## Limits to know about

- Nothing can exceed your connection or the server's speed. Many servers cap connections per IP,
  so more connections stops helping past a point (8 to 16 is usual).
- Files go to the app's own Downloads folder (`Android/data/com.comet.browser/files/Download/Comet`).
- Incognito downloads are not saved in the download list across restarts.
- Not included: per-torrent file selection, scheduling, saved passwords, extensions,
  downloads from `blob:` links.

## Latest changes
- Downloads are saved to `Downloads/Comet Downloads` (the folder appears with the first finished file on Android 10+).
- File names are fixed from server headers, the link and the file's first bytes, so files keep their real extension (.mp4, .msi ...) instead of `.bin`.
- Time left is shown per download and in the notification, which has a Pause all button.
- Videos found on a page appear in a docked, non-blocking list under the page.
- Security: https-to-http redirect blocking, cookies only sent to the originating site, AI key encrypted with Android Keystore, other apps open only after a tap.

Created and designed by Maxx and Knight.
