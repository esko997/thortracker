#include "audio_engine.h"

#include <android/log.h>

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <new>

#include <dlfcn.h>
#include <sched.h>

#define LOG_TAG "ThorTrackerAudio"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace thortracker {
namespace {

int64_t now_ns() {
    timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

int64_t thread_cpu_ns() {
    timespec ts;
    if (clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts) != 0) return -1;
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

aaudio_data_callback_result_t data_callback(AAudioStream* stream, void* user, void* audio, int32_t frames) {
    return static_cast<Engine*>(user)->render(stream, static_cast<float*>(audio), frames);
}

void error_callback(AAudioStream*, void* user, aaudio_result_t error) {
    static_cast<Engine*>(user)->on_error(error);
}

// AAudioStreamBuilder_setUsage exists from API 28; minSdk is 26, so resolve it at runtime
// instead of linking it (a direct call would fail to load on API 26/27).
void request_game_usage(AAudioStreamBuilder* builder) {
    using SetUsage = void (*)(AAudioStreamBuilder*, aaudio_usage_t);
    static const auto set_usage =
        reinterpret_cast<SetUsage>(dlsym(RTLD_DEFAULT, "AAudioStreamBuilder_setUsage"));
    // GAME instead of the default MEDIA: an interactive instrument, not media playback
    // (media may be routed to a deep-buffer output, e.g. audio.deep_buffer.media=true).
    if (set_usage) set_usage(builder, AAUDIO_USAGE_GAME);
}

bool after(uint32_t a, uint32_t b) { return static_cast<int32_t>(a - b) > 0; }

constexpr int64_t kPlayingBit = int64_t{1} << 40;

int64_t pack_position(bool playing, int order, int row) {
    return (playing ? kPlayingBit : 0) | (static_cast<int64_t>(order & 0xFF) << 16) | (row & 0xFF);
}

}  // namespace

ChipImage* Engine::new_image() { return static_cast<ChipImage*>(calloc(1, ops_->image_storage)); }

Engine* Engine::create(const ChipEngineOps* ops) {
    if (!ops) return nullptr;
    Engine* e = new (std::nothrow) Engine(ops);
    if (!e) return nullptr;
    bool ok = (e->control_image_.data = e->new_image()) != nullptr;
    for (int i = 0; i < 3 && ok; ++i) {
        ok = (e->image_storage_[i].data = e->new_image()) != nullptr;
        e->images_.slots[i] = &e->image_storage_[i];
    }
    for (int i = 0; i < 6 && ok; ++i) {
        e->slot_storage_[i].machine = ops->create(kSampleRate);
        ok = e->slot_storage_[i].machine != nullptr;
    }
    if (!ok) {
        delete e;
        return nullptr;
    }
    for (int i = 0; i < 3; ++i) {
        e->play_slots_.slots[i] = &e->slot_storage_[i];
        e->audition_slots_.slots[i] = &e->slot_storage_[3 + i];
    }
    for (int i = 0; i < kRing; ++i) {
        e->ring_frame_[i].store(0);
        e->ring_pos_[i].store(0xFFFFFFFFu);
    }
    return e;
}

Engine::~Engine() {
    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        close_stream_locked();
    }
    for (auto& slot : slot_storage_) {
        if (slot.machine) ops_->destroy(slot.machine);
    }
    for (auto& image : image_storage_) { studio_live_destroy(image.studio); free(image.data); }
    studio_bank_drop(studio_bank_);
    studio_wave_bank_drop(studio_waves_);
    studio_graph_bank_drop(studio_graphs_);
    free(control_image_.data);
}

