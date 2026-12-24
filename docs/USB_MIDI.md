# USB MIDI (Android Beta)

Drive external synths or DAWs over USB MIDI from Android handhelds using Thor Tracker's regular pattern editor, arrangement, undo and `.thor` project format.

## Setup

1. Open **Menu → Files → New USB MIDI song (Beta)** (or add USB tracks inside a Studio song—see below).
2. Select a track in Pattern, then open **Files → MIDI tracks and USB outputs** to pick a destination port, MIDI channel (`1`–`16`), program (`1`–`128`), gate percentage, velocity, add/remove tracks (removing a track affects all patterns), or enable MIDI clock.
3. **Connecting gear:**
   - **To a computer (peripheral mode):** connect a data-capable USB cable, switch Android's USB mode to **MIDI**, and select the handheld as a MIDI input on the computer. *(Some devices omit peripheral MIDI mode.)*
   - **To a synth or interface (host mode):** plug in a class-compliant USB MIDI device and pick its input port in track settings. If a port cannot be uniquely identified across reconnects, rebind after unplugging or restarting.

## Eurorack example with Endorphin.es Shuttle Control

The [Shuttle Control](https://www.endorphin.es/discontinued/p/shuttle-control) translates USB MIDI into control voltages. Android sends the performance. The rack generates the audio. This is a suggested patch based on the documented MIDI messages and the tracker's receiver tests. It has not been tested with a physical module.

1. Power the module from the rack. Use an [Android device with USB host/OTG and MIDI support](https://source.android.com/docs/core/audio/midi). Connect a data-capable USB-C to USB-B cable, or a USB OTG adapter and a printer cable, to the Shuttle socket marked **to device**. Early units use Micro-USB. The USB-A sockets marked **to host** serve a different role. Leave Android in host mode. See the [module connection diagram](https://endorphines.info/manuals/Shuttle_Control_manual_170327.pdf#page=5).
2. Choose an existing preset with pitch and gate on channel 1 or make a copy in the Cargo editor that matches your firmware. [Cargo4](https://cargo4.app/) is for v4. Check the preset after power-up. Output assignments vary by preset.
3. In **Files → New USB MIDI song (Beta)** select the first lane, then **Files → MIDI tracks and USB outputs… → Bind USB output**. Choose the Shuttle port. Leave **Channel** at **1**, **Bank** at **−1** and **Program** at **0**. The latter two settings suppress bank and program messages. [Program Change can recall another Shuttle preset](https://endorphines.info/manuals/Shuttle_Control_manual_170327.pdf#page=17).
4. Start with the first two outputs below. Test a single **C4** (MIDI 60) with Play. At speed 6 and the default 90% gate, the gate should go high for about 112.5 ms. To hear the result, route oscillator audio through a VCA controlled by the envelope. Check the VCA, filter and envelope if the gate responds but the rack stays quiet.

| Example output | Assign in Cargo | Patch to |
| --- | --- | --- |
| CV 1 | Channel 1 pitch, 1 V/oct | Oscillator pitch |
| CV 2 | Channel 1 gate, same voice as pitch | Envelope gate |
| CV 3 | Channel 1 CC1 | Filter modulation through an attenuator |
| CV 4 | Channel 1 CC74 | Timbre or another modulation input |
| CV 5 | MIDI clock PPQN/6 | Sequencer clock, one pulse per row |
| CV 6 | Start/Stop gate | A run input that accepts a sustained gate |

Choose **Gate** for note length. The [Cargo4 output reference](https://cargo4.app/) describes a fixed 10 ms pulse for **Trigger**, which is useful for drums. For pitch slides on compatible firmware, select the combined **1 V/oct with ±1 octave pitch bend** mode and set Thor Tracker’s **Receiver bend range** to **12** semitones. Start with plain 1 V/oct when testing basic tracking.

With the default controller assignments, effect **940** sends CC1 value 64 and **A20** sends CC74 value 32. The parameters are hexadecimal. Use separate channels and matching pitch/gate pairs for independent voices.

For synchronization enable **Clock / Start / Stop**. The Shuttle needs a transport start as well as clock pulses. **PPQN/24** gives one pulse per quarter note. For reset on Play, assign a separate Start trigger to a compatible reset input. See [clock divisions and transport outputs](https://endorphines.info/manuals/Shuttle_Control_manual_170327.pdf#page=14). Thor Tracker sends clock and starts a new run even when starting mid-song. It cannot follow a modular clock or send song position. Use Stop before unplugging. If disconnected, release stuck gates on the receiving hardware.

## Note mapping & channel sharing

- **Range:** `C0` = MIDI note `12`, `G9` = MIDI note `127`. Channels display `1`–`16`, programs `1`–`128`.
- **Shared destinations:** tracks targeting the same port and channel share program, pitch bend and CCs. Match the receiver's pitch-bend range to the track setting. Simultaneous tracks on the same pitch share a sounding note until the last release.
- **Panic:** silences all channels owned by the song; a disconnected receiver must be silenced locally.

## Pattern effects

Each row has **4 effect columns**, evaluated left to right (later commands in the same family win; parameters are hex):

| Code | Action |
| --- | --- |
| `0xy` | Cycle root and two upward semitone offsets within the row |
| `1xx` / `2xx` | Bend pitch up / down by `xx` cents across the row |
| `3xx` / `4xx` | Raise / lower expression (CC11) by `xx` steps across the row |
| `5xx` | Subdivide the row into `1`–`16` strikes |
| `6xx` | Delay first strike by `xx/256` of the row |
| `7xx` | Add `1`–`8` decaying echoes within the row |
| `8xx` | Override attack velocity (`1`–`127`) |
| `9xx` / `Axx` | Send `0`–`127` to the track's first / second named CC |

- **Slides & resets:** pitch/expression slides step in 5 equal increments across the row and hold through blank rows and loops (expression clamps `0`–`127`, bend clamps at wheel limits; a named CC11 write updates the starting expression immediately).
- **Note & transport rules:** a fresh pattern note centers pitch bend at its first strike (including delayed strikes); retriggers, echoes and live audition keep current bend; expression carries across notes. Starting playback centers bend, sets full expression, sends bank/program messages and reconstructs preceding CCs. **Stop** cancels pending increments and restores bend/expression changed by the tracker.

## Timing & clock

- Android runs **48 ticks/s** with 4 rows per quarter note (**speed 6 = 120 BPM**). **Gate** is a percentage of each strike.
- **MIDI Clock** sends 6 pulses per row to each bound port. Starting from the cursor begins a new external Start; pattern/song loops keep clock running. Song Position Pointer and Continue are not sent.
- Entering a pattern loop first restores earlier controller values from played orders. Parked orders are skipped. Repeating the loop keeps the new values.
- **No offline WAV export** for USB MIDI output.

## Mixed Studio + USB MIDI projects

Choose **Files → New Studio song** and open **Studio tracks and destinations…** to assign each of its 1–8 tracks to **Internal instruments** or **USB MIDI**. See [Studio instruments](MANUAL.md#studio-internal-instruments).

- Internal patches/samples live in the shared instrument bank; USB bank, program and CC bindings stay on the track. Track insert pedals do not process USB MIDI tracks.
- Editing local gain, pan, sends, inserts or parameter assignments keeps the USB transport running. Changing a USB destination or clock setting stops playback and releases active notes.
- The internal audio engine drives the row clock and paces USB output against presentation time (not guaranteed sample-accurate on external receivers). A missing or failed route/clock halts both destinations. USB MIDI playback is Android-only.

## Lifecycle & reliability notes

- Tracks use stable IDs independent of lane order, destination or channel. One monotonic worker timeline dispatches simultaneous messages per port together (clock first).
- Leaving the Android activity pauses playback and runs transport cleanup (releasing owned notes, sustain and bend); returning requires a fresh **Play**. Android cannot verify receiver delivery—if a cable disconnects mid-note, reconnect and press **Panic** or silence the synth.
