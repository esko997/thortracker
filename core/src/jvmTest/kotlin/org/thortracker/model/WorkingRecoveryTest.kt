package org.thortracker.model

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.thortracker.system.studio.SamplerPatch
import org.thortracker.system.studio.StudioAssets
import org.thortracker.system.studio.StudioPcm
import org.thortracker.system.studio.StudioSound

class WorkingRecoveryTest {
    private fun sampled(value: Float = 0.25f): Song {
        val bank = StudioAssets.EMPTY.add(StudioPcm.of(2, 48000, FloatArray(65536) { value }))
        val sound = StudioSound(assets = bank.assets).withPatch(1, SamplerPatch("Recorded", bank.id))
        return sound.system.blank().copy(sound = sound)
    }

    private class Disk {
        var store = WorkingRecovery()
        var base = byteArrayOf()
        var edits: ByteArray? = null

        fun save(song: Song, interrupt: Boolean = false, leaveOld: Boolean = false): Boolean {
            val compact = store.save(song, base.size.toLong()) { companion, write ->
                val bytes = ByteArrayOutputStream()
                write { block, count -> bytes.write(block, 0, count) }
                if (interrupt) error("simulated rename failure")
                if (companion) edits = bytes.toByteArray() else base = bytes.toByteArray()
            }
            if (!compact && !leaveOld) edits = null
            return compact
        }

        fun restart(): Song {
            store = WorkingRecovery()
            val initial = store.readBase(base.inputStream()::read)
            return edits?.let { store.readEdits(it.inputStream()::read) } ?: initial
        }
    }

    @Test fun metadataSavesReuseTheBankAndSurviveRestartAndUndo() {
        val disk = Disk()
        val song = sampled()
        assertFalse(disk.save(song))
        val base = disk.base
        val edited = song.copy(title = "Later")
        assertTrue(disk.save(edited))
        assertSame(base, disk.base)
        assertTrue(disk.edits!!.size * 20 < base.size)
        assertEquals(song, ProjectCodec.decodeBytes(base))
        assertEquals(edited, disk.restart())
        assertTrue(disk.save(song))
        assertEquals(song, disk.restart())
        assertEquals(edited, ProjectCodec.decodeBytes(ProjectCodec.encodeBytes(edited)))
    }

    @Test fun failedCommitsDoNotAdvanceTheBankOrLoseTheLastSave() {
        val disk = Disk()
        val old = sampled()
        val changed = sampled(-0.75f)
        disk.save(old)
        val kept = old.copy(title = "Recovered")
        disk.save(kept)
        assertThrows(IllegalStateException::class.java) { disk.save(old, interrupt = true) }
        assertThrows(IllegalStateException::class.java) { disk.save(changed, interrupt = true) }
        assertEquals(kept, disk.restart())
        assertFalse(disk.save(changed, leaveOld = true))
        assertEquals(changed, disk.restart())
        assertTrue(disk.save(changed.copy(title = "New bank")))
        assertFalse(disk.save(old, leaveOld = true))
        assertEquals(old, disk.restart())
        assertFalse(disk.save(Songs.blank(), leaveOld = true))
        assertEquals(Songs.blank(), disk.restart())
    }

    @Test fun corruptEditsCannotOverrideThePortableBase() {
        val disk = Disk()
        val song = sampled()
        disk.save(song)
        disk.save(song.copy(title = "Edited"))
        val complete = disk.edits!!
        for (invalid in listOf(complete.copyOf(12), complete.copyOf(complete.size - 1), complete + 0.toByte(),
            complete.clone().apply { this[25] = (this[25].toInt() xor 1).toByte() },
            complete.clone().apply { fill(-1, 20, 24) })) {
            disk.edits = invalid
            assertThrows(IllegalArgumentException::class.java) { disk.restart() }
            assertEquals(song, ProjectCodec.decodeBytes(disk.base))
        }
        disk.edits = null
        disk.base = byteArrayOf()
        assertFalse(disk.save(song))
        assertEquals(song, disk.restart())
    }

    @Test fun olderProjectIsDirtyUntilCommittedInTheCurrentFormat() {
        val disk = Disk()
        val song = Songs.blank()
        val json = ProjectCodec.encode(song)
        disk.base = json.replace("\"version\":${ProjectCodec.VERSION}", "\"version\":9").encodeToByteArray()
        assertEquals(song, disk.restart())
        assertTrue(disk.store.migrated)
        assertFalse(disk.save(song))
        assertFalse(disk.store.migrated)
        assertEquals(song, disk.restart())
        assertFalse(disk.store.migrated)
        assertEquals(json, disk.base.decodeToString())
    }
}
