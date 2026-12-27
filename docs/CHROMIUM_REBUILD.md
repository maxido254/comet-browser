# Rebuilding Comet on full Chromium

The current apps stay as they are until the new build works.

## Build machine
- x86-64, at least 100 GB free disk, 8 GB RAM minimum (more than 16 GB recommended).
- Android builds need Linux. Windows builds need Windows with Visual Studio and the Windows SDK.
- Free GitHub-hosted runners are not suited to a full Chromium build (disk space and job time limits).

Official guides (in the Chromium source): `docs/windows_build_instructions.md`, `docs/android_build_instructions.md`.

## Step 1: build plain Chromium (go / no-go)
Get depot_tools, then:

Windows:

    fetch --no-history chromium
    cd src
    gn gen out/Default
    autoninja -C out/Default chrome

Android (on Linux):

    fetch --nohooks android
    cd src
    build/install-build-deps.sh
    gclient runhooks
    gn args out/Default      # target_os = "android"  target_cpu = "arm64"
    autoninja -C out/Default chrome_public_apk

Then try signing in to Google in that build. Do not start Step 2 until you know the result: a self-built Chromium is not guaranteed to be accepted, and it has no Google API keys, so Chrome Sync will not work.

## Step 2: Comet branding
Name, icons, package ID, purple theme colours.

## Step 3: move features, one at a time
Ad blocking, downloads and torrents, video grabber, Tor windows, profiles, passwords, translate.
Chromium already covers tabs, history, bookmarks and passwords.

## Step 4: releases and updates
Signed installer and APK. Rebase on new Chromium releases regularly, or users miss security fixes.
