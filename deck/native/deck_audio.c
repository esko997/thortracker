// Shared native audio mixer: whole chip-driver ticks feed the platform's float stereo output.
// SDL2/SDL3 device mechanics live in audio_output.c; all playback/live-edit/audition semantics stay here.
// Control calls (main thread) lock the output only to swap pointers or apply a live edit, so the callback
// never sees a half-applied change and never waits for a seek: start() and audition() (the costly calls:
// a seek replays the song silently) run on spare machines outside the lock, which are then swapped in at a
// tick boundary. Machines are created in da_open (reSID's first one builds its tables), never in the
// callback. As on Android, an audition borrows its channel: the song machine's channel is muted while the
// audition sounds.
#include "deck_audio.h"
#include "audio_output.h"
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "chip_engine.h"
#include "studio/studio_runtime.h"

#define RATE 48000
#define ROW_RING 64
#define MIX_CHUNK 512

static const ChipEngineOps* ops;
static ChipMachine* song_machine;
static ChipMachine* audition_machine;
static ChipMachine* song_spare;      /* seeks run here outside the lock, then swap with song_machine */
static ChipMachine* audition_spare;  /* likewise for auditions */
static ChipImage* image;   /* the image the machines play */
static ChipImage* spare;   /* loaded and validated outside the lock, then swapped with image */
static StudioBank *studio_bank;
static StudioWaveBank *studio_waves;
static StudioGraphBank *studio_graphs;
static StudioLive *studio_live; /* apply runs synchronously under ao_lock; prepare/retire outside */
static int has_image;
static int playing;
static int tailing;
static int auditioning;
static int audition_ticks_left;
static int audition_releasing, audition_stopped;
static int audition_channel;
static int borrowed_channel = -1;   /* channel muted on the song machine */
static float song_buf[CHIP_MAX_TICK_FRAMES * 2];
static float audition_buf[CHIP_MAX_TICK_FRAMES * 2];
static float mix_buf[MIX_CHUNK * 2];
static int song_pos, song_len;
static int aud_pos, aud_len;
static uint64_t frames_rendered;
static uint64_t ring_frame[ROW_RING];
static uint32_t ring_pos[ROW_RING];
static uint32_t ring_head;
static uint32_t play_session;
static uint32_t last_row_serial;
static int have_row_serial;
static int pos_order, pos_row;
static float peak;   /* loudest rendered sample since the last da_peak (diagnostics) */
/* da_stats (diagnostics): device buffer, callbacks, late ones while sounding, the slowest, driver faults. */
static int device_frames;
static long long callbacks, late_callbacks, worst_callback_ns, faults;
static uint64_t last_callback_ns;

static void record_row(uint64_t frame, int order, int row) {
    const uint32_t idx = ring_head % ROW_RING;
    ring_frame[idx] = frame;
    ring_pos[idx] = ((play_session & 0xFFFFu) << 16) | (((uint32_t)order & 0xFFu) << 8) | ((uint32_t)row & 0xFFu);
    ring_head++;
}

