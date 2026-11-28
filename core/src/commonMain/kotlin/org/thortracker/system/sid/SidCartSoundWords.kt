package org.thortracker.system.sid

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.NumberText
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.system.sid.SidInstrumentView.Row

/**
 * Every sentence the SID Sound screen's description line can show, and the short capitals its lists, tabs and chips
 * use, in one place. The wording is the original editor's (the row texts of [SidAdvancedPainter], the footer of
 * [SidSoundPainter], [SidInstrumentView.helpSections]) cut to two lines of the smallest canvas; nothing here says
 * more than the original does. Everything here builds strings: the painter asks only when what it describes changed.
 */
internal object SidCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every table."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The voice Listen plays this sound on. Filter presets route that voice."
    const val CUSTOM = "Custom: kept exactly as it is until a choice is made here."

    /** The Sound face's five controls. */
    val CONTROL = Array(SidSoundControl.entries.size) { SidSoundControl.entries[it].label.uppercase() }

    /** Each control's choices in capitals; Tail's sixteen are release times. */
    val CHOICE = Array(SidSoundControl.entries.size) { c ->
        val control = SidSoundControl.entries[c]
        Array(SidSoundMacros.steps(control)) { SidSoundMacros.label(control, it).uppercase() }
    }

    /** The footer the original Sound face always shows, and what the Color control is doing, each long and short. */
    val SHARED = arrayOf("SHARED FILTER · LAST START WINS", "SHARED FILTER")
    val CLAIM_LEAVE = arrayOf("LEAVE: NO NEW FILTER CLAIM", "LEAVE: NO NEW CLAIM", "NO NEW CLAIM")
    val CLAIM_CUSTOM = arrayOf("CUSTOM ROUTING · SEE ADVANCED", "CUSTOM: SEE ADVANCED", "SEE ADVANCED")
    val CLAIM_ALL = arrayOf("COLOR ROUTES ALL 3 VOICES", "ROUTES ALL 3 VOICES", "ALL 3 VOICES")

    /** The pages: on the tabs from longest to shortest, and in the list's Page row. */
    val PAGE_LONG = arrayOf("ENVELOPE", "WAVE", "PULSE", "FILTER", "VIBRATO·HR", "TABLES")
    val PAGE_MEDIUM = arrayOf("ENV", "WAVE", "PULSE", "FILT", "VIB", "TABS")
    val PAGE_SHORT = arrayOf("ENV", "WAV", "PUL", "FIL", "VIB", "TAB")

    val TABLE = Array(SidTables.NAMES.size) { SidTables.NAMES[it].uppercase() }
    val TABLE_SHORT = arrayOf("WAVE", "PULS", "FILT", "SPD")

    /** The Advanced list's rows, by [Row]. */
    val ROW = Array(Row.entries.size) {
        when (Row.entries[it]) {
            Row.SLOT -> "SLOT"
            Row.NAME -> "NAME"
            Row.LISTEN -> "LISTEN ON"
            Row.PAGE -> "PAGE"
            Row.PRESET -> "PRESET"
            Row.ATTACK -> "ATTACK"
            Row.DECAY -> "DECAY"
            Row.SUSTAIN -> "SUSTAIN"
            Row.RELEASE -> "RELEASE"
            Row.LENGTH -> "PROGRAM"
            Row.STEPS -> "STEPS"
            Row.RESTART -> "RESTART"
            Row.GATE_TIMER -> "GATE TIMER"
            Row.FIRST_WAVE -> "FIRST WAVE"
            Row.VIB_DELAY -> "VIBRATO"
            Row.VIB_SPEED -> "VIB SPEED"
            Row.VIB_DEPTH -> "VIB DEPTH"
            Row.VIB_MODE -> "DEPTH IN"
            Row.TABLE -> "TABLE"
            Row.RAW -> "TABLE ROW"
        }
    }

    val VOICES = arrayOf("V1", "V2", "V3")
    val RESTART = arrayOf("HARD", "GATE", "LEGATO")
    val RESTART_VALUE = arrayOf("HARD", "GATE OFF", "LEGATO")
    val VIB_MODE = arrayOf("FREQ", "SEMITONE")

    /** A program row's step kinds as the listing letters them. */
    val KIND = Array(SidPrograms.Kind.entries.size) {
        when (val k = SidPrograms.Kind.entries[it]) {
            SidPrograms.Kind.COMMAND -> "CMD"
            else -> k.label.uppercase()
        }
    }

    /** The wave program's commands, short enough for a listing column; the status line says them in full. */
    private val COMMAND = arrayOf(
        "", "PORTA UP", "PORTA DOWN", "TONEPORTA", "VIBRATO", "ATK/DECAY", "SUS/REL", "WAVEFORM",
        "WAVE PRG", "PULSE PRG", "FILTER PRG", "FILTER CTL", "CUTOFF", "VOLUME", "FUNKTEMPO", "TEMPO",
    )

    fun command(code: Int): String = "${SidRules.effectChar(code)} ${COMMAND.getOrElse(code) { "" }}".trimEnd()

    /** "2MS", "1.5S": a time as the screen letters it. */
    fun time(ms: Int): String = SidInstrumentView.msText(ms).replace(" ", "").uppercase()

    fun attackMs(v: Int): Int = SidInstrumentView.ATTACK_MS[v and 15]
    fun fallMs(v: Int): Int = 3 * SidInstrumentView.ATTACK_MS[v and 15]

    fun ticks(n: Int): String = if (n == 1) "1 TICK" else "$n TICKS"

    /** The first-frame waveform in a few capitals for the list. */
    fun firstWave(w: Int): String = when (w) {
        0x09 -> "09 TEST+G"
        0x00 -> "00 KEEP"
        0xFF -> "FF KEEP+G"
        0xFE -> "FE KEEP-G"
        else -> hex2(w)
    }

    // ---- sentences ---------------------------------------------------------------------------------------------

    /** What a Sound control is doing for [ins]. */
    fun control(control: SidSoundControl, ins: SidInstrument, index: Int): String {
        if (SidSoundMacros.overridden(control, ins)) return when (control) {
            SidSoundControl.PULSE -> "Custom: the wave program starts pulse programs itself. See Advanced."
            SidSoundControl.COLOR -> "Custom: the wave program drives the filter itself. See Advanced."
            else -> "Custom: the wave program sets the envelope itself. See Advanced."
        }
        return when (control) {
            SidSoundControl.VOICE -> if (index < 0) "A custom wave program. Choosing a voice here replaces it." else "The waveform. Choosing one replaces only the wave program."
            SidSoundControl.PULSE -> when {
                !SidSoundFace.enabled(control, ins) -> "Pulse works on the Pulse voice: choose Pulse under Voice first."
                index < 0 -> "A custom pulse program. Choosing a width here replaces it."
                index == 0 -> "Inherit: no pulse program, the width stays as the voice had it."
                index >= 3 -> "The pulse width sweeps up and down by a pulse program."
                else -> "The pulse wave's width, set once when the note starts."
            }
            SidSoundControl.CONTOUR -> if (index < 0) CUSTOM else "Attack, decay and sustain: how the note rises and how it holds."
            SidSoundControl.TAIL -> "Release: ${SidInstrumentView.msText(fallMs(ins.release))} for the note to die away after OFF."
            SidSoundControl.COLOR -> when {
                index < 0 -> "A custom filter program. Refine its routing in Advanced."
                index == 0 -> "Leave: starts no filter program. It does not bypass one another voice started."
                else -> "One filter for all three voices: the last sound to start one wins."
            }
        }
    }

    fun slot(edit: String, clear: String): String = "The 63 sound slots. $edit picks this one for note entry, $clear resets it."

    fun page(page: Page): String = when (page) {
        Page.ENVELOPE -> "Envelope: attack, decay, sustain level and release, and presets to start from."
        Page.WAVE -> "Wave program: a row a tick sets waveform and pitch. Arpeggios, drums."
        Page.PULSE -> "Pulse program: set a width (800 is square), then sweep it for some ticks."
        Page.FILTER -> "Filter program: passband, resonance and voices, then the cutoff and sweeps."
        Page.START -> "How a note starts (hard restart, gate timer, first wave) and the vibrato."
        Page.TABLES -> "The song's four tables as the player reads them. Read only."
    }

    /** The preset the sound is, named and described; [named] false leaves the name to the list, where both do not fit. */
    fun preset(ins: SidInstrument, voice: Int, editLr: String, named: Boolean = true): String {
        val i = SidPresets.indexOf(ins, voice)
        return when {
            i < 0 -> "Custom. $editLr picks a preset to start from; it replaces the whole sound."
            named -> "${SidPresets.ALL[i].name}: ${SidPresets.ALL[i].description}."
            else -> "${SidPresets.ALL[i].description}."
        }
    }

    fun attack(ins: SidInstrument): String = "Attack ${NumberText.hex(ins.attack)}: ${SidInstrumentView.msText(attackMs(ins.attack))} to reach full level."
    fun decay(ins: SidInstrument): String = "Decay ${NumberText.hex(ins.decay)}: ${SidInstrumentView.msText(fallMs(ins.decay))} to fall to the sustain level."
    fun sustain(ins: SidInstrument): String = "Sustain ${NumberText.hex(ins.sustain)}: the level, ${ins.sustain * 100 / 15}%, while the note is held."
    fun release(ins: SidInstrument): String = "Release ${NumberText.hex(ins.release)}: ${SidInstrumentView.msText(fallMs(ins.release))} to fall silent after OFF."

    fun program(table: Int, p: SidProgram, editLr: String): String = when {
        p.rows.isNotEmpty() -> "${p.rows.size} row${if (p.rows.size == 1) "" else "s"}, at table rows ${hex2(p.at)}-${hex2(p.at + p.size - 1)}. $editLr adds or drops rows at the end."
        table == SidTables.WAVE -> "No wave program: the waveform stays as it is. $editLr adds rows."
        table == SidTables.PULSE -> "No pulse program: the pulse width stays as it is. $editLr adds rows."
        else -> "No filter program: the filter is left alone. $editLr adds rows."
    }

    /** The row under the cursor: why it cannot play, or what it does and how its column is changed. */
    fun step(table: Int, p: SidProgram, step: Int, field: SidPrograms.Field?, edit: String, editLr: String): String {
        val name = SidTables.NAMES[table].lowercase()
        if (step >= p.rows.size) return if (p.rows.isEmpty()) "No $name program yet. $edit adds its first row." else "$edit adds row ${p.rows.size + 1}, a copy of the last one."
        SidTables.rowProblem(table, p.rows, step)?.let { return "Row ${step + 1} cannot play: $it." }
        val does = SidTables.describe(table, p.rows[step])
        return when {
            field == null -> "$does."
            field.toggle -> "$does. $edit switches ${field.label}."
            else -> "$does. $editLr changes the ${field.label.lowercase()}."
        }
    }

    fun restart(ins: SidInstrument): String = when (ins.restart) {
        SidRestart.HARD -> "Hard restart: silenced with the song's HR envelope first, for clean attacks."
        SidRestart.GATE_OFF -> "Gate off only: no hard restart. A faster attack that may click."
        SidRestart.LEGATO -> "Legato: no gate off, the envelope keeps running under the new note."
    }

    fun gateTimer(ins: SidInstrument): String =
        "The gate goes off ${ins.gateTimer} tick${if (ins.gateTimer == 1) "" else "s"} before the note. Keep it below the tempo."

    fun firstWaveSentence(w: Int, editLr: String, editUd: String): String = when (w) {
        0x09 -> "09, test and gate: a clean, hard start, the usual one. $editUd sets any byte."
        0x00 -> "00: keep the waveform. Smooth, may click. $editLr steps the usual ones."
        0xFF -> "FF: keep the waveform, gate on. $editLr steps the usual ones."
        0xFE -> "FE: keep the waveform, gate off. $editLr steps the usual ones."
        else -> "${hex2(w)}: ${SidTables.waveformName(w)} on the first tick."
    }

    fun vibratoDelay(v: SidVibrato): String =
        if (!v.active) "No vibrato. Set a delay to start one." else "The vibrato starts ${v.delay} tick${if (v.delay == 1) "" else "s"} into the note."

    fun vibratoSpeed(v: SidVibrato): String =
        if (!v.active) "No vibrato. Set a delay on the row above to start one." else "The pitch turns round every ${v.speed} tick${if (v.speed == 1) "" else "s"}."

    fun vibratoDepth(v: SidVibrato): String = when {
        !v.active -> "No vibrato. Set a delay to start one."
        v.noteIndependent -> "1/${1 shl v.depth} of a semitone a tick: the same width on every note."
        else -> "${hex2(v.depth)} frequency units a tick: wider on high notes."
    }

    fun vibratoMode(v: SidVibrato): String =
        if (v.noteIndependent) "Depth in semitone steps: the same width on every note." else "Depth in frequency units: wider on high notes."

    fun table(table: Int, used: Int): String =
        if (table == SidTables.SPEED) "Speed table, $used of ${SidTables.ROWS} rows used. Vibratos and effects 1-4 and E make them."
        else "${SidTables.NAMES[table]} table, $used of ${SidTables.ROWS} rows used. The sounds' programs make them."

    fun freeRow(row: Int): String = "Table row ${hex2(row)} is free."

    fun ownedRow(row: Int, owner: Int, name: String, index: Int, meaning: String, edit: String): String =
        "Row ${hex2(row)}: sound ${hex2(owner)} $name, row ${index + 1}. $meaning. $edit edits it."

    /** A speed table row read every way the player may read it, as the original lists it. */
    fun speedRow(value: Int): String {
        val l = value shr 8
        val r = value and 0xFF
        return "Portamento ${NumberText.hex(value, 3)} a tick, or vibrato speed ${l and 0x7F}${if (l >= 0x80) " (note-independent)" else ""} depth ${hex2(r)}, or funktempo $l/$r."
    }

    /** The same in capitals for one line of the table. */
    fun speedBrief(value: Int): String {
        val l = value shr 8
        val r = value and 0xFF
        return "PORTA ${NumberText.hex(value, 3)} · VIB ${l and 0x7F}${if (l >= 0x80) "N" else ""}/${hex2(r)} · FUNK $l/$r"
    }

    /** Who holds the chip's one filter where the song is heard: a full line, and one for a narrow screen. */
    fun owner(o: SidFilterOwner.Owner?, name: String, brief: Boolean): String = when {
        o == null -> if (brief) "FILTER: NOT STARTED YET" else "FILTER: NO VOICE HAS STARTED A FILTER PROGRAM YET"
        o.off -> if (brief) "FILTER OFF: B00 ON V${o.voice + 1}" else "FILTER: OFF (B00 ON VOICE ${o.voice + 1}, ORDER ${hex2(o.order)} ROW ${hex2(o.row)})"
        brief -> "FILTER: V${o.voice + 1} RUNS SOUND ${hex2(o.slot)}"
        else -> "FILTER: VOICE ${o.voice + 1} RUNS SOUND ${hex2(o.slot)} ${name.uppercase()} (SINCE ${hex2(o.order)}:${hex2(o.row)})"
    }

    /** How a note starts, on two lines of the screen; [brief] is the second line for a narrow one. */
    fun start(ins: SidInstrument, song: SidSound, line: Int, brief: Boolean = false): String = when (ins.restart) {
        SidRestart.HARD -> if (line == 0) "${ticks(ins.gateTimer)} BEFORE EACH NOTE:"
            else "GATE OFF, ENVELOPE ${hex2(song.hardRestartAttackDecay)}${hex2(song.hardRestartSustainRelease)}${if (brief) "" else " (SONG VIEW)"}"
        SidRestart.GATE_OFF -> if (line == 0) "${ticks(ins.gateTimer)} BEFORE EACH NOTE:" else "GATE OFF"
        SidRestart.LEGATO -> if (line == 0) "LEGATO: NOTES GLIDE" else if (brief) "UNDER A RUNNING ENVELOPE" else "UNDER A RUNNING ENVELOPE, NO GATE OFF"
    }

    /** The voices' short names, the Sound face's waveforms where the full word has no room, and a passband in letters. */
    val VOICE_SHORT = arrayOf("TRI", "SAW", "PULSE", "NOISE")

    fun passbandShort(bits: Int): String {
        val parts = listOfNotNull("LP".takeIf { bits and SidTables.LOWPASS != 0 }, "BP".takeIf { bits and SidTables.BANDPASS != 0 }, "HP".takeIf { bits and SidTables.HIGHPASS != 0 })
        return if (parts.isEmpty()) "NONE" else parts.joinToString("+")
    }
}