int Engine::set_image(const uint8_t* bytes, size_t size, uint32_t version) {
    const bool studio = ops_ == &studio_mono_ops;
    // Load into the triple-buffer back slot first so a rejected non-Studio image preserves
    // control_image_ and has_image_ (keeping "playing the last playable version" valid).
    ImageSlot* back = images_.back();
    const int loaded = studio ? studio_load_score(back->data, bytes, size, &studio_bank_, &studio_graphs_) :
        ops_->load_image(back->data, bytes, size);
    if (loaded != CHIP_OK || (studio && studio_prepare_waves(back->data, &studio_waves_,
                                                            slot_storage_[0].machine) != CHIP_OK)) {
        if (studio) has_image_ = false;
        return CHIP_ERR_IMAGE;
    }
    if (studio && studio_live_prepare(&back->studio, back->data, kSampleRate) != CHIP_OK) {
        has_image_ = false;
        return CHIP_ERR_IMAGE;
    }
    std::memcpy(control_image_.data, back->data, ops_->image_storage);
    control_image_.version = version;
    back->version = version;
    images_.publish();
    has_image_ = true;
    return CHIP_OK;
}

int Engine::play(int order, int row, int max_ticks) {
    if (!has_image_) return CHIP_ERR_IMAGE;
    const int64_t t0 = now_ns();
    MachineSlot* slot = play_slots_.back();
    int mode = CHIP_SEEK_FROM_START;
    int r = ops_->start(slot->machine, control_image_.data, order, row, max_ticks, &mode);
    if (r != CHIP_OK) return r;
    // If AAudio reported stream death during the seek, reopen before publishing so the new
    // slot->seq is strictly after ensure_stream()'s stop_seq_ and never lands on a dead stream.
    if (stream_dead_.load(std::memory_order_acquire) && ensure_stream() != AAUDIO_OK) return CHIP_ERR_FAULT;
    slot->seq = ++seq_;
    slot->channel = -1;
    slot->image_version = control_image_.version;
    int o = 0, rw = 0, t = 0;
    ops_->position(slot->machine, &o, &rw, &t);
    last_position_.store(pack_position(false, o, rw));
    published_play_seq_.store(slot->seq, std::memory_order_release);
    play_slots_.publish();
    last_seek_ns_.store(now_ns() - t0);
    seek_mode_.store(mode);
    return mode;
}

void Engine::stop() { stop_seq_.store(++seq_, std::memory_order_release); }

void Engine::panic() {
    const uint32_t seq = ++seq_;
    stop_seq_.store(seq, std::memory_order_release);
    release_seq_.store(seq, std::memory_order_release);
    panic_seq_.store(seq, std::memory_order_release);
}

int Engine::audition(int channel, int note, int instrument, int fine) {
    if (!has_image_) return CHIP_ERR_IMAGE;
    const int64_t t0 = now_ns();
    MachineSlot* slot = audition_slots_.back();
    int r = ops_->audition(slot->machine, control_image_.data, channel, note, instrument, fine);
    if (r != CHIP_OK) return r;
    slot->seq = ++seq_;
    slot->channel = channel;
    slot->image_version = control_image_.version;
    published_audition_seq_.store(slot->seq, std::memory_order_release);
    audition_slots_.publish();
    last_audition_ns_.store(now_ns() - t0);
    return CHIP_OK;
}

void Engine::release_audition() { release_seq_.store(++seq_, std::memory_order_release); }

void Engine::close_stream_locked() {
    if (!stream_) return;
    if (stream_started_) {
        AAudioStream_requestStop(stream_);
        aaudio_stream_state_t next = AAUDIO_STREAM_STATE_UNINITIALIZED;
        AAudioStream_waitForStateChange(stream_, AAUDIO_STREAM_STATE_STOPPING, &next, 200000000LL);
    }
    AAudioStream_close(stream_);
    stream_ = nullptr;
    stream_started_ = false;
    last_latency_frames_.store(0, std::memory_order_relaxed);
    raw_latency_frames_.store(0, std::memory_order_relaxed);
}

