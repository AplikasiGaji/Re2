#include "mf_media.h"
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>
#include "w64.h"

typedef struct {
    AMediaExtractor *ex;
    AMediaCodec *codec;
    int in_eos, out_eos;
} track_t;

struct mfm {
    int fd;
    track_t v, a;
    int width, height;
    /* layout of the video decoder's output buffers */
    int color, stride, slice, left, top;
};

static void track_close(track_t *t)
{
    if (t->codec) { AMediaCodec_stop(t->codec); AMediaCodec_delete(t->codec); }
    if (t->ex) AMediaExtractor_delete(t->ex);
    memset(t, 0, sizeof *t);
}

/* one extractor and decoder for the first track whose type starts with `kind`; the format is returned */
static AMediaFormat *track_open(track_t *t, int fd, int64_t size, const char *kind)
{
    t->ex = AMediaExtractor_new();
    if (!t->ex || AMediaExtractor_setDataSourceFd(t->ex, fd, 0, size) != AMEDIA_OK) return NULL;
    size_t n = AMediaExtractor_getTrackCount(t->ex);
    for (size_t i = 0; i < n; i++) {
        AMediaFormat *f = AMediaExtractor_getTrackFormat(t->ex, i);
        const char *mime = NULL;
        if (f && AMediaFormat_getString(f, AMEDIAFORMAT_KEY_MIME, &mime) && !strncmp(mime, kind, strlen(kind))) {
            AMediaExtractor_selectTrack(t->ex, i);
            if (kind[0] == 'v') AMediaFormat_setInt32(f, AMEDIAFORMAT_KEY_COLOR_FORMAT, 21 /* NV12 */);
            t->codec = AMediaCodec_createDecoderByType(mime);
            w64_log("[mf] track %s", AMediaFormat_toString(f));
            if (t->codec && AMediaCodec_configure(t->codec, f, NULL, NULL, 0) == AMEDIA_OK
                    && AMediaCodec_start(t->codec) == AMEDIA_OK)
                return f;
            w64_log("[mf] no decoder for %s", mime);
            AMediaFormat_delete(f);
            return NULL;
        }
        if (f) AMediaFormat_delete(f);
    }
    return NULL;
}

mfm_t *mfm_open(int fd, int64_t size, mfm_info_t *info)
{
    mfm_t *m = calloc(1, sizeof *m);
    if (!m) { close(fd); return NULL; }
    m->fd = fd;
    memset(info, 0, sizeof *info);
    AMediaFormat *f = track_open(&m->v, fd, size, "video/");
    int32_t w = 0, h = 0, fps = 0;
    int64_t us = 0;
    if (f) {
        AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_WIDTH, &w);
        AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_HEIGHT, &h);
        AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_FRAME_RATE, &fps);
        AMediaFormat_getInt64(f, AMEDIAFORMAT_KEY_DURATION, &us);
        AMediaFormat_delete(f);
    }
    if (w <= 0 || h <= 0 || w > 4096 || h > 4096) { mfm_close(m); return NULL; }
    m->width = (w + 1) & ~1;
    m->height = (h + 1) & ~1;
    m->color = 21;
    m->stride = w;
    m->slice = h;
    info->width = m->width;
    info->height = m->height;
    info->fps = fps > 0 ? fps : 30;
    info->duration_hns = us * 10;

    f = track_open(&m->a, fd, size, "audio/");
    if (f) {
        int32_t rate = 0, ch = 0;
        AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_SAMPLE_RATE, &rate);
        AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &ch);
        AMediaFormat_delete(f);
        info->rate = rate;
        info->channels = rate > 0 ? ch : 0;
    }
    if (!info->channels) track_close(&m->a);
    return m;
}

static void read_layout(mfm_t *m)
{
    AMediaFormat *f = AMediaCodec_getOutputFormat(m->v.codec);
    if (!f) return;
    int32_t v, l = 0, t = 0, r = 0, b = 0;
    if (AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_COLOR_FORMAT, &v)) m->color = v;
    m->stride = AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_STRIDE, &v) && v > 0 ? v : m->width;
    m->slice = AMediaFormat_getInt32(f, "slice-height", &v) && v > 0 ? v : m->height;
    if (!AMediaFormat_getRect(f, "crop", &l, &t, &r, &b)) l = t = 0;
    m->left = l & ~1;
    m->top = t & ~1;
    w64_log("[mf] decoder output %s", AMediaFormat_toString(f));
    AMediaFormat_delete(f);
}

