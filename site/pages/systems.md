# Sound systems

Each song targets one sound system (**Menu → Files → New blank song** or **Load demo**), with that system's real channels, instruments, effects and exports.

## Supported families

- **Nintendo:** Game Boy / GBC, NES (+ VRC6, VRC7, N163 1–8 ch, Sunsoft 5B, FDS, MMC5, EPSM), Game Boy Advance (Maxmod, 8 sample voices + `.xm`), Virtual Boy
- **Sega & NEC:** Mega Drive, Master System / Game Gear / SMS FM Unit (melodic & rhythm), PC Engine
- **Home computers & FM:** C64 SID, OPL3 (YMF262), OPM (YM2151), PC-88/98 OPN & OPNA, AY/YM (ZX Spectrum 128, MSX, Atari ST, Amstrad CPC), MSX SCC / SCC+, Atari 8-bit POKEY, Atari 2600 TIA (NTSC/PAL), VIC-20, C16 / Plus/4, WonderSwan / Color, SAA1099 (SAM Coupé / CMS)
- **Studio:** built-in modern synths, sampler/slicer, modular synth, insert pedals, sends and Android USB MIDI

See [Instrument workflow](/getting-started/#instrument-workflow) and the [instrument panel reference](../../docs/INSTRUMENT_PANELS.md) for Sound vs. Advanced controls.

<!-- include: docs/MANUAL.md :: Studio: internal instruments -->

<!-- include: docs/MANUAL.md :: Multiple effects per row -->

## Game Boy / Game Boy Color

<!-- include: docs/MANUAL.md :: Sound and export rules -->

<!-- include: docs/MANUAL.md :: Game Boy Advance: -->

<!-- include: docs/MANUAL.md :: NES instruments: envelopes -->

<!-- include: docs/MANUAL.md :: NES DPCM samples -->

<!-- include: docs/MANUAL.md :: NES + Sunsoft 5B -->

<!-- include: docs/MANUAL.md :: NES + VRC6 -->

<!-- include: docs/MANUAL.md :: NES + VRC7 -->

<!-- include: docs/MANUAL.md :: NES + N163 -->

<!-- include: docs/MANUAL.md :: NES + FDS -->

<!-- include: docs/MANUAL.md :: NES + EPSM -->

<!-- include: docs/MANUAL.md :: NES + MMC5 -->

<!-- include: docs/MANUAL.md :: C64 SID instruments -->

## OPL3 FM (YMF262)

9 tracks, up to 4 effect columns, 2- and 4-operator FM instruments and chord macros running on Nuked-OPL3. Exports **`.vgm`** and **`.wav`**. See [AUDIO_ENGINE.md](../../docs/AUDIO_ENGINE.md#opl3-thor-trackers-own-player-on-a-ymf262-opl3-fm).

<!-- include: docs/MANUAL.md :: Mega Drive instruments -->

<!-- include: docs/MANUAL.md :: Master System, Game Gear -->

<!-- include: docs/MANUAL.md :: AY-3-8910 / YM2149 sounds -->

<!-- include: docs/MANUAL.md :: PC Engine: -->

<!-- include: docs/MANUAL.md :: MSX SCC and SCC+ -->

<!-- include: docs/MANUAL.md :: OPM (YM2151) -->

<!-- include: docs/MANUAL.md :: PC-88/98: -->

## Atari 8-bit POKEY

4 channels with paired-channel modes, filtering and 4-bit samples (demo: **Scanline Cruise**). Exports **`.vgm`** and **`.wav`** (no XEX/SAP). See [AUDIO_ENGINE.md](../../docs/AUDIO_ENGINE.md#pokey-thor-trackers-own-player-on-the-atari-8-bit-pokey-atari-pokey).

<!-- include: docs/MANUAL.md :: Atari 2600: -->

<!-- include: docs/MANUAL.md :: VIC-20 and C16 / Plus/4 sounds -->

<!-- include: docs/MANUAL.md :: WonderSwan and WonderSwan Color: -->

<!-- include: docs/MANUAL.md :: Virtual Boy: -->

<!-- include: docs/MANUAL.md :: SAA1099: -->

## Shared resources

Hardware-shared envelopes, filters, wave RAM and master volume affect every channel that uses them, and output headroom differs between chips.

EPSM and OPNA rhythm drums require a user-supplied **YM2608 rhythm ROM** (see [firmware requirements](../../docs/AUDIO_ENGINE.md#the-ym2608-rhythm-rom-shared-firmware)). For moving songs between chips, see [Converting between systems](/files/#converting-between-systems).