int Engine::ensure_stream() {
    std::lock_guard<std::mutex> lock(stream_mutex_);
    if (stream_dead_.exchange(false, std::memory_order_acq_rel)) {
        // Device lost (e.g. output route change): transport and audition are stopped, not
        // resumed behind the user's back when the stream is reopened.
        close_stream_locked();
        stop_seq_.store(++seq_, std::memory_order_release);
        release_seq_.store(++seq_, std::memory_order_release);
    } else if (stream_) {
        const aaudio_stream_state_t state = AAudioStream_getState(stream_);
        if (state == AAUDIO_STREAM_STATE_DISCONNECTED || state == AAUDIO_STREAM_STATE_CLOSED ||
            state == AAUDIO_STREAM_STATE_CLOSING || state == AAUDIO_STREAM_STATE_UNINITIALIZED) {
            close_stream_locked();
        }
    }
    for (int start_try = 0; start_try < 2; ++start_try) {
        if (!stream_) {
            aaudio_result_t result = AAUDIO_ERROR_INTERNAL;
            // Attempt 0: low-latency exclusive; 1: low-latency shared; 2: standard shared (allows AudioFlinger resampling).
            for (int attempt = 0; attempt < 3 && !stream_; ++attempt) {
                AAudioStreamBuilder* builder = nullptr;
                result = AAudio_createStreamBuilder(&builder);
                if (result != AAUDIO_OK) return result;
                AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
                AAudioStreamBuilder_setPerformanceMode(
                    builder, attempt < 2 ? AAUDIO_PERFORMANCE_MODE_LOW_LATENCY : AAUDIO_PERFORMANCE_MODE_NONE);
                request_game_usage(builder);
                AAudioStreamBuilder_setSharingMode(
                    builder, attempt == 0 ? AAUDIO_SHARING_MODE_EXCLUSIVE : AAUDIO_SHARING_MODE_SHARED);
                AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
                AAudioStreamBuilder_setChannelCount(builder, 2);
                AAudioStreamBuilder_setSampleRate(builder, kSampleRate);
                AAudioStreamBuilder_setDataCallback(builder, data_callback, this);
                AAudioStreamBuilder_setErrorCallback(builder, error_callback, this);
                AAudioStream* stream = nullptr;
                result = AAudioStreamBuilder_openStream(builder, &stream);
                AAudioStreamBuilder_delete(builder);
                if (result != AAUDIO_OK) continue;
                if (AAudioStream_getSampleRate(stream) != kSampleRate ||
                    AAudioStream_getChannelCount(stream) != 2 ||
                    AAudioStream_getFormat(stream) != AAUDIO_FORMAT_PCM_FLOAT) {
                    AAudioStream_close(stream);
                    result = AAUDIO_ERROR_INVALID_FORMAT;
                    continue;
                }
                // Begin at two bursts; the callback grows only on observed underruns.
                AAudioStream_setBufferSizeInFrames(stream, AAudioStream_getFramesPerBurst(stream) * 2);
                previous_xruns_ = std::max(0, AAudioStream_getXRunCount(stream));
                stream_ = stream;
            }
            if (!stream_) return result;
        }
        const aaudio_stream_state_t state = AAudioStream_getState(stream_);
        if (!stream_started_ ||
            (state != AAUDIO_STREAM_STATE_STARTED && state != AAUDIO_STREAM_STATE_STARTING)) {
            aaudio_result_t result = AAudioStream_requestStart(stream_);
            if (result != AAUDIO_OK) {
                close_stream_locked();
                if (start_try == 0) continue;
                return result;
            }
            stream_started_ = true;
        }
        return AAUDIO_OK;
    }
    return AAUDIO_ERROR_INTERNAL;
}

bool Engine::suspend_if_idle() {
    std::lock_guard<std::mutex> lock(stream_mutex_);
    if (!stream_ || !stream_started_ || start_pending() ||
        playing_.load(std::memory_order_acquire) || audition_active() ||
        tailing_.load(std::memory_order_acquire)) {
        return false;
    }
    // Close cleanly instead of leaving a half-stopped stream open: avoids both INVALID_STATE on
    // rapid restart and post-stop/start AAudio timestamp vs getFramesWritten divergence.
    close_stream_locked();
    return true;
}

void Engine::on_error(aaudio_result_t error) {
    // Not the data callback: flag only; the control thread reopens on the next command.
    LOGW("AAudio stream error %d (%s)", error, AAudio_convertResultToText(error));
    stream_dead_.store(true, std::memory_order_release);
}

