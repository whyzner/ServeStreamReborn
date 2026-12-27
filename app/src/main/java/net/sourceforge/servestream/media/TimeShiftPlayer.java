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

package net.sourceforge.servestream.media;

import android.app.ActivityManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import net.sourceforge.servestream.BuildConfig;
import net.sourceforge.servestream.ServeStreamApp;
import net.sourceforge.servestream.utils.TextDecoder;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;

/**
 * Plays a broadcast and keeps its last half hour: one can go back in it, and after a pause it
 * goes on where it was. Used when the time shift is switched on in the settings, and only for
 * broadcasts: a file is given back to the other players, which can do all of that with it.
 *
 * To be used on the main thread, like the other players; what it is up to may be asked on any.
 */
public final class TimeShiftPlayer extends AbstractMediaPlayer {
    private static final String TAG = "TimeShiftPlayer";

    /** onInfo(): what was opened has an end. */
    static final int INFO_NOT_A_BROADCAST = 10001;
    /** onInfo(): paused for so long that all that may be kept is there; nothing more is received. */
    static final int INFO_RESTING = 10002;

    private static final long KEEP_MS = 30 * 60 * 1000L;
    /** Set by a test: how much is kept, in ms and in bytes. */
    public static volatile long sKeepForTest;
    public static volatile long sMostForTest;

    /** When a station does not open, the other players are asked: they know more kinds of streams. */
    private static final int TRIES = 3;

    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int FRAMES = 2048;
    private static final int FRAME_BYTES = 4; // 16 bit stereo

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final long[] mStatus = new long[TimeShiftEngine.STATUS_SIZE];
    private long mEngine; // 0 after release()
    private String mStation;
    private String mFound;
    private boolean mOpened;
    private boolean mPrepared;
    private boolean mPaused;
    private boolean mRested;
    private boolean mOver; // failed or at its end, and said so
    private String mTitle = "";
    private int mSessionId = AudioManager.AUDIO_SESSION_ID_GENERATE;
    private float mLeft = 1f;
    private float mRight = 1f;
    private Output mOutput;

    TimeShiftPlayer() {
        if (!TimeShiftEngine.load()) {
            throw new IllegalStateException("no time shift on this phone");
        }
        // as the recorder calls itself
        mEngine = TimeShiftEngine.nativeCreate(("ServeStream/" + BuildConfig.VERSION_NAME).getBytes(UTF_8));
    }

    /** The address the station was saved with. The one for setDataSource() may hold a token that runs out. */
    void setStation(String address) {
        mStation = address;
    }

    @Override
    public void setDataSource(Context context, long id) {
        throw new IllegalArgumentException("only streams");
    }

    @Override
    public void setDataSource(String path) {
        mFound = path;
    }

    @Override
    public void prepare() throws IOException {
        throw new IOException("only prepareAsync()");
    }

    @Override
    public void prepareAsync() {
        if (mEngine == 0 || mFound == null) {
            throw new IllegalStateException();
        }
        mOpened = true;
        if (mOutput == null) {
            try {
                mOutput = new Output(mEngine, mSessionId);
            } catch (RuntimeException e) {
                Log.w(TAG, "no audio track", e);
                mHandler.post(mNoSound);
                return;
            }
            mSessionId = mOutput.sessionId();
            mOutput.volume(mLeft, mRight);
            mOutput.start();
        }
        TimeShiftEngine.nativeKeep(mEngine, sKeepForTest > 0 ? sKeepForTest : KEEP_MS, mostBytes());
        TimeShiftEngine.nativePlay(mEngine, (mStation != null ? mStation : mFound).getBytes(UTF_8), mFound.getBytes(UTF_8));
        mHandler.removeCallbacks(mLook);
        mHandler.postDelayed(mLook, 50);
    }

    /**
     * Half an hour is 29 MB at 128 kbit/s and 72 MB at 320. A phone with little memory keeps less
     * of it: the system would end the app sooner.
     */
    private static long mostBytes() {
        if (sMostForTest > 0) {
            return sMostForTest;
        }
        long most = 80L << 20;
        Context context = ServeStreamApp.context();
        ActivityManager am = context == null ? null : (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            most = am.isLowRamDevice() ? 16L << 20 : Math.max(24L << 20, Math.min(most, info.totalMem / 40));
        }
        return most;
    }

