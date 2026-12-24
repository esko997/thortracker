# Thor Tracker

Thor Tracker is a **controller-first chiptune and synth tracker for Android, Steam Deck / Linux and Brick Hammer (NextUI)**. Write patterns, shape instruments, arrange songs and export music for classic consoles, computers or the built-in Studio suite.

Read the **[documentation website](https://esko997.github.io/thortracker/)** for platform guides, controls, sound systems, exports and troubleshooting.

## Overview

- **Hardware-accurate sound systems:** Game Boy, NES + expansions, C64 SID, Yamaha FM, Mega Drive, Sega PSG, AY/YM computers, wavetable systems and GBA/Maxmod—each with its own channels, effects and exports.
- **Built-in Studio:** Mono, Sampler/Slicer, FM, Drums, Wavetable, Pluck and Modular instruments with per-track insert pedals, shared sends and pattern automation (plus Android USB MIDI).
- **Sound and Advanced:** musical **Sound** controls and exact **Advanced** native editors share the same patch and Undo history. See [Instrument workflow](#instrument-workflow) and the [instrument panel reference](INSTRUMENT_PANELS.md).
- **One screen or two:** pair independent editors on dual displays or switch views on one screen with the `L2+R2` **Views** menu. See [Views and displays](#views-and-displays).
- **Controller-first, with touch:** rebindable physical controls, hold-chord overlays, direct touch editing and an Android touch controller dock. See [Controller reference](#controller-reference).
- **Scales and microtuning:** pattern scale guides, Sketch phrase tools, a 500-entry tuning library and Scala `.scl` import. See [Microtuning](#microtuning-song-tuning-from-a-scala-scl-file).
- **Editable projects and exports:** `.thor` projects stay separate from WAV renders and system exports (`.uge`, `.nsf`, `.sid`, `.xm`, `.vgm`, etc.). **VGM is a register log and WAV is rendered audio—neither supplies a game driver.**
- **Free software:** GPL-3.0-or-later, with no accounts, telemetry or network access.

![Dual-screen playback: Pattern view above following the playhead, Song view below skipping parked order 03](media/hero-dual-screen-playback.gif)

*Dual-screen playback: Pattern view above, Song arrangement below.*

## Install

Install `thor-tracker-<version>.apk` from [Releases](https://github.com/esko997/thortracker/releases) (Android 8+, `arm64-v8a` / `x86_64`, package `org.thortracker`). Verify downloads with `sha256sum -c thor-tracker-<version>.apk.sha256`.

Official APKs use the Thor Tracker release key (certificate SHA-256 `d12064692cbaa5c2feecf3cf5a2d3719a088e7bafe1ffa55e1f00aeecafed469`), so updates install in place. Builds older than 0.8.4 or self-signed debug builds require a one-time uninstall first; back up projects and export your keymap beforehand, because uninstalling removes app-private recovery data and settings.

First launch opens the Game Boy demo **Thor Groove**; subsequent launches reopen your working document. Use **Menu → Files → New blank song** or **Load demo** to pick any [sound system](https://esko997.github.io/thortracker/systems/).

For Android USB MIDI tracks, see [USB MIDI](USB_MIDI.md) and the [example Shuttle Control pitch, gate, modulation and clock setup](USB_MIDI.md#eurorack-example-with-endorphines-shuttle-control).

## Converting between systems

**Menu → Files → Convert to system…** previews converting the current song to another system without modifying it until you choose **Apply conversion** and confirm the previous-project backup.

- **Check what changes.** The preview counts dropped pitched notes once per stored pattern, including unused patterns and rows beyond the pattern length. **Go to first dropped note** takes you to the original cell if it appears in the arrangement. **Changes by cause** groups the details and gives the count and first affected position where available. In a group, choose **Go to first affected cell** to inspect it. A jump leaves the preview.
- **Choose parts.** Lanes with content take priority over empty ones. If the destination has fewer lanes, open **Choose lanes to keep…**, mark the parts you need and choose **Update preview**. Remaining lanes fill automatically. Apply is blocked if the entire played arrangement would lose its pitched notes.
- **Listen first.** In **Compare pattern A/B…**, choose **A · Original** or **B · Converted**. Each switch starts the selected pattern at the current row. It can retrigger notes. **Back** stops the comparison. Your editor selections, project and Undo history stay intact.
- **Inspect the details.** Use **Read complete report** or **Save report as .txt…** to review every lane, replacement and warning. Canceling leaves the song untouched. An intervening edit invalidates the preview.
- **What transfers:** arrangement, hidden rows, unused patterns and instrument identities transfer where the target supports them. Capacity overflow blocks Apply instead of truncating. Same-family upgrades (NES → expansions, WonderSwan → Color, OPN → OPNA, compatible Sega PSG) preserve compatible sound data.
- **Cross-family approximations:** incompatible voices map to audible target presets (never empty sample/firmware banks). Pitch ranges, noise keys, effect columns, envelopes and microtuning accuracy can differ—review the report, listen and save under a new name.

## Steam Deck

Thor Tracker runs natively on Steam Deck and x86_64 Linux with one view at a time. On desktop, click a cell, drag across the grid to mark a block or use the wheel to move through rows. Right-click opens the menu or goes back one level. Click a menu item to choose it. See [`deck/README.md`](../deck/README.md) for file locations, keyboard shortcuts and platform notes.

1. In **Desktop Mode**, download `thor-tracker-<version>-x86_64.AppImage` from [Releases](https://github.com/esko997/thortracker/releases) (e.g. into `~/Applications`).
2. Make it executable and symlink a stable name so Steam's shortcut survives upgrades:
   ```sh
   cd ~/Applications
   chmod +x thor-tracker-*-x86_64.AppImage
   ln -sfn thor-tracker-<version>-x86_64.AppImage thor-tracker
   ```
3. In Steam, choose **Games → Add a Non-Steam Game to My Library…**, browse with file type set to *All Files*, pick `thor-tracker` and add it.
4. Launch it from **Gaming Mode** (Non-Steam).

To upgrade, download the new AppImage, run `chmod +x` and update the `ln -sfn` symlink. Projects and exports live in `~/ThorTracker`; settings and recovery stay outside the AppImage.

Controls match Android (**Select+Start** or a mapped back grip opens the menu, which includes **Quit**; **L2+R2** tap opens **Views**; **Steam+X** opens the on-screen keyboard on text fields).

## Brick Hammer / NextUI

The ARM64 Pak targets **Brick Hammer running NextUI (`tg5040`)**, using NextUI's SDL2 and audio libraries.

- **Manual ZIP (`thor-tracker-<version>-brick-nextui.zip`):** extract at the SD-card root so the launcher sits at `Tools/tg5040/ThorTracker.pak/launch.sh`, then launch **ThorTracker** from NextUI's **Tools**. Update by replacing `ThorTracker.pak`.
- **Pak Store ZIP (`ThorTracker.pak.zip`):** extract its contents **inside** `Tools/tg5040/ThorTracker.pak/`, not at the SD-card root.
- **Controls:** printed A/B/X/Y labels match their actions; **L2/R2** act as modifiers (tap both for **Views**); **Menu** or **Select+Start** opens the app menu; **Quit** returns to NextUI.
- **Storage & logs:** projects and exports live in `/mnt/SDCARD/ThorTunez`; settings, recovery, tuning packs and firmware live in `/mnt/SDCARD/ThorTunez/.thortracker`; logs go to `ThorTracker.txt` in NextUI's log directory.

<img src="media/brick-pattern.png" width="620" alt="Thor Groove playing in Pattern view on Brick Hammer">

*Brick Hammer screenshot.*

## Colour themes

Choose a theme in **Menu → Colour theme**:

- **Cartridge** *(default on Android and Steam Deck)* — pixel-grid look, bitmap font, framed panels and console-coloured chip displays.
- **Cartridge basic** *(default on Brick Hammer)* — same look without motion effects (idle screens do not redraw).
- **Slate**, **Paper** (light) and **Contrast** (high-contrast dark) — classic looks.

Themes apply immediately across both displays and save as a workspace preference without affecting songs, Undo or exports.

<img src="media/theme-cartridge.png" width="49%" alt="Cartridge theme showing Pattern view on a pixel grid">
<img src="media/theme-slate.png" width="49%" alt="Slate theme showing Pattern view in classic dark mode">
<img src="media/theme-paper.png" width="49%" alt="Paper theme showing Pattern view in light mode">
<img src="media/theme-contrast.png" width="49%" alt="Contrast theme showing Pattern view in high-contrast dark mode">

## View zoom

Open **Menu → Focused view zoom** for the current pane. Menus and shell touch targets keep their own sizing.

- **Cartridge** shows the pixel scale that fits the window. A second choice appears only when it changes the scale. In Pattern the preview also shows visible rows and lanes. A 640×456 window can use a 320×228 grid at 2×. Other editors still aim for at least 320×240.
- In **Pattern inspector**, choose **Auto**, **Hide** or **Show**. Show requires room for the inspector and an editable lane. **Hide pattern hints** frees the bottom strip until a status message needs it.
- **Classic looks** scale text and grid cells to 75%, 100%, 125% or 150%.

Zoom is a per-pane workspace preference (saved across restarts and display swaps; single-view on Linux). **Zoom in**, **Zoom out** and **Reset view zoom** can be bound in **Menu → Controls** (unbound by default).

<img src="media/zoom-100.png" width="49%" alt="OPL3 Pattern view in Cartridge at 100 percent">
<img src="media/zoom-75.png" width="49%" alt="OPL3 Pattern view in Cartridge at 75 percent showing more channels and rows">

## A first session

1. **Pick a song:** open **Menu → Files** and choose **New blank song**, **Open project** (`.thor`) or **Load demo**. Save your current song first if you want to keep it.
2. **Write a phrase:** open Pattern (**R2+Up**), move to a note cell and hold **A + D-pad** to set a pitch, then set its instrument field. Hold **X** to audition, **Start** to play/stop from row 00, and **Menu → Entry step** to set auto-advance. See [Pattern workflow](#pattern-workflow).
3. **Shape the sound:** open Instrument (**R2+B**), pick a compatible slot and tweak **Sound** controls while auditioning with **X** (or switch to **Advanced** for raw parameters). Press **R2+B** again to return.
4. **Arrange:** open Song (**R2+A**). Use **Repeat** to reuse a pattern, **Clone** for an independent copy, or **New** for a blank one. Set **Loop here** and use **Menu → Play from song start** to hear the full arrangement. See [Song view](#song-view-arrangement-loop-point-and-parked-orders).
5. **Save and export:** save your editable master with **Menu → Files → Save as…** (`.thor`). Check **Help → Check** for errors, then export a system format or **Export .wav…**.

Default physical bindings are shown above; check **Menu → Controls** for active mappings. On Android, tap **Menu** for app actions or the current view name for Navigation. Tap editors directly or use the on-screen controller dock. See [Views and displays](#views-and-displays).

## A quick tour

### Pattern editing on both screens

![Keyboard view on the bottom screen writing notes into Pulse 2 on the top screen](media/pattern-keyboard-write.gif)

Hold **A + D-pad** to edit cells directly, or place **Keyboard** in **Write** mode on the second screen. Channel headers display the most-used instrument in that channel's active pattern rows (ties pick the lowest slot), not the entry instrument.

### Song view: arrangement, loop point and parked orders

<img src="media/song-view-parked-order.png" width="620" alt="Song view with header fields, loop arrow at order 01, parked order 03 and order command buttons">

Song holds title, artist, tempo, loop point and the order list. **Orders reference patterns**: editing a pattern updates every order that uses it.

Use **Up/Down** to pick a header field or order; on an order, **Left/Right** picks a command and **A** runs it (or tap it directly). On **Pattern**, hold **A + Left/Right** to assign an existing pattern.

| Command | Shortcut | Result |
| --- | --- | --- |
| Repeat | `Select+Up` | Insert an order below referencing the **same** pattern |
| New | — | Insert a new empty pattern and order below |
| Clone | `Select+Y` | Copy pattern into a new independent pattern below (instrument slots stay shared) |
| Delete | `Select+Down` | Remove this order (keeps its pattern) |
| Earlier / Later | — | Move this order up or down |
| Loop here | — | Set the song's loop-return order |
| Park / Unpark | — | Exclude or include this order in song playback and export |

- **Whole-pattern copy/paste:** **Select+X** copies a pattern's played rows, length and scale guide; **Select+A** pastes into the destination pattern (affecting all orders referencing it).
- **Tempo & default scale:** **Menu → Song details / tempo** jumps straight to **Ticks per row** (hold **A+Left/Right**; lower is faster), followed by system-specific settings (such as BPM). **New patterns** sets the default scale guide for newly created patterns (**A+Left/Right** scale, **A+Up/Down** root, **B** Chromatic).
- **Parked orders:** dimmed and marked **Parked** (`‖` in Pattern). Starting playback on a parked order loops it alone. Repeat/New/Clone next to a parked order starts parked. The last playing order cannot be parked or deleted.
- **Jump & loop tracking:** inserting, moving or deleting orders updates loop/jump targets automatically. **L2+Y** is an editor-only pattern loop and never changes the song loop or exports.

### Instrument and Wave: sound design

![Wave view above editing wave 5; Instrument view below showing Wave bank sound 01](media/sound-design-wave-instrument.png)

**Instrument** edits the active system's native patches via **Sound** and **Advanced**; systems with editable wavetables also provide **Wave** (**R2+Right**). See [Instrument workflow](#instrument-workflow) and the [instrument panel reference](INSTRUMENT_PANELS.md).

### Studio: internal instruments

Choose **Files → New Studio song** (or **Load demo → Studio** for **Pocket Circuit**). Manage up to **8 tracks** via **Studio tracks and destinations…** or Pattern's **+ Track** button. All tracks share **32 instrument slots**; a blank instrument cell keeps the track's current patch, and changing a slot's type reuses that slot.

Open **Instrument / presets** to pick **Mono**, **Sampler**, **FM**, **Drums**, **Wavetable**, **Pluck** or **Modular**, load a starter preset, or copy/paste patches. **Sound** and **Advanced** edit the same patch; controls bound to `Exx`–`Zxx` display their effect letter badge. Compact `320×240` views step through parameters one at a time.

| Instrument | Main controls |
| --- | --- |
| Mono | Saw/square, cutoff, resonance, filter envelope, accent, glide, tuning, level |
| Sampler | Pitched sample playback, regions, reverse, loops, envelope, filter, up to 32 slices |
| FM | Two-operator ratios, brightness, feedback, amplitude envelope |
| Drums | Kick, snare or hat with body, snap, tone, decay, level (pitched by note) |
| Wavetable | Four editable 64-point cycles (A–D), morph, scan, attack, release, level |
| Pluck | Harmonic-to-metallic material, strike, damping, ring, release, level |
| Modular | Monophonic patch graph, 8 named macros, Performance and Build faces |

#### Sampler: Play, Chop and Shape

Select **Recording** on **Play** (or **Choose recording** on an empty slot) to import a WAV or reuse audio in the project. **Play** sets pitch/region, **Chop** defines up to **32 non-destructive slices** with zoom and marker editing, and **Shape** sets envelope, filter and loop.

- **Slicing & pitch:** notes play relative to the sample's 12-tone root note (song tuning shifts playback pitch without altering the root). `D00`–`D1F` selects the active slice per track for subsequent notes and persists until changed or switched to a different instrument.
- **Markers & replacement:** moving markers keeps slice IDs; removing a referenced slice prompts to resolve pattern commands; replacing a recording scales slice positions or refuses if a slice would collapse.
- **WAV limits & storage:** accepts mono/stereo 8/16/24-bit PCM or normalized Float32 at 8–192 kHz (unsupported formats are rejected). Caps: **20 MiB** per input WAV, **16 MiB** decoded per asset, **32 MiB** decoded per project (**64 MiB** across current/Undo/Redo). Samples embed deduplicated inside `.thor`—transfer the `.thor` file alone.

#### Bounce a pattern track to a sampler

In **Pattern**, select an order and internal track, then choose **Menu → Bounce this track to sampler…** and pick an unused Init slot (slot 01 and used/customized slots are protected).

- Renders the pattern once from row 00 with the track's inserts, gain and pan at **48 kHz stereo PCM16** (unnormalized, max ~43.69 s within the 32 MiB bank). Excludes other tracks, USB MIDI, shared returns and effect tails past the pattern end.
- Choose **Install** when finished (one Undo step; source rows stay intact). **Hide** keeps rendering in the background (**Show track bounce** reopens it). Editing the song before installing invalidates the bounce.

#### Wavetable: Play and Draw

Each patch holds four 64-point cycles (**A–D**). **Morph** (0–300: A=0, B=100, C=200, D=300; automated via `00`/`55`/`AA`/`FF`) blends adjacent cycles; **Scan rate** and **Scan depth** sweep around Morph and stop at A/D (rate 0 disables scanning).

On **Draw**, tap or drag the graph (or use Wave, Point and Height on controller) to edit a cycle without changing Morph; one drag stroke is one Undo step. Flat cycles are silent.

#### Pluck: strike and ring

Three-mode resonator: **Material** shifts upper partials from harmonic to metallic, **Strike** sets initial brightness on attack, **Ring** sets decay, **Damping** shortens upper partials and **Release** sets note-off. Ties preserve the active ring without restrike.

#### Modular: Performance and Build

**New Modular · Patchwork Bass** starts with eight mapped macros (starters also include **Krell Garden**, **Wire Cabinet** and **Feedback Lantern**). **Performance** displays the macro ribbons (drag or **A+Left/Right**; tap for automation). **Build** edits modules, cables and bindings. Each display keeps its own face, so dual-screen setups can show Performance and Build together.

- **Voice lifecycle:** one monophonic voice per track (supporting parallel oscillators and stereo routing). Ties sustain it; OFF and Stop terminate it even with looping internal envelopes.
- **Patching:** in **Build**, inspect **Send from** and **Receive at**, drag between compatible sockets (or tap to pick via menu), use **Patch map** to add/jump between modules, and use **Cables** to set amount/offset or disconnect. Removing a module cleans up its cables and macro targets in one Undo step.
- **Signal rules:** sockets distinguish audio, modulation, pitch (semitones), gates and events; audio and gates can drive modulation inputs. Filter/rate modulation uses octaves; amounts display as percentages and store in thousandths (`1000` = 100%). Instantaneous cycles are blocked—insert **Unit delay** for audio feedback; event cables delay by one sample.
- **Macros:** **Bindings** maps up to 16 continuous targets per macro with customizable **0** and **127** endpoints (reversing endpoints inverts response). Each parameter has one macro owner.
- **Limits:** up to **64 modules, 256 cables and 8 macros** per patch. Real-time playback capacity depends on the device; oversized projects stay editable and render offline to WAV without the real-time CPU cap.

| Module | Purpose |
| --- | --- |
| Note | Tracker pitch, gate, trigger, velocity and accent |
| Oscillator / Noise | Sine, saw or pulse; seeded noise |
| Filter / VCA | Resonant low-pass and amplitude control |
| Function | Triggered or looping rise/fall envelope with end-of-cycle event |
| Sample & hold | Sample an input or generate stepped/smoothed random values |
| Mixer | Blend two audio paths, invert, scale and offset |
| Unit delay | One-sample audio delay for feedback paths |
| Wavefolder / Resonator | Fold a waveform or excite a tuned ringing body |
| Output | Final stereo output (unconnected right follows left) |

#### Track strip and pedals

Open **Track strip** from **Menu**, **Views**, or Pattern's **Strip** button for the selected track's instrument shortcut, **4 serial insert slots**, gain, pan and **2 post-fader sends** (returns cannot feed each other). Use **A+Left/Right** for fine steps, **A+Up/Down** for ±10, and **L1/R1** to switch tracks.

Available pedals: **Delay** (straight/dotted/triplet sync or ms, bounded feedback), **Drive**, **Crusher**, **Reverb** and **Chorus**. **Pedal options** bypasses, reorders (preserving automation bindings) or removes a pedal.

#### Pattern automation

Studio has **4 effect columns**. `0`–`8` match the [USB MIDI commands](USB_MIDI.md) (arpeggio, pitch/expression slides, repeats, delay, echoes, velocity):

| Code | Internal-track action |
| --- | --- |
| `9xx` / `Axx` | Mono cutoff / resonance (`00`–`7F`) |
| `Bxx` | Accent strength (`00`–`7F`) |
| `C01` / `C00` | Tie final attack into next row's first note / cancel tie |
| `Dxx` | Sampler slice ID (`00`–`1F`) |
| `Exx`–`Zxx` | Bound instrument or pedal parameter on this track (`00`–`FF`) |

Bind any parameter from its instrument or strip control and use **Write** to place it in an empty effect cell. Automation drives the running track only (never mutates the saved patch or other tracks).

- **Tails & transport:** blank rows and OFF break ties. **Stop** releases notes and allows up to **8 s** of effect tails (**Panic / cut tails** silences immediately). WAV export fades tails up to 8 s, or ends hard with **Cut tails**.
- **USB MIDI (Android):** set **Destination → USB MIDI** on a track to drive external gear (inserts are inactive on USB tracks). Internal-only Studio songs support Scala tunings and WAV export; mixed USB songs disable both, and Deck/NextUI refuse playback until all tracks are internal.

### Game Boy Advance: Maxmod samples and XM

**Files → New blank song → Game Boy Advance (Maxmod)** (demo: **Prism Circuit**) provides **8 software-mixed sample voices** (no hardware PSG) with starter Pulse, Bass, Bell, Kick, Snare and Hat samples.

- **Sound & Advanced:** **Sound** sets listen key, sample mapping, volume, pan and forward loop (drag loop handles on touch). **Advanced** adds root/fine tuning, exact loop points, 96-key map, 12-point volume/pan envelopes (with sustain/loop) and OFF fadeout.
- **Sample tools:** import mono/stereo integer or float WAV (≤48 kHz, ≤16 MiB; mixed to signed 8-bit mono), generate waveforms, trim, gain, normalize, fade and resample. Samples are shared across instruments.
- **Limits:** **64 instruments**, **128 library samples**, **512 KiB** embedded PCM, ≤199 played orders, 1 effect column/lane, speed 1–31, BPM 32–255. No microtuning, ping-pong loops or XM import.
- **Effects & export:** verified XM subset (`F01`–`F1F` speed, `F20`–`FFF` BPM, decimal `Dxx`; `E4x`/`E7x` rejected—vibrato/tremolo are sine). Run **Check**, then export **`.xm`** (targets mmutil 1.10.1 / Maxmod 1.0.15) or **WAV**. The 512 KiB limit is an app cap, not a GBA RAM/CPU budget guarantee. See [AUDIO_ENGINE.md](AUDIO_ENGINE.md#game-boy-advance-maxmod-gba-maxmod).

### NES instruments: envelopes

- **Channels:** 5 (Pulse 1, Pulse 2, Triangle, Noise, DPCM), 64 shared instruments, **29,690 bytes** (`$8C00`–`$FFF9`) shared between song data and DPCM samples.
- **Envelopes:** four per-frame FamiStudio envelopes (Volume, Arpeggio, Pitch, Duty) with loop and release points (release requires a loop, volume only). Hold **A+Up/Down** to edit a step, **A+Left/Right** to carry/append steps, **B** to delete a step. Channels grey out ignored tabs (Triangle ignores volume/duty; Noise duty selects long/short noise).
- **No Wave view** (`R2+Right` notifies you). Exports: `.nsf`, FamiStudio `.txt`, `.wav`.

### NES DPCM samples

DPCM plays note-mapped delta-modulation samples (envelopes ignored; only `Fxx`, `Gxx`, `Sxx` and `Zxx` DMC level apply) sharing **16 KB** of sample memory.

- **Mapping page:** set **Key** (`A+Left/Right` jumps mapped keys, `A+Up/Down` octaves), **Sample**, **Pitch** (DMC rate `0`–`F`; `F` = 33.1 kHz), **Loop** and **Level** (`$4011` initial level). Press **A** to map, **B** to delete, **X** to audition.
- **Add samples:** load the built-in drum/bass starter kit on GM keys, or import `.wav` (converted on-device at your chosen rate) or `.dmc`. In Pattern, **A+Left/Right** steps through mapped keys; Keyboard labels mapped keys.

### NES + Sunsoft 5B

- **Channels:** 2A03 + **5B Square 1–3** (demo: *Copper Kite*). **Chip: 5B** plays true pitch `C-1`–`B-7` (FamiStudio `.txt` shows one octave higher).
- **Instruments:** volume, arpeggio, pitch, **Mixer** (tone/noise gate) and **Noise** (period 0–31) envelopes, plus **5B env** (saw, triangle or one-shot hardware envelope; auto-pitch by octave or manual).
- **Shared limits:** all three 5B squares share **one noise** and **one hardware envelope** generator—the highest sounding square wins (`ENV`/`NOISE` tags in Pattern; Check flags conflicts).
- **Effects & exports:** `Ixx`/`Jyy` set envelope period high/low byte. Exports `.nsf` (expansion bit 5), FamiStudio `.txt`, `.wav`.

### NES + VRC6

- **Channels:** 2A03 + **VRC6 Pulse 1–2** (8 duties `1/16`–`8/16`, 12-bit periods) and **VRC6 Saw** (demo: *Saw Sunrise*). Set **Chip** to 2A03 or VRC6 per slot (`B` resets to 2A03).
- **Instruments & effects:** VRC6 duty steps 0–7 (`Vxx` `00`–`07` on pulses); **Saw volume** selects Quarter ×1, Half ×2 (default) or Full ×4 (volumes >10 overflow/distort as on hardware).
- **Exports:** `.nsf` (VRC6 flag), FamiStudio `.txt`, `.wav`.

### NES + VRC7

- **Channels:** 2A03 + **VRC7 FM 1–6** (2-op FM, `C-1`–`B-7`, true sounding pitch; FamiStudio `.txt` displays one octave higher; demo: *Lantern Point*).
- **Instruments:** volume (3 dB/step), arpeggio and pitch envelopes plus **FM patch** (15 ROM patches or **Custom**; editing a ROM patch switches it to Custom).
- **Shared limits:** **one Custom patch** is shared by all 6 FM channels (starting a second Custom patch alters held notes of the first; Check warns). **Release** and **Stop** sustain are song-wide settings.
- **Effects & exports:** OFF triggers key-off release; `Pxx` detunes; `Vxx` has no effect. Exports `.nsf`, FamiStudio `.txt`, `.wav`.

### NES + N163

- **Channels:** 2A03 + **N163 1–n** (1–8 channels chosen at song creation; demo: *Wavetable Garden*). More channels reduce wave RAM (`256 − 16×n` 4-bit samples), lower the top note (8 channels cap at `A-7`) and add hardware switching whine at 7–8 channels.
- **Instruments:** **Chip: N163** keeps volume/arpeggio/pitch envelopes plus a **Wave** page: 4-bit samples (0–15, 8 = silence), wave size (multiples of 4; 16 = tuned, 32 = −1 oct, 8 = +1 oct), RAM **position**, up to 64-wave sequences (1–15 frames, loop/release) and presets.
- **Shared limits:** simultaneous channels need non-overlapping wave RAM positions (identical waves can share; Check warns on overlaps).
- **Effects & exports:** `X00` resets phase; `Pxx` detunes; `Vxx` unused. Exports `.nsf` (`$7B` bit 4), FamiStudio `.txt`, `.wav`.

### NES + FDS

- **Channels:** 2A03 + 1 **FDS** channel (`G#6` max; true pitch for 1-cycle waves; FamiStudio `.txt` offsets note numbers +24; demo: *Side B*).
- **Waves:** 64-step, 6-bit wave, up to 16-wave sequences (1–15 frames, loop/release), presets, and master volume 100/66/50/40% (100% ≈ 2.4× a 2A03 pulse).
- **Modulation:** 32 bend-counter targets (3-bit encoded), speed `0`–`4095`, depth `0`–`63`, delay, and **Auto-mod** (note frequency × `1–32 / 1–32`).
- **Effects & exports:** pulse effects (no duty) plus `Hxx` (mod depth `00`–`3F`), `Ixx`/`Jxx` (mod speed hi/lo) and `X00` (wave restart). Exports `.nsf`, FamiStudio `.txt`, `.wav`. *(Thor Tracker's player and NSF/WAV export include a fix for manual speeds with low byte `80`–`FF` that FamiStudio 4.5.3's NSF exporter misreads.)*

### NES + EPSM

- **Channels:** 2A03 + YMF288 **SSG 1–3**, **FM 1–6** (4-op stereo) and **6 rhythm drums** (Kick, Snare, Cymbal, Hi-hat, Tom, Rim; demo: *Expansion Port*). Song view sets the chip-wide FM LFO.
- **Instruments (`Chip: EPSM`):** FM (**FM** curated + **FM Expert**), SSG (Mixer, Noise `0`–`31`, **SSG env**), Rhythm (level + L/R pan), plus volume/arpeggio/pitch envelopes on FM and SSG. SSG squares share one noise and one envelope generator (`Ixx`/`Jyy` set period).
- **YM2608 rhythm ROM (required for drums):** Yamaha's 8,192-byte sample ROM (`ym2608_adpcm_rom.bin` / `ymf288_adpcm_rom.bin`, SHA-256 `53afd0fa9c62eda3e2be939e23f3adf48a2af8ad37bb1640261726c5d5adeba8`) is **not bundled** and never embedded in songs/exports. Import your own copy once via **Menu → YM2608 rhythm ROM…** (or the Rhythm page); it serves both EPSM and PC-98 OPNA and lives in app-private firmware storage (`files/firmware/` on Android, `~/.local/share/thortracker/firmware/` on Deck, `/mnt/SDCARD/ThorTunez/.thortracker/firmware/` on Brick). FM and SSG play without it.
- **Exports & level:** `.nsf`, `.wav`, and FamiStudio `.txt` (refuses manual SSG env periods other than `4000`). Headroom reservation makes EPSM quieter than plain NES; see [AUDIO_ENGINE.md](AUDIO_ENGINE.md).

### NES + MMC5

- **Channels:** 2A03 + **MMC5 Pulse 1–2** (play 2A03 sounds down to `A-1`; `Vxx` `00`–`03`; no sweep; crossing a period-high boundary clicks) + **MMC5 PCM** (Thor Tracker's software 8-bit unsigned DAC lane; demo: *Tandem Skies*).
- **MMC5 PCM:** maps keys on the **PCM** page (`−48`..`+24` st, loop, Spread). Imports `.wav` as unsigned 8-bit mono ≤48 kHz (min level 1 because DAC ignores `$00`), up to **64 samples / 256 KiB**. Supports `Cxx`, `Gxx`, `Sxx`, `Fxx` and OFF only.
- **Exports:** `.wav` always; `.nsf` and FamiStudio `.txt` export the 7 hardware channels and refuse songs with active MMC5 PCM notes. MMC5 and N163 reserve full-mix headroom and play quieter than plain NES.

### C64 SID instruments: envelope and programs

- **Channels & chip:** 3 tonal voices, **1 shared chip filter**, 63 GoatTracker instruments (demo: *Raster Run*). Song view sets chip model (**8580** / **6581**), multispeed (`1`–`16`) and hard-restart envelope.
- **Advanced pages (`L1/R1`):** **Envelope** (ADSR + 8 presets), **Wave / Pulse / Filter** row programs (**A** toggles/adds, **B** deletes, **Select+Y** duplicates), **Vibrato·HR** (hard restart, gate timer, first wave, vibrato) and read-only **Tables** (**A** jumps to source program).
- **Shared filter:** the last voice to trigger a filter program (or `Axx`; `B00` disables) owns the filter (`FILTER` tag in Pattern).
- **Effects & exports:** GoatTracker `1`–`F`; pressing **B** on OFF enters **ON** (key on). Exports `.sid`, `.prg`, GoatTracker `.sng`, `.wav`.

### Mega Drive instruments: FM, PSG and PCM

- **Channels:** 13 lanes — **FM 1–6** (YM2612), **PSG 1–3 + Noise** (SN76489, pitched noise shares PSG 3), **PCM 1–3** (SGDK XGM2), 4 effect columns each, 64 slots (`Type`: FM, PSG or PCM; demo: *Neon Causeway*). Song view sets NTSC/PAL, FM LFO rate and **FM 3 mode**.
- **FM pages:** **Sound** (curated), **Expert** (all registers), **Drum** (pitch sweep) and **Ch3** (4 independent operator pitch offsets up to ±4 oct in 1/64-st steps when FM 3 mode is *special*; CSM unavailable because XGM2 uses Timer A).
- **PSG pages:** Volume, Arpeggio, Pitch, Noise·Drum.
- **PCM kits:** import WAV (downmixed to signed 8-bit mono, ≤48 kHz; up to **64 sources / 256 KiB**, compiling to ≤123 variants / 1 MiB bank), map keys or **Spread**, fixed **Level** `0`–`15` (2 dB/step), one-shots only. Supports `B`, `D`, `F`, `G`, `L`, `S` and OFF. **FM 6 is muted while the DAC plays PCM** (all 3 PCM lanes share its stereo routing).
- **Exports:** `.vgm`, `.wav`, XGM2 **`.xgm`** and packed **`.xgc`** (XGM2 only—not XGM1).

### Master System, Game Gear and the FM Sound Unit

- **Layouts (Banjo Z80 driver @ ~59.92 Hz NTSC; demo: *Harbour Lights*):** Master System (4 PSG), Game Gear (4 stereo PSG), SMS + FM Unit (4 PSG + 9 YM2413 FM), FM Unit rhythm mode (4 PSG + 6 FM + 5 hardware drums). 4 effect columns per channel.
- **Instruments & limits:** PSG (volume/arpeggio/pitch/noise envs, `A-2`–`B-8`, pitched noise shares Square 3); FM (15 ROM patches + **1 shared custom patch** across all FM voices, `C-0`–`B-7`); rhythm drums (snare/hat and tom/cymbal share hardware pitch registers). Banjo has no fine-pitch command, so imported tunings snap to nearest notes.
- **Exports:** WLA-DX **`.asm`**, SDAS **`.s`** (devkitSMS/GBDK), **`.vgm`**, **`.wav`**.

### AY-3-8910 / YM2149 sounds: ZX Spectrum 128, MSX, Atari ST, Amstrad CPC

- **Machines (demo: *Copper Lane*):** ZX Spectrum 128 (1.7734 MHz, 50 Hz, mono), MSX (1.7898 MHz, 60 Hz, mono), Atari ST (YM2149F, 2.0053 MHz, 50 Hz, mono, 32-step envelope), Amstrad CPC (1 MHz, 50 Hz, stereo A=L, C=R, B=both).
- **Channels & instruments:** 3 channels (`A`, `B`, `C`), 4 effect columns, 64 sounds. Envelopes: Volume, Arpeggio, Pitch, Mixer, Noise, plus hardware envelope (8 shapes, auto/manual period, sync-buzzer) and drum pitch sweep.
- **Shared limits:** **one noise** and **one hardware envelope** generator shared by all 3 channels (latest trigger wins; Check warns).
- **Effects & exports:** `Exx` env shape, `Hxx`/`Ixx` manual period, `Jxx` auto octave, `Vxx` mixer, `Wxx` noise period. Exports `.vgm`, `.wav`.

### PC Engine: wavetables, noise and D/A samples

- **Channels:** **PSG 1–6** (HuC6280, `A-0`–`B-7`, 4 effect columns; demo: *Turbo Lanterns*).
- **Instruments (64 slots):** **Tone** (64 editable 32-step 5-bit waves + wave sequence), **Noise** (**PSG 5 and 6 only**, 32 rates), **Sample** (5-bit CPU DDA from starter kit or `.wav`, pitched from root, one-shot or loop). All kinds support Volume/Arpeggio envelopes; Tone/Sample also have Pitch.
- **Shared Song settings & effects:** Multispeed, Master L/R, LFO frequency/control (PSG 2 wave modulates PSG 1 pitch; mute PSG 2 with `C00` if unwanted), DDA rate (`6991 / (R+1)` Hz). Effects `X`, `L`, `M`, `T`, `8xy` pan, `Wxx` wave. Exports `.vgm`, `.wav`.

### MSX SCC and SCC+: wavetables and envelopes

- **Variants:** **Konami SCC** (K051649; **SCC 4 and SCC 5 share one wave RAM**, demo: *Cartridge Dusk*) and **Konami SCC+** (K052539; 5 independent waves, demo: *Prism Lane*).
- **Channels & instruments:** 5 channels (`SCC 1`–`5`), 4 effect columns, 64 waves (32 signed samples each in **Wave**), 64 instruments with Volume, Arpeggio, Pitch and Wave envelopes plus phase **Restart**. On SCC, whichever of SCC 4/5 last triggered or changed wave while keyed owns the shared wave (Check flags overlaps).
- **Effects & exports:** `0xy`, `1xx`, `2xx`, `3xx`, `4xy`, `Axy`, `Bxx`, `Cxx` (`00`–`0F`), `Dxx`, `Fxx`, `Gxx`, `Pxx`, `Sxx`, `Wxx` (wave), `Txx` (test reg). Exports `.vgm`, `.wav`.

### OPM (YM2151) instruments and the chip's shared LFO, noise and CSM

- **Channels:** **FM 1–8** (4-op stereo FM at X68000 4 MHz clock, `D#0`–`D-8`, 60 Hz × multispeed, 4 effect columns; demo: *Sharp Corners*).
- **Instruments (64 slots):** **Sound** (curated algorithms, DT1/DT2 detune, envelopes, PMS/AMS), **Expert** (all operator registers), **Drum** (pitch sweep + noise).
- **Chip-wide Song settings & effects:** **LFO** (`Lxx` rate, `Wxx` wave, `Txx` AMD, `Vxx` PMD, `Hxy` per-channel PMS/AMS), **Noise** (**FM 8 op 4 only**, `Nxx` rate), **CSM** (`Xxx` on/off, `Qxx` Timer A rate `62500 / (1024 − NA)` Hz retriggering all channels). Exports `.vgm`, `.wav`.

### PC-88/98: OPN (YM2203) and OPNA (YM2608)

- **Variants:** **OPN (YM2203)** — FM 1–3 mono + SSG 1–3 (demo: *Night Express*); **OPNA (YM2608)** — FM 1–6 stereo + LFO, SSG 1–3, 6 rhythm drums (requires user YM2608 rhythm ROM; see [NES + EPSM](#nes--epsm)) and **ADPCM** with 256 KB RAM (demo: *Paper Lanterns*). 4 effect columns per lane.
- **Instruments (64 slots, `Type` switches kind):** FM (Mega Drive **Sound**/**Expert**/**Ch3**; Song **FM 3 mode** offers *normal*, *special* offsets or *CSM*), SSG (5 envelopes + shared **Hw env**), Rhythm (level/pan), ADPCM (`.wav` import or starter samples + trim/normalize/gain/reverse/fade/resample tools).
- **Song & effects:** Timer B tick rate (~47–578 Hz), OPNA LFO and rhythm level. Mega Drive effects plus `Hxx`/`Jxx` (SSG env), `Nxx` (noise), `Rxx` (rhythm level), `Txx` (CSM rate). Exports `.vgm`, `.wav`.

### Atari 2600: the TIA's two channels, at the pitches the chip really plays

- **Channels:** **TIA 1–2**, 4 effect columns, `C-0`–`B-9`, 1 tick/frame (**NTSC** 59.92 Hz or **PAL** 49.86 Hz, ~16¢ lower; demo: *Cartridge Dawn*).
- **Pitches & waveforms:** 16 AUDC waveforms × 32 AUDF dividers (`1`–`32`). **Tonal** mode picks the nearest divider at its true chip frequency (see **Pitch guide** page; **A** auditions a divider); **Raw** mode maps `C-0` = AUDF 31 and steps brighter per semitone (for noise/drums).
- **Instruments & effects:** Volume (`0`–`15`), Arpeggio, Pitch and Waveform-sequence envelopes; `Wxx` changes waveform mid-note. Slides/vibrato step through hardware dividers; waveform counters never reset.
- **Exports:** `.wav` only (no samples, no VGM).

### VIC-20 and C16 / Plus/4 sounds: one master volume

- **Channels (2 effect columns):** **VIC-20** has Bass, Alto, Soprano (3 coarse 7-bit squares, ~3 octaves each, up to 46¢ error at top) + Noise (demo: *Kernal Lights*). **C16 / Plus/4 (TED)** has Voice 1, Voice 2 (square/noise) and 9-level **DAC** samples (silences both voices while playing, `D/A` tag; demo: *Plus Four Parade*). Song sets PAL/NTSC.
- **Shared master volume:** neither chip has per-voice volume. One chip-wide master volume (`0`–`15` VIC, `0`–`8` TED) is driven by `Vxx`, `Axy` or an instrument's **Master vol** envelope (`VOL` tag).
- **Other pages & exports:** Arpeggio, Pitch, Wave envelopes; TED DAC imports `.wav` or starter kit (`Txx` rate). Exports `.wav` only (no VGM).

### WonderSwan and WonderSwan Color: wavetables, sweep, noise, voice samples, Hyper Voice and Sound DMA

- **Channels:** **CH1–CH4** (plus **Hyper Voice** on Color), 4 effect columns, 75.47 Hz, `G-1`–`B-7` (demos: *Paper Crane Run* / *Lantern Tide*).
- **Instruments (64 slots):** **Tone** (32-step 4-bit waves on CH1–CH4, `Wxx` wave, CH3-only hardware sweep `Uxx`/`Vxx`); **Noise** (CH4 LFSR, 8 tap modes `Nxx`); **Sample** (8-bit on CH2 voice or Color Hyper Voice, fed by CPU timer `12000/T` Hz `Txx` or Color's single shared **Sound DMA** at 4/6/12/24 kB/s with `Hxx` hold). Includes starter kit or `.wav` import.
- **Output & exports:** Song **Output** chooses stereo **headphones** or mono **speaker** (8-bit sum wraps without `Kxx` speaker shift; Hyper Voice is silent on speaker). Exports `.vgm` (refuses Hyper Voice) and `.wav`.

### Virtual Boy: shared waves, envelopes and Wave 5's sweep

- **Channels:** **Wave 1–5** + **Noise**, 2 effect columns, `D#2`+. Five song-wide 32-step waves and one modulation table live in **Wave** (loaded once at song start).
- **Instruments & effects:** select a wave, hardware envelope (level, grow/decay, interval, repeat), auto length, Noise tap (32767-step hiss to 28-step buzz) and Wave 5-only sweep/modulation. `Cxx` sets level, `8xy` stereo pan (`0`–`F`), OFF stops. Exports `.vgm`, `.wav`.

### SAA1099: SAM Coupé and Creative Music System

- **Variants:** **SAM Coupé** (`SAA 1`–`6`, demo: *Coupé Lights*) or **Creative Music System / Game Blaster** (`A1`–`A6` and `B1`–`B6`, demo: *Blaster Skyline*). 4 effect columns per lane.
- **Instruments:** Volume, Arpeggio, Pitch and Mixer envelopes, stereo **Pan** (`0`–`15` L/R), **Noise clock** and **hardware envelope** (lanes 3 and 6 only; 8 shapes, 16/8 levels, right-invert, clocked by lane 2/5 or software ticks).
- **Shared limits & effects:** lanes 1–3 and 4–6 each share one noise generator (latest trigger wins; headers show `N0:31k` and `E←2`). `Yxx` resets phase, holds or mutes a chip. Exports `.vgm`, `.wav`.

### Sketch: chords and generated phrases

<img src="media/sketch-phrase-generator.gif" width="620" alt="Sketch view showing chord pads, scale notes and generated 16-row phrase strip">

A tonal sketchpad for auditioning chords and scale notes, generating/varying short phrases and inserting them into Pattern as one Undo step. See [Sketch details](#sketch-explore-a-key-try-phrases).

### Keyboard view

![Pattern view on top screen with Keyboard view in Write mode on bottom screen](media/pattern-and-keyboard-dual-screen.png)

Two octaves of keys (base octave up to 7; keys stop at `B-8`). Toggle **Y** between **Listen** (audition only) and **Write** (enter notes at the Pattern cursor and advance by Entry step; **B** writes OFF).

### Changing views: the Views menu and R2 chords

<img src="media/views-menu.gif" width="620" alt="L2+R2 tap opening the Views menu and holding R2 showing the chord overlay">

Tap **L2+R2** together to open the **Views** menu (**A** opens here, **X** on the other screen, **B** closes), or hold **R2** (or **L2+R2** for the other screen) + **A/B/X/Y/↑/→/↓** to jump directly. Hold any modifier briefly to reveal its chord overlay.

## Instrument workflow

Select a channel in Pattern and open Instrument (**R2+B**). Channels only accept compatible instrument types; incompatible assignments are refused and flagged by **Help → Check**.

**Sound and Advanced edit the same patch** with shared slots and Undo—switching faces never converts or normalizes your instrument. A Sound control showing **Custom** preserves native values outside its preset choices.

On a Game Boy pulse, **Character** shows the actual duty cycle. Both 25% and 75% can sound Reedy. When **Shape** shows Custom, its description identifies the envelope or gate setting that differs. With motion enabled, switching to Advanced briefly highlights the rows the focused control affects. On YM2612, the feedback after a macro edit identifies the operators whose total level (TL) or multiplier (MUL) changed.

- **Spatial D-pad navigation (every chip & Studio, both faces):** **D-pad** moves spatially as laid out—**Up/Down** across header (**Name**, **Sound/Advanced**), sound strip, display tabs/Listen selector, and controls (or Advanced list); **Left/Right** along rows and across to adjacent displays/grids. **L1/R1** switches sounds from anywhere.
- **Editing & audition:** hold **A + D-pad** to adjust the focused control (**A+Up/Down** for larger steps; on **Name**, **A+Left/Right** moves cursor, **A+Up/Down** picks letter). Press **A** on **Sound/Advanced** to toggle faces. Hold **X** to audition; change listening octave with **Select+L1/R1** or **L2+Left/Right**.
- **Touch:** tap **Sound/Advanced**, drag controls horizontally, and hold **X** or **A** to hear edits live.
- **Undo & shared resources:** a continuous adjustment is one Undo step (**L2+A** / **L2+B**). Editing a shared slot updates every note using it; shared hardware resources (waves, noise, filters, envelopes, sample banks) keep their chip-specific ownership. See [INSTRUMENT_PANELS.md](INSTRUMENT_PANELS.md).

## How playback works

Projects use versioned `.thor` documents; each sound system runs its own native engine (for example, Game Boy exports hUGETracker `.uge` v6 and runs pinned hUGEDriver 6.1.3 in `binjgb`). Playback updates compile off the audio thread. See [AUDIO_ENGINE.md](AUDIO_ENGINE.md).

## Build from source

Requires **JDK 17**, **Android SDK platform 36**, build tools, **NDK `27.0.12077973`** and **CMake `3.22.1`** (Gradle 8.11.1 wrapper included; set `ANDROID_HOME`).

```sh
./tools/build.sh                    # builds app/build/outputs/apk/debug/app-debug.apk
./tools/build.sh :core:jvmTest testDebugUnitTest
./tools/build.sh exportSamples      # writes examples to app/build/samples/
adb -s YOUR_DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
```

- **Resource guard (`tools/build.sh`):** serializes Gradle (1 worker, 1 GiB JVM heap, disk-backed `TMPDIR` defaulting to `~/.cache/thortracker/tmp`, 4 GiB / 2 CPU systemd user scope on Linux; requires ≥8 GiB available RAM). Standard environments can invoke `./gradlew :core:jvmTest testDebugUnitTest assembleDebug` directly.
- **Linux / NextUI:** built in GitHub Actions (`.github/workflows/build.yml`). Prefer CI artifacts on memory-constrained machines since Kotlin/Native linking (`:core:linuxX64Test`, `:deck:linkReleaseExecutableLinuxX64`) is heavy. See [`deck/README.md`](../deck/README.md#build-and-run).
- **Releases:** `tools/release.sh` builds a signed APK into `dist/` using `~/.local/share/thortracker/signing/` (or `$THORTRACKER_SIGNING_DIR`). CI automatically signs and publishes `v<versionName>` on push to `main` when `versionName` changes.
- **Examples:** `examples/` contains **Thor Groove** and **Controller Study** (`.thor` and `.uge`).

## Views and displays

- **One screen:** shows one full-size view at a time; switch via chords or the **Views** menu (**L2+R2** tap). Each view remembers its cursor.
- **Two screens:** both displays run independent editors sharing one song, transport, clipboard and Undo history, with separate cursors, scroll and zoom. Either screen can show any view available for the active system.
- **Focus vs. placement:** **R2+…** switches the focused display; **L2+R2+…** places a view on the **other** display without moving focus. **R3** (or **Menu → Switch controller focus**) moves controller focus (amber border). Direct touch never steals controller focus.

Open **Menu → Views / layout** (or Android toolbar's **Pinned / Context**) for display rules:

- **Pin this view / Allow contextual view changes:** keep the view fixed, or let an unfocused view follow the selected item's editor.
- **Follow selected item / Stop following selection:** sync order/channel/instrument/wave across panes or browse independently.
- **Lock to this item / Unlock subject:** pin the current item until you change view kind.
- **Swap complete views (`L2+X`):** swap views including cursor, scroll and zoom (Android only).
- **Pattern + keyboard / Pattern + instrument:** quick paired layouts.
- **Follow playhead:** toggle Pattern auto-scrolling during playback.

**Platform menus and touch:**

- **Android** shows touch controls on the primary screen when a physical controller is absent. Both **Menu** buttons open the same app menu. Tap the adjacent view name for Navigation. Where space allows, Cartridge shows the current view and bound shortcuts on a second line. Tap **Select/L2/R2/L3** to latch or release a modifier. On short, wide phones the controls move to the sides, leaving the middle for the editor. Connecting a controller hides the touch header, dock and toolbar handles.
- **Steam Deck / Brick:** **Select+Start** (or Brick **Menu** / mapped back grip) opens the application menu directly; no overlay toolbar or touch dock.
- **Hint bar:** always starts with **L2+R2 Views**, shows active controls and battery status (cyan charging, red ≤15%). Hold any modifier briefly with nothing pressed to show its full chord overlay.

## Controller reference

Rebind controls in **Menu → Controls** (choose an action, then press a button or hold up to two modifiers among **Select, L2, R2, L3** + action button). Held controls (D-pad, Edit, Clear, Listen, Select block) require single buttons; D-pad, Edit and Clear cannot be unbound. Menu/Back, the `L2+R2` Views tap and right-stick double-flicks are fixed.

![Menu → Controls listing grouped actions and their current button bindings](media/controls-remap-menu.png)

**Export keymap…** / **Import keymap…** saves and restores `thor-tracker-keymap.json`. Updates preserve custom bindings; newly added actions stay unbound if they conflict with your map.

| Input | Action |
| --- | --- |
| D-pad | Move across fields, rows or controls |
| Hold A + D-pad | Edit value (horizontal fine, vertical coarse) |
| Tap A | Enter last note/value, or activate command |
| Tap B | Clear field; on empty pattern note, write OFF |
| Hold B + D-pad | Move/jump without clearing on release |
| Hold X | Audition without writing |
| Hold Y + D-pad | Mark rectangular pattern block (tap Y to clear selection) |
| Right stick ↑↑ / ↓↓ | Pattern (panel closed): double-flick to jump to first / last played row *(fixed)* |
| Right stick ←← / →→ | Pattern (panel closed): double-flick to jump to first / last channel *(fixed)* |
| L1 / R1 | Previous / next channel, instrument, bank, wave or help/envelope page |
| L2 / R2 alone | Chord modifiers; hold briefly to show chord overlay |
| Tap L2 + R2 | Open **Views** menu (**A** here, **X** other screen, **B** close) *(fixed)* |
| L2 + A / L2 + B | Undo / redo |
| R2 + A / B / X / Y | Show Song / Instrument / Sketch / Keyboard on focused screen (repeat to return) |
| R2 + ↑ / → / ↓ | Show Pattern / Wave / Help on focused screen (repeat to return) |
| L2 + R2 + A/B/X/Y/↑/→/↓ | Show that view on the **other** display without moving focus (single-screen: on it) |
| L2 + X | Android: swap complete views (cursors, scroll, zoom) |
| Select + X / A / B | Copy / paste / cut (no cut in Song) |
| Select + Y | Duplicate (Pattern block, Song order, C64 program row) |
| Select + L1 / R1 | Octave down / up |
| L2 + Left / Right | Sound views: listening octave down / up (restarts held X). Pattern: collapse lane / open Pattern panel |
| Select + Up / Down | Pattern: insert / delete row in channel/selection. Song: repeat / delete order |
| Start | Play from current order row 00, or stop |
| L2 + Start | Play from cursor, or stop |
| L2 + Y | Toggle editor-only loop of current pattern (header shows **Looping**) |
| Select + Start | Android: toggle overlay toolbar. Steam Deck / Brick: open application menu |
| R3 | Switch controller focus between displays |
| Menu / Back | Open application menu / close popup or toolbar |

**Modifier & gesture rules:**

- Hold modifiers **before** pressing the action button. When both **L2+R2** are held, buttons without an `L2+R2` chord are ignored if L2 or R2 alone uses them (prevents accidental Undo or view switches).
- A continuous held edit or touch drag is **one Undo step**. Opening a menu, losing focus or disconnecting a controller cancels active gestures/audition without rolling back edits already committed. Pausing the app also stops transport.
- **Menu → Play from song start** explicitly starts at order 0, row 0 (not a toggle).

![Pattern view playing with L2+Y loop enabled](media/pattern-loop-playback.png)

## Pattern workflow

Each channel shows note, instrument and system-specific effect columns; the inspector explains the focused cell and **Help → Effects** documents valid commands. Select an effect's **type** field and hold **A+Left/Right** to pick a command, then edit its value.

### Enter a phrase

1. Open Pattern (**R2+Up**). Move with **D-pad** (channels with **L1/R1**); hold **A+D-pad** to edit or tap **A** on an empty note to repeat the last note with the current entry instrument.
2. Set auto-advance with **Menu → Entry step** (`Stay`, `1`, `2`, `4`, `8`, `16`), octave with **Select+L1/R1**, and audition with **X**.
3. For piano-style entry, open **Keyboard** (**R2+Y**), toggle **Write** with **Y**, and enter notes (or **B** for OFF).
4. Hold **Y + D-pad** to mark a block. **Select+X / A / B** copies, pastes or cuts cells with instruments and all compatible effect columns. **Select+Y** duplicates below. **Select+Up/Down** inserts or deletes rows in the selected channels.
   - When pasting into a different system or type of lane, the shortcut keeps playable notes and OFF. It tries the destination default, then other compatible sounds in that bank. A pitched lane with limited reach can move a note by octaves. A sample lane needs the right key. Paste never creates a missing sample map.
   - Check the status for skipped notes, pitch changes, substituted sounds, omitted effects and clipping. An unplayable note or a skipped effect-only cell leaves the destination cell alone. If no notes fit a lane, that lane stays intact. If every note is unplayable or falls outside the destination on a cross-system paste, **Nothing pasted** leaves the entire pattern and Undo history alone. Try a different lane, assign a compatible sound or use **Convert to system** to choose voices.
   - After copying cells, **Menu → Paste options…** in Pattern offers notes and OFF only, matching effects and USB CC numbers, or raw values. Review the counts before choosing. Raw effects can have a different meaning or send hardware controls and require confirmation. Undo reverses the whole paste.
5. **Clear & OFF:** **B** clears the focused field or block. On an empty note cell it writes **OFF** (on Game Boy, clear an existing effect first since OFF uses the effect slot). **L2+A / L2+B** undo/redo.
6. **Transport:** **Start** plays from order row 00 or stops; **L2+Start** plays from cursor; **L2+Y** loops the current pattern; **Menu → Play from song start** plays from order 0.

- **Channel safety:** incompatible note/instrument assignments are refused before editing (e.g. PC Engine noise instruments require PSG 5–6). New/Open resets remembered entry state.
- **Collapsing channels (`L2+Left`):** folds the focused lane to note-only width (`01+`, `02+`, …; amber dot marks hidden effects). Visual and per-pane only—hidden effects still play, export and copy/paste.

## Pattern reference

### Multiple effects per row

Per-channel, per-row effect-column limits reflect current player and export integrations:

| Columns | Systems |
| --- | --- |
| 1 | Game Boy (hUGEDriver), C64 SID (GoatTracker), GBA (Maxmod) |
| 2 | VIC-20, C16 / Plus/4 TED, Virtual Boy |
| 4 | NES & all expansions, Studio, USB MIDI, Atari 2600 TIA, OPL3, Mega Drive, SMS / Game Gear / FM, AY/YM, PC Engine, SCC/SCC+, OPM, OPN/OPNA, POKEY, WonderSwan/Color, SAA1099 |

On multi-column systems, press **L2+Right** (or tap **Scale**) → **Columns** to choose visible columns per channel (**L1/R1** switches channel, **B** resets to automatic). Hidden columns still play and show a trailing dot + **`+n fx`** badge.

- **Precedence:** columns evaluate left to right; later commands targeting the same parameter win (e.g. Banjo Sega backends share one pitch-effect slot; NES `Axy`/`Cxx` share volume and `Qxx`/`Rxx` share slide target; first channel with `Fxx` sets NES speed).
- **NES notes:** `I`/`J` pair for FDS mod speed and 5B/EPSM envelope period; engine-lane cut cannot precede a delayed note; MMC5 PCM cannot combine `G` and `S` on one row.

### Pattern scales

Press **L2+Right** (or tap **Scale**) to pick a root and scale guide (**Chromatic** default, plus Major, Natural/Harmonic/Melodic minor, Dorian, Phrygian, Lydian, Mixolydian, Locrian, Major/Minor pentatonic, Blues, Whole tone, Phrygian dominant, Double harmonic, Hungarian minor, Hirajoshi, Miyako-bushi).

![Pattern panel opened with L2+Right showing root A, Natural minor scale, length 64 and Fit notes button](media/pattern-scale-panel.png)

- **Editor guide only:** constrains horizontal tonal D-pad steps to the scale (vertical = octave) without transposing existing notes or affecting Keyboard/exports. Saved per pattern in `.thor`.
- **Fit notes to scale:** on **Notes**, press **A** (or tap) to snap played tonal notes to the nearest scale degree (ties downward) as one Undo step. Moved cells show an amber highlight and `▴`/`▾` drift indicator (tracked across chained Fits; cleared on cell edit, row insert/delete or reload). In microtuned songs, use **Menu → Tuning → Fit notes** instead.

### Microtuning (song tuning from a Scala `.scl` file)

1. Choose **Menu → Tuning → Load .scl file…** (ascending ratios or cents, implicit `1/1`, final degree = period including non-octave periods; limits: **64 KiB**, **256 degrees**, ≥1¢ average interval). See the [Scala `.scl` spec](https://www.huygens-fokker.org/scala/scl_format.html).
2. Set **1/1 sounds on…** and **Accuracy limit…** (**5¢, 10¢ or 20¢**). The status line shows how many degrees the current backend can reach. Loading a tuning never alters existing notes.
3. Enter notes on tonal lanes (D-pad horizontal = reachable degree, vertical = period; Keyboard maps to reachable degrees). To retune existing notes, run **Fit notes in this pattern** or **Fit notes in whole song** (undoable).
4. **Remove tuning (back to 12-note)** leaves written cells untouched.

**Hardware limits:** reachability depends on each chip's pitch table and fine-pitch commands (measured against the backend's own grid; noise/sample lanes stay untuned). Backends without fine-pitch support (e.g. Sega 8-bit Banjo) snap to nearest notes; **GBA/Maxmod does not support song microtuning**.

**Tuning library & `.thorscales` packs:** **Menu → Tuning → Tuning library…** includes **500 built-in tunings** (4 stock: 19-TET, 22-EDO, 24-TET, 5-limit JI; **424 DaMuSc** CC BY 4.0 tunings; **1–72 EDO**). Use **Import pack…** to install local `.thorscales` collections (≤16 MiB, ≤10,000 entries; stored in app-private `tuning-packs/`). Build your own offline:

```sh
python3 tools/tuning_packs.py local --input /path/to/scales \
  --output /path/to/my-scales.thorscales --id my-scales --name "My scales"
```

Add `--attribution-file` for credits. Removing a user pack preserves tunings already applied to songs.

**Game Boy realization:** uses nearest note + `40y` upward bend (0–15 driver steps; occupies the row's effect slot—rows with another effect are skipped and warned by Check). New bent notes sound for ~17 ms (1 tick) at the base pitch before bending; held notes keep their bend. Low octaves have coarser bend resolution (e.g. at 5¢ in 24-TET, octave 5 reaches all 24 steps while octave 3 reaches 12).

### Pattern length and polyrhythms

In the Pattern panel (**L2+Right**), **Length** sets played rows from **1 to 64** (**Left/Right** ±1, **L1/R1** ±8, **B** resets to 64). Rows past the length are hidden, not deleted; row insert/delete affects played rows only.

Length applies across all channels—build polyrhythms by combining pattern lengths in Song (e.g. 48 + 20) or writing staggered phrases inside a common-multiple length. On Game Boy, the last played row needs a free effect slot for `D01` (unless a `Dxx`/`Bxx` already ends it); **Help → Check** flags conflicts.

### Sketch: explore a key, try phrases

Open with **R2+X** (repeat to return). **Up/Down** switches between settings, chords, notes and phrase; **Left/Right** moves within a row; **L1/R1** picks a tonal channel; **Y** resets to the pattern key. Hold **A** or **X** on a chord for a repeating root-position arpeggio (180 ms steps) or on a note to sustain.

<img src="media/sketch-chords-phrase.png" width="620" alt="Sketch view in A natural minor with triad pads, note pads and phrase strip">

- **Chords (Triads):** shows standard major/minor/diminished/augmented triads built from the scale, with root/3rd/5th marked on the note row.
- **Circle of fifths:** set **Chords** to *Circle* for major keys on the outer ring and relative minors inside (IV/V highlighted). **Left/Right** moves by fifths, **B** toggles major/relative minor, hold **A/X** auditions, tap **A** adopts the key.

<img src="media/sketch-circle-of-fifths.png" width="620" alt="Sketch view with Chords set to Circle of fifths">

- **Phrase generator:** set **Length** (4–16), **Rhythm** (Sparse/Even/Syncopated), **Motion** (Steps/Leaps/Rising/Falling) and **Chord tones**. **Another** rolls a new phrase; **Vary** tweaks it (optionally locking **Keep rhythm** or **Keep pitches**); **From copied** loads the clipboard's first channel; hold **X** (or **A** on the strip) to loop-preview; **Insert** writes the phrase at the Pattern cursor as one Undo step (clearing intermediate note/instrument cells for ties, leaving effects intact). In tuned songs, Insert snaps notes to nearest reachable degrees and skips bent notes if an effect slot is occupied.

### Arpeggio and OFF

- **Game Boy arpeggio:** selecting `0` in the effect picker starts at `000` (no effect); set `0xy` (e.g. `047` for root, +4, +7 semitones).
- **Game Boy OFF:** writes `E00` and cuts immediately without release. For stutters, repeat a note with a nonzero instrument. Check **Help → Effects** for other systems' OFF/release rules.

## Sound and export rules

Each song targets one backend's real channels, patches, effects and player. Check **Help → Effects** for commands and **Help → Check** before exporting. Incomplete songs still save as `.thor`; exports refuse unrepresentable data. If a live edit cannot lower, playback holds the last valid version and shows a warning banner until fixed.

- **Game Boy (`hUGEDriver 6.1.3`):** 2 pulse, 1 wave, 1 noise; ≤64 rows; 1 effect/row; 15 slots/bank; 16 shared waves. Instrument **0** is **legato** (no retrigger; stays silent after a cut). Pattern edits apply on the next row; instrument/wave edits apply on the next instrument-bearing note.
- **Exports:** **Menu → Files** lists native exports (`.uge`, `.nsf`, FamiStudio `.txt`, `.sid`, `.prg`, `.sng`, `.xgm`/`.xgc`, `.asm`/`.s`, `.xm`, `.vgm`) plus **WAV**. Keep `.thor` as your editable master.

- [UGE export format, effects and limits](UGE_EXPORT.md)
- [Audio-engine architecture and export contracts](AUDIO_ENGINE.md)

## Export to WAV

**Menu → Files → Export .wav…** renders **48 kHz 16-bit stereo WAV** offline through the same native audio engine used during playback.

- **Once through, then fade out** *(default)* — plays from start to the loop point, then fades out over 5 seconds into the loop.
- **Once + 1, 2 or 3 loops, then fade out** — adds extra loop passes before the 5-second fade.
- **Once through, no fade** — stops at the loop boundary (includes any intro; seamless looping is not guaranteed due to chip phase/envelopes).

Non-looping or long renders cap at **10 minutes** (reported in status); silent loop endings keep 1 second of silence. Use **Hide** to render in the background. Android renders first then prompts **Save .wav…** or **Discard**; Linux/Brick prompts for destination first. Canceled or failed exports leave no partial files.

## About, diagnostics and bug reports

Open **Menu → Help → About** (`L1/R1` to the last page) for version, driver pins and license, then press **A** for:

- **Report a bug…** — opens the [GitHub issue form](https://github.com/esko997/thortracker/issues/new/choose) (on Linux, displays the URL).
- **Copy diagnostics** — creates a plain-text report (version, device/OS, display sizes, sound system/driver, audio stats/underruns, keymap version and last 20 status/error messages; **no song data**). Copies to clipboard on Android or writes `diagnostics.txt` to `~/ThorTracker` (Deck) / `/mnt/SDCARD/ThorTunez` (Brick).

Thor Tracker has no network access or telemetry. Include your version, device, sound system, repro steps, diagnostics and a small zipped `.thor` if helpful.

## Saving and recovery

Use **Menu → Files → Save / Save as…** to save editable **`.thor` projects** (retaining backend, patterns, unused/hidden rows, instruments, arrangement and tuning metadata) and **Open project** to resume.

- **Android:** uses the system document picker (no broad storage permission).
- **Steam Deck / Linux:** in-app file browser starting in `~/ThorTracker`.
- **Brick Hammer:** `/mnt/SDCARD/ThorTunez`.

**Keep a named copy of work you want to retain.**

- Thor Tracker autosaves edits privately after a short delay, on Android pause and on desktop Quit. A clean, unchanged restore leaves the files alone. **Save as…** writes a self-contained, portable `.thor` file.
- For Studio projects with recorded samples, autosave can reuse an unchanged sample bank. The current edit may be in `recovery.thor.edits` beside `recovery.thor` on Android, or `working.thor.edits` beside `working.thor` on Linux. Keep both files together when backing up private data. Use **Save as…** before downgrading to a version that cannot read the companion.
- **Menu → Files → Recover previous project** restores the single backup slot. The next replacement backs up the outgoing song first. If that backup fails, the song and its Undo history stay open. If you edit during an Android Open or backup, repeat the request when ready.
- When opening another file from Linux, choose **Resume working project**, **Back up and open** or **Quit**. A second window sharing the same recovery directory cannot autosave. Use **Save as…** to keep its edits.
- Android quarantines unreadable recovery files intact and reports their path. Undo history is session-only and not saved in `.thor`. Back up projects before uninstalling or clearing app data. See [Project compatibility](#project-compatibility).

## Project compatibility

- **Format 10 (current):** opens and migrates legacy formats 1–9 automatically (scientific pitch `0 = C0`, `A4 = 57 = 440 Hz`; missing fields default to Chromatic, 64 rows, untuned, unparked). **Older Thor Tracker releases cannot open newer project formats or newer system/expansion backends** (including NES DPCM/expansions, multi-column NES/TIA projects, Mega Drive v2 PCM, Studio, GBA, etc.)—do not hand-edit version numbers.
- **I/O safety:** recovery writes run on a separate background queue from external saves, so a slow document provider cannot block recovery. Completing an older save never rebinds a newer open document; if you keep editing during a save, the app flags unsaved changes.

## License

Thor Tracker is free software under the **GNU General Public License v3 or later (GPL-3.0-or-later)**, distributed without warranty. See [LICENSE](../LICENSE). Bundled third-party components retain their own GPL-compatible licenses.

## Dependencies

Full notices are bundled in `app/src/main/assets/NOTICE.txt` (and inside the AppImage / Pak). Exact commit pins and regeneration steps live in [AUDIO_ENGINE.md](AUDIO_ENGINE.md#sources-pins-and-licences).

| Component | Used for | License |
| --- | --- | --- |
| **binjgb** | Game Boy emulation | MIT |
| **hUGEDriver 6.1.3** | Game Boy music driver | Public domain |
| **Maxmod / mmutil** | GBA sample playback & `.xm` export | ISC / BSD-3-Clause |
| **FamiStudio engine 4.5.3** | NES + expansion driver & note tables | All-permissive / MIT (FDS DAC table LGPL-2.1+) |
| **floooh/chips (`m6502.h`, `z80.h`)** | 6502 & Z80 CPU emulation | zlib |
| **blip_buf 1.1.0** | Band-limited resampling | LGPL-2.1-or-later |
| **emu2413 1.6.4** | VRC7 & YM2413 FM emulation | MIT |
| **GoatTracker 2.77** | C64 SID playroutine | Permissive (free for any use) |
| **reSID 1.0** | C64 SID chip emulation | GPL-2.0-or-later |
| **Nuked-OPL3 1.8** | YMF262 OPL3 FM emulation | LGPL-2.1-or-later |
| **SGDK XGM2 driver** | Mega Drive Z80 audio driver | MIT |
| **ymfm** | YM2612, YM2151, YM2203, YM2608, YMF288 FM | BSD-3-Clause |
| **Banjo** | Sega 8-bit (SMS / GG / FM) driver | MIT |
| **ayumi DAC tables** | AY-3-8910 / YM2149 level curves | MIT |
| **Mednafen 1.32.1** | PC Engine HuC6280 PSG & Virtual Boy VSU | GPL-2.0-or-later |
| **MAME K051649/K052539** | MSX SCC / SCC+ sound logic (ported) | BSD-3-Clause |
| **Altirra 4.40 / MAME** | Atari POKEY formulas & filter (ported) | GPL-2.0-or-later / BSD-3-Clause |
| **VICE / plus4emu** | VIC-20 & C16/Plus/4 TED audio (adapted) | GPL-2.0-or-later |
| **ares** | WonderSwan / Color audio (ported) | ISC |
| **SAASound** | Philips SAA1099 audio (ported) | BSD-3-Clause |
| **SDL3, stb_truetype, Noto fonts** | Linux/Deck frontend & typography (`deck/fonts/OFL.txt`) | zlib / MIT-PD / SIL OFL 1.1 |
| **DaMuSc tuning dataset** | 424 bundled measured tunings (`third_party/damusc/`) | CC BY 4.0 |

*Note: Yamaha's YM2608 rhythm ROM is **not** distributed with Thor Tracker in any form; users supply their own copy for EPSM and OPNA rhythm channels.*
