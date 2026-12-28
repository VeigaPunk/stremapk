#!/usr/bin/env bash
# Makes the videos the simulator tests play, with ffmpeg: make-media.sh OUT_DIR
set -euo pipefail
out=${1:?usage: make-media.sh OUT_DIR}
mkdir -p "$out/hls"
printf '1\n00:00:00,500 --> 00:00:58,000\nEnglish inside the file\n' > "$out/inside.srt"
printf '1\n00:00:00,500 --> 00:00:58,000\nFuera del archivo\n' > "$out/outside.srt"
video=(-f lavfi -i "testsrc2=size=640x360:rate=24:duration=60")
quiet=(-hide_banner -loglevel error -y)
encode=(-c:v libx264 -preset ultrafast -crf 30 -g 48 -pix_fmt yuv420p)
ffmpeg "${quiet[@]}" "${video[@]}" -f lavfi -i "sine=440:duration=60" -f lavfi -i "sine=880:duration=60" -i "$out/inside.srt" \
  -map 0:v -map 1:a -map 2:a -map 3:s "${encode[@]}" -c:a aac -b:a 64k -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:a:1 language=por -metadata:s:s:0 language=eng "$out/reel.mkv" &
ffmpeg "${quiet[@]}" "${video[@]}" -f lavfi -i "sine=440:duration=60" "${encode[@]}" -c:a aac -b:a 64k -movflags +faststart "$out/reel.mp4"
wait
ffmpeg "${quiet[@]}" -i "$out/reel.mp4" -c copy -f hls -hls_time 4 -hls_playlist_type vod "$out/hls/index.m3u8"
ffmpeg "${quiet[@]}" -f lavfi -i "testsrc2=size=342x513:duration=1" -frames:v 1 "$out/poster.png"
