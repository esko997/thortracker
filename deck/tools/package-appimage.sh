#!/usr/bin/env bash
# Packages the release build of the SDL3 Linux frontend as dist/thor-tracker-<version>-<arch>.AppImage (+ .sha256):
# the executable with fonts/, tunings/ and the SDL3 it was linked against (deps/lib) in lib/, found via its rpath.
# Usage: deck/tools/package-appimage.sh <version> [x86_64|aarch64]
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
version=${1:?usage: package-appimage.sh <version> [x86_64|aarch64]}
arch=${2:-x86_64}
case "$arch" in
  x86_64)
    mod="."
    kn_target="linuxX64"
    runtime_name="runtime-x86_64"
    runtime_sha="2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d"
    ;;
  aarch64)
    mod="../linux-arm64"
    kn_target="linuxArm64"
    runtime_name="runtime-aarch64"
    runtime_sha="00cbdfcf917cc6c0ff6d3347d59e0ca1f7f45a6df1a428a0d6d8a78664d87444"
    ;;
  *)
    echo "unsupported arch: $arch (expected x86_64 or aarch64)" >&2
    exit 1
    ;;
esac
bin="$mod/build/bin/$kn_target/releaseExecutable"
[ -x "$bin/thortracker.kexe" ] || { echo "build releaseExecutable for $arch first ($bin/thortracker.kexe missing)" >&2; exit 1; }
[ -f "$mod/deps/lib/libSDL3.so.0" ] || { echo "$mod/deps/lib/libSDL3.so.0 missing (tools/build-sdl3.sh)" >&2; exit 1; }
app="build/AppDir-$arch"
rm -rf "$app" && mkdir -p "$app/usr/bin/lib"
cp "$bin/thortracker.kexe" "$app/usr/bin/thortracker"
cp -r "$bin/fonts" "$bin/tunings" "$app/usr/bin/"
cp -L "$mod/deps/lib/libSDL3.so.0" "$app/usr/bin/lib/"
for f in "$mod"/deps/SDL3-*/LICENSE.txt; do cp "$f" "$app/usr/bin/lib/SDL3-LICENSE.txt"; done
# hUGEDriver, binjgb (MIT: its notice must ship) and Kotlin: the same notice the Android app carries.
cp ../app/src/main/assets/NOTICE.txt "$app/usr/bin/NOTICE.txt"
cp packaging/AppRun packaging/thortracker.desktop packaging/thortracker.svg "$app/"
cp packaging/thortracker.svg "$app/.DirIcon"
chmod -R u=rwX,go=rX "$app"
chmod a+x "$app/AppRun" "$app/usr/bin/thortracker"
# appimagetool 1.9.1 (runs on x86_64 build hosts) and the AppImage runtime it embeds (type2-runtime 20251108),
# pinned by checksum (GitHub's release-asset digests) so every build uses the same bytes.
tool=build/appimagetool-1.9.1-x86_64.AppImage
runtime="build/appimage-runtime-20251108-$arch"
# Downloads beside the target: -f keeps HTTP error pages out, and a failure leaves nothing behind.
fetch() { # url sha256 dest
  [ -f "$3" ] && return 0
  curl -sSfL --retry 5 --retry-all-errors -o "$3.part" "$1"
  echo "$2  $3.part" | sha256sum -c --quiet
  mv "$3.part" "$3"
}
fetch https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage \
  ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0 "$tool"
fetch "https://github.com/AppImage/type2-runtime/releases/download/20251108/$runtime_name" \
  "$runtime_sha" "$runtime"
chmod +x "$tool"
mkdir -p ../dist
out="../dist/thor-tracker-$version-$arch.AppImage"
# Run the tool without FUSE (CI runners and containers often lack it).
APPIMAGE_EXTRACT_AND_RUN=1 ARCH="$arch" "$tool" --no-appstream --runtime-file "$runtime" \
  --mksquashfs-opt -processors --mksquashfs-opt 2 "$app" "$out"
(cd ../dist && sha256sum "thor-tracker-$version-$arch.AppImage" > "thor-tracker-$version-$arch.AppImage.sha256")
echo "packaged $out"
