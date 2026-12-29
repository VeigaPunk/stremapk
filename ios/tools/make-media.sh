#!/usr/bin/env bash
# Makes the videos the simulator tests play, with ffmpeg: make-media.sh OUT_DIR
set -euo pipefail
out=${1:?usage: make-media.sh OUT_DIR}
mkdir -p "$out/hls"
# A line every two seconds, numbered by when it comes, so that there is one after a jump too.
lines() { for t in $(seq 0 2 116); do printf '%d\n00:%02d:%02d,100 --> 00:%02d:%02d,900\n%s %d\n\n' $((t / 2 + 1)) $((t / 60)) $((t % 60)) $((t / 60)) $((t % 60 + 1)) "$1" "$t"; done; }
lines 'English inside the file' > "$out/inside.srt"
lines 'Fuera del archivo' > "$out/outside.srt"
video=(-f lavfi -i "testsrc2=size=640x360:rate=24:duration=120")
quiet=(-hide_banner -loglevel error -y)
encode=(-c:v libx264 -preset ultrafast -crf 30 -g 48 -pix_fmt yuv420p)
ffmpeg "${quiet[@]}" "${video[@]}" -f lavfi -i "sine=440:duration=120" -f lavfi -i "sine=880:duration=120" -i "$out/inside.srt" \
  -map 0:v -map 1:a -map 2:a -map 3:s "${encode[@]}" -c:a aac -b:a 64k -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:a:1 language=por -metadata:s:s:0 language=eng "$out/reel.mkv" &
ffmpeg "${quiet[@]}" "${video[@]}" -f lavfi -i "sine=440:duration=120" "${encode[@]}" -c:a aac -b:a 64k -movflags +faststart "$out/reel.mp4"
wait
ffmpeg "${quiet[@]}" -i "$out/reel.mp4" -c copy -f hls -hls_time 4 -hls_playlist_type vod "$out/hls/index.m3u8"
ffmpeg "${quiet[@]}" -f lavfi -i "testsrc2=size=342x513:duration=1" -frames:v 1 "$out/poster.png"
