# Musical instrument panels

Every supported sound system provides a musical **Sound** face alongside its exact **Advanced** native editor. Both faces edit the same instrument patch and share Undo—switching faces never converts or normalizes a patch.

## Gallery

*Cartridge* renders of each family's Sound panel (classic themes show the same controls with a side instrument list):

### Game Boy

![Game Boy pulse sound in Cartridge with sound strip, bank tabs and green LCD controls](media/instrument-pilots/gb-pulse-sound.png)

[Wave](media/instrument-pilots/gb-wave-sound.png) ·
[Noise](media/instrument-pilots/gb-noise-sound.png) ·
[Advanced](media/instrument-pilots/gb-pulse-advanced.png)

### C64 SID

![SID sound in Cartridge with waveform keys, filter and envelope controls](media/instrument-pilots/sid-mos8580-sound.png)

[Advanced](media/instrument-pilots/sid-mos8580-advanced.png)

### Mega Drive YM2612

![YM2612 sound in Cartridge with algorithm diagram, brightness dial and envelope controls](media/instrument-pilots/ym2612-sound.png)

[Advanced](media/instrument-pilots/ym2612-advanced.png)

Compact `320×240` layouts:
[GB](media/instrument-pilots/gb-pulse-smallest.png) ·
[SID](media/instrument-pilots/sid-mos8580-smallest.png) ·
[YM2612](media/instrument-pilots/ym2612-smallest.png).

### More sound machines

![NES instrument editor in Cartridge](media/instrument-faces/nes.png)

![POKEY instrument editor in Cartridge](media/instrument-faces/pokey.png)

![Atari 2600 TIA instrument editor in Cartridge](media/instrument-faces/tia.png)

![WonderSwan instrument editor in Cartridge](media/instrument-faces/wonderswan.png)

Other families:

| Family | Screenshot |
| --- | --- |
| AY/YM2149 | [Sound](media/instrument-faces/ay.png) |
| Sega PSG | [Sound](media/instrument-faces/sega.png) |
| VIC-20 | [Sound](media/instrument-faces/vic.png) |
| SAA1099 | [Sound](media/instrument-faces/saa.png) |
| PC Engine | [Sound](media/instrument-faces/pce.png) |
| SCC | [Sound](media/instrument-faces/scc.png) |
| Virtual Boy | [Sound](media/instrument-faces/vsu.png) |
| OPL3 | [Sound](media/instrument-faces/opl3.png) |
| OPM (YM2151) | [Sound](media/instrument-faces/opm.png) |
| OPNA ADPCM | [Sound](media/instrument-faces/opna-adpcm.png) |
| GBA | [Sound](media/instrument-faces/gba.png) |
| Studio | [Sound](media/instrument-faces/studio.png) |

## One instrument, two faces

- **Same patch, no conversion:** **Sound** maps high-level musical controls directly to native fields; **Advanced** exposes every chip register, envelope, table or sample mapping. Values outside a Sound control's presets display **Custom** and stay untouched until edited.
- **Controller navigation:** **D-pad** moves spatially as laid out—Up/Down across header (**Name**, **Sound/Advanced**), sound strip, display tabs/Listen selector, and controls (or Advanced list); Left/Right along rows and across to adjacent grids/displays. **L1/R1** switches sounds from anywhere. Hold **A + D-pad** to edit (**A+Up/Down** for larger steps; on **Name**, **A+Left/Right** moves cursor and **A+Up/Down** picks letter). Hold **X** to audition.
- **Touch:** tap **Sound/Advanced** to switch faces, drag controls horizontally, and hold **X** or **A** to hear live changes. Compact panes page controls instead of shrinking touch targets.
- **Undo & session state:** a continuous edit is one Undo step. Active face and cursor position are pane-local session state, not saved in the song.

## Game Boy — pixel LCD

Pulse, Wave and Noise all open in **Sound**. Use the top bank tabs (**Left/Right**) to switch banks and **L1/R1** to pick a sound.

| Bank | Controls | Owned fields & hardware limits |
| --- | --- | --- |
| Pulse | Character, Shape, Length, Motion | Duty; envelope/length gate; hardware sweep (audible on Pulse 1 only; rising sweep can hit hardware cutoff). |
| Wave | Wave, Level, Length | Selects an existing shared 32-sample wave (never overwrites wave RAM); hardware mute/25%/50%/100% shift; 125/250/500 ms gate or Held. |
| Noise | Grain, Shape, Length | 15-bit Air or 7-bit Metal LFSR; envelope and length gate. Played notes still pick the noise clock. |

- Pulse/Noise **Shape** offers **Pluck**, **Held** and **Swell** (Pluck/Swell ≈ 188/375/750/1313 ms; Held ≈ 63/125/250 ms or ungated). Choosing **Length** on a Custom Shape adopts Pluck (with a warning).
- Re-selecting the current option leaves equivalent raw fields untouched (e.g. 25%/75% duty). Wave **Level** names hardware bit-shifts; actual 4-bit AC amplitude varies by waveform.

