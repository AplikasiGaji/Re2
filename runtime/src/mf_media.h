/* Real decoding of the game's own movie files with Android's MediaCodec, behind the MF source reader. */
#pragma once
#include <stdint.h>

typedef struct mfm mfm_t;
typedef struct {
    int width, height, fps;          /* NV12 frames are width x height, stride = width */
    int rate, channels;              /* 16-bit PCM; channels 0 = the movie has no audio */
    int64_t duration_hns;
} mfm_info_t;

mfm_t *mfm_open(int fd, int64_t size, mfm_info_t *info);   /* takes ownership of fd; NULL = not decodable */
/* 1 = *data is a malloc'd sample the caller frees, 0 = end of stream, -1 = decoder error */
int mfm_read(mfm_t *m, int audio, uint8_t **data, uint32_t *len, int64_t *ts_hns);
void mfm_seek(mfm_t *m, int64_t hns);
void mfm_close(mfm_t *m);
