@file:OptIn(ExperimentalForeignApi::class)

package org.thortracker.deck

import kotlinx.cinterop.*
import org.thortracker.model.ProjectCodec
import org.thortracker.model.Song
import org.thortracker.model.WorkingRecovery
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.Popups
import platform.posix.*

/** Small POSIX file helpers for the Deck frontend (UTF-8 text and bytes, directories). */
object Files {
    val home: String = getenv("HOME")?.toKString() ?: "/tmp"

    fun readBytes(path: String, max: Long = 64L * 1024 * 1024): ByteArray? {
        val f = fopen(path, "rb") ?: return null
        try {
            fseek(f, 0, SEEK_END)
            val n = ftell(f)
            if (n < 0 || n > max) return null
            fseek(f, 0, SEEK_SET)
            val out = ByteArray(n.toInt())
            if (n > 0) out.usePinned { if (fread(it.addressOf(0), 1u, n.convert(), f).toLong() != n) return null }
            return out
        } finally {
            fclose(f)
        }
    }

    fun readText(path: String): String? = readBytes(path)?.decodeToString()

    fun readProject(path: String): Song = readStream(path) { ProjectCodec.readDocument(read = it) }

    fun readWorking(path: String, recovery: WorkingRecovery): Song = readStream(path, recovery::readBase)

    fun readEdits(path: String, recovery: WorkingRecovery): Song? =
        readStream(path + WorkingRecovery.SUFFIX, recovery::readEdits)

    private fun <T> readStream(path: String, decode: ((ByteArray, Int, Int) -> Int) -> T): T {
        val file = fopen(path, "rb") ?: error("Cannot read ${pretty(path)}")
        try {
            return decode { bytes, offset, length ->
                val count = bytes.usePinned { fread(it.addressOf(offset), 1u, length.convert(), file).toInt() }
                if (ferror(file) != 0) error("Read failed: ${pretty(path)}")
                if (count == 0) -1 else count
            }
        } finally {
            fclose(file)
        }
    }

    fun writeWorking(path: String, song: Song, recovery: WorkingRecovery) {
        val edits = path + WorkingRecovery.SUFFIX
        val length = memScoped {
            val info = alloc<stat>()
            if (stat(path, info.ptr) == 0) info.st_size.toLong() else -1L
        }
        val compact = recovery.save(song, length) { companion, writer ->
            check(write(if (companion) edits else path, sync = true) { sink ->
                writer(sink)
                true
            }) { "Cannot write working project" }
        }
        if (!compact) remove(edits)
    }

    fun writeProject(path: String, song: Song): Boolean {
        val document = ProjectCodec.prepareDocument(song)
        return write(path, sync = true) { sink ->
            document.writeTo(sink)
            true
        }
    }

    /** Writes via a temporary file and rename, so a crash never leaves a half-written file at [path]. */
    fun write(path: String, bytes: ByteArray): Boolean = write(path) { sink ->
        if (bytes.isNotEmpty()) sink(bytes, bytes.size)
        true
    }

    /** Commits only if [fill] reports a complete source and every write succeeds. */
    private fun write(path: String, sync: Boolean = false, fill: ((ByteArray, Int) -> Unit) -> Boolean): Boolean {
        // A second window may save a named project or preference at the same time.
        // Never truncate or rename another process's in-progress temporary file.
        val tmp = "$path.${platform.posix.getpid()}.tmp"
        val f = fopen(tmp, "wb") ?: return false
        var ok = false
        var written = true
        try {
            val complete = fill { bytes, count ->
                if (written && count > 0) written = bytes.usePinned { fwrite(it.addressOf(0), 1u, count.convert(), f).toInt() == count }
            }
            ok = complete && written && (!sync || (fflush(f) == 0 && fsync(fileno(f)) == 0))
        } finally {
            if (fclose(f) != 0) ok = false
            if (!ok) remove(tmp)
        }
        if (ok && rename(tmp, path) == 0) return true
        remove(tmp)
        return false
    }

