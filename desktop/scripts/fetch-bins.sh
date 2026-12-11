#!/usr/bin/env bash
# Fetches aria2 (download + torrent engine), Tor and a tracker list into desktop/resources.
# Every part is optional: if one cannot be fetched the build still works and the app says so.
# usage: fetch-bins.sh win|linux
OS="$1"; DEST="$(cd "$(dirname "$0")/.." && pwd)/resources"; BIN="$DEST/bin"
mkdir -p "$BIN"; T="$(mktemp -d)"

echo "== aria2"
if [ "$OS" = win ]; then REPO=aria2/aria2; PAT='win-64bit'; FALL="https://github.com/aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0-win-64bit-build1.zip"
else REPO=abcfy2/aria2-static-build; PAT='x86_64-linux-musl_static'; FALL="https://github.com/abcfy2/aria2-static-build/releases/latest/download/aria2-x86_64-linux-musl_static.zip https://github.com/q3aql/aria2-static-builds/releases/download/v1.37.0/aria2-1.37.0-linux-gnu-64bit-build1.tar.bz2"; fi
CANDS=$(gh api "repos/$REPO/releases/latest" --jq ".assets[].browser_download_url" 2>&1 | grep -E "^https.*$PAT" | head -n2)
echo "candidates: $CANDS $FALL"
for URL in $CANDS $FALL; do
  rm -rf "$T/a" "$T/aria"; mkdir -p "$T/a"
  curl -fsSL -o "$T/aria" "$URL" || { echo "download failed: $URL"; continue; }
  case "$URL" in
    *.zip) python3 -c "import zipfile,sys;zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])" "$T/aria" "$T/a" ;;
    *.tar.bz2) tar -xjf "$T/aria" -C "$T/a" ;;
    *.tar.gz) tar -xzf "$T/aria" -C "$T/a" ;;
  esac
  F=$(find "$T/a" -type f \( -name aria2c -o -name aria2c.exe \) | head -n1)
  if [ -n "$F" ]; then cp "$F" "$BIN/"; chmod +x "$BIN"/aria2c*; echo "aria2 ok: $URL"; break; else echo "no aria2c inside $URL"; find "$T/a" | head; fi
done
[ -f "$BIN/aria2c" ] || [ -f "$BIN/aria2c.exe" ] || echo "::warning::aria2 not fetched"

echo "== trackers"
curl -fsSL -o "$DEST/trackers.txt" https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt || { echo "::warning::tracker list not fetched"; : > "$DEST/trackers.txt"; }

echo "== tor"
VER=$(curl -fsSL https://aus1.torproject.org/torbrowser/update_3/release/downloads.json 2>/dev/null | python3 -c 'import sys,json;print(json.load(sys.stdin)["version"])' 2>/dev/null)
[ "$OS" = win ] && TOS=windows || TOS=linux
for V in $VER 14.0.4 13.5.9; do
  [ -z "$V" ] && continue
  for BASE in "https://archive.torproject.org/tor-package-archive/torbrowser/$V" "https://dist.torproject.org/torbrowser/$V"; do
    if curl -fsSL -o "$T/tor.tgz" "$BASE/tor-expert-bundle-$TOS-x86_64-$V.tar.gz"; then
      mkdir -p "$T/t" && tar -xzf "$T/tor.tgz" -C "$T/t" && cp -r "$T/t/tor" "$BIN/tor" && { [ -d "$T/t/data" ] && cp -r "$T/t/data" "$BIN/data"; }
      chmod +x "$BIN"/tor/tor* 2>/dev/null
      echo "tor ok: $V"; break 2
    fi
  done
done
[ -d "$BIN/tor" ] || echo "::warning::Tor not fetched"
ls -R "$BIN" | head -40
exit 0
