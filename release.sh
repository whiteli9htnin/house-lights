#!/usr/bin/env bash
# Publish a new version: ./release.sh 1.12 "What changed"
#  1. bumps the Android version   2. builds and signs HouseLights.apk
#  3. puts lights.htm and the APK on the controllers   4. commits, tags and makes a GitHub release
# Phones running the app see the release within 6 hours (or right away with Setup > Check now).
set -e
cd "$(dirname "$0")"
VER="$1"; NOTES="${2:-Update}"
[ -n "$VER" ] || { echo "usage: ./release.sh <version> \"notes\""; exit 1; }
CODE=$(( $(grep -o 'versionCode="[0-9]*"' android/AndroidManifest.xml | grep -o '[0-9]*') + 1 ))
sed -i "s/versionCode=\"[0-9]*\"/versionCode=\"$CODE\"/; s/versionName=\"[^\"]*\"/versionName=\"$VER\"/" android/AndroidManifest.xml
bash android/build.sh | tail -1
export MSYS_NO_PATHCONV=1
for ip in 192.168.1.235 192.168.1.120; do
  curl -s -m 30 -o /dev/null -F "data=@lights.htm;filename=/lights.htm" http://$ip/upload && curl -s -m 10 http://$ip/lights.htm | cmp -s - lights.htm && echo "$ip: app updated" || echo "$ip: not reachable, skipped"
done
curl -s -m 60 -o /dev/null -F "data=@HouseLights.apk;filename=/HouseLights.apk" http://192.168.1.235/upload && echo "APK copied to Front of House" || true
git add -A && git commit -qm "v$VER: $NOTES" && git tag "v$VER" && git push -q origin HEAD --tags
gh release create "v$VER" HouseLights.apk --title "v$VER - $NOTES" --notes "$NOTES"
