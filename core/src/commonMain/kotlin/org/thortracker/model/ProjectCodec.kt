package org.thortracker.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.thortracker.system.SoundSystems
import org.thortracker.system.SystemSound
import org.thortracker.system.studio.StudioAssets
import org.thortracker.system.studio.StudioSound

/** A project file that is malformed, from a newer/unknown format, or structurally invalid. */
class ProjectFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * Thor Tracker's own project format: UTF-8 JSON
 * `{"format":"thor-tracker-project","version":10,"backend":"gb-huge","backendVersion":1,"song":{...}}`.
 * Cells are `[note, instrument, effect, param]` arrays, followed by `effect, param` per further effect column on
 * systems with several ([Cell.more], the OPL3). Decoding is strict: unknown keys, wrong types,
 * unknown versions/backends and structurally invalid songs are rejected with [ProjectFormatException];
 * export-level problems ([org.thortracker.system.SoundSystem.errors]) are allowed so work in progress round-trips.
 * `backend` names the song's sound system ([SoundSystems]); the song repeats it, and its chip data is the song's
 * `sound` object, in that system's own shape ([org.thortracker.system.SoundSystem.soundSerializer]).
 *
 * Versions: 1 = initial format. 2 adds each pattern's editor-only `scale` (`{"root":0..11,"kind":"major"}`);
 * version 1 files have no scales and read as chromatic. 3 adds each pattern's played `length` (1-64);
 * older files read as 64 rows. 4 adds scale kinds beyond the original five (modes, harmonic/melodic minor,
 * blues, whole tone and others). 5 adds the song's optional microtuning `tuning`
 * (`{"name":...,"cents":[...],"root":note,"tolerance":5|10|20}` or null); older files have none. 6 adds the
 * song's editor-only `newPatternScale` (the scale new patterns start with); older files read as chromatic.
 * 7 adds `parkedOrders` (ascending order indices skipped by playback and export); older files park none.
 * 8 (development builds only) nested the chip data in `sound` and counted notes from C-0 in each system's own
 * naming. 9 makes every note (and the tuning root) scientific pitch: 0 = C0 (16.35 Hz), 57 = A4 = 440 Hz, so the same
 * number is the same pitch on every system. Older files are upgraded by their system
 * ([org.thortracker.system.SoundSystem.upgradeProject]; versions 1-7 are Game Boy songs).
 * 10 adds optional source attribution in `tuning.provenance`; older tunings have empty provenance. Only the chosen
 * tuning's identity and credit are saved, never its catalogue. Every save writes the current version.
 *
 * `backendVersion` is the version of the system's own song data ([org.thortracker.system.SoundSystem.backendVersion]),
 * upgraded by [org.thortracker.system.SoundSystem.upgradeBackend]: Game Boy 1; NES 2 adds the DPCM channel (a fifth
 * track; NES 1 songs gain an empty one), DPCM samples and instruments' DPCM mappings; NES + MMC5 3 adds the MMC5 PCM
 * lane (an eighth track; version 2 MMC5 songs gain an empty one), PCM samples and instruments' PCM mappings; SID 1;
 * OPL3 (`opl3-fm`) 1; Mega Drive (`ym2612-fm`) 2 adds PCM 1-3 (tracks 10-12; version 1 songs gain three empty ones),
 * PCM kits and samples, FM 3's mode and voices' FM 3 operator offsets.
 * AY-3-8910 / YM2149 (`ay-zx128`, `ay-msx`, `ay-atari-st`, `ay-cpc`; the sound names its `variant`, which must be the backend's) 1.
 * PC Engine (`pce-huc6280`) 1. SCC (`msx-scc`) 1; SCC+ (`msx-scc-plus`) 1; OPM (`ym2151-opm`) 1.
 * PC-88/98 OPN (`ym2203-opn`) and OPNA (`ym2608-opna`) 1 (OPNA ADPCM-B sample data is one Base64 string per sample).
 * Atari 2600 (`atari2600-tia-ntsc`, `atari2600-tia-pal`) 1.
 * Atari POKEY (`atari-pokey`) 1.
 * VIC-20 (`vic20-vic`) 1, C16/Plus/4 (`c16-ted`) 1 and Virtual Boy VSU (`vb-vsu`) 1.
 * WonderSwan (`ws-wonderswan`) 1 and WonderSwan Color (`ws-wonderswan-color`) 1 (their `sound` names its model: `color`).
 * SAM Coupé (`sam-saa1099`) 1; Creative Music System (`cms-saa1099`) 1.
 * Game Boy Advance / Maxmod (`gba-maxmod`) 1: embedded PCM samples, note maps and XM envelopes.
 */
object ProjectCodec {
    const val FORMAT = "thor-tracker-project"
    const val VERSION = 10

    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = false
        isLenient = false
        allowSpecialFloatingPointValues = false
        coerceInputValues = false
    }

    @Serializable
    private data class Envelope(
        @SerialName("format") val format: String,
        @SerialName("version") val version: Int,
        @SerialName("backend") val backend: String,
        @SerialName("backendVersion") val backendVersion: Int,
        @SerialName("song") val song: SongFile,
    )

    /** A [Song] as stored: shared fields, the system id and the system's own `sound` object. */
    @Serializable
    private data class SongFile(
        @SerialName("title") val title: String = "Untitled",
        @SerialName("artist") val artist: String = "",
        @SerialName("comment") val comment: String = "",
        /** Absent in hand-written files: the project's backend. */
        @SerialName("backend") val backend: String? = null,
        @SerialName("ticksPerRow") val ticksPerRow: Int = 6,
        @SerialName("loopOrder") val loopOrder: Int = 0,
        @SerialName("patterns") val patterns: List<Pattern>,
        @SerialName("orders") val orders: List<Int>,
        @SerialName("sound") val sound: JsonElement,
        @SerialName("tuning") val tuning: Tuning? = null,
        @SerialName("newPatternScale") val newPatternScale: Scale = Scale.CHROMATIC,
        @SerialName("parkedOrders") val parkedOrders: List<Int> = emptyList(),
    )

    /** Text-only legacy projects; use [prepareDocument] for arbitrary projects. */
    fun encode(song: Song): String {
        if (((song.sound as? StudioSound)?.assets?.decodedBytes ?: 0) != 0) {
            throw ProjectFormatException("Sample-bearing Studio projects must be saved as a .thor bundle")
        }
        return encodeManifest(song)
    }

    /** Validates the snapshot before opening/replacing the destination. */
    fun prepareDocument(song: Song): ProjectDocument {
        val manifest = encodeManifest(song).encodeToByteArray()
        if (manifest.size > StudioBundle.MAX_JSON_BYTES) throw ProjectFormatException("Project JSON exceeds the 16 MiB limit")
        return ProjectDocument(manifest, (song.sound as? StudioSound)?.assets ?: StudioAssets.EMPTY)
    }

    /** Convenient in-memory adapter; platforms can stream via [prepareDocument] and [readDocument]. */
    fun encodeBytes(song: Song): ByteArray {
        val document = prepareDocument(song)
        val bytes = ByteArray(document.size)
        var at = 0
        document.writeTo { chunk, count ->
            chunk.copyInto(bytes, at, endIndex = count)
            at += count
        }
        return bytes
    }

    fun decodeBytes(bytes: ByteArray, androidMidi: Boolean = false): Song {
        var at = 0
        return readDocument(androidMidi) { dst, offset, length ->
            if (at == bytes.size) -1 else {
                val count = minOf(length, bytes.size - at)
                bytes.copyInto(dst, offset, at, at + count)
                at += count
                count
            }
        }
    }

    /** A standard bounded read: positive byte count, or -1 at EOF. */
    fun readDocument(androidMidi: Boolean = false, read: (ByteArray, Int, Int) -> Int): Song =
        readSnapshot(androidMidi, read)

    internal fun readSnapshot(
        androidMidi: Boolean,
        read: (ByteArray, Int, Int) -> Int,
        onBundle: ((StudioAssets, Int, Int) -> Unit)? = null,
        onVersion: ((Boolean) -> Unit)? = null,
    ): Song {
        val source = ProjectSource(read)
        val prefix = ByteArray(StudioBundle.MAGIC_BYTES)
        try {
            val count = source.upTo(prefix, prefix.size)
            if (StudioBundle.isBundle(prefix, count)) {
                val (manifest, assets, checksum) = StudioBundle.read(prefix, source)
                val text = try { manifest.decodeToString(throwOnInvalidSequence = true) }
                catch (e: CharacterCodingException) { throw ProjectFormatException("Studio bundle manifest is not UTF-8", e) }
                return decodeManifest(text, androidMidi, assets, onVersion).also {
                    onBundle?.invoke(assets, checksum, ProjectDocument(manifest, assets).size)
                }
            }
            return decodeManifest(source.json(prefix, count).decodeToString(), androidMidi, onVersion = onVersion)
        } catch (e: ProjectFormatException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw ProjectFormatException("Project data is invalid: ${e.message}", e)
        }
    }

    private fun encodeManifest(song: Song): String {
        val system = song.system
        val problems = system.structuralErrors(song)
        if (problems.isNotEmpty()) throw ProjectFormatException("Song cannot be saved: ${problems.joinToString("; ")}")
        @Suppress("UNCHECKED_CAST") // a song's sound is always its system's
        val sound = json.encodeToJsonElement(system.soundSerializer as KSerializer<SystemSound>, song.sound)
        val file = SongFile(song.title, song.artist, song.comment, system.id, song.ticksPerRow, song.loopOrder, song.patterns,
            song.orders, sound, song.tuning, song.newPatternScale, song.parkedOrders)
        return json.encodeToString(Envelope.serializer(), Envelope(FORMAT, VERSION, system.id, system.backendVersion, file))
    }

    /** @throws ProjectFormatException for anything that is not a readable, structurally valid project. */
    fun decode(text: String, androidMidi: Boolean = false): Song = decodeManifest(text, androidMidi)

    internal fun decodeManifest(
        text: String,
        androidMidi: Boolean,
        assets: StudioAssets? = null,
        onVersion: ((migrated: Boolean) -> Unit)? = null,
    ): Song {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw ProjectFormatException("Not a Thor Tracker project: the file is not valid JSON", e)
        }
        if (root !is JsonObject) throw ProjectFormatException("Not a Thor Tracker project: expected a JSON object")
        val format = (root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (format != FORMAT) throw ProjectFormatException("Not a Thor Tracker project (format is ${format ?: "missing"})")
        val version = (root["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw ProjectFormatException("Project version is missing or not a number")
        if (version > VERSION) throw ProjectFormatException("Project version $version was written by a newer Thor Tracker; this version reads up to $VERSION")
        if (version < 1) throw ProjectFormatException("Project version $version is invalid")
        val backend = (root["backend"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val system = if (backend == org.thortracker.system.midi.MidiSystem.ID) {
            if (!androidMidi) throw ProjectFormatException("Open this USB MIDI Beta project in Thor Tracker on Android")
            org.thortracker.system.midi.MidiSound().system
        } else backend?.let(SoundSystems::find) ?: throw ProjectFormatException(
            "Project backend \"${backend ?: "missing"}\" is not supported; this version reads ${SoundSystems.ALL.joinToString { "\"${it.id}\"" }}"
        )
        val backendVersion = (root["backendVersion"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw ProjectFormatException("Backend data version is missing or not a number")
        if (backendVersion !in 1..system.backendVersion) {
            throw ProjectFormatException("${system.name} data version $backendVersion is not supported; this version reads 1-${system.backendVersion}")
        }
        if (version < SCALE_VERSION && hasPatternKey(root, "scale")) {
            throw ProjectFormatException("Project version $version cannot contain pattern scales (added in version $SCALE_VERSION)")
        }
        if (version < LENGTH_VERSION && hasPatternKey(root, "length")) {
            throw ProjectFormatException("Project version $version cannot contain pattern lengths (added in version $LENGTH_VERSION)")
        }
        if (version < EXTENDED_SCALES_VERSION && usesExtendedScale(root)) {
            throw ProjectFormatException("Project version $version cannot contain the newer scales (added in version $EXTENDED_SCALES_VERSION)")
        }
        if (version < TUNING_VERSION && hasTuning(root)) {
            throw ProjectFormatException("Project version $version cannot contain a song tuning (added in version $TUNING_VERSION)")
        }
        val provenance = ((root["song"] as? JsonObject)?.get("tuning") as? JsonObject)?.get("provenance")
        if (version < 10 && provenance != null) {
            throw ProjectFormatException("Project version $version cannot contain tuning provenance (added in version 10)")
        }
        if (version < NEW_PATTERN_SCALE_VERSION && hasNewPatternScale(root)) {
            throw ProjectFormatException("Project version $version cannot contain a new-pattern scale (added in version $NEW_PATTERN_SCALE_VERSION)")
        }
        val parked = (root["song"] as? JsonObject)?.get("parkedOrders")
        if (version < PARKED_VERSION && parked is JsonArray && parked.isNotEmpty()) {
            throw ProjectFormatException("Project version $version cannot contain parked orders (added in version $PARKED_VERSION)")
        }
        val upgraded = (root["song"] as? JsonObject)?.takeIf { version < PITCH_VERSION || backendVersion < system.backendVersion }?.let { song ->
            try {
                val current = if (version < PITCH_VERSION) system.upgradeProject(song, version) else song
                val data = if (backendVersion < system.backendVersion) system.upgradeBackend(current, backendVersion) else current
                JsonObject(root + ("song" to data))
            } catch (e: IllegalArgumentException) {
                throw ProjectFormatException("Project data is invalid: ${e.message}", e)
            }
        } ?: root
        val song = try {
            val file = json.decodeFromJsonElement(Envelope.serializer(), upgraded).song
            if (file.backend != null && file.backend != backend) {
                throw ProjectFormatException("Song backend \"${file.backend}\" does not match the project backend \"$backend\"")
            }
            val decoded = json.decodeFromJsonElement(system.soundSerializer, file.sound)
            val sound = if (assets == null) decoded else {
                if (decoded !is StudioSound) throw ProjectFormatException("A sample bundle must contain a Studio project")
                decoded.copy(assets = assets)
            }
            Song(file.title, file.artist, file.comment, file.ticksPerRow, file.loopOrder, file.patterns, file.orders,
                sound, file.tuning, file.newPatternScale, file.parkedOrders)
        } catch (e: SerializationException) {
            throw ProjectFormatException("Project data is invalid: ${e.message}", e)
        } catch (e: ProjectFormatException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw ProjectFormatException("Project data is invalid: ${e.message}", e)
        }
        val decodedSystem = song.system
        if (decodedSystem.id != system.id) {
            throw ProjectFormatException("Project data is invalid: The song is for ${decodedSystem.name}, not ${system.name}")
        }
        val problems = decodedSystem.structuralErrors(song)
        if (problems.isNotEmpty()) throw ProjectFormatException("Project data is invalid: ${problems.joinToString("; ")}")
        onVersion?.invoke(version < VERSION || backendVersion < system.backendVersion)
        return song
    }

    /** First format version whose notes are scientific pitch (0 = C0, A4 = 57 = 440 Hz) for every system. */
    private const val PITCH_VERSION = 9

    /** First format version with per-pattern scales. */
    private const val SCALE_VERSION = 2

    /** First format version with per-pattern lengths. */
    private const val LENGTH_VERSION = 3

    /** First format version with scale kinds outside [ScaleKind.V2]. */
    private const val EXTENDED_SCALES_VERSION = 4

    /** First format version with a song tuning. */
    private const val TUNING_VERSION = 5

    /** First format version with the song's scale for new patterns. */
    private const val NEW_PATTERN_SCALE_VERSION = 6

    /** First format version with parked orders. */
    private const val PARKED_VERSION = 7

    private val V2_SCALE_NAMES = ScaleKind.V2.map { ScaleKind.serializer().descriptor.getElementName(it.ordinal) }.toSet()

    private fun usesExtendedScale(root: JsonObject): Boolean =
        ((root["song"] as? JsonObject)?.get("patterns") as? JsonArray)?.any { p ->
            val kind = (((p as? JsonObject)?.get("scale") as? JsonObject)?.get("kind") as? JsonPrimitive)?.content
            kind != null && kind !in V2_SCALE_NAMES
        } == true

    private fun hasPatternKey(root: JsonObject, key: String): Boolean =
        ((root["song"] as? JsonObject)?.get("patterns") as? JsonArray)?.any { (it as? JsonObject)?.containsKey(key) == true } == true

    private fun hasTuning(root: JsonObject): Boolean =
        (root["song"] as? JsonObject)?.get("tuning").let { it != null && it !is JsonNull }

    /** True for a guiding (non-chromatic) new-pattern scale; a chromatic one is what older versions mean anyway. */
    private fun hasNewPatternScale(root: JsonObject): Boolean {
        val kind = ((root["song"] as? JsonObject)?.get("newPatternScale") as? JsonObject)?.get("kind") as? JsonPrimitive
        return kind != null && kind.content != "chromatic"
    }
}
