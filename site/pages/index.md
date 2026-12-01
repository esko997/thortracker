# Make music, one row at a time.

<p class="lead">Thor Tracker is a controller-first chiptune and synth tracker for Android handhelds, Steam Deck / Linux and Brick Hammer. Write patterns, shape instruments and arrange songs with chip-specific sound engines, a built-in Studio synth suite, and complementary views across one or two displays.</p>

<div class="actions"><a href="/downloads/">Download & install</a><a href="/getting-started/#a-first-session">Make your first song</a></div>

**Thor Tracker 1.3.0** is available for Android, x86_64 Linux and Brick Hammer with NextUI, with the pixel-art *Cartridge* look enabled by default.

<figure class="hero-shot">
<img src="../../docs/media/pattern-and-keyboard-dual-screen.png" alt="Pattern and Keyboard views on two displays in Cartridge: notes entered from Keyboard appear in the Pulse 2 pattern channel.">
<figcaption>Dual-screen view: Pattern and Keyboard side by side in Cartridge.</figcaption>
</figure>

## Choose your instrument bench

<div class="platform-list"><a href="/downloads/#install"><strong>Android handhelds</strong><span>APK · single or dual screen</span></a><a href="/downloads/#steam-deck"><strong>Steam Deck / Linux</strong><span>x86_64 AppImage · one view at a time</span></a><a href="/downloads/#brick-hammer--nextui"><strong>Brick Hammer</strong><span>NextUI tg5040 · ARM64 Pak</span></a></div>

Navigate, edit, audition and arrange without leaving the controller. Tap **L2+R2** to open the Views menu, or hold a modifier briefly to reveal its chords. Start with [a first session](/getting-started/#a-first-session), then use the [pattern workflow](/getting-started/#pattern-workflow) and [controller reference](/controls/) for block editing, transport and shortcuts.

## One song, complementary views

Keep Pattern beside Keyboard for note entry, or Pattern beside Instrument for sound design. Each display has its own view and cursor; controller focus is explicit, so direct editor touch does not redirect the controller. With one display, switch views using the same editing commands. See [views and displays](/getting-started/#views-and-displays).

<figure class="hero-shot">
<img src="../../docs/media/brick-pattern.png" alt="Thor Tracker running on Brick Hammer: the bundled Thor Groove demo playing in the four-channel Game Boy pattern editor.">
<figcaption>Single-screen Pattern view (Brick Hammer screenshot).</figcaption>
</figure>

## Work with the chip — or build in Studio

Each classic song targets one [sound system](/systems/), not a generic synth with a different skin. SID programs, FM operators, wavetable banks and sample mappings follow their own chip and driver, with system-specific layouts, effects and hardware exports.

For modern synthesis without chip constraints, **Studio** adds built-in Mono, Sampler/Slicer, two-operator FM, Drums, Wavetable, Pluck and a 12-module patchable synthesizer with per-track insert FX chains, shared sends and pattern automation. On Android, Studio tracks can also drive external gear over [USB MIDI (beta)](https://github.com/esko997/thortracker/blob/main/docs/USB_MIDI.md).

Use [project files](/files/) to keep editable work, then export WAV audio or a supported system format. A register log is not a ready-to-run game driver; [export formats and limits](/files/#choose-a-delivery-format) explain the distinction.

## Shape the sound

<figure class="hero-shot">
<img src="../../docs/media/brick-gb-sound.png" alt="Game Boy Sound editor on Brick Hammer in Cartridge basic: the sound strip, bank tabs, a green LCD timbre display and musical controls.">
<figcaption>Brick Hammer screenshot: Game Boy Sound panel.</figcaption>
</figure>

Start with musical controls in **Sound** to adjust timbre, envelope or modulation, then open **Advanced** for detailed chip parameters. They edit the same patch, share Undo, and do not require conversion between two instrument formats. Follow the [instrument workflow](/getting-started/#instrument-workflow); use the [sound-system references](/systems/) for each chip's controls and limits.

## Compose beyond twelve equal steps

Load a **Scala `.scl`** file or choose a tuning from the library. Set its root and pitch-accuracy limit, then enter reachable degrees or fit existing notes. The selected chip and driver still determine which pitches can play. See [microtuning](/getting-started/#microtuning-song-tuning-from-a-scala-scl-file).

## A manual beside the machine

- [User guide](/getting-started/): first song, pattern editing, instruments, arrangement and tuning.
- [Projects & exports](/files/): save, recover, convert and deliver music.
- [Troubleshooting](/troubleshooting/): installation, silence, firmware and useful bug reports.
- [Complete manual](/manual/): detailed editing, instrument and format reference.
- [Source & licences](/licenses/): free software, bundled components and source pins.

Use a physical controller or touch where available; [input and navigation](/controls/) explains their differences.
