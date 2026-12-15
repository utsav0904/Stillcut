#!/bin/sh
set -eu
cd "$(dirname "$0")/assets"
# At 12 fps the first and third seconds have 6 clear frames and 6 soft frames.
# Frames 12 through 23 are all defocused.
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=320x180:rate=12:duration=3 \
  -vf "gblur=sigma=7:enable='between(n,6,29)'" \
  -c:v libx264 -pix_fmt yuv420p -crf 14 -g 12 -bf 3 focus.mp4
ffmpeg -loglevel error -y -display_rotation 90 -i focus.mp4 -c copy rotated.mp4
# A detailed but compact UHD pattern at two different constant frame rates.
for fps in 30 60; do
  ffmpeg -loglevel error -y -f lavfi -i "testsrc=size=3840x2160:rate=$fps:duration=1" \
    -pix_fmt yuv420p -c:v libx264 -threads 4 -preset veryfast -crf 18 -bf 2 "uhd$fps.mp4"
done