## C64 SID — programmable synth deck

Pick the audition voice (`VOICE 1 2 3`) directly on the signal display.

| Control | Choices | Owned fields |
| --- | --- | --- |
| Voice | Triangle, Saw, Pulse, Noise | Wave program (choosing Pulse seeds an empty pulse program to 50%; existing programs survive). |
| Pulse | Inherit, Square, Narrow, Drift, Flutter | Pulse program only (active for recognized Pulse voices). |
| Contour | Pluck, Held, Swell, Organ | Attack, decay and sustain. |
| Tail | Nominal 6 ms–24 s release steps | Release nibble only. |
| Color | Leave, Warm, Round, Nasal, Air | Filter program only (generated colors route all three voices). |

- **Shared chip filter:** the last voice to trigger a filter program owns it. **Leave** makes no new filter claim (it does not bypass another voice's filter). **6581** and **8580** keep their distinct hardware filter behavior.
- Wave-table commands that override envelope, pulse or filter settings disable the conflicting Sound control rather than pretending to win.

## Mega Drive YM2612 — FM tone console

FM shows the **Brightness** dial, **Edge** accent and supporting controls (paged on narrow panes); **PSG** and **PCM** slots open their own dedicated Sound panels (PSG contour/pitch/grain/clock; PCM key/recording/tuning/level). **L1/R1** switches sounds; **Listen** picks the audition lane.

| Control | Role | Owned fields |
| --- | --- | --- |
| Brightness | Modulation depth (control travel, not measured spectrum) | Modulator TL only (carrier TL unchanged; loudness can still shift with timbre). |
| Structure | 8 FM routing algorithms | Algorithm plus role-aware level balancing. |
| Harmonics | Round, Hollow, Reedy, Metal, Glass | Modulator MUL (1/2/3/5/7) only; carrier MUL and detune stay intact. |
| Edge | Feedback bite | Feedback `0`–`7` only. |
| Contour | Pluck, Held, Bloom, Short | Carrier AR/DR/SL/RR only. |

Additive **Structure** (4 carriers) disables Brightness and Harmonics; active carrier **SSG-EG** disables Contour so custom envelopes are preserved. Names, sweep, Ch3 offsets, AMS/FMS and song LFO stay untouched.

## Wider family coverage

Shared hardware resources (noise clocks, filters, envelopes, wave RAM, sample banks) keep their chip-specific ownership rules.

| Family | Sound controls | Hardware boundary |
| --- | --- | --- |
| NES & expansions | Voice-specific width, contour, register, wave, modulation or sample controls | Changing **Voice** across chips converts the slot's native type. DPCM/PCM mappings follow the selected key; EPSM rhythm needs the user's YM2608 ROM. |
| AY / YM2149 | Tone/noise source, contour, noise clock, hardware envelope | One shared noise generator and one shared hardware envelope across all 3 channels. |
| Sega PSG / GG / FM | PSG contour, chord, noise; FM voice and tone | Pitched noise shares Square 3. YM2413 ROM voices and the single shared custom patch stay distinct. |
| VIC-20 / C16 TED | Source, gate, contour, level, audition | Chip-wide master volume and TED DAC silence behavior follow hardware rules. |
| SAA1099 | Source, contour, stereo pan, noise, envelope motion | 6- and 12-channel variants keep per-triple shared noise and lanes 3/6 hardware envelopes. |
| Atari POKEY / TIA | Tone/noise choices, contours, movement (keycap / paddle layout) | Joined/filtered voices and channel restrictions disable unsupported controls. |
| PC Engine | Wave/noise/sample source, waveform or recording, contour, motion | Shared waves/samples are never overwritten; Noise requires PSG 5–6. |
| MSX SCC / SCC+ | Wave, contour, wave gesture, attack, audition | SCC shares wave RAM between channels 4 and 5. |
| WonderSwan / Color | Voice, wave/noise/recording, contour, tuning, playback | CPU voice, Hyper Voice and single shared Sound DMA keep their channel limits. |
| Virtual Boy VSU | Audition lane, timbre/grain, contour, gate, motion, level | Sweep/modulation belongs to Wave 5; Noise to the Noise channel. |
| OPL3 | Voicing, drawbar, reed, contour, release, drop | Uses real 2-op / 4-op routing (no separate hardware-drum type). |
| OPM (YM2151) | Colour, alloy, contour, bite, noise, fall | Hardware noise belongs to FM 8 op 4 only. |
| PC-88/98 OPN / OPNA | Separate FM, SSG, Rhythm and ADPCM faces | Rhythm needs the YM2608 ROM; ADPCM uses imported/generated samples. |
