#!/usr/bin/env bash
# Redraws the documentation pictures (docs/media, deck/deck-pattern.png) from the real painters, then assembles the
# animations with ffmpeg. See core/src/jvmTest/kotlin/org/thortracker/ui/cart/DocShotsTest.kt.
#
#   tools/doc-shots.sh                  # everything
#   tools/doc-shots.sh hero,views       # only pictures whose names contain these parts
#
# Set GRADLE_ARGS for extra Gradle flags (for example a larger heap). Needs ffmpeg for the GIFs.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$(pwd)
only=${1:-}
frames="$root/core/build/doc-frames"
rm -rf "$frames"
DOC_SHOTS=1 DOC_SHOTS_ROOT="$root" DOC_SHOTS_ONLY="$only" ./gradlew ${GRADLE_ARGS:-} :core:cleanJvmTest :core:jvmTest \
    --tests org.thortracker.ui.cart.DocShotsTest
[ -d "$frames" ] || exit 0
for dir in "$frames"/*/; do
    [ -f "$dir/target" ] || continue
    target=$(cat "$dir/target")
    delay=$(cat "$dir/delay")
    fps=$(awk -v d="$delay" 'BEGIN { printf "%.4f", 1000 / d }')
    # One palette for the whole animation, no dithering: the Cartridge look has few, flat colours.
    ffmpeg -loglevel error -y -framerate "$fps" -i "$dir/%03d.png" \
        -filter_complex "[0:v]split[a][b];[a]palettegen=max_colors=256:stats_mode=full[p];[b][p]paletteuse=dither=none" \
        -loop 0 "$target"
    echo "doc-gif $target"
done
