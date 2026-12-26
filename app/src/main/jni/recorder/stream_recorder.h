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
 * One recorder makes one file: create, open, begin, copy, finish, release. When
 * the connection breaks off, open and copy again: the same file goes on.
 * sr_stop() may be called from any thread at any time after sr_create().
 */
typedef struct SRContext SRContext;

/* sr_copy() results that are not errors (errors are negative AVERROR codes) */
#define SR_STOPPED 0   /* sr_stop() was called */
#define SR_ENDED   1   /* the stream came to its end */

SRContext *sr_create(void);

/*
 * Connects to the stream and works out what it carries. Blocks until the
 * stream answers, fails or sr_stop() is called. Returns 0 or a negative error.
 * After sr_copy() returned it connects again; a stream that the file cannot go
 * on with (another codec) counts as an error then.
 */
int sr_open(SRContext *c, const char *url, const char *user_agent);

/* File extension for this stream ("mp3", "aac", "ogg", "flac", "mp2", "mka"); valid after sr_open(). */
const char *sr_extension(const SRContext *c);

/* Begins the file, in an open, writable descriptor that the caller closes in the end. title may be NULL. */
int sr_begin(SRContext *c, int fd, const char *title);

/*
 * Copies the stream into the file until sr_stop() is called, the stream ends
 * or something fails. After a break it goes on where the file ends: what an HLS
 * playlist brings twice is left out, what it still has from the break is not.
 */
int sr_copy(SRContext *c);

/* Whether what sr_copy() came to the end of is a broadcast, not a file on the network. */
int sr_is_live(const SRContext *c);

/* Completes the file. 0 or a negative error. */
int sr_finish(SRContext *c);

void sr_stop(SRContext *c);

/* Bytes written so far and the length of the audio written so far. */
int64_t sr_bytes(const SRContext *c);
int64_t sr_media_ms(const SRContext *c);

/* How much of the broadcast was missed in breaks that are over. */
int64_t sr_gap_ms(const SRContext *c);

/* How long ago the last packet came. Only between the calls of the other functions. */
int64_t sr_silent_ms(const SRContext *c);

/* True when the recording ended because the file could not be written (storage full, card removed). */
int sr_write_failed(const SRContext *c);

/* Only after the other functions have returned. */
void sr_release(SRContext *c);

#ifdef __cplusplus
}
#endif

#endif
