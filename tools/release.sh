#!/usr/bin/env bash
# Publishes a release the app can update itself from (menu > Update the app).
#
# It builds from the last commit only, so that nothing local (a personal icon, a file not committed) ends up in
# the public file, and signs with your Android debug key, like your own install: keep that key safe, and private.
#
#   ./tools/release.sh                 builds, shows what would be published, asks before publishing
#   ./tools/release.sh --build-only    builds and stops
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "$0")/.." && pwd)
cd -- "$ROOT"
fail() {
  echo "$1" >&2
  exit 1
}
[[ $# -eq 0 || ($# -eq 1 && $1 == --build-only) ]] || fail "Usage: $0 [--build-only]"
[[ $(git branch --show-current) == main ]] || fail "Release from the main branch."
[[ -z $(git status --porcelain) ]] || fail "Commit or set aside your changes first."
git fetch -q origin main
[[ $(git rev-parse HEAD) == $(git rev-parse origin/main) ]] || fail "Push main first, or pull it."

repo=$(git remote get-url origin | sed -E 's#^(https://github\.com/|git@github\.com:)##; s#\.git$##')
[[ $repo =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || fail "origin is not a GitHub repository."
build=$(sed -n 's/^ *versionCode = \([0-9][0-9]*\)$/\1/p' app/build.gradle.kts)
[[ -n $build ]] || fail "versionCode not found."
tag="build-$build"
if gh release view "$tag" -R "$repo" >/dev/null 2>&1; then
  fail "$tag is already published: raise versionCode, commit and push."
fi

work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
git archive HEAD | tar -x -C "$work"
# The archives already downloaded are reused; the scripts verify their checksums.
for part in wakeword vosk; do
  if [[ -d third_party/$part/archives ]]; then
    mkdir -p "$work/third_party/$part"
    cp -R "third_party/$part/archives" "$work/third_party/$part/"
  fi
done
if [[ -f local.properties ]]; then cp local.properties "$work/"; fi
(
  cd "$work"
  ./tools/prepare-wakeword.sh
  ./tools/prepare-wake-phrase.sh
  ./gradlew --console=plain -q -PupdateRepository="$repo" :core:test :app:assembleRelease
)

out="$ROOT/build/release"
rm -rf -- "$out"
mkdir -p "$out"
cp "$work/app/build/outputs/apk/release/app-release.apk" "$out/portal-muse.apk"
(
  cd "$work"
  zip -qr "$out/licenses.zip" LICENSE NOTICE THIRD_PARTY_NOTICES.md \
    app/src/main/cpp/muse_wakeword/models/ATTRIBUTION.md \
    third_party/wakeword/*/LICENSE third_party/wakeword/executorch/THIRD_PARTY_LICENSES
)

commit=$(git rev-parse --short HEAD)
echo
echo "Release  $tag of $repo, from commit $commit"
echo "File     $out/portal-muse.apk ($(wc -c <"$out/portal-muse.apk" | tr -d ' ') bytes)"
echo "SHA-256  $(shasum -a 256 "$out/portal-muse.apk" | awk '{print $1}')"
[[ $# -eq 0 ]] || exit 0
read -r -p "Publish it for everyone? Type yes: " answer
[[ $answer == yes ]] || fail "Nothing published."
gh release create "$tag" "$out/portal-muse.apk" "$out/licenses.zip" -R "$repo" \
  --target "$(git rev-parse HEAD)" --title "Build $build" --latest \
  --notes "Unofficial build of commit $commit. Not made or endorsed by Meta. It needs your own Muse account and SDK token, and updates only an install signed with the same key. Licences: licenses.zip."
