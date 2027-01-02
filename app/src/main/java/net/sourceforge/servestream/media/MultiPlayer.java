/*
 * ServeStream: A HTTP stream browser/player for Android
 * Copyright 2014 William Seemann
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

import android.content.Context;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import android.util.Log;

import java.io.IOException;

import net.sourceforge.servestream.transport.File;
import net.sourceforge.servestream.transport.HTTP;
import net.sourceforge.servestream.transport.HTTPS;
import net.sourceforge.servestream.transport.MMS;
import net.sourceforge.servestream.transport.MMSH;
import net.sourceforge.servestream.transport.MMST;
import net.sourceforge.servestream.transport.RTSP;
import net.sourceforge.servestream.utils.HTTPRequestTask;
import net.sourceforge.servestream.utils.HTTPRequestTask.HTTPRequestListener;
import net.sourceforge.servestream.utils.URLUtils;
import net.sourceforge.servestream.service.MediaPlaybackService;

/**
 * Provides a unified interface for dealing with media files.
 */
public final class MultiPlayer implements HTTPRequestListener {
	private static final String TAG = MultiPlayer.class.getName();
	
    private Handler mHandler;
	
	private NativePlayer mNativeMediaPlayer = new NativePlayer();
	private DownloadPlayer mDownloadMediaPlayer;
	private FFmpegMediaPlayer mFFmpegMediaPlayer;
	private TimeShiftPlayer mTimeShiftPlayer;
	private AbstractMediaPlayer mMediaPlayer = mNativeMediaPlayer;
    private boolean mIsInitialized = false;
    private String mStreamPath = null;
    private String mOpened = null;           // what the player was given for mStreamPath
    private boolean mFallbackTried = false;
    private String mStation = null;          // the address setDataSource() was given
    private boolean mTimeShift = false;      // keep the last minutes of a broadcast
    private boolean mNoShift = false;        // what is being opened is nothing for the time shift player
    private boolean mStarted = false;        // start() was called, and no pause, stop or end since
    private boolean mAwaitingStart = false;  // just prepared: the service is about to call start()

    // A player that has died does not tell where it was. So this is where it was when it was last started,
    // moved or asked, and when that was (0: it stands still).
    private volatile long mSeenAt;
    private volatile long mSeenWhen;
    private long mLength;                    // of the file that is open; 0: a broadcast, or not known
    private long mGoOnAt;                    // where the next player is to go on with that file; 0: at its beginning

    /**
     * Results of background work (the content-type check, a retry with the
     * other player, the prepare watchdog) run on the main thread, and only if
     * no newer open, stop or release came in between: a late answer for an
     * older station must not reset the player or start playing again.
     */
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private int mGeneration = 0;
    private boolean mReleased = false;

    /**
     * A stream still "preparing" after this long counts as failed. After a
     * network change the FFmpeg player could stay in "Preparing" for minutes
     * (its own reconnects back off up to 30 s each), and nothing retried.
     */
    static final long PREPARE_TIMEOUT_MS = 45000L;
    private int mPrepareGeneration = -1;

    /**
     * Default constructor
     */
    protected MultiPlayer() {
    	
    }

    private Context mContext;

    public MultiPlayer(Context context) {
        mContext = context == null ? null : context.getApplicationContext();
    }

    private void debugToast(final String message) {
        // diagnostics only go to logcat now
        Log.d(TAG, message);
    }
    
    public void setDataSource(Context context, long id) {
    	mGeneration++;
    	mStreamPath = mOpened = null; // (if this fails, what was opened before is nothing to try again)
    	mLength = mGoOnAt = 0;
    	setDataSource(context, null, id, true, false, null);
    }
    
    public void setDataSource(String path, boolean useFFmpegPlayer) {
    	mGeneration++;
    	mStreamPath = path;
    	mStation = path;
    	mOpened = null;
    	mFallbackTried = false;
    	mNoShift = false;
    	mLength = mGoOnAt = 0;
    	if (android.net.Uri.parse(path).getEncodedUserInfo() != null) {
    		// the player of the system does not know what to do with a user name and a password
    		useFFmpegPlayer = true;
    	}
    	setDataSource(null, path, -1, false, useFFmpegPlayer, null);
    }

