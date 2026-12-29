#!/usr/bin/env bash
# Runs ENGINE_TEST (built from ios/Torrent) against a seeder and a tracker on this machine.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
test_binary=${1:?usage: test-engine.sh ENGINE_TEST}
work=$(mktemp -d)
trap 'kill $(jobs -p) 2>/dev/null; rm -rf "$work"' EXIT
mkdir "$work/show"
head -c 60000000 /dev/urandom > "$work/show/a-movie.mp4"
head -c 3000000 /dev/urandom > "$work/show/b-extra.srt"
tracker=http://127.0.0.1:8791/announce
python3 "$here/fixture/tracker.py" 8791 &
for _ in $(seq 50); do curl -s -o /dev/null http://127.0.0.1:8791/ && break; sleep 0.1; done
"$test_binary" seed "$work/show" "$tracker" > "$work/hash" &
for _ in $(seq 100); do [[ -s $work/hash ]] && break; sleep 0.1; done
sleep 1
"$test_binary" read "$(cat "$work/hash")" 0 "$tracker" "$work/show/a-movie.mp4"
