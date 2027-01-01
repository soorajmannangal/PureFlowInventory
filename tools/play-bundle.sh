#!/usr/bin/env bash
# Builds the signed app bundle to upload in Play Console.
#   tools/play-bundle.sh path/to/folder
# Raise versionCode in app/build.gradle.kts before each new upload. Needs keystore.properties and ANDROID_HOME.
set -euo pipefail
folder=$(realpath "${1:?Say which folder the bundle goes to}")
cd "$(dirname "$0")/.."
[ -f keystore.properties ] || { echo "keystore.properties is missing; Play accepts only bundles signed with the upload key" >&2; exit 1; }

./gradlew :app:bundlePlay --console=plain
bundle=app/build/outputs/bundle/play/app-play.aab
merged=$(find app/build/intermediates/merged_manifests/play -name AndroidManifest.xml | head -1)
! grep -q 'INSTALL_PACKAGES\|UPDATE_PACKAGES\|pureflow.app.InstallReceiver' "${merged:?The merged manifest was not found}" || { echo "The Play build still has the updater" >&2; exit 1; }
name=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' "$merged" | head -1)
mkdir -p "$folder"
cp "$bundle" "$folder/pureflow-play-$name.aab"
echo "Made $folder/pureflow-play-$name.aab"
