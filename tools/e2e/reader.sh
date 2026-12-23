#!/bin/bash
# Reads PATH from the local MediaMTX for as long as it is published, straight from the server (not
# through netimpair), and keeps every stretch as its own segment: OUT.N.ts plus OUT.segments.tsv
# with the wall-clock time each one started. tools/e2e/analyze.py turns that into what a viewer saw.
path=$1; out=$2; n=0
rm -f "$out".*.ts
echo -e "n\tstart_epoch" > "$out.segments.tsv"
trap 'kill $pid 2>/dev/null; exit 0' TERM INT
while true; do
  start=$(date +%s.%N); rm -f "$out.$n.ts"
  ffmpeg -hide_banner -loglevel warning -rtsp_transport tcp -i "rtsp://127.0.0.1:8554/$path" -map 0 -c copy -f mpegts -y "$out.$n.ts" &
  pid=$!; wait $pid
  if [ -s "$out.$n.ts" ]; then echo -e "$n\t$start" >> "$out.segments.tsv"; n=$((n+1)); fi
  sleep 0.2
done
