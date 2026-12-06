package org.thortracker.audio

import android.content.Context
import android.util.Log
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.thortracker.model.Song
import org.thortracker.system.studio.StudioEngine
import org.thortracker.system.studio.StudioModularAdmission
import org.thortracker.system.studio.StudioModularLimits
import org.thortracker.system.SoundSystem
import org.thortracker.system.ay.AyVgm
import org.thortracker.system.ay.AyVgmRenderer
import org.thortracker.system.opl3.Opl3Vgm
import org.thortracker.system.opl3.Opl3VgmRenderer
import org.thortracker.system.ws.WsVgm
import org.thortracker.system.ws.WsVgmRenderer
import org.thortracker.system.vsu.VsuVgm
import org.thortracker.system.vsu.VsuVgmRenderer
import org.thortracker.system.saa.SaaVgm
import org.thortracker.system.saa.SaaVgmRenderer
import org.thortracker.system.pokey.PokeyVgm
import org.thortracker.system.pokey.PokeyVgmRenderer
import org.thortracker.system.opn.OpnVgm
import org.thortracker.system.opn.OpnVgmRenderer
import org.thortracker.system.opm.OpmVgm
import org.thortracker.system.opm.OpmVgmRenderer
import org.thortracker.system.pce.PceVgm
import org.thortracker.system.pce.PceVgmRenderer
import org.thortracker.system.scc.SccVgm
import org.thortracker.system.scc.SccVgmRenderer
import org.thortracker.system.sms.SmsExport
import org.thortracker.system.sms.SmsVgmRenderer
import org.thortracker.system.ym2612.YmExport
import org.thortracker.system.ym2612.YmExportRenderer

/**
 * Song preview through the native chip engine (`libthortracker_audio.so`, `chip_engine.h`), output
 * through AAudio. It runs the engine of the song's own system ([SoundSystem.engine]) and replaces
 * it when a song of another system arrives (that stops playback).
 *
 * - [update] lowers the song with the system's [org.thortracker.system.PlaybackEngine.lower] (the
 *   same data its export uses) and hands the image to the running machine, which applies it at the
 *   next driver tick; the transport never restarts. What an edit changes when is the driver's own
 *   behaviour (docs/AUDIO_ENGINE.md, "Live-edit semantics").
 * - [play] reconstructs state by silently running the driver from the song start up to the target
 *   row (the engine's [org.thortracker.system.PlaybackEngine.seekTicks] max); beyond that, or if
 *   jumps make the row unreachable, it starts from driver-init state at the order start and
 *   silently replays that order's earlier rows.
 * - [audition] plays the note through the driver on a second machine with the song's current
 *   instruments; during playback the song's channel is muted by the driver and unmuted on
 *   release, resuming at that channel's next note.
 * - Work runs on one control thread; the audio callback never allocates or waits.
 */