static void feed(int additional) {
    const uint64_t started = ao_ticks_ns();
    ++callbacks;
    /* A callback more than two device buffers after the previous one while sounding probably let the device run dry. */
    if ((playing || tailing || auditioning) && last_callback_ns && device_frames > 0 &&
        started - last_callback_ns > 2 * (uint64_t)device_frames * 1000000000ULL / RATE)
        ++late_callbacks;
    last_callback_ns = started;

    const int frame_bytes = 2 * (int)sizeof(float);
    int want_frames = (additional + frame_bytes - 1) / frame_bytes;
    while (want_frames > 0) {
        int chunk = want_frames < MIX_CHUNK ? want_frames : MIX_CHUNK;
        if (!playing && !tailing && !auditioning && song_pos >= song_len && aud_pos >= aud_len) {
            static const float silence[MIX_CHUNK * 2];
            ao_put(silence, chunk * frame_bytes);
            frames_rendered += (uint64_t)chunk;
            want_frames -= chunk;
            continue;
        }
        memset(mix_buf, 0, sizeof(float) * 2 * (size_t)chunk);

        int i = 0;
        while ((playing || tailing || song_pos < song_len) && i < chunk) {
            if (song_pos >= song_len) {
                if (!playing && !tailing) break;
                int order = 0, row = 0, tick = 0;
                /* Borrowing changes at a tick boundary, as audio_engine.cpp does. */
                const int desired = auditioning ? audition_channel : -1;
                if (desired != borrowed_channel) {
                    if (borrowed_channel >= 0) ops->mute(song_machine, borrowed_channel, 0);
                    if (desired >= 0) ops->mute(song_machine, desired, 1);
                    borrowed_channel = desired;
                }
                ops->position(song_machine, &order, &row, &tick);
                if (playing) {
                    pos_order = order;
                    pos_row = row;
                    int rec = (tick == 0);
                    if (rec && ops->row_serial) {
                        uint32_t rs = ops->row_serial(song_machine);
                        if (have_row_serial && rs == last_row_serial) rec = 0;
                        else { last_row_serial = rs; have_row_serial = 1; }
                    }
                    if (rec) record_row(frames_rendered + (uint64_t)i, order, row);
                }
                int k = ops->tick(song_machine, song_buf);
                if (k <= 0) {
                    if (k < 0) ++faults;
                    playing = tailing = 0;
                    song_pos = song_len = 0;
                    break;
                }
                song_len = k;
                song_pos = 0;
            }
            int n = chunk - i;
            if (song_len - song_pos < n) n = song_len - song_pos;
            const float* src = song_buf + 2 * song_pos;
            float* dst = mix_buf + 2 * i;
            for (int j = 0; j < 2 * n; ++j) dst[j] += src[j];
            i += n;
            song_pos += n;
        }

        i = 0;
        while ((auditioning || aud_pos < aud_len) && i < chunk) {
            if (aud_pos >= aud_len) {
                if (!auditioning) break;
                int n = ops->tick(audition_machine, audition_buf);
                /* n == 0: a released note has ended. */
                if (n <= 0) {
                    if (n < 0) ++faults;
                    auditioning = 0;
                    aud_pos = aud_len = 0;
                    break;
                }
                if (!audition_releasing && --audition_ticks_left <= 0) {
                    if (ops->stop_tail && ops->release(audition_machine)) audition_releasing = 1;
                    else auditioning = 0;
                }
                aud_len = n;
                aud_pos = 0;
            }
            int n = chunk - i;
            if (aud_len - aud_pos < n) n = aud_len - aud_pos;
            const float* src = audition_buf + 2 * aud_pos;
            float* dst = mix_buf + 2 * i;
            for (int j = 0; j < 2 * n; ++j) dst[j] += src[j];
            i += n;
            aud_pos += n;
        }

        for (int j = 0; j < chunk * 2; ++j) {
            float v = mix_buf[j];
            if (v > 1.0f) v = 1.0f;
            else if (v < -1.0f) v = -1.0f;
            mix_buf[j] = v;
            float a = v < 0 ? -v : v;
            if (a > peak) peak = a;
        }
        ao_put(mix_buf, chunk * frame_bytes);
        frames_rendered += (uint64_t)chunk;
        want_frames -= chunk;
    }
    const long long took = (long long)(ao_ticks_ns() - started);
    if (took > worst_callback_ns) worst_callback_ns = took;
}

int da_open(const char* system_id) {
    ops = chip_engine_ops(system_id);
    if (!ops) return -2;
    image = calloc(1, ops->image_storage);
    spare = calloc(1, ops->image_storage);
    song_machine = ops->create(RATE);
    audition_machine = ops->create(RATE);
    song_spare = ops->create(RATE);
    audition_spare = ops->create(RATE);
    if (!image || !spare || !song_machine || !audition_machine || !song_spare || !audition_spare) return -3;
    song_pos = song_len = aud_pos = aud_len = 0;
    frames_rendered = 0;
    ring_head = 0;
    play_session = 0;
    have_row_serial = 0;
    last_row_serial = 0;
    if (ao_open(RATE, feed, &device_frames) != 0) return -4;
    return 0;
}

int da_set_image(const unsigned char* bytes, int size) {
    if(size<0) return -1;
    if(ops==&studio_mono_ops) {
        if(studio_load_score(spare,bytes,(size_t)size,&studio_bank,&studio_graphs)!=CHIP_OK ||
           studio_prepare_waves(spare,&studio_waves,song_spare)!=CHIP_OK ||
           studio_live_prepare(&studio_live,spare,RATE)!=CHIP_OK) { has_image=0; return -2; }
    } else if((size_t)size!=ops->image_size || ops->load_image(spare,bytes,(size_t)size)!=CHIP_OK) return -2;
    ao_lock();
    ChipImage* t = image;
    image = spare;
    spare = t;
    has_image = 1;
    if (playing || tailing) ops->apply_image(song_machine, image);
    if (auditioning && ops == &studio_mono_ops && ops->apply_audition_image)
        ops->apply_audition_image(audition_machine, image);
    ao_unlock();
    return 0;
}

static void swap(ChipMachine** a, ChipMachine** b) {
    ChipMachine* t = *a;
    *a = *b;
    *b = t;
}

int da_play(int order, int row, int max_ticks) {
    if (!has_image) return -1;
    int seek = 0;
    int r = ops->start(song_spare, image, order, row, max_ticks, &seek);
    int o = order, rw = row, t = 0;
    if (r == CHIP_OK) ops->position(song_spare, &o, &rw, &t);
    ao_lock();
    if (r == CHIP_OK) {
        swap(&song_machine, &song_spare);
        pos_order = o;
        pos_row = rw;
        song_pos = song_len = 0;
        have_row_serial = 0;
        last_row_serial = 0;
        play_session++;
        ao_clear();
    }
    playing = r == CHIP_OK;
    tailing = 0;
    if (ops->stop_tail) { auditioning = 0; aud_pos = aud_len = 0; } /* fresh Studio starts do not inherit audition effects */
    borrowed_channel = -1;   /* start resets the machine: nothing is muted */
    ao_unlock();
    return r;
}

