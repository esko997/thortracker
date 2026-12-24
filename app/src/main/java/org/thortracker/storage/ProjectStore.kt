package org.thortracker.storage

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import org.thortracker.system.ExportFormat
import org.thortracker.model.ProjectCodec
import org.thortracker.model.ProjectWriter
import org.thortracker.model.WorkingRecovery
import org.thortracker.model.Song
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** App-private recovery never waits for potentially stalled document-provider I/O. */
class ProjectStore(context: Context) : AutoCloseable {
    private val context = context.applicationContext
    @Volatile private var closed = false
    @Volatile private var recoveryWritable = true
    private val main = Handler(Looper.getMainLooper())
    private val recovery = File(context.filesDir, "recovery.thor")
    private val edits = File(recovery.path + WorkingRecovery.SUFFIX)
    private val snapshots = WorkingRecovery(androidMidi = true)
    private val previous = File(context.filesDir, "previous.thor")
    // Inspected only on the serial recovery executor, after any older in-flight write has finished.
    private var committed: Song? = null
    private var archiving = false
    private var scheduled: ScheduledFuture<*>? = null
    var onError: ((String) -> Unit)? = null

    fun restore(callback: (Song?, String?) -> Unit) {
        recoveryExecutor.execute {
            var song: Song? = null
            var message: String? = null
            try {
                committed = null
                restoreLegacyBackup(recovery)
                if (recovery.exists()) {
                    val base = recovery.inputStream().buffered().use { snapshots.readBase(it::read) }
                    song = base
                    if (edits.exists()) {
                        try {
                            val newer = edits.inputStream().buffered().use { snapshots.readEdits(it::read) }
                            if (newer != null) song = newer else edits.delete()
                        } catch (e: Exception) {
                            val preserved = File(context.filesDir, "unreadable-${System.currentTimeMillis()}.edits")
                            val saved = edits.renameTo(preserved)
                            if (!saved) recoveryWritable = false
                            message = "Recovered the last full snapshot. Newer edits could not be read. " +
                                if (saved) "Preserved as ${preserved.name}." else "Edits protected. Use Save as."
                        }
                    }
                    if (!snapshots.migrated) committed = song
                } else if (edits.exists()) {
                    error("Recovery edits have no sample bundle")
                }
            } catch (e: Exception) {
                val suffix = "unreadable-${System.currentTimeMillis()}.thor"
                try {
                    for (extension in listOf("", ".bak", ".new", WorkingRecovery.SUFFIX, WorkingRecovery.SUFFIX + ".new")) {
                        val source = File(recovery.path + extension)
                        if (source.exists()) {
                            val preserved = File(context.filesDir, "$suffix$extension")
                            check(source.renameTo(preserved)) { "Could not preserve ${source.name}" }
                        }
                    }
                    message = "Could not load recovery: ${e.message}. Preserved as $suffix."
                } catch (preserveError: Exception) {
                    recoveryWritable = false
                    message = "Recovery is unreadable and could not be moved: ${preserveError.message}. Automatic recovery writes are disabled to protect it; use Save as."
                }
            }
            deliver { callback(song, message) }
        }
    }

    @Synchronized
    fun autosave(song: Song, immediate: Boolean = false) {
        if (closed || !recoveryWritable) return
        scheduled?.cancel(false)
        scheduled = recoveryExecutor.schedule({
            if (recoveryWritable && (committed !== song || !recovery.isFile)) {
                try {
                    restoreLegacyBackup(recovery)
                    val compact = snapshots.save(song, recovery.length()) { companion, writer ->
                        val target = if (companion) edits else recovery
                        commit(prepare(target, writer), target)
                    }
                    if (!compact) edits.delete()
                    committed = song
                } catch (e: Exception) { fail("Recovery save failed", e) }
            }
        }, if (immediate) 0 else 250, TimeUnit.MILLISECONDS)
    }