    /** Whether broadcasts that are opened from now on can be gone back in. */
    public void setTimeShift(boolean on) {
        mTimeShift = on;
    }

    /** Runs r on the main thread if the open it belongs to (generation) is still the current one. */
    private void runIfCurrent(final int generation, final Runnable r) {
        mMainHandler.post(new Runnable() {
            public void run() {
                if (!mReleased && generation == mGeneration) {
                    r.run();
                } else {
                    Log.d(TAG, "Dropped a late result of an earlier open");
                }
            }
        });
    }

    /** Passes the content-type check's answer to the main thread, for this open only. */
    private HTTPRequestListener listenerFor(final int generation) {
        return new HTTPRequestListener() {
            public void onContentTypeObtained(final String path, final boolean useFFmpegPlayer, final String contentType) {
                runIfCurrent(generation, new Runnable() {
                    public void run() {
                        MultiPlayer.this.onContentTypeObtained(path, useFFmpegPlayer, contentType);
                    }
                });
            }

            public void onHTTPRequestError(final String path, final boolean useFFmpegPlayer) {
                runIfCurrent(generation, new Runnable() {
                    public void run() {
                        MultiPlayer.this.onHTTPRequestError(path, useFFmpegPlayer);
                    }
                });
            }

            public void onHTTPRequestNetworkError(final String path) {
                runIfCurrent(generation, new Runnable() {
                    public void run() {
                        MultiPlayer.this.onHTTPRequestNetworkError(path);
                    }
                });
            }
        };
    }

    private final Runnable mPrepareTimeout = new Runnable() {
        public void run() {
            if (mReleased || mIsInitialized || mPrepareGeneration != mGeneration) {
                return;
            }
            Log.w(TAG, "Still preparing after " + (PREPARE_TIMEOUT_MS / 1000) + " s: treating it as a player error");
            // the usual error path: the other player once, then the service's reconnect or error handling
            onErrorListener.onError(mMediaPlayer, MediaPlayer.MEDIA_ERROR_UNKNOWN, MediaPlayer.MEDIA_ERROR_TIMED_OUT);
        }
    };

    private void armPrepareWatchdog() {
        mMainHandler.removeCallbacks(mPrepareTimeout);
        mPrepareGeneration = mGeneration;
        mMainHandler.postDelayed(mPrepareTimeout, PREPARE_TIMEOUT_MS);
    }
    
    private void setDataSource(Context context, String path, long id, boolean isLocalFile, boolean useFFmpegPlayer, String contentType) {
        try {
            mMediaPlayer.reset();
            
            if (!isLocalFile && contentType == null && path.startsWith(HTTP.getProtocolName())) {
            	new HTTPRequestTask(path, useFFmpegPlayer, listenerFor(mGeneration)).execute();
            	return;
            }
            
            AbstractMediaPlayer player = null;
            if (isLocalFile) {
            	player = getDownloadPlayer();
            } else {
            	player = getTimeShiftPlayer(path);
            	if (player != null) {
            		Log.d(TAG, "Keeps the broadcast, to go back in it");
            	} else if (useFFmpegPlayer && !path.startsWith("content://")) {
            		player = getFFmpegPlayer();
            	} else {
            		// (a media store entry can only be opened by the system player)
            		player = getMediaPlayer(path);
            	}
            }
            
        	mMediaPlayer = player;
            mMediaPlayer.reset();           
            mMediaPlayer.setOnPreparedListener(onPreparedListener);
            mMediaPlayer.setOnCompletionListener(onCompletionListener);
            mMediaPlayer.setOnErrorListener(onErrorListener);
            mMediaPlayer.setOnInfoListener(onInfoListener);
            
            if (isLocalFile) {
                mMediaPlayer.setDataSource(context, id);
            	mMediaPlayer.prepareAsync();
            } else {
                String source = path.startsWith("content://") ? path : URLUtils.encodeURL(path);
                if (mMediaPlayer instanceof FFmpegMediaPlayer && path.startsWith(File.getProtocolName() + "://")) {
                	// FFmpeg opens a file by its plain path, not by an encoded address
                	String plain = android.net.Uri.parse(source).getPath();
                	if (plain != null) {
                		source = plain;
                	}
                }
                mOpened = path;
                mMediaPlayer.setDataSource(source);
            	mMediaPlayer.prepareAsync();
            }
            armPrepareWatchdog();
            
            Log.v(TAG, "Preparing media player");
        } catch (IOException ex) {
        	Log.v(TAG, "Error initializing media player");
            mIsInitialized = false;
            sendErrorMessage(0);
        } catch (IllegalStateException ex) {
        	Log.v(TAG, "Error initializing media player");
        	debugToast("Player init error: " + ex);
            mIsInitialized = false;
            sendErrorMessage(0);
        } catch (IllegalArgumentException ex) {
        	Log.v(TAG, "Error initializing media player");
            mIsInitialized = false;
            sendErrorMessage(0);
        }
    }
        
