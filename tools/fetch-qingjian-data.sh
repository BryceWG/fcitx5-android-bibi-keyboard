#!/usr/bin/env bash
# Fetch the pinned qingjian 0.4.1 product data used by the built-in input method.
# The files stay out of git; their hashes are pinned so releases are reproducible.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/lib/qingjian/data"
apk="$out/.qingjian-0.4.1-android-arm64.apk"
url="https://github.com/qingjian-team/qingjian/releases/download/v0.4.1/qingjian-0.4.1-android-arm64.apk"
apk_sha="2f01ba67817caf5a82cc3e097a3c14f6debc60f2b2d5a04fbf7488d0e8b4a8ff"

declare -A files=(
  [assets/data/dict.qj]=dict.qj
  [assets/data/english.qj]=english.qj
  [assets/data/zhangju-lite.qjm]=zhangju-lite.qjm
)
declare -A hashes=(
  [dict.qj]=34bfe8eba2f40a9ccb338c631c0337105d1392daa626f511e52c8459c831cd7e
  [english.qj]=897ef48154cd21c1683a7e621149da92f1f90727b10e379026e7ed3dc91656c9
  [zhangju-lite.qjm]=2b962f7c0d6fbae15ddaeddf8973c8279f0a610d1312ecb178dcd4e06fe8c534
)

need=0
for name in "${!hashes[@]}"; do
  if ! printf '%s  %s\n' "${hashes[$name]}" "$out/$name" | sha256sum -c --status 2>/dev/null; then
    need=1
  fi
done
if [ "$need" -eq 0 ]; then
  exit 0
fi

mkdir -p "$out"
if [ ! -f "$apk" ]; then
  curl -L --fail --retry 3 -o "$apk.part" "$url"
  printf '%s  %s\n' "$apk_sha" "$apk.part" | sha256sum -c -
  mv "$apk.part" "$apk"
fi

for src in "${!files[@]}"; do
  name=${files[$src]}
  unzip -p "$apk" "$src" > "$out/$name.part"
  printf '%s  %s\n' "${hashes[$name]}" "$out/$name.part" | sha256sum -c -
  mv "$out/$name.part" "$out/$name"
done