/* decoder buffer -> tight NV12; planar (19) output is interleaved, anything else is semi-planar */
static uint8_t *to_nv12(const mfm_t *m, const uint8_t *src, size_t n, uint32_t *len)
{
    size_t w = (size_t)m->width, h = (size_t)m->height;
    *len = (uint32_t)(w * h * 3 / 2);
    /* slack: a game that rounds the height up to 16 stays inside the buffer */
    uint8_t *out = malloc(w * (h + 32) * 3 / 2);
    if (!out) return NULL;
    memset(out, 16, w * h);
    memset(out + w * h, 128, w * (h + 32) * 3 / 2 - w * h);
    size_t s = (size_t)m->stride, sl = (size_t)m->slice;
    for (size_t y = 0; y < h; y++) {
        size_t at = (y + (size_t)m->top) * s + (size_t)m->left;
        if (at + w <= n) memcpy(out + y * w, src + at, w);
    }
    uint8_t *uv = out + w * h;
    for (size_t y = 0; y < h / 2; y++) {
        size_t row = y + (size_t)m->top / 2;
        if (m->color == 19) {
            size_t u = s * sl + row * (s / 2) + (size_t)m->left / 2, v = u + (s / 2) * (sl / 2);
            if (v + w / 2 > n) continue;
            for (size_t x = 0; x < w / 2; x++) { uv[y * w + 2 * x] = src[u + x]; uv[y * w + 2 * x + 1] = src[v + x]; }
        } else {
            size_t at = s * sl + row * s + (size_t)m->left;
            if (at + w <= n) memcpy(uv + y * w, src + at, w);
        }
    }
    return out;
}

int mfm_read(mfm_t *m, int audio, uint8_t **data, uint32_t *len, int64_t *ts_hns)
{
    track_t *t = audio ? &m->a : &m->v;
    *data = NULL;
    *len = 0;
    if (!t->codec || t->out_eos) return 0;
    for (int spin = 0; spin < 1000; spin++) {             /* about 10 s without output = broken */
        while (!t->in_eos) {
            ssize_t in = AMediaCodec_dequeueInputBuffer(t->codec, 0);
            if (in < 0) break;
            size_t cap = 0;
            uint8_t *buf = AMediaCodec_getInputBuffer(t->codec, (size_t)in, &cap);
            ssize_t got = buf ? AMediaExtractor_readSampleData(t->ex, buf, cap) : -1;
            int64_t us = AMediaExtractor_getSampleTime(t->ex);
            t->in_eos = got < 0;
            AMediaCodec_queueInputBuffer(t->codec, (size_t)in, 0, got < 0 ? 0 : (size_t)got, us < 0 ? 0 : (uint64_t)us,
                                         got < 0 ? AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM : 0);
            if (got >= 0) AMediaExtractor_advance(t->ex);
        }
        AMediaCodecBufferInfo bi;
        ssize_t out = AMediaCodec_dequeueOutputBuffer(t->codec, &bi, 10000);
        if (out == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) { if (!audio) read_layout(m); continue; }
        if (out == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED || out == AMEDIACODEC_INFO_TRY_AGAIN_LATER) continue;
        if (out < 0) return -1;
        size_t cap = 0;
        uint8_t *buf = AMediaCodec_getOutputBuffer(t->codec, (size_t)out, &cap);
        if (bi.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) t->out_eos = 1;
        if (buf && bi.size > 0) {
            if (audio) {
                *data = malloc((size_t)bi.size);
                if (*data) { memcpy(*data, buf + bi.offset, (size_t)bi.size); *len = (uint32_t)bi.size; }
            } else {
                *data = to_nv12(m, buf + bi.offset, (size_t)bi.size, len);
            }
            *ts_hns = bi.presentationTimeUs * 10;
        }
        AMediaCodec_releaseOutputBuffer(t->codec, (size_t)out, 0);
        if (*data) return 1;
        if (t->out_eos) return 0;
    }
    return -1;
}

void mfm_seek(mfm_t *m, int64_t hns)
{
    track_t *tracks[2] = { &m->v, &m->a };
    for (int i = 0; i < 2; i++) {
        track_t *t = tracks[i];
        if (!t->codec) continue;
        AMediaExtractor_seekTo(t->ex, hns / 10, AMEDIAEXTRACTOR_SEEK_PREVIOUS_SYNC);
        AMediaCodec_flush(t->codec);
        t->in_eos = t->out_eos = 0;
    }
}

void mfm_close(mfm_t *m)
{
    if (!m) return;
    track_close(&m->v);
    track_close(&m->a);
    close(m->fd);
    free(m);
}

#else
mfm_t *mfm_open(int fd, int64_t size, mfm_info_t *info) { (void)size; (void)info; close(fd); return NULL; }
int mfm_read(mfm_t *m, int audio, uint8_t **data, uint32_t *len, int64_t *ts_hns)
{ (void)m; (void)audio; (void)ts_hns; *data = NULL; *len = 0; return -1; }
void mfm_seek(mfm_t *m, int64_t hns) { (void)m; (void)hns; }
void mfm_close(mfm_t *m) { (void)m; }
#endif
