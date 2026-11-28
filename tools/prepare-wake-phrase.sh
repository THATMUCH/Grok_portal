#!/usr/bin/env bash
# Optional: lets everyone wake the device with a phrase of their own, without training anything. Downloads a
# small Vosk speech model, verifies it and unpacks it into third_party/vosk/assets/; a build made afterwards
# offers "A phrase of your choice" in the menu. Without it the app only offers "Hey Muse".
#
#   ./tools/prepare-wake-phrase.sh                       French (about 40 MB, Apache 2.0)
#   ./tools/prepare-wake-phrase.sh <model> <sha256>      another small model of https://alphacephei.com/vosk/models
#
# For another model, check its licence on that page, and take the checksum from a copy you trust.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "$0")/.." && pwd)
DEST="$ROOT/third_party/vosk"
if [[ $# -eq 0 ]]; then
  NAME="vosk-model-small-fr-0.22"
  SHA="cabf6180e177eb9b3a9a9d43a437bd5e549f3a7d09525e5d69a3fed787be12ad"
elif [[ $# -eq 2 && $1 =~ ^vosk-model-[A-Za-z0-9._-]+$ && $2 =~ ^[0-9a-f]{64}$ ]]; then
  NAME=$1
  SHA=$2
else
  echo "Usage: $0 [<model name> <sha256>]" >&2
  exit 2
fi
mkdir -p "$DEST/archives"
archive="$DEST/archives/$NAME.zip"
if [[ ! -f $archive ]]; then
  echo "Downloading $NAME.zip"
  curl -fsSL --retry 3 --proto '=https' -o "$archive.part" "https://alphacephei.com/vosk/models/$NAME.zip"
  mv -- "$archive.part" "$archive"
fi
actual=$(shasum -a 256 -- "$archive" | awk '{print $1}')
if [[ $actual != "$SHA" ]]; then
  rm -f -- "$archive"
  echo "Unexpected checksum for $NAME.zip: $actual" >&2
  exit 1
fi
echo "Checksum verified: $NAME.zip ($(wc -c <"$archive" | tr -d ' ') bytes)"
rm -rf -- "$DEST/assets"
mkdir -p "$DEST/assets"
unzip -q "$archive" -d "$DEST/assets"
mv -- "$DEST/assets/$NAME" "$DEST/assets/wake-model"
# The app unpacks the model again when this changes.
printf '%s' "$NAME" >"$DEST/assets/wake-model/portal-model-name"
