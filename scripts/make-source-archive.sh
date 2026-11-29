#!/usr/bin/env bash
# Run from the matching clean release revision; use HEAD to audit before tagging.
set -euo pipefail
export TZ=UTC LC_ALL=C
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"
source scripts/pinned-sources.sh
ref=${1:?Usage: scripts/make-source-archive.sh <release-tag-or-HEAD> [output-directory]}
revision=$(git rev-parse --verify "$ref^{commit}")
[[ $revision == "$(git rev-parse HEAD)" ]] || { echo 'Check out the requested revision first' >&2; exit 1; }
version=$(git show "$revision:android/app/build.gradle.kts" | awk -F'"' '/^ *versionName = "/{print $2}')
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && ( $ref == HEAD || $ref == "v$version" ) ]] || exit 2
out=$(realpath -m "${2:-$ROOT/dist}"); mkdir -p "$out" "$ROOT/build"
name=Stremapk-$version; file="$out/$name-source.tar.gz"; receipt="$ROOT/build/source-archive.receipt"
tmp=$(mktemp -d "$ROOT/build/source-archive.XXXXXXXX"); pending=$(mktemp "$out/.source.XXXXXXXX"); trap 'rm -rf "$tmp"; rm -f "$pending"' EXIT
# Cache identity includes the exact committed project tree. A cache hit rechecks
# the complete compressed bytes, not just the release filename or size.
if [[ -f $file && -f $receipt ]] && read -r previous expected < "$receipt" && [[ $previous == "$revision" ]] && [[ $(sha256sum < "$file" | cut -d' ' -f1) == "$expected" ]]; then
  echo "$expected  $file"; exit 0
fi
pkg="$tmp/$name"; mkdir -p "$pkg/sources/stremio-web" "$pkg/sources/stremio-core"
git archive "$revision" | tar -x -C "$pkg"
source_tar stremio-web "$WEB_PIN" "$WEB_TREE" "${STREMIO_WEB_SOURCE:-}" | tar -x -C "$pkg/sources/stremio-web"
source_tar stremio-core "$CORE_PIN" "$CORE_TREE" "${STREMIO_CORE_SOURCE:-}" | tar -x -C "$pkg/sources/stremio-core"
python3 "$pkg/scripts/archive-dependencies.py" "$pkg/scripts/source-inputs.tsv" "$ROOT/build/source-downloads" "$pkg/sources/dependencies"
printf '%s\n' "$revision" > "$pkg/SOURCE_REVISION"
tar -C "$tmp" --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner --mode='u+rwX,go+rX,go-w' -cf - "$name" | gzip -n -1 > "$pending"
sum=$(sha256sum < "$pending" | cut -d' ' -f1)
mv -fT "$pending" "$file"; printf '%s %s\n' "$revision" "$sum" > "$tmp/receipt"; mv -fT "$tmp/receipt" "$receipt"
echo "$sum  $file"
