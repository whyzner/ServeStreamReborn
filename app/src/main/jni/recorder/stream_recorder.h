/*
 * ServeStream: A HTTP stream browser/player for Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#ifndef SERVESTREAM_STREAM_RECORDER_H
#define SERVESTREAM_STREAM_RECORDER_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Saves the audio of a network stream into a file without re-encoding it:
 * the packets of the broadcast are copied as they arrive (FFmpeg remux).
 *
 * One recorder records one stream once: create, open, run, release.
 * sr_stop() may be called from any thread at any time after sr_create().
 */
typedef struct SRContext SRContext;

/* sr_run() results that are not errors (errors are negative AVERROR codes) */
#define SR_STOPPED 0   /* sr_stop() was called */
#define SR_ENDED   1   /* the stream came to its end */

SRContext *sr_create(void);

/*
 * Connects to the stream and works out what it carries. Blocks until the
 * stream answers, fails or sr_stop() is called. Returns 0 or a negative error.
 */
int sr_open(SRContext *c, const char *url, const char *user_agent);

/* File extension for this stream ("mp3", "aac", "ogg", "flac", "mp2", "mka"); valid after sr_open(). */
const char *sr_extension(const SRContext *c);

/*
 * Copies the stream into the open, writable file descriptor until sr_stop()
 * is called, the stream ends or something fails. The descriptor stays open
 * (the caller closes it). title may be NULL.
 */
int sr_run(SRContext *c, int fd, const char *title);

void sr_stop(SRContext *c);

/* Bytes written so far and the length of the audio written so far. */
int64_t sr_bytes(const SRContext *c);
int64_t sr_media_ms(const SRContext *c);

/* True when sr_run() failed because the file could not be written (storage full, card removed). */
int sr_write_failed(const SRContext *c);

/* Only after sr_open() / sr_run() have returned. */
void sr_release(SRContext *c);

#ifdef __cplusplus
}
#endif

#endif