    public boolean isInitialized() {
        return mIsInitialized;
    }

    /**
     * The address of the stream that was opened last. Not the one given to setDataSource() when
     * that only named the stream (see StreamPointer), and null while this is being found out.
     */
    public String getOpenedAddress() {
        return mOpened;
    }

    /** The address to open for a stream of this type: Windows Media servers are reached as mmsh. */
    public static String addressFor(String path, String contentType) {
        if (path.startsWith(HTTP.getProtocolName() + "://")
                && ("video/x-ms-asf".equalsIgnoreCase(contentType)
                || "application/vnd.ms-asf".equalsIgnoreCase(contentType))) {
            return MMSH.getProtocolName() + path.substring(HTTP.getProtocolName().length());
        }
        return path;
    }

    public void start() {
        mAwaitingStart = false;
        mStarted = true;
        mMediaPlayer.start();
        if (mSeenWhen == 0) {
            mSeenWhen = SystemClock.elapsedRealtime();
        }
    }

    private void saw(long at) {
        mSeenAt = at;
        mSeenWhen = mStarted ? SystemClock.elapsedRealtime() : 0;
    }

    /**
     * Where the file was when its player failed, for the other player to go on there. (That player is not
     * asked: one that has died would only report the next error.)
     */
    private long failedAt() {
        if (!mIsInitialized || !mStarted || mLength <= 0) {
            return 0;
        }
        long at = mSeenAt + (mSeenWhen > 0 ? SystemClock.elapsedRealtime() - mSeenWhen : 0);
        return at < 1000 ? 0 : Math.min(at, mLength - 500);
    }

    public void stop() {
        mStarted = false;
        mAwaitingStart = false;
        // whatever an earlier open still has running must not start playback now
        mGeneration++;
        mMainHandler.removeCallbacks(mPrepareTimeout);
        mMediaPlayer.reset();
        mIsInitialized = false;
    }

    public void release() {
        mReleased = true;
        mMainHandler.removeCallbacksAndMessages(null);
        releasePlayers();
    }

    /** After the player of the system has died it takes a new one. */
    private void renewPlayers() {
        releasePlayers();
        mNativeMediaPlayer = new NativePlayer();
        mMediaPlayer = mNativeMediaPlayer;
    }

    private void releasePlayers() {
        stop();
        mMediaPlayer.release();
        
        if (mNativeMediaPlayer != null) {
        	mNativeMediaPlayer.release();
        	mNativeMediaPlayer = null;
        }
        
        if (mDownloadMediaPlayer != null) {
        	mDownloadMediaPlayer.release();
        	mDownloadMediaPlayer = null;
        }
        
        if (mFFmpegMediaPlayer != null) {
        	mFFmpegMediaPlayer.release();
        	mFFmpegMediaPlayer = null;
        }
        
        if (mTimeShiftPlayer != null) {
        	mTimeShiftPlayer.release();
        	mTimeShiftPlayer = null;
        }
    }
        
