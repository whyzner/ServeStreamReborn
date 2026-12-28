/*
 * The player of the Android app on a PC: its C code as it is (jni/player/ffmpeg_mediaplayer.c). What it would hand
 * to the AudioTrack goes to a file, as fast as an AudioTrack with half a second of room would take it.
 *
 *     phone_player <address> <file for the sound, 16 bit> <seconds> [<second> pause|resume|seek=<ms>] ...
 */
#include "ffmpeg_mediaplayer.c"
#include <libavutil/log.h>
#include <libavutil/time.h>

static State *st;
static FILE *out;
static int rate, chans;
static volatile int prepared, failed, done;
static int64_t began, written, first_at;

static double now(void) { return (av_gettime_relative() - began) / 1e6; }

static void on(void *c, int msg, int a, int b, int thread)
{
    (void) c; (void) thread;
    if (msg == MEDIA_PREPARED) { printf("%5.2f prepared\n", now()); prepared = 1; }
    else if (msg == MEDIA_ERROR) { printf("%5.2f error %d %d\n", now(), a, b); failed = 1; }
    else if (msg == MEDIA_PLAYBACK_COMPLETE) { printf("%5.2f complete\n", now()); done = 1; }
    else if (msg == MEDIA_SEEK_COMPLETE) printf("%5.2f sought\n", now());
}

static int track(void *c, int r, int ch, int thread)
{
    (void) c; (void) thread;
    rate = r; chans = ch;
    printf("%5.2f track: %d Hz, %d channels\n", now(), r, ch);
    return rate * chans / 2; /* a quarter of a second, as in FFmpegMediaPlayer.java */
}

static void put(void *c, int16_t *p, int size, int thread)
{
    int64_t ahead;
    (void) c; (void) thread;
    if (!written) { first_at = av_gettime_relative(); printf("%5.2f first sound\n", now()); }
    fwrite(p, 1, size, out); written += size;
    ahead = written * 1000000LL / (rate * chans * 2) - (av_gettime_relative() - first_at) - 500000;
    if (ahead > 0) av_usleep(ahead);
}

int main(int argc, char **argv)
{
    int secs = atoi(argv[3]), pos = 0, dur = 0, i, k;
    setvbuf(stdout, NULL, _IOLBF, 0); av_log_set_level(getenv("LOUD") ? AV_LOG_DEBUG : AV_LOG_WARNING);
    began = av_gettime_relative(); out = fopen(argv[2], "wb");
    init(&st); setNotifyListener(&st, NULL, on); setInitAudioTrackListener(&st, NULL, track); setWriteAudioListener(&st, NULL, put);
    setDataSourceURI(&st, argv[1], NULL); prepareAsync(&st);
    for (i = 0; i < 600 && !prepared && !failed; i++) av_usleep(50000);
    if (!prepared) { printf("not prepared\n"); return 2; }
    getDuration(&st, &dur); start(&st);
    for (i = 0; i < secs * 10 && !failed && !done; i++) {
        av_usleep(100000);
        for (k = 4; k + 1 < argc; k += 2) if ((int) (atof(argv[k]) * 10) == i) {
            printf("%5.2f %s\n", now(), argv[k + 1]);
            if (!strncmp(argv[k + 1], "seek=", 5)) seekTo(&st, atoi(argv[k + 1] + 5)); else pause(&st);
        }
    }
    getCurrentPosition(&st, &pos);
    printf("RESULT position=%d length=%d written=%.0f rate=%d channels=%d\n", pos, dur, written * 1000.0 / (rate * chans * 2 + !rate), rate, chans);
    disconnect(&st); fclose(out);
    return failed;
}
