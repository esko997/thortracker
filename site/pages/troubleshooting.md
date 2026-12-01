# Troubleshooting

Check the [release notes](https://github.com/esko997/thortracker/releases/latest) and [Download & install](/downloads/) first. Back up your `.thor` projects before changing versions or clearing app data.

## An Android update will not install

Official APKs use the production release key (fingerprint in [Android install](/downloads/#install)). Debug builds or builds older than 0.8.4 have a different signature and require a one-time uninstall first—**back up projects and export your keymap before uninstalling**, since app-private recovery and settings are deleted. Also verify the APK architecture and `.sha256` checksum.

## Steam or NextUI cannot start the app

- **Steam Deck / Linux:** verify the AppImage is executable (`chmod +x`), the Steam shortcut points to your stable symlink, and Steam Input passes controller buttons through. See the [Linux reference](/deck-reference/).
- **Brick Hammer / NextUI:** use the **NextUI `tg5040`** package with `Tools/tg5040/ThorTracker.pak/launch.sh` below SD root. Use **Quit** to return to NextUI; check `ThorTracker.txt` in NextUI's log directory.

## A note or channel is silent

- Confirm the instrument is compatible with that channel (e.g. PC Engine noise instruments require PSG 5 or 6).
- Load a bundled demo for that system and hold **X** while stopped to confirm audio output.
- Check envelope volume, sample key mapping and firmware (EPSM/OPNA rhythm drums require a user-imported [YM2608 rhythm ROM](../../docs/AUDIO_ENGINE.md#the-ym2608-rhythm-rom-shared-firmware)—never attach ROM files to bug reports).
- On Game Boy, instrument **0** is legato and stays silent after a cut because it does not retrigger. See [Sound and export rules](/manual/#sound-and-export-rules).

For crackles, dropouts or level issues, include sound system, device, app version, repro steps and diagnostics in a bug report.

## Controls or saved work look wrong

- **Bindings:** inspect active mappings in **Menu → Controls**. Imported custom keymaps keep conflicts rather than overwriting buttons, so newly added actions may start unbound. Always hold modifiers before pressing the action button and check which display has controller focus.
- **Projects & recovery:** recovery is separate from external Save, **Recover previous project** holds only one slot, and Undo is not saved. Never hand-edit a `.thor` version number to open it in an older release. See [Saving and recovery](/files/#saving-and-recovery).

<!-- include: docs/MANUAL.md :: About, diagnostics and bug reports -->

## Make a useful report

Open the [issue form](https://github.com/esko997/thortracker/issues/new/choose) with expected vs. actual behavior, minimal repro steps, app version, device/OS, sound system and whether the issue occurs in editing, live playback or export. Attach a small `.thor` project and reviewed diagnostics when possible; never attach signing keys, private paths or proprietary firmware.
