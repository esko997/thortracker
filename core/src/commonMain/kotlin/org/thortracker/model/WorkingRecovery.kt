package org.thortracker.model

import org.thortracker.audio.i32le
import org.thortracker.audio.matchesTag
import org.thortracker.model.StudioBundle.Crc32
import org.thortracker.model.StudioBundle.putInt
import org.thortracker.system.studio.StudioAssets

/** Consume the supplied writer synchronously. The sink must throw if the write fails. */
typealias ProjectWriter = (sink: (bytes: ByteArray, count: Int) -> Unit) -> Unit

/**
 * Serial, private working-copy I/O. The base is always a complete, portable project. For unchanged
 * Studio PCM, atomically replace one small companion containing the entire latest manifest. There
 * is no edit chain to replay. Named files and the previous slot never depend on a companion.
 *
 * The checked bundle CRC, file length and cached PCM hashes identify the exact base. After a crash
 * between committing another bank and removing its predecessor's companion, [readEdits] ignores
 * the stale file. Do not advance the in-memory base until a checked rename has succeeded.
 */
class WorkingRecovery(private val androidMidi: Boolean = false) {
    private class Base(val assets: StudioAssets, val checksum: Int, val size: Int)
    private var base: Base? = null
    var migrated = false
        private set

    fun readBase(read: (ByteArray, Int, Int) -> Int): Song {
        base = null
        migrated = false
        return ProjectCodec.readSnapshot(androidMidi, read,
            onBundle = { assets, checksum, size -> base = Base(assets, checksum, size) },
            onVersion = { migrated = it })
    }

    /** Returns null for edits belonging to an older base. Malformed edits must be preserved and reported. */
    fun readEdits(read: (ByteArray, Int, Int) -> Int): Song? {
        val old = base ?: return null
        val source = ProjectSource(read)
        val header = ByteArray(HEADER_BYTES)
        require(source.upTo(header, header.size) == header.size && header.matchesTag(0, MAGIC)) {
            "Unknown or incomplete recovery edits"
        }
        val size = header.i32le(20)
        require(size in 1..StudioBundle.MAX_JSON_BYTES) { "Invalid recovery manifest size" }
        val manifest = ByteArray(size)
        require(source.upTo(manifest, size) == size) { "Incomplete recovery manifest" }
        val checksum = Crc32()
        checksum.update(header, header.size)
        checksum.update(manifest, size)
        val trailer = ByteArray(4)
        require(source.upTo(trailer, 4) == 4 && checksum.value == trailer.i32le(0) && source.upTo(trailer, 1) == 0) {
            "Recovery edits checksum does not match"
        }
        if (header.i32le(8) != old.checksum || header.i32le(12) != old.size ||
            header.i32le(16) != old.assets.hashCode()) return null
        return ProjectCodec.decodeManifest(manifest.decodeToString(throwOnInvalidSequence = true), androidMidi, old.assets) {
            migrated = it
        }
    }

    /**
     * Commit the supplied stream to the indicated file, or throw. Returns true for a companion
     * update. Only after a successful base commit (false) may the caller remove the old companion.
     */
    fun save(song: Song, baseSize: Long, commit: (edits: Boolean, writer: ProjectWriter) -> Unit): Boolean {
        val document = ProjectCodec.prepareDocument(song)
        val old = base
        if (old != null && old.size.toLong() == baseSize && old.assets == document.assets) {
            val body = document.manifest
            val header = ByteArray(HEADER_BYTES)
            for (i in MAGIC.indices) header[i] = MAGIC[i].code.toByte()
            header.putInt(8, old.checksum)
            header.putInt(12, old.size)
            header.putInt(16, old.assets.hashCode())
            header.putInt(20, body.size)
            val crc = Crc32()
            crc.update(header, header.size)
            crc.update(body, body.size)
            val trailer = ByteArray(4).also { it.putInt(0, crc.value) }
            commit(true) { sink ->
                sink(header, header.size)
                sink(body, body.size)
                sink(trailer, trailer.size)
            }
            migrated = false
            return true
        }
        var next: Base? = null
        commit(false) { sink ->
            if (document.assets.decodedBytes == 0) document.writeTo(sink)
            else {
                val checksum = StudioBundle.write(document.manifest, document.assets, sink)
                next = Base(document.assets, checksum, document.size)
            }
        }
        base = next
        migrated = false
        return false
    }

    companion object {
        const val SUFFIX = ".edits"
        private const val MAGIC = "THORED1\n"
        private const val HEADER_BYTES = 24
    }
}
