# Thor Tracker on Steam Deck / Linux

![Thor Tracker Pattern view running on Steam Deck](deck-pattern.png)

Native Kotlin/Native + SDL3 build for Steam Deck and x86_64 Linux, sharing `:core` (song model, editing, exports, painters) and the native C/C++ audio engines with Android. Displays one view at a time; switch views via the **Views** menu (**L2+R2** tap) or **R2** chords.

For release installation and Steam shortcut setup, see the [manual's Steam Deck section](../docs/MANUAL.md#steam-deck).

## Menus and files

- **Menu access:** press **Select+Start** or a mapped back grip (`L4`/`R4`/`L5`/`R5` when passed through Steam Input). **B** goes back; **Quit** exits cleanly.
- **Projects & exports:** stored in `~/ThorTracker`, browsed with the built-in D-pad file browser (no desktop file picker required in Gaming Mode). Saving defaults to the song title and confirms before overwriting.
- **Recovery and settings** live in `~/.local/share/thortracker/`. The first window autosaves `working.thor` and writes outstanding changes on Quit. A Studio sample project may also have `working.thor.edits` with the latest changes. Keep both together, or choose **Save as…** for one standalone file.
- If a file launch would replace recovered work, choose **Resume working project**, **Back up and open** or **Quit**. The second choice saves `previous.thor` before loading the file. Use **Files → Recover previous project** to restore it. A second window cannot autosave into the same recovery directory and will prompt you to save by name.
- **Tuning library:** 500 bundled tunings ship in `tunings/` beside the executable. Imported `.thorscales` packs live in `~/.local/share/thortracker/tuning-packs` (removing a pack keeps tunings already applied to songs).

## Controls

- **Mouse** on desktop Linux lets you click a cell, drag to select a block and scroll through rows. Right-click to open the app menu or go back. Use the wheel to move through entries and click to choose one.

- **Gamepad:** same bindings as Android—D-pad moves, hold **A+D-pad** edits, **B** clears, **L2+A/B** undo/redo, **Start** plays/stops, **L2+Y** loops pattern, **R2+A/B/X/Y/↑/→/↓** switches views, **L2+R2** tap opens **Views**, right-stick double-flicks jump to pattern start/end or first/last channel.
- **PC tracker keyboard (default on desktop Linux):** classic FastTracker II / Furnace feel alongside physical gamepads:
  - **Mode & transport:** `Space` toggles **Edit / Jam** mode (starts in Jam mode so stray keys audition without overwriting), `Enter` plays/stops (`Shift+Enter` / `Ctrl+Enter` from cursor), `Ctrl+L` loops pattern.
  - **Pattern entry:** two-octave QWERTY piano (`Z..M` lower, `Q..P` upper), `1` or `` ` `` enters `OFF`, `0-9` / `A-Z` enter sound, effect, and hex parameter values in Edit mode, `Delete`/`Backspace` clears, `[`/`]` (or Numpad `/` `*`) changes octave, `-`/`=` cycles entry step, `Alt+Arrows` nudges values.
  - **Navigation & blocks:** `Arrows` move, `Tab`/`Shift+Tab` switches channels, `PageUp`/`PageDown` or `Ctrl+Up/Down` jumps 16 rows, `Ctrl+Left/Right` switches orders, `Home`/`End` jumps pattern edges, `Shift+Arrows` or `Ctrl+B` selects blocks, `Ctrl+C/X/V/D/Z/Y` copy/cut/paste/duplicate/undo/redo, `Insert`/`Shift+Delete` inserts/deletes rows, `Ctrl+G` opens the pattern panel, `Ctrl+K` collapses the channel.
  - **Views, files & window:** `F1` / `Esc` opens the menu, `F2`–`F8` switch views (`Pattern` through `Help`), `F9` opens **Views**, `Ctrl+S` / `Ctrl+O` save/open, `Ctrl+=` / `-` / `0` zoom, `F11` or `Alt+Enter` toggles fullscreen (starts in a resizable `1280×800` window; Steam Deck Gaming Mode auto-fullscreens).
  - **Other views (Instrument, Song, Wave, Sketch):** `Arrows` move, `Space` taps/holds Edit, `Shift+Arrows` or `-`/`=` adjust values, `A` (hold) auditions.
  - Open **Menu → PC keyboard shortcuts** for the built-in cheat sheet, or **Menu → Keyboard mode** to switch back to legacy gamepad-emulated keyboard keys (`Z`/`X`/`A`/`S`, `Space` = Start, `Tab` = Select).

## Packaging

- `deck/tools/build-sdl3.sh` builds SDL3 3.2.18 into `deps/` (bundled in `lib/libSDL3.so.0` via `$ORIGIN/lib` rpath; built on Ubuntu 24.04 / glibc 2.39; SteamOS ships 2.41).
- `deck/tools/package-appimage.sh <version>` packages the executable, `fonts/` (Noto, SIL OFL), `tunings/` and `libSDL3.so.0` into `dist/thor-tracker-<version>-x86_64.AppImage`.

## Build and run

GitHub Actions builds and smoke-tests the `thor-tracker-appimage` artifact on every push. The packaged recovery test creates a temporary home and checks launch choices, a failed backup and an idle restart. Run `python3 deck/tools/recovery-smoke.py /path/to/tracker.AppImage` from a checkout with its examples.

### Local build

```sh
deck/tools/build-sdl3.sh
./gradlew --no-daemon --console=plain :deck:linkReleaseExecutableLinuxX64
deck/tools/package-appimage.sh <version>
```

Keep `fonts/` and `tunings/` beside the executable when running directly. Diagnostic CLI arguments: `[song.thor]`, `seconds=N`, `script=96+22,20,108` (Android key codes, 150 ms/step; `rx=V`/`ry=V` set right stick), `size=1280x800@1.5`.

## Platform-specific limits

- Use Steam's on-screen keyboard (**Steam+X**) or letter-by-letter Song editing for titles.
- The on-screen touch controller dock and USB MIDI playback are Android-only.
- SDL triangle geometry is not anti-aliased (rounded corners appear stepped).
- Back grips and trackpads are configured via Steam Input.
