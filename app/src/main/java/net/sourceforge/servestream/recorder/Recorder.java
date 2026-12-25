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

package net.sourceforge.servestream.recorder;

import java.nio.charset.Charset;

import android.content.Context;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * One recording of one broadcast: connects to the stream a second time (the
 * player keeps its own connection) and copies it into a file until it is
 * stopped, the stream ends or something fails.
 *
 * The listener is called on the main thread each time the state changes.
 */
public final class Recorder {
    private static final String TAG = "Recorder";
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    public static final int CONNECTING = 0;
    public static final int RECORDING = 1;
    public static final int FINISHED = 2;

    /** How a finished recording ended. */
    public static final int RESULT_STOPPED = 0;       // by the listener
    public static final int RESULT_ENDED = 1;         // the stream came to its end
    public static final int RESULT_INTERRUPTED = 2;   // the connection was lost; what was recorded is kept
    public static final int RESULT_NO_CONNECTION = 3; // the stream could not be opened; nothing saved
    public static final int RESULT_NO_STORAGE = 4;    // the file could not be created or written; see saved()
    public static final int RESULT_UNAVAILABLE = 5;   // the recorder library is missing on this device

    public interface Listener {
        void onRecorderChanged(Recorder recorder);
    }

    private final Context mContext;
    private final String mUrl;
    private final String mUserAgent;
    private final String mStation;
    private final long mTrackId;
    private final Listener mListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());

    private Thread mThread;
    private long mHandle;            // guarded by this
    private boolean mStopRequested;  // guarded by this
    private volatile boolean mHurry; // the service is going away and waits for the file to be closed

    private volatile int mState = CONNECTING;
    private volatile int mResult = RESULT_STOPPED;
    private volatile long mStartedAt;
    private volatile String mName;
    private volatile Uri mUri;
    private volatile String mPath;
    private volatile String mStorage = RecordingStore.INTERNAL;
    private volatile String mMissing;
    private volatile boolean mSaved;
    private volatile long mLengthMs;
    private volatile long mLostMs;

    private final Pulse mPulse = new Pulse();
    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (isActive()) {
                mPulse.tick(SystemClock.elapsedRealtime());
                mMain.postDelayed(this, Pulse.TICK);
            }
        }
    };

    public Recorder(Context context, String url, String userAgent, String station, long trackId,
            Listener listener) {
        mContext = context.getApplicationContext();
        mUrl = url;
        mUserAgent = userAgent;
        mStation = station;
        mTrackId = trackId;
        mListener = listener;
    }

    public synchronized void start() {
        if (mThread != null) {
            return;
        }
        mThread = new Thread(new Runnable() {
            @Override
            public void run() {
                record();
            }
        }, "Recorder");
        mThread.start();
    }

    /** Asks the recording to end; the listener hears about it when the file is closed. */
    public synchronized void stop() {
        mStopRequested = true;
        if (mHandle != 0) {
            StreamRecorder.nativeStop(mHandle);
        }
    }

    /** Stops and waits a moment for the file to be closed (the service is going away). */
    public void stopAndWait(long millis) {
        mHurry = true;
        stop();
        Thread thread;
        synchronized (this) {
            thread = mThread;
        }
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public int state() {
        return mState;
    }

    public boolean isActive() {
        return mState != FINISHED;
    }

    public int result() {
        return mResult;
    }

    /** SystemClock.elapsedRealtime() at which the file started to fill, 0 while connecting. */
    public long startedAt() {
        return mStartedAt;
    }

    /** The media row of the player this recording belongs to. */
    public long trackId() {
        return mTrackId;
    }

    public String station() {
        return mStation;
    }

    /** File name, once the file exists. */
    public String name() {
        return mName;
    }

    public Uri uri() {
        return mUri;
    }

    public String path() {
        return mPath;
    }

    /** Where the file is: RecordingStore.INTERNAL, SD_CARD or USB. */
    public String storage() {
        return mStorage;
    }

    /** The SD card or USB drive that was chosen but could not be used (saved on the internal storage), else null. */
    public String missing() {
        return mMissing;
    }

    /** True when a file was kept. */
    public boolean saved() {
        return mSaved;
    }

    public long lengthMs() {
        return mLengthMs;
    }

    /** How long the phone has stopped the whole app since the recording began (see Pulse). */
    public long asleepMs() {
        return mPulse.asleep();
    }

    /** How much of the broadcast is missing in the finished file because the phone stopped the app; 0 when nothing is. */
    public long lostMs() {
        return mLostMs;
    }

    private void record() {
        PowerManager.WakeLock wakeLock = null;
        WifiManager.WifiLock wifiLock = null;
        long handle = 0;
        RecordingStore.Target target = null;
        int result = RESULT_STOPPED;
        boolean keep = false;
        try {
            // keeps recording with the screen off, also while the player is paused
            PowerManager power = (PowerManager) mContext.getSystemService(Context.POWER_SERVICE);
            if (power != null) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ServeStream:recording");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
            WifiManager wifi = (WifiManager) mContext.getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ServeStream:recording");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }

            if (!StreamRecorder.load()) {
                result = RESULT_UNAVAILABLE;
                return;
            }
            handle = StreamRecorder.nativeCreate();
            if (handle == 0) {
                result = RESULT_UNAVAILABLE;
                return;
            }
            synchronized (this) {
                mHandle = handle;
                if (mStopRequested) {
                    StreamRecorder.nativeStop(handle);
                }
            }

            int opened = StreamRecorder.nativeOpen(handle, bytes(mUrl), bytes(mUserAgent));
            if (opened < 0) {
                if (!stopRequested()) {
                    Log.w(TAG, "could not open the stream: " + StreamRecorder.nativeError(opened));
                    result = RESULT_NO_CONNECTION;
                }
                return;
            }
            if (stopRequested()) {
                return;
            }

            try {
                target = RecordingStore.create(mContext, mStation, StreamRecorder.nativeExtension(handle));
            } catch (Exception e) {
                Log.w(TAG, "could not create the recording file", e);
                result = RESULT_NO_STORAGE;
                return;
            }
            mName = target.name;
            mUri = target.uri;
            mPath = target.file != null ? target.file.getAbsolutePath() : null;
            mStorage = target.storage;
            mMissing = target.missing;
            mStartedAt = SystemClock.elapsedRealtime();
            mState = RECORDING;
            mMain.post(mTick);
            notifyListener();

            int ran = StreamRecorder.nativeRun(handle, target.descriptor.getFd(), bytes(mStation));
            mLengthMs = StreamRecorder.nativeMediaMs(handle);
            long now = SystemClock.elapsedRealtime();
            mPulse.tick(now); // stopped right after the app came back: the tick is still to come
            mLostMs = mPulse.lost(now - mStartedAt, mLengthMs);
            if (mPulse.asleep() > 0) {
                Log.w(TAG, "the phone stopped the app for " + mPulse.asleep() / 1000 + " s, "
                        + mLostMs / 1000 + " s are missing");
            }
            keep = StreamRecorder.nativeBytes(handle) > 0 && mLengthMs > 0;
            if (ran == StreamRecorder.ENDED) {
                result = RESULT_ENDED;
            } else if (ran < 0) {
                Log.w(TAG, "the recording ended with an error: " + StreamRecorder.nativeError(ran));
                result = StreamRecorder.nativeWriteFailed(handle) ? RESULT_NO_STORAGE : RESULT_INTERRUPTED;
            }
        } catch (Throwable t) {
            Log.e(TAG, "the recording failed", t);
            if (result == RESULT_STOPPED) {
                result = RESULT_UNAVAILABLE;
            }
        } finally {
            synchronized (this) {
                mHandle = 0;
            }
            if (handle != 0) {
                try {
                    StreamRecorder.nativeRelease(handle);
                } catch (Throwable t) {
                    Log.w(TAG, "could not release the recorder", t);
                }
            }
            if (target != null) {
                try {
                    RecordingStore.finish(mContext, target, keep, mHurry ? 0 : 2000);
                } catch (Throwable t) {
                    Log.w(TAG, "could not close the recording", t);
                }
            }
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
            mSaved = keep;
            mResult = result;
            mState = FINISHED;
            notifyListener();
        }
    }

    private synchronized boolean stopRequested() {
        return mStopRequested;
    }

    private static byte[] bytes(String text) {
        return text == null ? null : text.getBytes(UTF_8);
    }

    private void notifyListener() {
        mMain.post(new Runnable() {
            @Override
            public void run() {
                if (mListener != null) {
                    mListener.onRecorderChanged(Recorder.this);
                }
            }
        });
    }
}