    private final Runnable mNoSound = new Runnable() {
        @Override
        public void run() {
            fail();
        }
    };

    /** What the engine is up to: told on, as the other players tell it. */
    private final Runnable mLook = new Runnable() {
        @Override
        public void run() {
            if (!mOpened || mEngine == 0) {
                return;
            }
            TimeShiftEngine.nativeStatus(mEngine, mStatus);
            int phase = (int) mStatus[TimeShiftEngine.PHASE];
            mHandler.postDelayed(this, mPrepared ? 500 : 50);

            if (!mPrepared) {
                if (mStatus[TimeShiftEngine.LIVE] == 0) {
                    reset();
                    tellInfo(INFO_NOT_A_BROADCAST);
                } else if (phase == TimeShiftEngine.PLAYING) {
                    mPrepared = true;
                    if (mOnPreparedListener != null) {
                        mOnPreparedListener.onPrepared(TimeShiftPlayer.this);
                    }
                } else if (phase == TimeShiftEngine.FAILED || phase == TimeShiftEngine.ENDED
                        || mStatus[TimeShiftEngine.TRIES] >= TRIES) {
                    fail();
                }
                return;
            }
            if (phase == TimeShiftEngine.FAILED) {
                fail();
            } else if (phase == TimeShiftEngine.ENDED && !mOver) {
                mOver = true;
                if (mOnCompletionListener != null) {
                    mOnCompletionListener.onCompletion(TimeShiftPlayer.this);
                }
            } else if (mPaused && !mRested && mStatus[TimeShiftEngine.RECEIVING] == 0) {
                mRested = true;
                tellInfo(INFO_RESTING);
            } else if (!mPaused) {
                String title = TextDecoder.decode(TimeShiftEngine.nativeTitle(mEngine));
                if (title != null && !title.equals(mTitle)) {
                    mTitle = title;
                    tellInfo(MEDIA_INFO_METADATA_UPDATE);
                }
            }
        }
    };

    private void tellInfo(int what) {
        if (mOnInfoListener != null) {
            mOnInfoListener.onInfo(this, what, 0);
        }
    }

    private void fail() {
        if (mOver) {
            return;
        }
        mOver = true;
        Log.w(TAG, "failed, trouble " + mStatus[TimeShiftEngine.TROUBLE]);
        if (mOnErrorListener != null) {
            mOnErrorListener.onError(this, MediaPlayer.MEDIA_ERROR_UNKNOWN, (int) mStatus[TimeShiftEngine.TROUBLE]);
        }
    }

    @Override
    public void start() {
        if (!mPrepared || mEngine == 0) {
            throw new IllegalStateException();
        }
        if (mPaused) {
            Log.i(TAG, "goes on, " + behind() / 1000 + " s behind the broadcast");
        }
        mPaused = false;
        mRested = false;
        TimeShiftEngine.nativeResume(mEngine);
        mOutput.run(true);
    }

    @Override
    public void pause() {
        if (!mPrepared || mEngine == 0) {
            throw new IllegalStateException();
        }
        mPaused = true;
        mOutput.run(false);
        TimeShiftEngine.nativePause(mEngine);
        Log.i(TAG, "paused, " + behind() / 1000 + " s behind the broadcast");
    }

    @Override
    public void stop() {
        reset();
    }

    @Override
    public void reset() {
        mHandler.removeCallbacks(mLook);
        mHandler.removeCallbacks(mNoSound);
        mOpened = mPrepared = mPaused = mRested = mOver = false;
        mTitle = "";
        if (mOutput != null) {
            mOutput.run(false);
            mOutput.drop();
        }
        if (mEngine != 0) {
            TimeShiftEngine.nativeStop(mEngine);
        }
    }

    @Override
    public void release() {
        reset();
        if (mOutput != null) {
            mOutput.end();
            mOutput = null;
        }
        synchronized (this) {
            if (mEngine != 0) {
                TimeShiftEngine.nativeRelease(mEngine);
                mEngine = 0;
            }
        }
    }

    /** The widget and the car may ask on threads of their own. */
    private synchronized long status(int what) {
        if (mEngine == 0) {
            return 0;
        }
        long[] now = new long[TimeShiftEngine.STATUS_SIZE];
        TimeShiftEngine.nativeStatus(mEngine, now);
        return now[what];
    }

