#!/usr/bin/env bash
# Builds the signed APK and publishes it to the "releases" branch, where installed apps look for updates.
#   tools/release.sh "What changed, in one or two sentences"
# Raise versionCode and versionName in app/build.gradle.kts first. Needs keystore.properties and ANDROID_HOME.
set -euo pipefail
cd "$(dirname "$0")/.."
notes=${1:?Say what changed}
[ -f keystore.properties ] || { echo "keystore.properties is missing; phones refuse updates signed with another key" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first" >&2; exit 1; }

./gradlew :app:assembleRelease --console=plain
out=app/build/outputs/apk/release
code=$(python3 -c "import json;print(json.load(open('$out/output-metadata.json'))['elements'][0]['versionCode'])")
name=$(python3 -c "import json;print(json.load(open('$out/output-metadata.json'))['elements'][0]['versionName'])")
[ -f "$out/app-release.apk" ] || { echo "The APK is not signed" >&2; exit 1; }

work=$(mktemp -d)
trap 'git worktree remove --force "$work" 2>/dev/null || true' EXIT
if git fetch -q origin releases 2>/dev/null; then
    git worktree add -q --detach "$work" FETCH_HEAD
    last=$(python3 -c "import json;print(json.load(open('$work/version.json'))['versionCode'])")
    [ "$code" -gt "$last" ] || { echo "versionCode $code is not above the published $last" >&2; exit 1; }
else
    git worktree add -q --detach "$work"
    git -C "$work" checkout -q --orphan releases-first
    git -C "$work" rm -rfq .
fi
# Phones that were offered an earlier version still ask for its file, so the last three stay.
ls "${work:?}"/pureflow-*.apk 2>/dev/null | sort -V | head -n -3 | xargs -r rm -f
cp "$out/app-release.apk" "$work/pureflow-$name.apk"
cp "$out/app-release.apk" "$work/PureFlow.apk" # a link that stays the same, for new phones
python3 - "$work" "$code" "$name" "$notes" <<'PY'
import hashlib, json, sys
folder, code, name, notes = sys.argv[1:]
file = f"pureflow-{name}.apk"
digest = hashlib.sha256(open(f"{folder}/{file}", "rb").read()).hexdigest()
with open(f"{folder}/version.json", "w", encoding="utf-8") as f:
    json.dump({"versionCode": int(code), "versionName": name, "file": file, "sha256": digest, "notes": notes}, f, indent=2, ensure_ascii=False)
PY
git -C "$work" add -A -f
git -C "$work" commit -qm "Release $name" ${RELEASE_TRAILER:+-m "$RELEASE_TRAILER"}
git -C "$work" push origin HEAD:refs/heads/releases
echo "Published $name. Phones offer it within the hour."
