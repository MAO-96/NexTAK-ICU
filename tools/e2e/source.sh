#!/bin/bash
# (Re)starts the test camera: a 30 fps test pattern with a 440 Hz tone, published to
# rtsp://127.0.0.1:8554/src.  source.sh [WxH] [h264|h265] — "stop" stops it.
rig=${E2E_RIG:-/tmp/mtx}
pidfile=$rig/source.pid
[ -f $pidfile ] && kill "$(cat $pidfile)" 2>/dev/null && sleep 0.5
[ "$1" = stop ] && exit 0
size=${1:-640x360}; codec=${2:-h264}
v="-c:v libx264 -profile:v baseline"; [ "$codec" = h265 ] && v="-c:v libx265 -x265-params log-level=error"
nohup ffmpeg -hide_banner -loglevel error -re -f lavfi -i testsrc2=size=$size:rate=30 -f lavfi -i sine=frequency=440:sample_rate=48000 \
  $v -preset ultrafast -tune zerolatency -g 60 -b:v 1500k -pix_fmt yuv420p -c:a aac -b:a 64k \
  -f rtsp -rtsp_transport tcp rtsp://127.0.0.1:8554/src > $rig/src.log 2>&1 &
echo $! > $pidfile