    /** How long it was heard. */
    @Override
    public int getCurrentPosition() {
        return (int) status(TimeShiftEngine.POSITION);
    }

    /** A broadcast has no length. */
    @Override
    public int getDuration() {
        return 0;
    }

    @Override
    public void seekTo(int msec) {
        // for files; see shiftTo()
    }

    /** Whether one can go back in what is playing. */
    boolean canShift() {
        return mPrepared && status(TimeShiftEngine.SHIFTS) != 0;
    }

    /** How far the listener is behind the broadcast, in milliseconds. */
    long behind() {
        return status(TimeShiftEngine.SHIFT);
    }

    /** How far back he could go now, in milliseconds. */
    long limit() {
        return status(TimeShiftEngine.MOST);
    }

    void shiftTo(long ms) {
        if (mPrepared && mEngine != 0) {
            // the phone throws away what it has, and takes as much again before anything is heard
            TimeShiftEngine.nativeShiftTo(mEngine, ms > 0 ? ms + mOutput.bufferMs() : 0);
            mOutput.drop();
        }
    }

    /** Whether a broadcast is paused, and goes on where it was. */
    boolean isKeeping() {
        return mPrepared && mPaused;
    }

    /** Whether the station sends, or is asked to. Not any more when a pause was long. */
    boolean isReceiving() {
        return mPrepared && status(TimeShiftEngine.RECEIVING) != 0;
    }

    /** The song, where the listener is; "" when the station does not say. */
    String title() {
        return mTitle;
    }

    void hurry() {
        if (mEngine != 0) {
            TimeShiftEngine.nativeHurry(mEngine);
        }
    }

    @Override
    public void setVolume(float leftVolume, float rightVolume) {
        mLeft = leftVolume;
        mRight = rightVolume;
        if (mOutput != null) {
            mOutput.volume(leftVolume, rightVolume);
        }
    }

    @Override
    public void setAudioSessionId(int sessionId) {
        mSessionId = sessionId;
    }

    @Override
    public int getAudioSessionId() {
        return mSessionId;
    }

    /** Asks the engine for sound and hands it to the phone, at the pace the phone plays it. */
    private static final class Output extends Thread {
        /** Android 5 and 6: a pause ended write() before anything was written (-EINTR). Later ones say 0. */
        private static final int INTERRUPTED = -4;

        private final long mEngine;
        private final int mRate;
        private final int mSession;
        private int mBufferMs;           // of the first track; another one is made alike
        private final Object mLock = new Object();
        private AudioTrack mTrack;       // guarded by mLock, except for writing
        private float mLeft = 1f;        // guarded by mLock
        private float mRight = 1f;       // guarded by mLock
        private boolean mRun;            // guarded by mLock
        private boolean mEnd;            // guarded by mLock
        private boolean mDrop;           // guarded by mLock

        /**
         * A track that is empty takes what it gets at once, faster than the engine makes sound of a
         * place it has just gone to: it would get silence, or sound in pieces. While it is filled, the
         * engine is waited for, but not longer than this many rests in all.
         */
        private static final int PATIENCE = 60;
        private int mEmpty;              // frames the phone takes at once; only in run()
        private int mPatience;           // only in run()

        Output(long engine, int session) {
            super("TimeShiftOutput");
            mEngine = engine;
            int rate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
            mRate = rate >= 8000 && rate <= 192000 ? rate : 48000;
            mTrack = create(session);
            mSession = mTrack.getAudioSessionId();
            TimeShiftEngine.nativeOpened(engine, mRate);
        }

