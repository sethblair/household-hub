#!/bin/bash
# Builds Household.app on this Mac and puts it in your own Applications folder. Needs Apple's command line tools.
set -euo pipefail
cd "$(dirname "$0")"
xcrun --find swiftc >/dev/null 2>&1 || { echo "Install Apple's command line tools first: xcode-select --install"; exit 1; }
app=build/Household.app
rm -rf "$app"; mkdir -p "$app/Contents/MacOS"
cp Info.plist "$app/Contents/Info.plist"
xcrun swiftc -O -swift-version 5 -parse-as-library -target "$(uname -m)-apple-macos14.0" -o "$app/Contents/MacOS/Household" Sources/*.swift
codesign --force --sign - "$app"
mkdir -p "$HOME/Applications"
osascript -e 'if application id "app.householdhub.mac" is running then tell application id "app.householdhub.mac" to quit' >/dev/null 2>&1 || true
rm -rf "$HOME/Applications/Household.app"
cp -R "$app" "$HOME/Applications/"
open "$HOME/Applications/Household.app"
echo "Household is open. It is in the Applications folder inside your home folder."
