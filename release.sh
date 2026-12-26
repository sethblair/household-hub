#!/bin/bash
# Builds and signs a release. Usage: release.sh <key folder> <output folder> ["what is new"]
# The key folder holds release.p12, password.txt, old.keystore and lineage. It must never be inside this project.
set -euo pipefail
cd "$(dirname "$0")"
keys=$1 out=$2 notes=${3:-}
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
gradle -q :hub:test :android:assembleRelease
code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' android/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/build.gradle.kts)
apk="$out/v$name/household-$name.apk"
mkdir -p "$out/v$name"
"$tools/zipalign" -f -p 4 android/build/outputs/apk/release/android-release-unsigned.apk "$apk"
# Early test builds had a throwaway key. The lineage lets tablets that have one move to the lasting key and keep their data.
"$tools/apksigner" sign --ks "$keys/old.keystore" --ks-pass pass:android --next-signer --ks "$keys/release.p12" --ks-pass "file:$keys/password.txt" \
  --lineage "$keys/lineage" --rotation-min-sdk-version 28 --v4-signing-enabled false "$apk"
if "$tools/aapt2" dump badging "$apk" | grep -q debuggable; then echo "This build can be debugged. It must not be released."; rm "$apk"; exit 1; fi
"$tools/apksigner" verify --min-sdk-version 28 "$apk"
CODE=$code NAME=$name APK=$apk NOTES=$notes python3 -c '
import hashlib, json, os
e = os.environ
data = open(e["APK"], "rb").read()
release = dict(code=int(e["CODE"]), name=e["NAME"], file="v%s/%s" % (e["NAME"], os.path.basename(e["APK"])), sha256=hashlib.sha256(data).hexdigest(), size=len(data), notes=e["NOTES"])
json.dump(release, open(os.path.join(os.path.dirname(e["APK"]), "..", "latest.json"), "w"), indent=1)'
echo "$apk"
