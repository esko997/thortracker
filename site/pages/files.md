# Projects & exports

Always keep a named **`.thor` project** as your editable master (back up outside app-private recovery storage). Exports are delivery formats, not project backups.

## Choose a delivery format

All internal sound systems render **WAV** (external USB MIDI tracks cannot render offline). System-specific exports:

| System | System-specific export |
| --- | --- |
| Game Boy / Game Boy Color | hUGETracker `.uge` v6 |
| NES + expansions | `.nsf`, FamiStudio `.txt` |
| C64 SID | `.sid`, `.prg`, GoatTracker `.sng` |
| Mega Drive | `.vgm`, XGM2 `.xgm`, packed XGM2 `.xgc` |
| Master System / Game Gear / SMS FM | WLA-DX `.asm`, SDAS `.s`, `.vgm` |
| OPL3, AY/YM, PC Engine, SCC/SCC+, OPM, OPN/OPNA, POKEY, WonderSwan/Color, Virtual Boy, SAA1099 | `.vgm` |
| Atari 2600 TIA, VIC-20, C16 / Plus/4 | WAV only |
| Game Boy Advance / Maxmod | 8-channel `.xm` (sample-only; targets mmutil 1.10.1 / Maxmod 1.0.15) |
| Studio (internal tracks) | WAV (including inserts and shared returns) |

- **Format notes:** VGM is a register log and WAV is audio—neither supplies a game playback driver. GBA `.xm` excludes legacy PSG channels. Studio projects embed deduplicated samples directly inside `.thor` (see [Studio sampler](/systems/#sampler-play-chop-and-shape)).
- **Companion files:** keymaps use **`thor-tracker-keymap.json`**; tuning packs use **`.thorscales`** and single scales use **Scala `.scl`** (see [Microtuning](/getting-started/#microtuning-song-tuning-from-a-scala-scl-file)).

<!-- include: docs/MANUAL.md :: Export to WAV -->

<!-- include: docs/MANUAL.md :: Converting between systems -->

<!-- include: docs/MANUAL.md :: Saving and recovery -->

## Game Boy export details

See the [UGE reference](/uge-reference/) for `.uge` format/validation rules and [AUDIO_ENGINE.md](../../docs/AUDIO_ENGINE.md) for engine export contracts.