    /**
     * Moves the file [from] to [to]: a rename, or (across file systems) a copy through [write] and removing [from].
     * [from] is gone afterwards either way; false when [to] was not written.
     */
    fun move(from: String, to: String): Boolean {
        if (rename(from, to) == 0) return true
        val f = fopen(from, "rb")
        var read = f != null
        val written = f != null && try {
            write(to) { sink ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = buffer.usePinned { fread(it.addressOf(0), 1u, buffer.size.convert(), f) }.toInt()
                    if (n > 0) sink(buffer, n)
                    if (n < buffer.size) { read = ferror(f) == 0; break }
                }
                read
            }
        } finally {
            fclose(f)
        }
        remove(from)
        return written && read
    }

    fun exists(path: String): Boolean = access(path, F_OK) == 0

    fun sameFile(a: String, b: String): Boolean = a == b || memScoped {
        val left = alloc<stat>()
        val right = alloc<stat>()
        stat(a, left.ptr) == 0 && stat(b, right.ptr) == 0 &&
            left.st_dev == right.st_dev && left.st_ino == right.st_ino
    }

    fun isDirectory(path: String): Boolean = memScoped {
        val st = alloc<stat>()
        stat(path, st.ptr) == 0 && (st.st_mode.toInt() and S_IFMT) == S_IFDIR
    }

    /** Creates [path] and its parents. */
    fun mkdirs(path: String) {
        var at = ""
        for (part in path.split('/')) {
            if (part.isEmpty()) continue
            at += "/$part"
            if (!exists(at)) mkdir(at, 0x1EDu) // 0755
        }
    }

    /** Names in [dir], without "." and ".."; null when it cannot be read. */
    fun list(dir: String): List<String>? {
        val d = opendir(dir) ?: return null
        val out = ArrayList<String>()
        try {
            while (true) {
                val e = readdir(d) ?: break
                val name = e.pointed.d_name.toKString()
                if (name != "." && name != "..") out += name
            }
        } finally {
            closedir(d)
        }
        return out
    }

    fun parent(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }

    /** [path] with the home directory shown as "~". */
    fun pretty(path: String): String = if (path == home || path.startsWith("$home/")) "~" + path.removePrefix(home) else path

    /** A file name from a song title: letters, digits, spaces, '_' and '-' only. */
    fun safeName(value: String): String = value.replace(Regex("[^A-Za-z0-9 _-]"), "_").take(80).ifBlank { "Untitled" }
}

/**
 * A controller-driven file browser in the shared popups (no system dialog, so it works in Gaming Mode). Lists
 * folders first, then files with one of [extensions]; choosing a file calls [picked]. In folder mode
 * ([saveName] set), the first row saves [saveName] in the folder shown, asking before replacing a file.
 */
class FileBrowser(
    private val popups: Popups,
    private val title: String,
    private val extensions: List<String>,
    private val saveName: String? = null,
    private val picked: (String) -> Unit,
) {
    fun show(start: String) = popups.show(spec(start), 0)

    private fun spec(dir: String): PopupSpec {
        val names = Files.list(dir).orEmpty().filter { !it.startsWith(".") }.sortedBy { it.lowercase() }
        val folders = names.filter { Files.isDirectory("$dir/$it") }
        val files = names.filter { name -> extensions.any { name.endsWith(it, ignoreCase = true) } && !Files.isDirectory("$dir/$name") }
        val items = ArrayList<PopupItem>()
        fun saveTo(name: String) {
            val path = "$dir/$name"
            if (Files.exists(path)) {
                popups.show(PopupSpec("Replace $name?", message = "A file with this name is already in ${Files.pretty(dir)}.",
                    items = listOf(PopupItem("Replace", PopupItem.Tone.DANGER) { picked(path) }, PopupItem.dismiss()), selected = 1), 0)
            } else picked(path)
        }
        if (saveName != null) items += PopupItem("Save here as $saveName", PopupItem.Tone.PRIMARY) { saveTo(saveName) }
        if (dir != "/") items += PopupItem("‹ Up to ${Files.pretty(Files.parent(dir))}") { popups.replaceTop(spec(Files.parent(dir))) }
        if (folders.isNotEmpty()) items += PopupItem.heading("Folders")
        for (f in folders) items += PopupItem("$f/") { popups.replaceTop(spec("$dir/$f")) }
        if (saveName == null) {
            items += PopupItem.heading(if (files.isEmpty()) "No ${extensions.joinToString(" or ")} files here" else "Files")
            for (f in files) items += PopupItem(f) { picked("$dir/$f") }
        } else if (files.isNotEmpty()) {
            items += PopupItem.heading("Already here (choose one to replace it)")
            for (f in files) items += PopupItem(f) { saveTo(f) }
        }
        items += PopupItem.dismiss()
        return PopupSpec("$title · ${Files.pretty(dir)}", items = items, selected = 0)
    }
}