        private AudioTrack create(int session) {
            int least = AudioTrack.getMinBufferSize(mRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int size = Math.max(least, mRate * 2 / 5 * FRAME_BYTES); // 0.4 s: the phone need not wake up so often
            AudioTrack track = new AudioTrack(
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
                    new AudioFormat.Builder().setSampleRate(mRate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                    size - size % FRAME_BYTES, AudioTrack.MODE_STREAM, session);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                throw new IllegalStateException("the phone gave no audio track");
            }
            mBufferMs = size / FRAME_BYTES * 1000 / mRate;
            empty();
            return track;
        }

        /** The track has nothing to play. */
        private void empty() {
            mEmpty = mBufferMs * mRate / 1000;
            mPatience = PATIENCE;
        }

        /** Whether the engine has enough for what comes next. Always, once the phone has something to play. */
        private boolean ready() {
            return mEmpty <= 0 || mPatience <= 0
                    || TimeShiftEngine.nativeReady(mEngine) >= Math.min(2 * FRAMES, mRate / 4);
        }

        int bufferMs() {
            return mBufferMs;
        }

        int sessionId() {
            return mSession;
        }

        void volume(float left, float right) {
            synchronized (mLock) {
                mLeft = left;
                mRight = right;
                if (mTrack != null) {
                    mTrack.setVolume(Math.max(left, right));
                }
            }
        }

        /** Plays, or falls silent at once and keeps what the phone has not played yet. */
        void run(boolean run) {
            synchronized (mLock) {
                mRun = run;
                try {
                    if (mTrack != null) {
                        if (run) {
                            mTrack.play();
                        } else if (mTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                            mTrack.pause();
                        }
                    }
                } catch (IllegalStateException e) {
                    Log.w(TAG, "the audio track is gone", e); // run() makes another one
                }
                mLock.notifyAll();
            }
        }

        /** What the phone has not played yet is not wanted any more: another station, or another place in this one. */
        void drop() {
            synchronized (mLock) {
                mDrop = true;
                mLock.notifyAll();
            }
        }

        void end() {
            synchronized (mLock) {
                mEnd = true;
                mRun = false;
                try {
                    if (mTrack != null && mTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                        mTrack.pause(); // lets a write() return
                    }
                } catch (IllegalStateException ignored) {
                }
                mLock.notifyAll();
            }
            boolean interrupted = false;
            while (isAlive()) { // the engine must not be released while this thread is in it
                try {
                    join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            ByteBuffer pcm = ByteBuffer.allocateDirect(FRAMES * FRAME_BYTES).order(ByteOrder.nativeOrder());
            pcm.limit(0);
            while (true) {
                AudioTrack track;
                synchronized (mLock) {
                    while (!mRun && !mEnd && !mDrop) {
                        try {
                            mLock.wait();
                        } catch (InterruptedException ignored) {
                        }
                    }
                    if (mEnd) {
                        break;
                    }
                    if (mDrop) {
                        mDrop = false;
                        pcm.limit(0);
                        flush();
                        TimeShiftEngine.nativeSilenced(mEngine);
                        continue;
                    }
                    if (mTrack == null) {
                        again();
                    }
                    track = mTrack;
                }
                if (track == null) {
                    rest(50); // the phone has no audio track to give now
                    continue;
                }
                if (!pcm.hasRemaining()) {
                    if (!ready()) {
                        mPatience--;
                        rest(5);
                        continue;
                    }
                    pcm.clear();
                    TimeShiftEngine.nativePull(mEngine, pcm, FRAMES, mBufferMs * 1000L);
                }
                // returns early when it is paused: the rest is written when it goes on
                int n = track.write(pcm, pcm.remaining(), AudioTrack.WRITE_BLOCKING);
                if (n < 0 && n != INTERRUPTED) {
                    Log.w(TAG, "the audio track is gone (" + n + ")");
                    synchronized (mLock) {
                        track.release();
                        mTrack = null;
                    }
                } else if (n <= 0) {
                    rest(50);
                } else if (mEmpty > 0) {
                    mEmpty -= n / FRAME_BYTES;
                }
            }
            synchronized (mLock) {
                if (mTrack != null) {
                    mTrack.release();
                    mTrack = null;
                }
            }
        }

        private void rest(int ms) {
            synchronized (mLock) {
                if (mRun && !mEnd) {
                    try {
                        mLock.wait(ms);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }

        /** With the lock held. A track can only be flushed while it is paused. */
        private void flush() {
            if (mTrack == null) {
                return;
            }
            try {
                boolean playing = mTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
                if (playing) {
                    mTrack.pause();
                }
                mTrack.flush();
                empty();
                if (playing) {
                    mTrack.play();
                }
            } catch (IllegalStateException e) {
                Log.w(TAG, "the audio track is gone", e);
            }
        }

        /** With the lock held: another track, after the phone took the old one away. */
        private void again() {
            try {
                mTrack = create(mSession);
                mTrack.setVolume(Math.max(mLeft, mRight));
                mTrack.play();
            } catch (RuntimeException e) {
                Log.w(TAG, "no new audio track", e);
                mTrack = null;
            }
        }
    }
}