    /**
     * Serialize and sync off the UI thread. Only the final, checked rename runs in the
     * same UI turn as the version check and the swap. A stale request leaves both slots alone.
     */
    @Synchronized
    fun archive(song: Song, current: () -> Boolean = { true }, archived: () -> Unit) {
        if (closed) return
        if (archiving) {
            deliver { onError?.invoke("A project backup is already in progress. Please try again.") }
            return
        }
        archiving = true
        recoveryExecutor.execute {
            try {
                val document = ProjectCodec.prepareDocument(song)
                restoreLegacyBackup(previous)
                val pending = prepare(previous, document::writeTo)
                deliver {
                    archiving = false
                    if (!current()) {
                        pending.delete()
                        return@deliver
                    }
                    try {
                        commit(pending, previous)
                    } catch (e: Exception) {
                        fail("Previous-project backup failed. Current song unchanged", e)
                        return@deliver
                    }
                    archived()
                }
            } catch (e: Exception) {
                deliver { archiving = false }
                fail("Previous-project backup failed. Current song unchanged", e)
            }
        }
    }

    fun open(uri: Uri, callback: (Song) -> Unit) {
        providerExecutor.execute {
            try {
                val song = context.contentResolver.openInputStream(uri)?.buffered()?.use {
                    ProjectCodec.readDocument(androidMidi = true, read = it::read)
                } ?: error("The selected provider did not open the document")
                deliver { callback(song) }
            } catch (e: Exception) { fail("Open failed; current song unchanged", e) }
        }
    }

    fun save(uri: Uri, song: Song, callback: () -> Unit) {
        providerExecutor.execute {
            try {
                val document = ProjectCodec.prepareDocument(song)
                context.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { stream ->
                    document.writeTo { bytes, count -> stream.write(bytes, 0, count) }
                } ?: error("The selected provider did not open the document for writing")
                deliver(callback)
            } catch (e: Exception) { fail("Save failed; app-private recovery retained", e) }
        }
    }

    /** [uri] is a newly created export document, never the working project; remove it if generation or writing fails. */
    fun export(uri: Uri, song: Song, format: ExportFormat, callback: () -> Unit) {
        providerExecutor.execute {
            try {
                val bytes = format.export(song)
                context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                } ?: error("The selected provider did not open the export destination")
                deliver(callback)
            } catch (e: Exception) {
                val removed = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
                val cleanup = if (removed) "" else "; the incomplete export destination could not be removed"
                fail("${format.extension.uppercase()} export failed$cleanup", e)
            }
        }
    }

    fun previous(callback: (Song) -> Unit) {
        recoveryExecutor.execute {
            try {
                restoreLegacyBackup(previous)
                val song = read(previous)
                deliver { callback(song) }
            } catch (e: Exception) { fail("No readable previous-project backup", e) }
        }
    }

    private fun read(file: File): Song =
        file.inputStream().buffered().use { ProjectCodec.readDocument(androidMidi = true, read = it::read) }

    // Older Android AtomicFile implementations used a .bak while a write was in progress.
    private fun restoreLegacyBackup(file: File) {
        val backup = File(file.path + ".bak")
        if (backup.exists()) check(backup.renameTo(file)) { "Cannot recover ${file.name}" }
    }

    // AtomicFile.finishWrite may only log a failed rename. Here failure must prevent replacement.
    private fun prepare(file: File, write: ProjectWriter): File {
        val pending = File(file.path + ".new")
        try {
            FileOutputStream(pending).use { output ->
                write { bytes, count -> output.write(bytes, 0, count) }
                output.fd.sync()
            }
            return pending
        } catch (e: Exception) {
            if (pending.isFile) pending.delete()
            throw e
        }
    }

    private fun commit(pending: File, file: File) {
        if (!pending.renameTo(file)) {
            pending.delete()
            error("Cannot commit ${file.name}")
        }
    }

    private fun fail(message: String, exception: Exception) {
        deliver { onError?.invoke("$message: ${exception.message ?: exception.javaClass.simpleName}") }
    }

    private fun deliver(callback: () -> Unit) {
        main.post { if (!closed) callback() }
    }

    override fun close() {
        closed = true
        onError = null
        main.removeCallbacksAndMessages(null)
        // Queued recovery writes finish in order before the next Activity's restore.
    }

    companion object {
        private val recoveryExecutor = Executors.newSingleThreadScheduledExecutor()
        private val providerExecutor = Executors.newSingleThreadExecutor()
    }
}