    public void pause() {
        mStarted = false;
        mSeenWhen = 0;
        mMediaPlayer.pause();
    }
    
    public void setHandler(Handler handler) {
        mHandler = handler;
    }
    
    private AbstractMediaPlayer.OnPreparedListener onPreparedListener = new AbstractMediaPlayer.OnPreparedListener() {
		public void onPrepared(AbstractMediaPlayer mp) {
			Log.i(TAG, "onPreparedListener called");
			mMainHandler.removeCallbacks(mPrepareTimeout);
			
	        mIsInitialized = true;
	        mStarted = false;
	        mAwaitingStart = true;
	        mLength = Math.max(0, mp.getDuration());
	        if (mGoOnAt > 0 && mGoOnAt < mLength) {
	        	Log.i(TAG, "The file goes on at " + mGoOnAt / 1000 + " s");
	        	seek(mGoOnAt);
	        } else {
	        	saw(0);
	        }
	        mGoOnAt = 0;
	        mHandler.sendEmptyMessage(MediaPlaybackService.PREPARED);
		}
    };
    
    private AbstractMediaPlayer.OnCompletionListener onCompletionListener = new AbstractMediaPlayer.OnCompletionListener() {
        public void onCompletion(AbstractMediaPlayer mp) {
        	Log.i(TAG, "onCompletionListener called");
        	mStarted = false;
        	
            if (mIsInitialized) {
                mHandler.sendEmptyMessage(MediaPlaybackService.TRACK_ENDED);
            }
        }
    };

    private AbstractMediaPlayer.OnErrorListener onErrorListener = new AbstractMediaPlayer.OnErrorListener() {
        public boolean onError(AbstractMediaPlayer mp, int what, int extra) {
        	Log.i(TAG, "onErrorListener called");
        	Log.d(TAG, "Error: " + what + "," + extra);
        	final boolean wasFFmpeg = mp instanceof FFmpegMediaPlayer;
        	debugToast("Player error " + what + "," + extra + " (" + (wasFFmpeg ? "FFmpeg" : "system") + " player)");

        	if (mIsInitialized && !mStarted && !mAwaitingStart) {
        		// Paused, or at its end: nobody is listening. The system takes the player away
        		// from an app that was stopped for a while (error 100, on a vivo phone long
        		// after a recording had been played). Whatever is opened starts to play, so it
        		// is not opened again before somebody presses play.
        		Log.i(TAG, "The idle player is gone (" + what + "," + extra + ")");
        		if (what == MediaPlayer.MEDIA_ERROR_SERVER_DIED) {
        			renewPlayers();
        		}
        		mIsInitialized = false;
        		mHandler.sendEmptyMessage(MediaPlaybackService.PLAYER_GONE);
        		return true;
        	}
        	
        	mMainHandler.removeCallbacks(mPrepareTimeout);
        	if (mp instanceof TimeShiftPlayer && !mNoShift && mStreamPath != null) {
        		// the other players know more kinds of streams
        		mIsInitialized = false;
        		openWithoutShift();
        		return true;
        	}

        	// Retry a failed network stream once with the other player
        	// (also a file: a recording in a format the system player does not know; and when the
        	// player of the system dies, what only that one can open)
        	final boolean died = what == MediaPlayer.MEDIA_ERROR_SERVER_DIED && !wasFFmpeg;
        	if (!mFallbackTried && mStreamPath != null &&
        			(mStreamPath.startsWith(HTTP.getProtocolName()) || mStreamPath.startsWith(HTTPS.getProtocolName())
        					|| mStreamPath.startsWith(RTSP.getProtocolName())
        					|| mStreamPath.startsWith(File.getProtocolName() + "://")
        					|| died && mStreamPath.startsWith("content://"))) {
        		final long at = failedAt();
        		if (died) {
        			renewPlayers();
        		}
        		mFallbackTried = true;
        		mGoOnAt = at;
        		final String path = mStreamPath;
        		debugToast("Retrying with " + (wasFFmpeg ? "system" : "FFmpeg") + " player");
        		runIfCurrent(mGeneration, new Runnable() {
        			public void run() {
        				setDataSource(null, path, -1, false, !wasFFmpeg, "fallback");
        			}
        		});
        		return true;
        	}
        	
            switch (what) {
            	case MediaPlayer.MEDIA_ERROR_SERVER_DIED:
            		renewPlayers();
            		
                    sendErrorMessage(MediaPlaybackService.SERVER_DIED);
            		return true;
            	default:
            		mIsInitialized = false;
            		sendErrorMessage(0);
            		break;
            }
            return false;
        }
    };