class ChipAudio(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val mixedStudio: Boolean = false,
    private val modularLimits: StudioModularLimits = AndroidModularProfile.current,
) : TrackerAudio {
    private val executor = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "thor-audio-control").apply { isDaemon = true }
    }.apply {
        // close() must not wait for a pending idle check.
        executeExistingDelayedTasksAfterShutdownPolicy = false
        removeOnCancelPolicy = true
    }
    private val handleLock = Any()
    @Volatile private var handle = 0L
    @Volatile private var closed = false
    private class SongUpdate(var song: Song)
    private val songLock = Any()
    private var pendingSong: SongUpdate? = null // guarded by songLock; only the current queue segment coalesces
    @Volatile private var songError: String? = null
    // Covers queueing and preparation. Native position covers publication through callback acknowledgement.
    private val pendingTransport = AtomicInteger()

    /** The song the engine's current image was lowered from (audition note numbers depend on it, e.g. NES DPCM). */
    private var imageSong: Song? = null
    @Volatile private var commandError: String? = null
    @Volatile private var deviceError: String? = null

    // Control-thread state.
    private var system: SoundSystem? = null   // whose engine `handle` runs
    private var image = ByteArray(0)
    private var imageVersion = 0
    private var hasImage = false
    private var idleCheck: ScheduledFuture<*>? = null
    private var retrySong: Song? = null
    private var auditionSlot: Int? = null
    private var timingProbeEnabled = false
    // Mixed only: resolve the native row's image version to the exact USB score heard at that boundary.
    private val scores = if (mixedStudio) LinkedHashMap<Int, Song>() else null
    internal fun studioClockAlive(): Boolean = synchronized(handleLock) {
        handle != 0L && !closed && songError == null && nativeClockAlive(handle)
    }

    internal fun studioRow(cursor: Long, row: LongArray): Song? = synchronized(handleLock) {
        if (pendingTransport.get() != 0) return null
        error()?.let { throw IllegalStateException(it) }
        check(handle != 0L && !closed) { "Studio audio output closed" }
        when (nativeNextRow(handle, cursor, row)) {
            0 -> null
            1 -> checkNotNull(scores?.get(row[4].toInt())) { "Studio edits outran USB dispatch; stopped both destinations" }
            -2 -> throw IllegalStateException("USB worker missed the audio row history; stopped both destinations")
            else -> throw IllegalStateException("Studio audio clock stopped")
        }
    }

    override fun update(song: Song) {
        synchronized(songLock) {
            if (closed) return
            pendingSong?.let { it.song = song; return }
            val update = SongUpdate(song)
            pendingSong = update
            post(coalescedUpdate = true) {
                val next = synchronized(songLock) {
                    if (pendingSong === update) pendingSong = null
                    update.song
                }
                applySong(next)
            }
        }
    }

    override fun play(order: Int, row: Int) = post(transport = true) {
        retryFailedImage(ignoreAudition = true)
        imageSong?.let { if (refuseModular(it, null)) return@post }
        val h = readyHandle() ?: return@post
        val engine = system?.engine ?: return@post   // set whenever readyHandle has a handle
        val result = nativePlay(h, order, row, engine.seekTicks)
        commandError = if (result < 0) engineFailure(result, "play") else null
        if (result >= 0 && engine === StudioEngine) auditionSlot = null
        scheduleIdleCheck()
    }

    override fun stop() = post(transport = true) {
        commandError = null   // a failed command is over once its sound is
        val h = handle
        if (h != 0L) nativeStop(h)
        scheduleIdleCheck()
    }

    override fun silence() = post(transport = true) {
        commandError = null
        auditionSlot = null
        val h = handle
        if (h != 0L) nativePanic(h)
        scheduleIdleCheck()
    }

    override fun audition(channel: Int, note: Int, instrument: Int, detune: Int) = post {
        retryFailedImage()
        val engine = system?.engine
        if (engine == null) {
            commandError = songError ?: "No playable song loaded"
            return@post
        }
        val song = imageSong
        if (song == null) {
            commandError = songError ?: "No playable song loaded"
            return@post
        }
        engine.auditionProblem(song, channel, note, instrument, detune)?.let {
            commandError = it
            return@post
        }
        StudioModularAdmission.problem(song, modularLimits, instrument)?.let {
            if (handle != 0L) nativeReleaseAudition(handle)
            commandError = it
            scheduleIdleCheck()
            return@post
        }
        val h = readyHandle() ?: return@post
        val result = nativeAudition(h, channel, engine.note(song, channel, note, instrument), instrument, engine.fine(channel, note, detune))
        commandError = if (result < 0) engineFailure(result, "audition") else null
        if (result >= 0) {
            auditionSlot = if (song.sound is org.thortracker.system.studio.StudioSound) instrument else null
            // A held note keeps the stream: a pending idle check must not stop it before the
            // callback has picked the audition up.
            idleCheck?.cancel(false)
            idleCheck = null
        }
    }

    override fun releaseAudition() = post {
        commandError = null
        val h = handle
        if (h != 0L) nativeReleaseAudition(h)
        scheduleIdleCheck()
    }

    override fun position(): PlaybackPosition = synchronized(handleLock) {
        if (closed) return PlaybackPosition()
        // Read before nativePosition: seeing the control task finish also sees its native publication.
        val queued = pendingTransport.get() != 0
        val h = handle
        if (h == 0L) return PlaybackPosition(pending = queued)
        val packed = nativePosition(h)
        if (packed < 0) return PlaybackPosition(pending = queued)
        PlaybackPosition(
            playing = (packed shr 40) and 1L == 1L,
            order = ((packed shr 16) and 0xFF).toInt(),
            row = (packed and 0xFF).toInt(),
            pending = queued || (packed shr 41) and 1L == 1L,
        )
    }

    override fun error(): String? = deviceError ?: commandError ?: songError

    /** Queue optional per-callback measurements. Disabling pauses, not resets, this engine's counters. */
    fun setTimingProbe(enabled: Boolean) = post {
        timingProbeEnabled = enabled
        if (handle != 0L) nativeSetTimingProbe(handle, enabled)
    }

    /**
     * Measurements for latency tuning: sample rate, frames per burst, buffer size (frames), xruns,
     * worst callback (ns), last seek / audition preparation (ns), driver faults, last seek mode
     * (0 from song start, 1 from order start), exclusive stream, low-latency stream, last live
     * image apply inside the callback (ns), output latency used for the playhead and the raw
     * timestamp measurement (frames at 48 kHz; negative measurements fall back to the buffer size).
     * Timing groups indicate actual driver renders (none/song/audition/both), including Studio
     * continuation pulls. They do not count sounding voices or cached chip samples.
     * P99 is a histogram upper bound in ns: 0 for no samples, -1 above timingCeilingNs.
     * CpuMask samples the exit CPU (ids 0..63); CpuCount excludes failed thread-clock reads.
     * CpuTotalNs sums valid CPU samples; FrameTotal sums newly rendered song and audition frames.
     * OutputFrameTotal counts callback output once, including cached or silent frames.
     * Live counters may advance while diagnostics are read; all restart at engine replacement.
     */
    fun diagnostics(): Map<String, Long> = synchronized(handleLock) {
        val h = handle
        if (h == 0L) return emptyMap()
        val values = LongArray(DIAGNOSTIC_NAMES.size)
        nativeStats(h, values)
        val timing = LongArray(TIMING_NAMES.size)
        nativeTimingStats(h, timing)
        buildMap(values.size + timing.size + 1) {
            for (i in values.indices) put(DIAGNOSTIC_NAMES[i], values[i])
            for (i in timing.indices) put(TIMING_NAMES[i], timing[i])
            put("auditionActive", if (nativeAuditionActive(h)) 1L else 0L)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        synchronized(songLock) { pendingSong = null }
        try {
            executor.execute {
                try {
                    idleCheck?.cancel(false)
                    synchronized(handleLock) {
                        val h = handle
                        handle = 0L
                        if (h != 0L) nativeDestroy(h)
                    }
                } finally {
                    // Shut down from inside the destroy task: Android's ScheduledThreadPoolExecutor
                    // (b/202927404) cancels every queued task on shutdown() when delayed tasks are not
                    // kept, so calling it before this task ran would drop the destroy.
                    executor.shutdown()
                }
            }
        } catch (_: RejectedExecutionException) {
            executor.shutdown()
        }
        try {
            if (!executor.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Log.w(TAG, "audio control thread did not finish within $CLOSE_TIMEOUT_SECONDS s")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun post(transport: Boolean = false, coalescedUpdate: Boolean = false, block: () -> Unit) {
        synchronized(songLock) {
            if (closed) return
            // A command seals preceding updates. Later edits must not change the song that command observes.
            if (!coalescedUpdate) pendingSong = null
            if (transport) pendingTransport.incrementAndGet()
            try {
                executor.execute {
                    try {
                        if (!closed) block()
                    } catch (t: RuntimeException) {
                        // Never let a preview problem take down the host; report it instead.
                        Log.e(TAG, "audio command failed", t)
                        commandError = "Audio error: ${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        if (transport) pendingTransport.decrementAndGet()
                    }
                }
            } catch (_: RejectedExecutionException) {
                if (transport) pendingTransport.decrementAndGet()
            }
        }
    }

    private fun retryFailedImage(ignoreAudition: Boolean = false) {
        retrySong?.let { applySong(it, ignoreAudition) }
    }

    private fun applySong(song: Song, ignoreAudition: Boolean = false) {
        retrySong = null
        if (refuseModular(song, if (ignoreAudition) null else reservedAuditionSlot())) return
        val h = engineFor(song.system)
        if (h == 0L) {
            retrySong = song
            return
        }
        try {
            if (mixedStudio) StudioEngine.lowerInternal(song, image) else song.system.engine.lower(song, image)
        } catch (e: IllegalArgumentException) {
            if (song.system.engine === StudioEngine) {
                hasImage = false
                nativePanic(h)
                songError = e.message ?: "Invalid Studio project"
                return
            }
            val reason = e.message ?: "invalid song"
            songError = if (hasImage) "Playing the last playable version, not your latest edits: $reason" else reason
            return
        }
        imageVersion++
        val studio = song.sound as? org.thortracker.system.studio.StudioSound
        val old = imageSong?.sound as? org.thortracker.system.studio.StudioSound
        val wire = if (studio != null)
            StudioEngine.withResources(image, studio, includePcm = studio.assets !== old?.assets) else image
        if (scores != null) {
            // The USB worker needs cells/routes, not PCM. Never pin 64 historical sample banks here.
            val score = if(studio!=null && studio.assets.ids.isNotEmpty()) song.copy(sound=studio.copy(
                assets=org.thortracker.system.studio.StudioAssets.EMPTY)) else song
            val arranged = score.system.arranged(score)
            synchronized(handleLock) {
                scores[imageVersion] = arranged
                if (scores.size > 64) scores.remove(scores.keys.first())
            }
        }
        // Native preparation may decode PCM and allocate delay lines; never hold up the USB row reader.
        val result = nativeSetImage(h, wire, imageVersion)
        if (result == 0) {
            hasImage = true
            imageSong = song
            songError = null
        } else {
            if (song.system.engine === StudioEngine) {
                hasImage = false
                imageSong = null // force bank retransmission if native preparation failed after replacing it
                nativePanic(h)
                songError = "Studio player rejected its image (layout error $result)"
                return
            }
            songError = if (hasImage)
                "Playing the last playable version, not your latest edits: the player rejected the song data (layout error $result)"
            else "The player rejected the song data (layout error $result)"
        }
    }

    private fun reservedAuditionSlot(): Int? {
        if (auditionSlot != null && (handle == 0L || !nativeAuditionActive(handle))) auditionSlot = null
        return auditionSlot
    }

    /** Reject before lowering or native allocation; never keep playing an obsolete modular graph. */
    private fun refuseModular(song: Song, slot: Int?): Boolean {
        val problem = StudioModularAdmission.problem(song, modularLimits, slot) ?: return false
        if (handle != 0L) nativePanic(handle)
        auditionSlot = null
        hasImage = false
        imageSong = null
        retrySong = song
        commandError = null
        songError = problem
        scheduleIdleCheck()
        return true
    }

    /**
     * The handle of [next]'s engine: the running one, or a new one replacing another system's (its
     * transport, stream and image go with it). 0 when it cannot be created ([deviceError] says why).
     */
    private fun engineFor(next: SoundSystem): Long {
        if (next === system || (next.engine === StudioEngine && system?.engine === StudioEngine)) {
            system = next
            return handle
        }
        synchronized(handleLock) {
            val old = handle
            handle = 0L
            if (old != 0L) nativeDestroy(old)
        }
        system = null
        hasImage = false
        imageSong = null
        auditionSlot = null
        val created = nativeCreate(next.engine.id)
        if (created == 0L) {
            deviceError = "Audio engine could not start the ${next.name} player"
            return 0L
        }
        if (timingProbeEnabled) nativeSetTimingProbe(created, true)
        synchronized(handleLock) { handle = created }
        system = next
        if (image.size != next.engine.imageSize) image = ByteArray(next.engine.imageSize)
        deviceError = null
        return created
    }

    private fun readyHandle(): Long? {
        val h = handle
        if (h == 0L) return null
        if (!hasImage) {
            commandError = songError ?: "No playable song loaded"
            return null
        }
        val stream = nativeEnsureStream(h)
        deviceError = if (stream == 0) null else "Audio output unavailable (AAudio error $stream)"
        return if (stream == 0) h else null
    }

    private fun scheduleIdleCheck() {
        idleCheck?.cancel(false)
        idleCheck = executor.schedule({
            val h = handle
            if (h != 0L) nativeSuspendIfIdle(h)
        }, IDLE_SUSPEND_SECONDS, TimeUnit.SECONDS)
    }

    private fun engineFailure(code: Int, what: String) = when (code) {
        CHIP_ERR_IMAGE -> "Cannot $what: no valid song data loaded"
        CHIP_ERR_FAULT -> "Cannot $what: the driver faulted on this song data"
        else -> "Cannot $what (error $code)"
    }

    companion object {
        private const val TAG = "ChipAudio"
        private const val IDLE_SUSPEND_SECONDS = 10L
        private const val CLOSE_TIMEOUT_SECONDS = 2L
        private const val CHIP_ERR_IMAGE = -1
        private const val CHIP_ERR_FAULT = -2
        private val DIAGNOSTIC_NAMES = listOf(
            "sampleRate", "framesPerBurst", "bufferFrames", "xruns", "maxCallbackNs", "lastSeekNs",
            "lastAuditionPrepNs", "driverFaults", "lastSeekMode", "exclusive", "lowLatency", "lastLiveApplyNs",
            "outputLatencyFrames", "rawTimestampLatencyFrames",
        )
        private val TIMING_NAMES = buildList {
            addAll(listOf("timingEnabled", "timingBinNs", "timingCeilingNs"))
            val fields = listOf("Count", "WallMaxNs", "CpuMaxNs", "WallP99Ns", "CpuP99Ns", "MaxFrames", "CpuMask", "CpuCount")
            val groups = listOf("None", "Song", "Audition", "Both")
            for (group in groups) for (field in fields) add("timing$group$field")
            for (group in groups) {
                add("timing${group}CpuTotalNs")
                add("timing${group}FrameTotal")
                add("timing${group}OutputFrameTotal")
            }
        }

        init {
            System.loadLibrary("thortracker_audio")
            // Native VGM/XGM/XGC exports and WAV rendering (core has no native code).
            Opl3Vgm.renderer = Opl3VgmRenderer { image, maxTicks, tags ->
                nativeOpl3Vgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            SaaVgm.renderer = SaaVgmRenderer { image, maxTicks, tags ->
                nativeSaaVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            SccVgm.renderer = SccVgmRenderer { image, maxTicks, tags ->
                nativeSccVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            PceVgm.renderer = PceVgmRenderer { image, maxTicks, tags ->
                nativePceVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            OpmVgm.renderer = OpmVgmRenderer { image, maxTicks, tags ->
                nativeOpmVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            OpnVgm.renderer = OpnVgmRenderer { image, maxTicks, tags ->
                nativeOpnVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            PokeyVgm.renderer = PokeyVgmRenderer { image, maxTicks, tags ->
                nativePokeyVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            WsVgm.renderer = WsVgmRenderer { image, maxTicks, tags ->
                nativeWsVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            VsuVgm.renderer = VsuVgmRenderer { image, maxTicks, tags ->
                nativeVsuVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            YmExport.renderer = YmExportRenderer { image, format, maxTicks, tags ->
                nativeYmExport(image, format, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            AyVgm.renderer = AyVgmRenderer { variant, image, maxTicks, tags ->
                nativeAyVgm(variant, image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            SmsExport.renderer = SmsVgmRenderer { image, maxTicks, tags ->
                nativeSmsVgm(image, maxTicks, tags.title.encodeToByteArray(), tags.author.encodeToByteArray(), tags.date.encodeToByteArray())
            }
            WavExport.renderer = WavRenderer { engineId, image, options, spool ->
                NativeWavJob(nativeWavOpen(engineId, image, options.loops, options.fadeSeconds * 1000, options.maxSeconds, spool))
            }
        }

        /** A native WAV render (`chip_wav.h`) through JNI; one thread at a time, as [WavJob] requires. */
        private class NativeWavJob(private var handle: Long) : WavJob {
            private val values = LongArray(6)

            override fun run(ticks: Int): Boolean = when (val r = nativeWavRun(handle, ticks)) {
                0 -> true
                1 -> false
                CHIP_ERR_FAULT -> throw IllegalStateException("the driver faulted on this song data")
                else -> throw IllegalStateException("the file could not be written (storage full?)")
            }

            override fun status(): WavStatus {
                nativeWavStatus(handle, values)
                return WavStatus(values[0], values[1], values[2].toInt(), values[3] != 0L, values[4], values[5] != 0L)
            }

            override fun close() {
                if (handle != 0L) nativeWavClose(handle)
                handle = 0L
            }
        }

        @JvmStatic private external fun nativeCreate(systemId: String): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeSetImage(handle: Long, image: ByteArray, version: Int): Int
        @JvmStatic private external fun nativeEnsureStream(handle: Long): Int
        @JvmStatic private external fun nativePlay(handle: Long, order: Int, row: Int, maxTicks: Int): Int
        @JvmStatic private external fun nativeStop(handle: Long)
        @JvmStatic private external fun nativePanic(handle: Long)
        @JvmStatic private external fun nativeAudition(handle: Long, channel: Int, note: Int, instrument: Int, detune: Int): Int
        @JvmStatic private external fun nativeReleaseAudition(handle: Long)
        @JvmStatic private external fun nativeSuspendIfIdle(handle: Long): Boolean
        @JvmStatic private external fun nativePosition(handle: Long): Long
        @JvmStatic private external fun nativeNextRow(handle: Long, cursor: Long, row: LongArray): Int
        @JvmStatic private external fun nativeClockAlive(handle: Long): Boolean
        @JvmStatic private external fun nativeAuditionActive(handle: Long): Boolean
        @JvmStatic private external fun nativeStats(handle: Long, out: LongArray)
        @JvmStatic private external fun nativeSetTimingProbe(handle: Long, enabled: Boolean)
        @JvmStatic private external fun nativeTimingStats(handle: Long, out: LongArray)
        /** UTF-8 tag strings; throws IllegalArgumentException(loader problem) for a rejected image. */
        @JvmStatic private external fun nativeOpl3Vgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** WonderSwan / WonderSwan Color VGM (`ws/ws_export.h`); UTF-8 tags; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeWsVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** Virtual Boy VGM (`vsu/vsu_export.h`); UTF-8 tag strings; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeVsuVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** SAM Coupe or CMS (the image's variant); UTF-8 tag strings; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeSaaVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** POKEY VGM (`pokey/pokey_export.h`); UTF-8 tag strings; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativePokeyVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /**
         * `opn_export_vgm` (`opn/opn_export.h`) for a YM2203 or YM2608 image (the chip is the header's); UTF-8 tags;
         * throws IllegalArgumentException(loader problem) for a rejected image.
         */
        @JvmStatic private external fun nativeOpnVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** SCC or SCC+ (the image's variant); UTF-8 tag strings; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeSccVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** UTF-8 tag strings; throws IllegalArgumentException(loader problem) for a rejected image. */
        @JvmStatic private external fun nativePceVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** UTF-8 tags; throws IllegalArgumentException(loader problem) for a rejected image. */
        @JvmStatic private external fun nativeOpmVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** Format 0 VGM, 1 XGM, 2 XGC (`ym_export.h`); UTF-8 tags; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeYmExport(image: ByteArray, format: Int, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** `ay_export.h`: [variant] 0 ZX Spectrum 128, 1 MSX, 2 Atari ST, 3 Amstrad CPC; UTF-8 tags; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeAyVgm(variant: Int, image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** Master System VGM 1.51 (`sms_export.h`); UTF-8 tags; throws IllegalArgumentException(loader problem). */
        @JvmStatic private external fun nativeSmsVgm(image: ByteArray, maxTicks: Int, title: ByteArray, author: ByteArray, date: ByteArray): ByteArray
        /** `chip_wav.h`: a job rendering into [spool]; throws IllegalArgumentException(problem) when it cannot start. */
        @JvmStatic private external fun nativeWavOpen(systemId: String, image: ByteArray, loops: Int, fadeMs: Int, maxSeconds: Int, spool: String): Long
        @JvmStatic private external fun nativeWavRun(handle: Long, ticks: Int): Int
        @JvmStatic private external fun nativeWavStatus(handle: Long, out: LongArray)
        @JvmStatic private external fun nativeWavClose(handle: Long)

        /**
         * Installs the YM2608 rhythm ROM (`ym2608_rhythm_rom_install`, `ym2608_rhythm_rom.h`): process-wide firmware
         * every chip with rhythm drums plays them from (the NES EPSM's YMF288 and the YM2608). 0 = installed (identical
         * bytes again: no change), -1 = not 8192 bytes or other bytes than the installed ROM. Callers validate the
         * bytes first ([org.thortracker.system.fm.Ym2608RhythmRom.problem]); never called concurrently.
         */
        @JvmStatic external fun nativeInstallRhythmRom(rom: ByteArray): Int
    }
}
