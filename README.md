# Thor Tracker

A controller-first chiptune and synth tracker for Android, Steam Deck / Linux and Brick Hammer (NextUI). Write patterns, shape instruments, arrange songs and export music for classic consoles, computers or the built-in Studio suite.

> **AI disclosure:** AI tools are used in the development of this project.

**[Download](https://github.com/esko997/thortracker/releases/latest) · [Documentation](https://esko997.github.io/thortracker/) · [User guide](https://esko997.github.io/thortracker/getting-started/)**

- **Hardware-accurate sound systems:** Game Boy, NES + expansions, C64 SID, Yamaha FM, Mega Drive, Sega PSG, AY/YM computers, wavetable systems and GBA/Maxmod (8 sample voices + `.xm`).
- **Built-in Studio:** Mono, Sampler/Slicer, FM, Drums, Wavetable, Pluck and Modular instruments with per-track insert pedals, shared sends, pattern automation and Android [USB MIDI (beta)](docs/USB_MIDI.md).
- **Sound and Advanced:** console-themed musical **Sound** panels (*Cartridge* look by default) and exact **Advanced** native editors share the same patch and Undo history.
- **One screen or two:** pair views on dual-screen Android handhelds (Pattern + Keyboard / Instrument), or switch views on a single screen via the `L2+R2` **Views** menu.
- **Controller-first, with touch:** spatial D-pad editing, hold-chord overlays, rebindable controls, direct touch and an Android touch controller dock.
- **Scales and microtuning:** pattern scale guides, Sketch, 500 built-in tunings and Scala `.scl` import.
- **Editable projects and exports:** `.thor` projects, offline WAV renders and native system exports.

<img src="docs/media/pattern-and-keyboard-dual-screen.png" width="620" alt="Pattern and Keyboard views on two displays">

*Pattern and Keyboard on dual displays.*

## Install

Download packages and `.sha256` checksums from [Releases](https://github.com/esko997/thortracker/releases/latest):

| Platform | Package and installation |
| --- | --- |
| Android 8+ (`arm64-v8a` / `x86_64`) | Sideload `thor-tracker-<version>.apk`. |
| Steam Deck / x86_64 Linux | `chmod +x thor-tracker-<version>-x86_64.AppImage` and run (or add to Steam). |
| Brick Hammer / NextUI (`tg5040`) | Extract `thor-tracker-<version>-brick-nextui.zip` at SD-card root; launch from **Tools**. *(Pak Store `ThorTracker.pak.zip` extracts inside `Tools/tg5040/ThorTracker.pak/`.)* |

See [Download & install](https://esko997.github.io/thortracker/downloads/) for upgrades, signing keys and storage paths. Fresh installs open a playable demo—press **Start** to listen, tap **L2+R2** for **Views**, and see [a first session](https://esko997.github.io/thortracker/getting-started/#a-first-session).

## Build from source

### Android

Requires **JDK 17**, **Android SDK platform 36**, build tools, **NDK 27.0.12077973** and **CMake 3.22.1** (`ANDROID_HOME` set; Gradle wrapper included):

```sh
./tools/build.sh assembleDebug                  # app/build/outputs/apk/debug/app-debug.apk
./tools/build.sh :core:jvmTest testDebugUnitTest
```

`tools/build.sh` requires a systemd user manager and ≥8 GiB available RAM on Linux. See [Build from source](docs/MANUAL.md#build-from-source) for environment options and release builds.

### Linux and NextUI

GitHub Actions (`.github/workflows/build.yml`) builds the Linux AppImage and ARM64 NextUI Pak. See [`deck/README.md`](deck/README.md#build-and-run) for local commands (prefer CI artifacts on memory-constrained machines).

## Documentation and support

- [User guide](https://esko997.github.io/thortracker/getting-started/) · [Input & controls](https://esko997.github.io/thortracker/controls/) · [Sound systems](https://esko997.github.io/thortracker/systems/) · [Projects & exports](https://esko997.github.io/thortracker/files/)
- [Complete manual](docs/MANUAL.md) · [Audio-engine reference](docs/AUDIO_ENGINE.md) · [Site build](site/README.md)
- [Report a bug](https://github.com/esko997/thortracker/issues/new/choose) — include version, device, sound system and repro steps.

## License

Free software under **[GPL-3.0-or-later](LICENSE)**. Third-party notices: [Source & licences](https://esko997.github.io/thortracker/licenses/).