    private AbstractMediaPlayer.OnInfoListener onInfoListener = new AbstractMediaPlayer.OnInfoListener() {
		@Override
		public boolean onInfo(AbstractMediaPlayer mp, int what, int extra) {
			switch (what) {
				case AbstractMediaPlayer.MEDIA_INFO_METADATA_UPDATE:
                    mHandler.sendEmptyMessage(MediaPlaybackService.INFO);
					return true;
				case TimeShiftPlayer.INFO_NOT_A_BROADCAST:
					// the other players go to and fro in a file as well
					mMainHandler.removeCallbacks(mPrepareTimeout);
					openWithoutShift();
					return true;
				case TimeShiftPlayer.INFO_RESTING:
                    mHandler.sendEmptyMessage(MediaPlaybackService.RESTING);
					return true;
    			default:
    				break;    	
			}
    		return false;
		}
    };
    	
    public long duration() {
        return mMediaPlayer.getDuration();
    }

    public long position() {
        long at = mMediaPlayer.getCurrentPosition();
        if (at > 0) {
            saw(at);
        }
        return at;
    }

    public long seek(long msec) {
        mMediaPlayer.seekTo((int) msec);
        saw(msec);
        return msec;
    }

    public void setVolume(float vol) {
        mMediaPlayer.setVolume(vol, vol);
    }
    
    public void setAudioSessionId(int sessionId) {
    	mMediaPlayer.setAudioSessionId(sessionId);
    }
    
    public int getAudioSessionId() {
        return mMediaPlayer.getAudioSessionId();
    }

    private TimeShiftPlayer shifting() {
        return mIsInitialized && mMediaPlayer == mTimeShiftPlayer ? mTimeShiftPlayer : null;
    }

    /** Whether one can go back in the broadcast that is playing. */
    public boolean canShift() {
        TimeShiftPlayer p = shifting();
        return p != null && p.canShift();
    }

    /** How far the listener is behind the broadcast, in milliseconds; 0 when he hears it as it comes. */
    public long shiftBehind() {
        TimeShiftPlayer p = shifting();
        return p == null ? 0 : p.behind();
    }

    /** How far back he could go now, in milliseconds. */
    public long shiftLimit() {
        TimeShiftPlayer p = shifting();
        return p == null ? 0 : p.limit();
    }

    /** Goes on this far behind the broadcast; 0: back to live. */
    public void shiftTo(long ms) {
        TimeShiftPlayer p = shifting();
        if (p != null) {
            p.shiftTo(ms);
        }
    }

    /** The song the station names, where the listener is; "" when it does not. */
    public String shiftTitle() {
        TimeShiftPlayer p = shifting();
        return p == null ? "" : p.title();
    }

    /** Whether a broadcast is paused with a time shift: it goes on where it was. */
    public boolean isKeeping() {
        TimeShiftPlayer p = shifting();
        return p != null && p.isKeeping();
    }

    /** Whether that broadcast is still received. After half an hour all that is kept is there. */
    public boolean isReceiving() {
        TimeShiftPlayer p = shifting();
        return p != null && p.isReceiving();
    }

    /** The network came back. */
    public void hurry() {
        TimeShiftPlayer p = shifting();
        if (p != null) {
            p.hurry();
        }
    }

    public void setNextDataSource(String path) {
    	
    }
    
