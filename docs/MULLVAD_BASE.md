# Comet on the Mullvad Browser base

Goal: a desktop Comet forked from Mullvad Browser (Firefox ESR), with stability first.

## Step 1: build it unchanged
Use the Tor Project's build system on a recent Linux machine. It can also produce Windows builds.

    git clone https://gitlab.torproject.org/tpo/applications/tor-browser-build.git
    cd tor-browser-build
    make mullvadbrowser-release-windows-x86_64

Read the README first for the required packages and user namespace setup.

Then test Google sign-in in this build. Stop here if it is refused.

## Step 2: rebrand
The code is MPL 2.0. Keep licence notices and publish changes to MPL files.
Use Comet's own name, icons and update server, not Mullvad, Tor or Firefox branding.

## Step 3: review privacy defaults
Always-private mode means sign-ins are not kept after closing. Decide whether Comet keeps that.
Changing defaults weakens Mullvad's anti-fingerprinting, so do not advertise the same protection.

## Step 4: add features one at a time
Purple theme first, then extensions, then the larger features (downloads, torrents, video).

## Stability rules
- Change as little of the upstream code as possible.
- Ship from release builds only, never alpha or nightly.
- Take each upstream security update promptly.
- Test before every release: start, restore, sign-in, download, video, update.
- Release to a few testers first and keep the previous installer for rollback.

## Android
Mullvad Browser has no Android version. Keep the current Android app until a base is chosen.
