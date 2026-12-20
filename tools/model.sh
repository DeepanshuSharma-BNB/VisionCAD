#!/usr/bin/env bash
# Exact LiteRT conversion of MiDaS v2.1 Small. See the bundled license.
set -eu
asset=app/src/main/assets/midas_small_256_fp16.tflite
sha=bec9bce704789e504ec306196fcb0aabe90fd25c2b9d7db382339741950890ca
if [[ -f "$asset" ]] && echo "$sha  $asset" | sha256sum -c -; then exit 0; fi
trap 'rm -f -- "$asset.part"' EXIT
curl -fsSL --retry 3 --max-time 180 --proto '=https' \
  "https://huggingface.co/litert-community/MiDaS-small/resolve/60029dd423757afaed8f7a38fb4042b105ca1f6e/midas_small_256_fp16.tflite" -o "$asset.part"
echo "$sha  $asset.part" | sha256sum -c -
mv "$asset.part" "$asset"
