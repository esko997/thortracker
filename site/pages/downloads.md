# Download & install

Download **1.4.0** from [GitHub Releases](https://github.com/esko997/thortracker/releases/tag/v1.4.0). Each package includes a `.sha256` checksum file.

| Device | Release asset | Setup |
| --- | --- | --- |
| Android 8+ (`arm64-v8a` / `x86_64`) | `thor-tracker-<version>.apk` | Sideload the APK; see Android below. |
| Steam Deck / x86_64 Linux | `thor-tracker-<version>-x86_64.AppImage` | `chmod +x` and run (or add to Steam). |
| ARM64 Linux / ArmadaOS *(experimental)* | `thor-tracker-<version>-aarch64.AppImage` | `chmod +x` and run (single-screen SDL3 build). |
| Brick Hammer / NextUI (`tg5040`) | `thor-tracker-<version>-brick-nextui.zip` | Extract at the SD-card root. |
| Brick Pak Store format | `ThorTracker.pak.zip` | Extract **inside** `Tools/tg5040/ThorTracker.pak/` (not SD root). |

**Before downgrading**, use **Save as…** to keep a standalone `.thor` project. Older releases may not support newer project formats. If you copy private Studio recovery files by hand, keep the base file and any adjacent `.edits` file together. The latest edits may be in that second file.

<!-- include: docs/MANUAL.md :: Install -->

<!-- include: docs/MANUAL.md :: Steam Deck -->

See the [Linux reference](/deck-reference/) for keyboard mappings, file locations and platform limits.

<!-- include: docs/MANUAL.md :: Brick Hammer / NextUI -->

<!-- include: docs/MANUAL.md :: Colour themes -->

## After installation

Start with [a first session](/getting-started/), remap buttons in [Input & controls](/controls/), or check [Troubleshooting](/troubleshooting/) if an install or audio issue comes up.