void da_stop(void) {
    ao_lock();
    if (playing) tailing = ops->stop_tail && ops->stop_tail(song_machine);
    if (!tailing) song_pos = song_len = 0;
    if (auditioning && ops->stop_tail && !audition_stopped) {
        audition_releasing = audition_stopped = 1;
        if (!ops->stop_tail(audition_machine)) { auditioning = 0; aud_pos = aud_len = 0; }
    }
    playing = 0;
    ao_unlock();
}

void da_panic(void) {
    ao_lock();
    playing = tailing = auditioning = 0;
    song_pos = song_len = aud_pos = aud_len = 0;
    ao_clear();
    ao_unlock();
}

int da_audition(int channel, int note, int instrument, int fine, int ticks) {
    if (!has_image) return -1;
    int r = ops->audition(audition_spare, image, channel, note, instrument, fine);
    ao_lock();
    if (r == CHIP_OK) swap(&audition_machine, &audition_spare);
    auditioning = r == CHIP_OK;
    aud_pos = aud_len = 0;
    audition_ticks_left = ticks;
    audition_releasing = audition_stopped = 0;
    audition_channel = channel;
    ao_unlock();
    return r;
}

void da_release_audition(void) {
    ao_lock();
    /* Chips with a release phase keep sounding until their tick reports the end. */
    if (auditioning && (!audition_releasing || !ops->stop_tail)) {
        if (ops->stop_tail) audition_releasing = 1;
        if (!ops->release(audition_machine)) { auditioning = 0; aud_pos = aud_len = 0; }
    }
    ao_unlock();
}

int da_audition_active(void) {
    ao_lock();
    int active = auditioning;
    ao_unlock();
    return active;
}

long long da_position(void) {
    ao_lock();
    int p = playing;
    int o = pos_order;
    int r = pos_row;
    if (p) {
        int64_t latency = (int64_t)ao_queued_frames() + (device_frames > 0 ? (int64_t)device_frames : 0);
        int64_t presented = (int64_t)frames_rendered - latency;
        const uint32_t sess = play_session & 0xFFFFu;
        int64_t best = -1, earliest = -1;
        for (uint32_t k = 1; k <= ROW_RING && k <= ring_head; ++k) {
            const uint32_t idx = (ring_head - k) % ROW_RING;
            const uint32_t rp = ring_pos[idx];
            if ((rp >> 16) != sess) break;
            earliest = (int64_t)rp;
            if ((int64_t)ring_frame[idx] <= presented) { best = (int64_t)rp; break; }
        }
        const int64_t chosen = best >= 0 ? best : earliest;
        if (chosen >= 0) {
            o = (int)((chosen >> 8) & 0xFF);
            r = (int)(chosen & 0xFF);
        }
    }
    ao_unlock();
    return ((long long)(p ? 1 : 0) << 40) | ((long long)(o & 0xFF) << 16) | (long long)(r & 0xFF);
}

int da_playing(void) { return (int)((da_position() >> 40) & 1LL); }
int da_order(void) { return (int)((da_position() >> 16) & 0xFFLL); }
int da_row(void) { return (int)(da_position() & 0xFFLL); }

float da_peak(void) {
    ao_lock();
    float p = peak;
    peak = 0;
    ao_unlock();
    return p;
}

void da_stats(long long* out, int count) {
    ao_lock();
    const long long v[DA_STATS] = {RATE, device_frames, callbacks, late_callbacks, worst_callback_ns, faults};
    ao_unlock();
    for (int i = 0; i < count && i < DA_STATS; ++i) out[i] = v[i];
}

void da_close(void) {
    ao_close();
    if (song_machine) ops->destroy(song_machine);
    if (audition_machine) ops->destroy(audition_machine);
    if (song_spare) ops->destroy(song_spare);
    if (audition_spare) ops->destroy(audition_spare);
    song_machine = audition_machine = song_spare = audition_spare = NULL;
    studio_live_destroy(studio_live); studio_live=NULL;
    studio_bank_drop(studio_bank); studio_bank=NULL;
    studio_wave_bank_drop(studio_waves); studio_waves=NULL;
    studio_graph_bank_drop(studio_graphs); studio_graphs=NULL;
    free(image);
    free(spare);
    image = spare = NULL;
    /* Closed state, so da_open can start another system's engine. */
    ops = NULL;
    has_image = playing = tailing = auditioning = 0;
    audition_releasing = audition_stopped = 0;
    song_pos = song_len = aud_pos = aud_len = 0;
    borrowed_channel = -1;
}
