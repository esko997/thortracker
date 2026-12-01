#!/usr/bin/env bash
# Builds SDL3 from its official release tarball into deck/deps (headers in deps/SDL3-<version>/include, the shared
# library in deps/lib), so the Deck frontend links against and bundles the same SDL3. Needs cmake, a C compiler and
# the development headers of SDL's Linux backends (see .github/workflows/build.yml for the Ubuntu package list).
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
target_dir=${1:-.}
mkdir -p "$target_dir"
target_dir=$(cd "$target_dir" && pwd)
version=3.2.18
# Built outside the repository: SDL's source includes an Android sample project (with its own Gradle wrapper).
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
# Downloaded to a file first so a failed or partial download stops here instead of reaching tar.
curl -sSfL --retry 5 --retry-all-errors -o "$work/sdl.tar.gz" \
  "https://github.com/libsdl-org/SDL/releases/download/release-$version/SDL3-$version.tar.gz"
tar xzf "$work/sdl.tar.gz" -C "$work"
cmake -S "$work/SDL3-$version" -B "$work/build" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$work/install" \
  -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TESTS=OFF -DSDL_TEST_LIBRARY=OFF -DSDL_EXAMPLES=OFF \
  -DSDL_WAYLAND=ON -DSDL_X11=ON -DSDL_PIPEWIRE=ON -DSDL_PULSEAUDIO=ON -DSDL_ALSA=ON -DSDL_HIDAPI=ON
cmake --build "$work/build"
cmake --install "$work/build"
# Only now replace the previous build, so a failed download or build leaves it usable.
rm -rf "$target_dir/deps/lib" "$target_dir/deps/SDL3-$version" && mkdir -p "$target_dir/deps/lib" "$target_dir/deps/SDL3-$version"
cp -r "$work/install/include" "$target_dir/deps/SDL3-$version/include"
cp "$work/SDL3-$version/LICENSE.txt" "$target_dir/deps/SDL3-$version/LICENSE.txt"
cp -L "$work/install/lib/libSDL3.so.0" "$target_dir/deps/lib/libSDL3.so.0"
ln -sf libSDL3.so.0 "$target_dir/deps/lib/libSDL3.so"
echo "SDL3 $version built into $target_dir/deps"
