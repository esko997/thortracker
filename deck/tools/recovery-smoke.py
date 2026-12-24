"""Exercise file-manager launches on the packaged app, with private state and no real devices."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def stamp(path):
    info = path.stat()
    return info.st_ino, info.st_mtime_ns, path.read_bytes()


def exercise(binary, root):
    examples = Path(__file__).resolve().parents[2] / "examples"
    incoming = examples / "controller-study.thor"
    state = root / "state"
    state.mkdir()
    (state / "theme").write_text("cartridge-basic")
    working = state / "working.thor"
    previous = state / "previous.thor"
    env = dict(os.environ, THORTRACKER_DATA=str(state), THORTRACKER_DOCUMENTS=str(root / "documents"),
               APPIMAGE_EXTRACT_AND_RUN="1", SDL_VIDEO_DRIVER="offscreen", SDL_AUDIO_DRIVER="dummy",
               LP_NUM_THREADS="1", SDL_JOYSTICK_HIDAPI="0", SDL_JOYSTICK_LINUX_CLASSIC="0")
    for name in ("HOME", "XDG_DATA_HOME", "XDG_CONFIG_HOME", "XDG_STATE_HOME", "XDG_CACHE_HOME", "TMPDIR"):
        (root / name).mkdir()
        env[name] = str(root / name)

    def launch(path=None, script=""):
        args = [binary] + ([path] if path else []) + ["size=640x456", "seconds=2", "script=" + script]
        run = subprocess.run(args, env=env, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             text=True, timeout=60)
        check(run.returncode == 0 and "screenshot: true" in run.stdout, run.stdout[-1200:])
        return run.stdout

    # Start with the current codec, so a migration cannot explain a subsequent rewrite.
    launch(examples / "thor-groove.thor")
    edited = json.loads(working.read_bytes())
    edited["song"]["title"] = "An unsaved edit"
    working.write_text(json.dumps(edited))
    before = stamp(working)
    log = launch(incoming)
    check("popup=Open another project?" in log, "Missing startup choice")
    check(stamp(working) == before and not previous.exists(), "Pending launch changed a recovery slot")
    launch(incoming, "96")  # A on Resume
    check(stamp(working) == before and not previous.exists(), "Resume changed a recovery slot")

    previous.mkdir()  # Force the backup rename to fail even as root.
    launch(incoming, "20,96")  # Down, A on Back up and open
    check(stamp(working) == before and previous.is_dir(), "A failed backup discarded the working song")
    previous.rmdir()
    launch(incoming, "20,96")
    check(json.loads(previous.read_bytes()) == edited, "Outgoing song missing from previous")
    title = json.loads(incoming.read_bytes())["song"]["title"]
    check(json.loads(working.read_bytes())["song"]["title"] == title, "Incoming song missing from working")

    saved = stamp(working), stamp(previous)
    log = launch()
    check((stamp(working), stamp(previous)) == saved, "Idle restart rewrote a recovery file")
    frames = re.search(r"frames=(\d+)", log)
    check(frames and 1 <= int(frames[1]) <= 20, "Cartridge Basic kept painting while idle")
    print("Recovery OK · resume, failed backup, confirmed launch and idle restart")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="thor-recovery-") as directory:
        exercise(Path(sys.argv[1]).resolve(strict=True), Path(directory))