void Engine::record_row(uint64_t frame, int order, int row) {
    const uint32_t head = ring_head_.load(std::memory_order_relaxed);
    const uint32_t idx = head % kRing;
    ring_frame_[idx].store(frame, std::memory_order_relaxed);
    ring_version_[idx].store(play_->image_version, std::memory_order_relaxed);
    ring_pos_[idx].store(((session_.load(std::memory_order_relaxed) & 0xFFFF) << 16) |
                             ((order & 0xFF) << 8) | (row & 0xFF),
                         std::memory_order_relaxed);
    ring_head_.store(head + 1, std::memory_order_release);
}

aaudio_data_callback_result_t Engine::render(AAudioStream* stream, float* out, int32_t frames) {
    const int64_t t0 = now_ns();
    const bool probe = timing_enabled_.load(std::memory_order_relaxed);
    const int64_t cpu_start = probe ? thread_cpu_ns() : -1;
    int refill_mask = 0;
    int64_t rendered_frames = 0;
    const bool studio = ops_ == &studio_mono_ops;
    if (!studio) std::memset(out, 0, sizeof(float) * 2 * static_cast<size_t>(frames));

    uint32_t consumed_play_seq = 0;
    bool consumed_play = false;
    uint32_t consumed_audition_seq = 0;
    bool consumed_audition = false;
    if (images_.consume()) front_image_ = images_.front();
    if (play_slots_.consume()) {
        play_ = play_slots_.front();
        consumed_play_seq = play_->seq;
        consumed_play = true;
        play_len_ = play_pos_ = 0;
        play_tailing_ = false;
        borrowed_channel_ = -1;
        have_row_serial_ = false;
        last_row_serial_ = 0;
        session_.fetch_add(1, std::memory_order_release);
        session_start_.store(ring_head_.load(std::memory_order_relaxed), std::memory_order_release);
    }
    const uint32_t stop = stop_seq_.load(std::memory_order_acquire);
    const uint32_t panic = panic_seq_.load(std::memory_order_acquire);
    if (play_ && !after(play_->seq, panic)) {
        play_ = nullptr;
        play_tailing_ = false;
    } else if (play_ && !play_tailing_ && !after(play_->seq, stop)) {
        // Never sound a tail from a queued start that was cancelled before reaching this callback.
        play_tailing_ = !consumed_play && ops_->stop_tail && ops_->stop_tail(play_->machine);
        play_len_ = play_pos_ = 0;
        if (!play_tailing_) play_ = nullptr;
    }
    if (audition_slots_.consume()) {
        aud_ = audition_slots_.front();
        consumed_audition_seq = aud_->seq;
        consumed_audition = true;
        aud_len_ = aud_pos_ = 0;
        aud_releasing_ = false;
        aud_stopped_ = false;
    }
    if (aud_ && (!after(aud_->seq, panic) ||
        (ops_->stop_tail && consumed_play && !after(aud_->seq, consumed_play_seq)))) aud_ = nullptr;
    if (aud_ && ops_->stop_tail && !aud_stopped_ && !after(aud_->seq, stop)) {
        aud_stopped_ = aud_releasing_ = true;
        aud_len_ = aud_pos_ = 0;
        if (!ops_->stop_tail(aud_->machine)) aud_ = nullptr;
    }
    if (aud_ && !aud_releasing_ && !after(aud_->seq, release_seq_.load(std::memory_order_acquire))) {
        // Key-off: chips without a release phase stop at once; others play it out.
        if (ops_->release(aud_->machine)) {
            aud_releasing_ = true;
        } else {
            aud_ = nullptr;
        }
    }
    const int desired_borrow = aud_ ? aud_->channel : -1;

    int i = 0;
    while (play_ && i < frames) {
        if (studio || play_pos_ >= play_len_) {
            if (probe) refill_mask |= 1;
            ChipMachine* m = play_->machine;
            const bool boundary = !studio || studio_tick_boundary(m);
            int order = 0, row = 0, tick = 0;
            bool record = false;
            if (boundary) {
                if (front_image_ && after(front_image_->version, play_->image_version)) {
                    const int64_t a0 = now_ns();
                    ops_->apply_image(m, front_image_->data);
                    play_->image_version = front_image_->version;
                    last_apply_ns_.store(now_ns() - a0, std::memory_order_relaxed);
                }
                if (desired_borrow != borrowed_channel_) {
                    if (borrowed_channel_ >= 0) ops_->mute(m, borrowed_channel_, 0);
                    if (desired_borrow >= 0) ops_->mute(m, desired_borrow, 1);
                    borrowed_channel_ = desired_borrow;
                }
                ops_->position(m, &order, &row, &tick);
                record = !play_tailing_ && tick == 0;
                if (record && ops_->row_serial) {
                    const uint32_t rs = ops_->row_serial(m);
                    if (have_row_serial_ && rs == last_row_serial_) {
                        record = false;
                    } else {
                        last_row_serial_ = rs;
                        have_row_serial_ = true;
                    }
                }
                if (!studio && record)
                    record_row(frames_rendered_ + static_cast<uint64_t>(i), order, row);
            }
            const int k = studio ? studio_render_frames(m, out + 2 * i, frames - i) : ops_->tick(m, play_buf_);
            if (k <= 0) {
                if (k < 0 || !play_tailing_) faults_.fetch_add(1, std::memory_order_relaxed);
                play_ = nullptr;
                break;
            }
            if (probe) rendered_frames += k;
            if (boundary && !play_tailing_) {
                // A Studio row starts at its first produced sample, not at each continuation pull.
                if (studio && record) record_row(frames_rendered_ + static_cast<uint64_t>(i), order, row);
                last_position_.store(pack_position(false, order, row), std::memory_order_relaxed);
            }
            if (studio) {
                i += k;
                continue;
            }
            play_len_ = k;
            play_pos_ = 0;
        }
        const int n = std::min(frames - i, play_len_ - play_pos_);
        const float* src = play_buf_ + 2 * play_pos_;
        float* dst = out + 2 * i;
        for (int j = 0; j < 2 * n; ++j) dst[j] += src[j];
        i += n;
        play_pos_ += n;
    }

    if (studio && i < frames) std::memset(out + 2 * i, 0, sizeof(float) * 2 * static_cast<size_t>(frames - i));

    i = 0;
    while (aud_ && i < frames) {
        int produced = 0;
        if (studio || aud_pos_ >= aud_len_) {
            if (probe) refill_mask |= 2;
            ChipMachine* m = aud_->machine;
            if (ops_->apply_audition_image && front_image_ && after(front_image_->version, aud_->image_version) &&
                (!studio || studio_tick_boundary(m))) {
                ops_->apply_audition_image(m, front_image_->data);
                aud_->image_version = front_image_->version;
            }
            // A Studio pull cannot exceed one logical tick, which fits aud_buf_.
            const int k = studio ? studio_render_frames(m, aud_buf_, frames - i) : ops_->tick(m, aud_buf_);
            if (k <= 0) {
                if (k < 0) faults_.fetch_add(1, std::memory_order_relaxed);
                aud_ = nullptr;  // fault, or a released note has ended
                break;
            }
            if (probe) rendered_frames += k;
            if (studio) {
                produced = k;
            } else {
                aud_len_ = k;
                aud_pos_ = 0;
            }
        }
        const int n = studio ? produced : std::min(frames - i, aud_len_ - aud_pos_);
        const float* src = studio ? aud_buf_ : aud_buf_ + 2 * aud_pos_;
        float* dst = out + 2 * i;
        for (int j = 0; j < 2 * n; ++j) dst[j] += src[j];
        i += n;
        if (!studio) aud_pos_ += n;
    }

    for (int j = 0; j < 2 * frames; ++j) out[j] = std::clamp(out[j], -1.0f, 1.0f);

    playing_.store(play_ != nullptr && !play_tailing_, std::memory_order_release);
    tailing_.store(play_ != nullptr && play_tailing_, std::memory_order_release);
    auditioning_.store(aud_ != nullptr, std::memory_order_release);
    // Acknowledge only the slot actually consumed, after its playing/ended state is visible.
    // A newer published start must stay pending, including when this one ended on its first tick.
    if (consumed_play) acknowledged_play_seq_.store(consumed_play_seq, std::memory_order_release);
    if (consumed_audition) acknowledged_audition_seq_.store(consumed_audition_seq, std::memory_order_release);
    frames_rendered_ += static_cast<uint64_t>(frames);
    frames_written_.store(static_cast<int64_t>(frames_rendered_), std::memory_order_release);
    // AAudio/Oboe support latency tuning at the end of the data callback. This changes the used
    // portion of the existing buffer, not its allocation; no stream lock or control-thread wait.
    const int32_t xruns = AAudioStream_getXRunCount(stream);
    if (xruns > previous_xruns_) {
        previous_xruns_ = xruns;
        const int32_t size = AAudioStream_getBufferSizeInFrames(stream);
        const int32_t capacity = AAudioStream_getBufferCapacityInFrames(stream);
        const int32_t burst = AAudioStream_getFramesPerBurst(stream);
        if (size >= 0 && capacity > size && burst > 0) {
            AAudioStream_setBufferSizeInFrames(stream, size + std::min(burst, capacity - size));
        }
    }
    const int64_t spent = now_ns() - t0;
    if (spent > max_callback_ns_.load(std::memory_order_relaxed)) {
        max_callback_ns_.store(spent, std::memory_order_relaxed);
    }
    if (probe) {
        const int64_t cpu_end = thread_cpu_ns();
        const int cpu = sched_getcpu();
        auto& group = timing_[refill_mask];
        if (cpu >= 0 && cpu < 64) {
            const auto mask = group.cpu_mask.load(std::memory_order_relaxed);
            group.cpu_mask.store(mask | (uint64_t{1} << cpu), std::memory_order_relaxed);
        }
        if (frames > group.max_frames.load(std::memory_order_relaxed)) {
            group.max_frames.store(frames, std::memory_order_relaxed);
        }
        group.frame_total.store(group.frame_total.load(std::memory_order_relaxed) + rendered_frames,
                                std::memory_order_relaxed);
        group.output_frame_total.store(group.output_frame_total.load(std::memory_order_relaxed) + frames,
                                       std::memory_order_relaxed);
        if (cpu_start >= 0 && cpu_end >= cpu_start) {
            const int64_t cpu_ns = cpu_end - cpu_start;
            group.cpu_total_ns.store(group.cpu_total_ns.load(std::memory_order_relaxed) + cpu_ns,
                                     std::memory_order_relaxed);
            group.cpu.record(cpu_ns);
        }
        group.wall.record(spent);
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

int64_t Engine::presented_frame_locked() {
    const int64_t written = frames_written_.load(std::memory_order_acquire);
    if (!stream_) return written;
    int64_t buf = AAudioStream_getBufferSizeInFrames(stream_);
    if (buf < 0) buf = 0;
    const int64_t cap = AAudioStream_getBufferCapacityInFrames(stream_);
    const int64_t max_latency = std::max<int64_t>(cap > 0 ? cap * 4LL : 0, kSampleRate / 2LL);
    const int64_t prev = last_latency_frames_.load(std::memory_order_relaxed);
    int64_t latency = (prev >= buf && prev <= max_latency) ? prev : buf;
    int64_t frame_pos = 0, time_ns = 0;
    if (AAudioStream_getTimestamp(stream_, CLOCK_MONOTONIC, &frame_pos, &time_ns) == AAUDIO_OK &&
        time_ns > 0 && frame_pos >= 0) {
        const int64_t delta_ns = now_ns() - time_ns;
        // Reject stale/bogus >1s timestamps and avoid signed int64 overflow on delta_ns * kSampleRate.
        if (delta_ns >= -1000000000LL && delta_ns <= 1000000000LL) {
            const int64_t presented_now = frame_pos + (delta_ns * kSampleRate) / 1000000000LL;
            const int64_t measured = AAudioStream_getFramesWritten(stream_) - presented_now;
            raw_latency_frames_.store(measured, std::memory_order_relaxed);
            if (measured >= 0 && measured <= max_latency) latency = measured;
        }
    }
    last_latency_frames_.store(latency, std::memory_order_relaxed);
    return written - latency;
}

bool Engine::audition_active() const {
    const uint32_t published = published_audition_seq_.load(std::memory_order_acquire);
    const uint32_t acknowledged = acknowledged_audition_seq_.load(std::memory_order_acquire);
    return after(published, acknowledged) || auditioning_.load(std::memory_order_acquire);
}

bool Engine::start_pending() const {
    // Read acknowledgement before playing_: acquiring it makes the callback's state visible.
    const uint32_t published = published_play_seq_.load(std::memory_order_acquire);
    return after(published, acknowledged_play_seq_.load(std::memory_order_acquire)) &&
           after(published, stop_seq_.load(std::memory_order_acquire)) &&
           !stream_dead_.load(std::memory_order_acquire);
}

int64_t Engine::position() {
    const int64_t pending = start_pending() ? (1LL << 41) : 0;
    if (stream_dead_.load(std::memory_order_acquire)) {
        const int64_t last = last_position_.load();
        return last < 0 ? -1 : (last & ~kPlayingBit);
    }
    if (!playing_.load(std::memory_order_acquire)) {
        const int64_t last = last_position_.load();
        return last < 0 ? (pending ? pending : -1) : ((last & ~kPlayingBit) | pending);
    }
    int64_t presented;
    {
        // The UI thread must not wait behind a stream open/close on the control thread:
        // if the stream is busy, use the last measured output latency.
        std::unique_lock<std::mutex> lock(stream_mutex_, std::try_to_lock);
        presented = lock.owns_lock()
                        ? presented_frame_locked()
                        : frames_written_.load(std::memory_order_acquire) - last_latency_frames_.load(std::memory_order_relaxed);
    }
    // Acquire ring_head_ before session_ (render updates session_ before publishing ring_head_).
    const uint32_t head = ring_head_.load(std::memory_order_acquire);
    const uint32_t session = session_.load(std::memory_order_acquire) & 0xFFFF;
    int64_t best = -1, earliest = -1;
    for (uint32_t k = 1; k <= static_cast<uint32_t>(kRing) && k <= head; ++k) {
        const uint32_t entry = head - k;
        const uint32_t idx = entry % kRing;
        const uint32_t pos = ring_pos_[idx].load(std::memory_order_relaxed);
        const int64_t frame = static_cast<int64_t>(ring_frame_[idx].load(std::memory_order_relaxed));
        if (ring_head_.load(std::memory_order_acquire) - entry > static_cast<uint32_t>(kRing)) break;
        if ((pos >> 16) != session) break;
        earliest = pos;
        if (frame <= presented) {
            best = pos;
            break;
        }
    }
    const int64_t pos = best >= 0 ? best : earliest;
    if (pos < 0) return last_position_.load() | kPlayingBit | pending;
    return pack_position(true, static_cast<int>((pos >> 8) & 0xFF), static_cast<int>(pos & 0xFF)) | pending;
}

int Engine::next_row(int64_t cursor, int64_t out[5]) {
    if (start_pending()) return 0;
    if (!playing_.load(std::memory_order_acquire) || stream_dead_.load(std::memory_order_acquire)) return -1;
    const auto head = ring_head_.load(std::memory_order_acquire);
    const uint32_t at = cursor < 0 ? session_start_.load(std::memory_order_acquire) : static_cast<uint32_t>(cursor);
    if (at == head) return 0;
    if (head - at > kRing) return -2;
    const auto idx = at % kRing;
    const auto pos = ring_pos_[idx].load(std::memory_order_relaxed);
    const auto frame = static_cast<int64_t>(ring_frame_[idx].load(std::memory_order_relaxed));
    const auto version = ring_version_[idx].load(std::memory_order_relaxed);
    if ((pos >> 16) != (session_.load() & 0xffff) || ring_head_.load(std::memory_order_acquire) - at > kRing) return -2;
    // This is a control worker, never the audio callback. Use the same latency estimate as the playhead.
    std::lock_guard<std::mutex> lock(stream_mutex_);
    const int64_t presented = presented_frame_locked();
    out[0] = static_cast<uint32_t>(at + 1); out[1] = (pos >> 8) & 255; out[2] = pos & 255;
    out[3] = now_ns() + (frame - presented) * 1000000000LL / kSampleRate; out[4] = version;
    return 1;
}

void Engine::stats(int64_t* out, int count) {
    int64_t v[kStatCount] = {};
    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        v[0] = kSampleRate;
        if (stream_) {
            v[1] = AAudioStream_getFramesPerBurst(stream_);
            v[2] = AAudioStream_getBufferSizeInFrames(stream_);
            v[3] = AAudioStream_getXRunCount(stream_);
            v[9] = AAudioStream_getSharingMode(stream_) == AAUDIO_SHARING_MODE_EXCLUSIVE ? 1 : 0;
            v[10] = AAudioStream_getPerformanceMode(stream_) == AAUDIO_PERFORMANCE_MODE_LOW_LATENCY ? 1 : 0;
            if (stream_started_) presented_frame_locked();  // refreshes the latency estimate
        }
    }
    v[4] = max_callback_ns_.load();
    v[5] = last_seek_ns_.load();
    v[6] = last_audition_ns_.load();
    v[7] = faults_.load();
    v[8] = seek_mode_.load();
    v[11] = last_apply_ns_.load();
    v[12] = last_latency_frames_.load();
    v[13] = raw_latency_frames_.load();
    for (int i = 0; i < count && i < kStatCount; ++i) out[i] = v[i];
}

void Engine::TimingHistogram::record(int64_t ns) {
    const int64_t bin = ns > 0 ? std::min<int64_t>((ns - 1) / kBinNs, kBins) : 0;
    bins[bin].store(bins[bin].load(std::memory_order_relaxed) + 1, std::memory_order_relaxed);
    if (ns > max_ns.load(std::memory_order_relaxed)) max_ns.store(ns, std::memory_order_relaxed);
    count.store(count.load(std::memory_order_relaxed) + 1, std::memory_order_release);
}

int64_t Engine::TimingHistogram::p99(int64_t samples) const {
    if (!samples) return 0;
    int64_t remaining = samples - samples / 100;  // nearest rank ceil(0.99 * n)
    for (int i = 0; i < kBins; ++i) {
        remaining -= bins[i].load(std::memory_order_relaxed);
        if (remaining <= 0) return (i + 1) * kBinNs;
    }
    return -1;  // p99 landed in overflow, not an invented 64 ms measurement
}

void Engine::timing_stats(int64_t out[kTimingStatCount]) const {
    *out++ = timing_enabled_.load(std::memory_order_relaxed) ? 1 : 0;
    *out++ = TimingHistogram::kBinNs;
    *out++ = TimingHistogram::kBinNs * TimingHistogram::kBins;
    for (const auto& group : timing_) {
        const auto n = group.wall.count.load(std::memory_order_acquire);
        const auto cpu_n = group.cpu.count.load(std::memory_order_acquire);
        *out++ = n;
        *out++ = group.wall.max_ns.load(std::memory_order_relaxed);
        *out++ = group.cpu.max_ns.load(std::memory_order_relaxed);
        *out++ = group.wall.p99(n);
        *out++ = group.cpu.p99(cpu_n);
        *out++ = group.max_frames.load(std::memory_order_relaxed);
        *out++ = static_cast<int64_t>(group.cpu_mask.load(std::memory_order_relaxed));
        *out++ = cpu_n;
    }
    for (const auto& group : timing_) {
        *out++ = group.cpu_total_ns.load(std::memory_order_relaxed);
        *out++ = group.frame_total.load(std::memory_order_relaxed);
        *out++ = group.output_frame_total.load(std::memory_order_relaxed);
    }
}

}  // namespace thortracker