    /**
     * Detects the appropriate media player depending on the URI of 
     * a file.
     * @param uri path to a file.
     * @return a media player.
     */
	private AbstractMediaPlayer getMediaPlayer(String uri) {
		if (uri.startsWith(HTTP.getProtocolName())) {
			return mNativeMediaPlayer;
		} else if (uri.startsWith(HTTPS.getProtocolName())) {
			return mNativeMediaPlayer;
		} else if (uri.startsWith(File.getProtocolName())) {
			return mNativeMediaPlayer;
		} else if (uri.startsWith(RTSP.getProtocolName())) {
			return mNativeMediaPlayer;
		} else if (uri.startsWith(MMS.getProtocolName())) {
			return getFFmpegPlayer();
		} else if (uri.startsWith(MMSH.getProtocolName())) {
			return getFFmpegPlayer();
		} else if (uri.startsWith(MMST.getProtocolName())) {
			return getFFmpegPlayer();
		} else {
			return mNativeMediaPlayer;
		}
	}
    
	private DownloadPlayer getDownloadPlayer() {
		// allow for lazy initialization of Download player
		// in case it is never used		
		if (mDownloadMediaPlayer == null) {
			mDownloadMediaPlayer = new DownloadPlayer();
		}
		
		return mDownloadMediaPlayer;
	}
	
	private FFmpegMediaPlayer getFFmpegPlayer() {
		// allow for lazy initialization of FFmpeg player
		// in case it is never used		
		if (mFFmpegMediaPlayer == null) {
			mFFmpegMediaPlayer = new FFmpegMediaPlayer();
		}
		
		return mFFmpegMediaPlayer;
	}
	
	/** What the time shift player was given is opened again with the usual players. */
	private void openWithoutShift() {
		runIfCurrent(mGeneration, new Runnable() {
			public void run() {
				mNoShift = true;
				setDataSource(null, mStreamPath, -1, false, true, "fallback");
			}
		});
	}

	/** The player that keeps a broadcast, when that is wanted and can be done with this address; else null. */
	private TimeShiftPlayer getTimeShiftPlayer(String path) {
		if (!mTimeShift || mNoShift || mFallbackTried || mStation == null || !path.startsWith(HTTP.getProtocolName())) {
			return null;
		}
		try {
			if (mTimeShiftPlayer == null) {
				mTimeShiftPlayer = new TimeShiftPlayer();
			}
			mTimeShiftPlayer.setStation(URLUtils.encodeURL(mStation));
			return mTimeShiftPlayer;
		} catch (RuntimeException e) {
			Log.w(TAG, "plays without a time shift", e);
			return null;
		}
	}
	
	@Override
	public void onContentTypeObtained(String path, boolean useFFmpegPlayer, 
			String contentType) {
		// path may be the stream an API address pointed to: a retry with the
		// other player must use that, not the API address
		mStreamPath = path;
		path = addressFor(path, contentType);
		if (contentType.equals("audio/aacp") ||
				contentType.equals("audio/3gpp") ||
				contentType.equals("audio/3gpp2")) {
			useFFmpegPlayer = true;
		}

		// The bundled FFmpeg (with TLS) handles Shoutcast/Icecast streams that the
		// platform player often rejects; the platform player stays as fallback.
		useFFmpegPlayer = true;

		debugToast("Content-Type: " + contentType + " (" + (useFFmpegPlayer ? "FFmpeg" : "system") + " player)");
		setDataSource(null, path, -1, false, useFFmpegPlayer, contentType);
	}

	@Override
	public void onHTTPRequestError(String path, boolean useFFmpegPlayer) {
		mStreamPath = path;
		debugToast("Could not read the stream content type");
		setDataSource(null, path, -1, false, useFFmpegPlayer, "");
	}
	
	@Override
	public void onHTTPRequestNetworkError(String path) {
		// nothing was opened: a later stray player error must not "retry" the
		// raw address (an API page) with the other player
		mStreamPath = null;
		mFallbackTried = true;
		debugToast("Network unavailable while opening the stream");
		sendErrorMessage(0);
	}

	private void sendErrorMessage(int arg1) {
        mHandler.obtainMessage(MediaPlaybackService.ERROR, arg1, 0).sendToTarget();
	}
}
