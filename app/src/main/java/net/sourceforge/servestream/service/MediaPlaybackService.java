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

package net.sourceforge.servestream.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import android.app.PendingIntent;
import android.app.Service;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.SharedPreferences;
import android.content.SharedPreferences.Editor;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.AudioManager.OnAudioFocusChangeListener;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.SystemClock;
import android.os.PowerManager;
import android.os.PowerManager.WakeLock;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import androidx.media.app.NotificationCompat;
import androidx.core.app.TaskStackBuilder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.util.Log;
import android.widget.Toast;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Vector;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.bitmap.DatabaseImageResizer;
import net.sourceforge.servestream.bitmap.ImageCache;
import net.sourceforge.servestream.media.Metadata;
import net.sourceforge.servestream.media.MetadataRetrieverTask;
import net.sourceforge.servestream.media.MultiPlayer;
import net.sourceforge.servestream.media.MetadataRetrieverListener;
import net.sourceforge.servestream.media.ShoutCastRetrieverTask;
import net.sourceforge.servestream.provider.Media;
import net.sourceforge.servestream.receiver.ConnectivityReceiver;
import net.sourceforge.servestream.receiver.MediaButtonIntentReceiver;
import net.sourceforge.servestream.transport.AbsTransport;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.LogRedactor;
import net.sourceforge.servestream.utils.DetermineActionTask;
import net.sourceforge.servestream.utils.AutoLibrary;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.utils.Utils;

/**
 * Provides "background" audio playback capabilities, allowing the
 * user to switch between activities without stopping playback.
 */
public class MediaPlaybackService extends androidx.media.MediaBrowserServiceCompat implements 
		OnSharedPreferenceChangeListener,
		MetadataRetrieverListener,
		DetermineActionTask.MusicRetrieverPreparedListener {

    /** used to specify whether enqueue() should start playing
     * the new list of files right away, next or once all the currently
     * queued files have been played
     */
    public static final int NOW = 1;
    public static final int NEXT = 2;
    public static final int LAST = 3;
    public static final int PLAYBACKSERVICE_STATUS = 2;
    private static final String NOTIFICATION_CHANNEL_ID = "playback";
    
    public static final int SHUFFLE_NONE = 0;
    public static final int SHUFFLE_ON = 1;
    
    public static final int REPEAT_NONE = 0;
    public static final int REPEAT_CURRENT = 1;
    public static final int REPEAT_ALL = 2;

    public static final String PLAYSTATE_CHANGED = "net.sourceforge.servestream.playstatechanged";
    public static final String META_CHANGED = "net.sourceforge.servestream.metachanged";
    public static final String META_RETRIEVED = "net.sourceforge.servestream.meta_retrieved";
    public static final String ART_CHANGED = "net.sourceforge.servestream.artchanged";
    public static final String QUEUE_CHANGED = "net.sourceforge.servestream.queuechanged";
    /** A recording started, began to fill its file or ended ("finished", "saved", "result", "name"). */
    public static final String RECORDING_CHANGED = "net.sourceforge.servestream.recordingchanged";
    private static final String AVRCP_PLAYSTATE_CHANGED = "com.android.music.playstatechanged";
    private static final String AVRCP_META_CHANGED = "com.android.music.metachanged";
    
    public static final String PLAYBACK_STARTED = "net.sourceforge.servestream.playbackstarted";
    public static final String PLAYBACK_COMPLETE = "net.sourceforge.servestream.playbackcomplete";
    public static final String START_DIALOG = "net.sourceforge.servestream.startdialog";
    public static final String STOP_DIALOG = "net.sourceforge.servestream.stopdialog";
    public static final String PLAYER_CLOSED = "net.sourceforge.servestream.playerclosed";
    
    public static final String SERVICECMD = "net.sourceforge.servestream.musicservicecommand";
    public static final String CMDNAME = "command";
    public static final String CMDTOGGLEPAUSE = "togglepause";
    public static final String CMDSTOP = "stop";
    public static final String CMDSTOPRECORDING = "stoprecording";
    public static final String CMDPAUSE = "pause";
    public static final String CMDPLAY = "play";
    public static final String CMDPREVIOUS = "previous";
    public static final String CMDNEXT = "next";
    public static final String CMDNOTIF = "buttonId";
    /** The card of the player (its notification) was swiped away. */
    private static final String CARD_GONE_ACTION = "net.sourceforge.servestream.CARD_GONE";

    public static final String TOGGLEPAUSE_ACTION = "net.sourceforge.servestream.musicservicecommand.togglepause";
    public static final String PAUSE_ACTION = "net.sourceforge.servestream.musicservicecommand.pause";
    public static final String PREVIOUS_ACTION = "net.sourceforge.servestream.musicservicecommand.previous";
    public static final String NEXT_ACTION = "net.sourceforge.servestream.musicservicecommand.next";

    public static final String BLUETOOTH_DEVICE_PAIRED = "net.sourceforge.servestream.musicservicecommand.bluetooth_device_paired";
    
    private static final String NOTIFICATION_IMAGE_CACHE_DIR = "notification_album_art";
    private static final String LOCK_SCREEN_IMAGE_CACHE_DIR = "lock_screen_album_art";
    
    public static final int SLEEP_TIMER_OFF = 0;
    
    public static final int TRACK_ENDED = 1;
    private static final int WAKELOCK_REFRESH = 2;
    public static final int SERVER_DIED = 3;
    private static final int FOCUSCHANGE = 4;
    private static final int FADEDOWN = 5;
    private static final int FADEUP = 6;
    private static final int TRACK_WENT_TO_NEXT = 7;
    public static final int PREPARED = 8;
    public static final int ERROR = 9;
    public static final int INFO = 10;
    private static final int RECONNECT_LIVE_STREAM = 11;
    public static final int PLAYER_GONE = 12;
    public static final int RESTING = 13;
    private static final int KEPT_LONG = 14;
    private static final int CARD_GONE = 15;
    /** A broadcast that is paused is kept this much longer after all that may be kept is there. */
    private static final long KEEP_RESTING_MS = 30 * 60 * 1000L;
    private static final int MAX_HISTORY_SIZE = 100;
    
    private MultiPlayer mPlayer;
    private String mFileToPlay;
    private int mShuffleMode = SHUFFLE_NONE;
    private int mRepeatMode = REPEAT_NONE;
    private int mMediaMountedCount = 0;
    private long [] mPlayList = null;
    private int mPlayListLen = 0;
    private Vector<Integer> mHistory = new Vector<Integer>(MAX_HISTORY_SIZE);
    private Cursor mCursor;
    private int mPlayPos = -1;
    private int mNextPlayPos = -1;
    private static final String LOGTAG = "MediaPlaybackService";
    private final Shuffler mRand = new Shuffler();
    private int mOpenFailedCounter = 0;
    String[] mCursorCols = new String[] {
            Media.MediaColumns._ID,             // index must match IDCOLIDX below
            Media.MediaColumns.URI,
            Media.MediaColumns.TITLE,
            Media.MediaColumns.ALBUM,
            Media.MediaColumns.ARTIST,
            Media.MediaColumns.DURATION
    };
    private final static int IDCOLIDX = 0;
    private BroadcastReceiver mUnmountReceiver = null;
    private WakeLock mWakeLock;
    private int mServiceStartId = -1;
    private boolean mServiceInUse = false;
    private boolean mIsSupposedToBePlaying = false;
    private boolean mQuietMode = false;
    private AudioManager mAudioManager;
    private boolean mQueueIsSaveable = true;
    // used to track what type of audio focus loss caused the playback to pause
    private boolean mPausedByTransientLossOfFocus = false;
    private boolean mPausedByConnectivityReceiver = false;

    private SharedPreferences mPreferences;
    // We use this to distinguish between different cards when saving/restoring playlists.
    // This will have to change if we want to support multiple simultaneous cards.
    private int mCardId;    

    private AppWidgetOneProvider mAppWidgetProvider = AppWidgetOneProvider.getInstance();
    
    // interval after which we stop the service when idle
    private static final int IDLE_DELAY = 60000;

    // our RemoteControlClient object, which will use remote control APIs available in
    // SDK level >= 14, if they're available.
    private MediaSessionCompat mediaSession;
    
    // The component name of MusicIntentReceiver, for use with media button and remote control APIs
    private ComponentName mMediaButtonReceiverComponent;

    private ConnectivityReceiver mConnectivityManager;
    private boolean mRetrieveShoutCastMetadata = false;
    private ShoutCastRetrieverTask mShoutCastRetrieverTask;
    private MetadataRetrieverTask mMetadataRetrieverTask;
    
    private DatabaseImageResizer mNotificationImageFetcher;
    private DatabaseImageResizer mLockScreenImageFetcher;
    
    @SuppressLint("HandlerLeak")
    private Handler mMediaplayerHandler = new Handler() {
        float mCurrentVolume = 1.0f;
        @Override
        public void handleMessage(Message msg) {
            MusicUtils.debugLog("mMediaplayerHandler.handleMessage " + msg.what);
            switch (msg.what) {
                case FADEDOWN:
                    mCurrentVolume -= .05f;
                    if (mCurrentVolume > .2f) {
                        mMediaplayerHandler.sendEmptyMessageDelayed(FADEDOWN, 10);
                    } else {
                        mCurrentVolume = .2f;
                    }
                    mPlayer.setVolume(mCurrentVolume);
                    break;
                case FADEUP:
                    mCurrentVolume += .01f;
                    if (mCurrentVolume < 1.0f) {
                        mMediaplayerHandler.sendEmptyMessageDelayed(FADEUP, 10);
                    } else {
                        mCurrentVolume = 1.0f;
                    }
                    mPlayer.setVolume(mCurrentVolume);
                    break;
                case SERVER_DIED:
                    if (mIsSupposedToBePlaying) {
                        gotoNext(true);
                    } else {
                        // the server died when we were idle, so just
                        // reopen the same song (it will start again
                        // from the beginning though when the user
                        // restarts)
                        openCurrentAndNext();
                    }
                    break;
                case TRACK_WENT_TO_NEXT:
                    mPlayPos = mNextPlayPos;
                    if (mCursor != null) {
                        mCursor.close();
                        mCursor = null;
                    }
                    mCursor = getCursorForId(mPlayList[mPlayPos]);
                    notifyChange(META_CHANGED);
                    updateNotification(false);
                    setNextTrack();
                    break;
                case TRACK_ENDED:
                    if (scheduleLiveReconnect()) {
                        break;
                    }
                    mPausedAt = 0;
                    if (mRepeatMode == REPEAT_CURRENT) {
                        seek(0);
                        play();
                    } else {
                        gotoNext(false);
                    }
                    break;
                case PREPARED:
                    mMediaplayerHandler.removeMessages(RECONNECT_LIVE_STREAM);
                    mReconnectAttempts = 0;
                    Intent i = new Intent("android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION");
                    i.putExtra("android.media.extra.AUDIO_SESSION", getAudioSessionId());
                    i.putExtra("android.media.extra.PACKAGE_NAME", getPackageName());
                    sendBroadcast(i);
                	removeStickyBroadcast(new Intent(START_DIALOG));
                    sendBroadcast(new Intent(STOP_DIALOG));
                    try {
                        mPreparedDuration = mPlayer.duration();
                    } catch (RuntimeException e) {
                        mPreparedDuration = -1;
                    }
                    if (mPlayerGone) {
                        mPlayerGone = false;
                        if (mPausedAt > 0 && mPausedAt < mPreparedDuration && mPausedId == getAudioId()) {
                            seek(mPausedAt);
                        }
                    }
                    play();
                    notifyChange(META_CHANGED);
                    notifyChange(PLAYBACK_STARTED);
                    
            		if (mRetrieveShoutCastMetadata && !mPlayer.canShift()) {
            			if (mShoutCastRetrieverTask != null) {
            				mShoutCastRetrieverTask.stop();
            				mShoutCastRetrieverTask = null;
            			}
            			
            			mShoutCastRetrieverTask = new ShoutCastRetrieverTask(MediaPlaybackService.this, mPlayList[mPlayPos]);
            			mShoutCastRetrieverTask.start();
            		}
            		break;
                case ERROR:
                    if (msg.arg1 == SERVER_DIED) {
                        if (mIsSupposedToBePlaying) {
                            gotoNext(true);
                        } else {
                            // Reopen the current item when the server dies while idle.
                            openCurrentAndNext();
                        }
                    } else if (!scheduleLiveReconnect()) {
                        handleError();
                    }
                    break;
                case PLAYER_GONE:
                    // paused or at its end, and the system took the player away: play() opens
                    // it again, and one that was paused goes on where it was
                    mPlayerGone = true;
                    if (mShowsKeeping) {
                        updateWakeLock();
                        showKeeping();
                        gotoIdleState();
                    }
                    break;
                case RESTING:
                    // paused for so long that all that may be kept is there: nothing more is
                    // received, and the phone may sleep. It still goes on where it was for a while.
                    if (isKeeping()) {
                        updateWakeLock();
                        showKeeping();
                        mMediaplayerHandler.sendEmptyMessageDelayed(KEPT_LONG, KEEP_RESTING_MS);
                    }
                    break;
                case KEPT_LONG:
                    letGo();
                    break;
                case CARD_GONE:
                    // From Android 13 on one can swipe away the card of something that runs. What plays or is
                    // recorded could then only be stopped in the app: its card comes back. A broadcast that is
                    // paused and still received is let go: nobody wants it any more, and nothing would tell.
                    if (isPlaying() || isRecording()) {
                        Log.i(LOGTAG, "The card was swiped away, and comes back");
                        updateNotification(!isPlaying());
                    } else {
                        letGo();
                    }
                    break;
                case RECONNECT_LIVE_STREAM:
                    if (mIsSupposedToBePlaying) {
                        openCurrentAndNext();
                    }
                    break;
                case INFO:
                    if (mPlayer.canShift()) {
                        // the song where the listener is, not the one on the air now
                        showSong(mPlayer.shiftTitle());
                    }
                   	notifyChange(META_CHANGED);
                	break;
                case WAKELOCK_REFRESH:
                    updateWakeLock();
                    break;

                case FOCUSCHANGE:
                    // This code is here so we can better synchronize it with the code that
                    // handles fade-in
                    switch (msg.arg1) {
                        case AudioManager.AUDIOFOCUS_LOSS:
                            Log.v(LOGTAG, "AudioFocus: received AUDIOFOCUS_LOSS");
                            if (!pauseOnFocusLoss()) {
                                break;
                            }
                            if(isPlaying()) {
                                mPausedByTransientLossOfFocus = false;
                            }
                            pause(true);
                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                            mMediaplayerHandler.removeMessages(FADEUP);
                            mMediaplayerHandler.sendEmptyMessage(FADEDOWN);
                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                            Log.v(LOGTAG, "AudioFocus: received AUDIOFOCUS_LOSS_TRANSIENT");
                            if (!pauseOnFocusLoss()) {
                                break;
                            }
                            if(isPlaying()) {
                                mPausedByTransientLossOfFocus = true;
                            }
                            // stay a foreground service so playback can resume from the background
                            mKeepForegroundOnPause = true;
                            pause(true);
                            mKeepForegroundOnPause = false;
                            break;
                        case AudioManager.AUDIOFOCUS_GAIN:
                            Log.v(LOGTAG, "AudioFocus: received AUDIOFOCUS_GAIN");
                            if(!isPlaying() && mPausedByTransientLossOfFocus) {
                                mPausedByTransientLossOfFocus = false;
                                mCurrentVolume = 0f;
                                mPlayer.setVolume(mCurrentVolume);
                                play(); // also queues a fade-in
                            } else {
                                mMediaplayerHandler.removeMessages(FADEDOWN);
                                mMediaplayerHandler.sendEmptyMessage(FADEUP);
                            }
                            break;
                        default:
                            Log.e(LOGTAG, "Unknown audio focus change code");
                    }
                    break;

                default:
                    break;
            }
        }
    };
    
    @SuppressLint("HandlerLeak")
    private Handler mInitialMediaplayerHandler = new Handler() {
        @Override
        public void handleMessage(Message msg) {
            MusicUtils.debugLog("mInitialMediaplayerHandler.handleMessage " + msg.what);
            switch (msg.what) {
                case PREPARED:
                    long seekpos = mPreferences.getLong("seekpos", 0);
                    seek(seekpos >= 0 && seekpos < duration() ? seekpos : 0);
                    Log.d(LOGTAG, "restored queue, currently at position "
                            + position() + "/" + duration()
                            + " (requested " + seekpos + ")");
                	
                	Intent i = new Intent("android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION");
                    i.putExtra("android.media.extra.AUDIO_SESSION", getAudioSessionId());
                    i.putExtra("android.media.extra.PACKAGE_NAME", getPackageName());
                    sendBroadcast(i);
                	removeStickyBroadcast(new Intent(START_DIALOG));
                    sendBroadcast(new Intent(STOP_DIALOG));
                    notifyChange(PLAYSTATE_CHANGED);
            		break;
                case ERROR:
            		break;

                default:
                    break;
            }
        }
    };
    
	/* (non-Javadoc)
	 * @see android.content.SharedPreferences.OnSharedPreferenceChangeListener#onSharedPreferenceChanged(android.content.SharedPreferences, java.lang.String)
	 */
	public void onSharedPreferenceChanged(SharedPreferences sharedPreferences,
			String key) {
  	    if (key.equals(PreferenceConstants.WIFI_LOCK)) {
			mConnectivityManager.setWantWifiLock(sharedPreferences.getBoolean(PreferenceConstants.WIFI_LOCK, true));
  	    } else if (key.equals(PreferenceConstants.RETRIEVE_SHOUTCAST_METADATA)) {
  	    	mRetrieveShoutCastMetadata = sharedPreferences.getBoolean(PreferenceConstants.RETRIEVE_SHOUTCAST_METADATA, false);
  	    	
  	    	if (mShoutCastRetrieverTask != null) {
  	    		mShoutCastRetrieverTask.stop();
  	    		mShoutCastRetrieverTask = null;
  	    	}
  	    	if (mPlayer.canShift()) {
  	    		showSong(mPlayer.shiftTitle());
  	    	} else if (mRetrieveShoutCastMetadata &&
  	    			mPlayList != null && mPlayList.length > 0) {
  	    		mShoutCastRetrieverTask = new ShoutCastRetrieverTask(this, mPlayList[mPlayPos]);
  	    		mShoutCastRetrieverTask.start();
  	    	}
  	    } else if (key.equals(PreferenceConstants.TIME_SHIFT)) {
  	    	if (isLiveNetworkStream()) {
  	    		openCurrentAndNext(); // it counts for what is playing now as well
  	    	} else {
  	    		letGo();
  	    	}
  	    } else if (key.equals(PreferenceConstants.RETRIEVE_METADATA)) {
  	    	if (mMetadataRetrieverTask != null &&
  	    			mMetadataRetrieverTask.getStatus() != AsyncTask.Status.FINISHED) {
  	    		mMetadataRetrieverTask.cancel();
  	    		mMetadataRetrieverTask = null;
  	    	}
  	    	if (sharedPreferences.getBoolean(PreferenceConstants.RETRIEVE_METADATA, false) &&
  	    			mPlayList != null && mPlayList.length > 0) {
  	    		mMetadataRetrieverTask = new MetadataRetrieverTask(this, mPlayList);
  	    		mMetadataRetrieverTask.execute();
  	    	}
  	    }
  	}
    
    private BroadcastReceiver mIntentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            String cmd = intent.getStringExtra("command");
            if (CARD_GONE_ACTION.equals(action)) {
                // (once it has left the screen)
                mMediaplayerHandler.removeMessages(CARD_GONE);
                mMediaplayerHandler.sendEmptyMessageDelayed(CARD_GONE, 400);
            } else if (CMDNEXT.equals(cmd) || NEXT_ACTION.equals(action)) {
                gotoNext(true);
            } else if (CMDPREVIOUS.equals(cmd) || PREVIOUS_ACTION.equals(action)) {
                prev();
            } else if (CMDTOGGLEPAUSE.equals(cmd) || TOGGLEPAUSE_ACTION.equals(action)) {
            	if (intent.getBooleanExtra("from_connectivity_receiver", false)) {
            		mPlayer.hurry();
            		// the network is back: resume only what a network drop paused, and
            		// never pause a stream that was started again in the meantime
            		if (mPausedByConnectivityReceiver && !isPlaying()) {
            			play();
            		}
            		mPausedByConnectivityReceiver = false;
            		return;
            	}
            	
                if (isPlaying()) {
                    pause(true);
                    mPausedByTransientLossOfFocus = false;
                } else {
                    play();
                }
            } else if (CMDPAUSE.equals(cmd) || PAUSE_ACTION.equals(action)) {
            	if (intent.getBooleanExtra("from_connectivity_receiver", false) && isLiveNetworkStream()) {
            		// a live stream rides out the outage itself: it waits for the network
            		// and reopens (asking a station API again), see scheduleLiveReconnect()
            		return;
            	}
            	boolean wasPlaying = mIsSupposedToBePlaying;
            	
                mKeepForegroundOnPause = intent.getBooleanExtra("from_connectivity_receiver", false);
                pause(true);
                mKeepForegroundOnPause = false;
                mPausedByTransientLossOfFocus = false;
                
                if (wasPlaying != mIsSupposedToBePlaying) {
                	mPausedByConnectivityReceiver = intent.getBooleanExtra("from_connectivity_receiver", false);
                }
            } else if (CMDPLAY.equals(cmd)) {
                play();
            } else if (CMDSTOP.equals(cmd)) {
                stopRecording();
                pause(true);
                letGo();
                mPausedByTransientLossOfFocus = false;
                seek(0);
            } else if (AppWidgetOneProvider.CMDAPPWIDGETUPDATE.equals(cmd)) {
                // Someone asked us to refresh a set of specific widgets, probably
                // because they were just added.
                int[] appWidgetIds = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS);
                //TODO Fix this!
                mAppWidgetProvider.performUpdate(MediaPlaybackService.this, appWidgetIds, "");
            }
        }
    };

    private final MediaSessionCompat.Callback mMediaSessionCallback = new MediaSessionCompat.Callback() {

        @Override
        public boolean onMediaButtonEvent(Intent intent) {
            if (mPlayer == null) return false;
            if (intent != null) {
                String action = intent.getAction();
                String cmd = intent.getStringExtra("command");
                //MusicUtils.debugLog("onStartCommand " + action + " / " + cmd);

                if (CMDNEXT.equals(cmd) || NEXT_ACTION.equals(action)) {
                    gotoNext(true);
                } else if (CMDPREVIOUS.equals(cmd) || PREVIOUS_ACTION.equals(action)) {
                    prev();
                } else if (CMDTOGGLEPAUSE.equals(cmd) || TOGGLEPAUSE_ACTION.equals(action)) {
                    if (intent.getBooleanExtra("from_connectivity_receiver", false)) {
                        // resume only what a network drop paused (see the receiver above)
                        if (mPausedByConnectivityReceiver && !isPlaying()) {
                            play();
                        }
                        mPausedByConnectivityReceiver = false;
                        return super.onMediaButtonEvent(intent);
                    }

                    if (isPlaying()) {
                        pause(true);
                        mPausedByTransientLossOfFocus = false;
                    } else {
                        play();
                    }
                } else if (CMDPAUSE.equals(cmd) || PAUSE_ACTION.equals(action)) {
                    if (intent.getBooleanExtra("from_connectivity_receiver", false) && isLiveNetworkStream()) {
                        // a live stream rides out the outage itself (scheduleLiveReconnect)
                        return super.onMediaButtonEvent(intent);
                    }
                    boolean wasPlaying = mIsSupposedToBePlaying;

                    // a network drop pauses only briefly: keep the foreground service for the resume
                    mKeepForegroundOnPause = intent.getBooleanExtra("from_connectivity_receiver", false);
                    pause(true);
                    mKeepForegroundOnPause = false;
                    mPausedByTransientLossOfFocus = false;

                    if (wasPlaying != mIsSupposedToBePlaying) {
                        mPausedByConnectivityReceiver = intent.getBooleanExtra("from_connectivity_receiver", false);
                    }
                } else if (CMDPLAY.equals(cmd)) {
                    play();
                } else if (CMDSTOP.equals(cmd)) {
                    stopRecording();
                    pause(true);
                    letGo();
                    mPausedByTransientLossOfFocus = false;
                    seek(0);
                } else if (AppWidgetOneProvider.CMDAPPWIDGETUPDATE.equals(cmd)) {
                    // Someone asked us to refresh a set of specific widgets, probably
                    // because they were just added.
                    int[] appWidgetIds = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS);
                    //TODO Fix this!
                    mAppWidgetProvider.performUpdate(MediaPlaybackService.this, appWidgetIds, "");
                }
            }

            return super.onMediaButtonEvent(intent);
        }

        // System media controls (quick panel, lock screen, Bluetooth) use these.
        @Override
        public void onPlay() {
            if (mPlayer == null) return;
            play();
        }

        @Override
        public void onCustomAction(String action, Bundle extras) {
            if (ACTION_STOP_RECORDING.equals(action)) {
                stopRecording();
            } else if (ACTION_STOP_KEEPING.equals(action)) {
                mPausedByTransientLossOfFocus = false;
                letGo();
            }
        }

        @Override
        public void onPause() {
            if (mPlayer == null) return;
            pause(true);
            mPausedByTransientLossOfFocus = false;
        }

        // Android Auto has no room for separate station buttons: there (and only
        // there) the skip buttons move through the saved stations. Everywhere
        // else they skip tracks, and stations are switched with their own buttons.
        @Override
        public void onSkipToNext() {
            if (mPlayer == null) return;
            if (skipCameFromCar()) {
                userNext();
            } else {
                gotoNext(true);
            }
        }

        @Override
        public void onSkipToPrevious() {
            if (mPlayer == null) return;
            if (skipCameFromCar()) {
                userPrev();
            } else {
                prev();
            }
        }

        @Override
        public void onStop() {
            if (mPlayer == null) return;
            pause(true);
            letGo();
            mPausedByTransientLossOfFocus = false;
        }

        // Android Auto: a station picked from the list
        @Override
        public void onPlayFromMediaId(String mediaId, Bundle extras) {
            if (mPlayer == null) return;
            playStation(AutoLibrary.findByMediaId(MediaPlaybackService.this, mediaId));
        }

        // Voice: "play <station> on ServeStream"
        @Override
        public void onPlayFromSearch(String query, Bundle extras) {
            if (mPlayer == null) return;
            playStation(AutoLibrary.search(MediaPlaybackService.this, query));
        }
    };

    private static final long BLUETOOTH_AUTOSTART_DELAY = 8000;
    private static final String ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead";
    private long mCarBrowserSeenAt;

    /** True while the phone is projecting to a car (car mode) or Android Auto just connected to us. */
    private boolean isInCar() {
        android.app.UiModeManager ui = (android.app.UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        if (ui != null && ui.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_CAR) {
            return true;
        }
        return mCarBrowserSeenAt != 0 && SystemClock.elapsedRealtime() - mCarBrowserSeenAt < 60000;
    }

    /** Set by the device tests, which cannot be Android Auto. */
    public static volatile boolean sCarForTest;

    /** True when the skip button that is being handled was pressed in Android Auto. */
    private boolean skipCameFromCar() {
        if (sCarForTest) {
            return true;
        }
        try {
            androidx.media.MediaSessionManager.RemoteUserInfo who = mediaSession.getCurrentControllerInfo();
            String name = who != null ? who.getPackageName() : null;
            if (ANDROID_AUTO_PACKAGE.equals(name)) {
                return true;
            }
            if (name == null || androidx.media.MediaSessionManager.RemoteUserInfo.LEGACY_CONTROLLER.equals(name)) {
                // Android 5 - 6 do not say who pressed the button
                return isInCar();
            }
        } catch (RuntimeException e) {
            Log.w(LOGTAG, "could not tell where a skip came from", e);
        }
        return false;
    }

    private static boolean isBrowserIntent(Intent intent) {
        return intent != null && SERVICE_INTERFACE.equals(intent.getAction());
    }

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        if (ANDROID_AUTO_PACKAGE.equals(clientPackageName)) {
            mCarBrowserSeenAt = SystemClock.elapsedRealtime();
        }
        return new BrowserRoot(AutoLibrary.ROOT_ID, AutoLibrary.rootExtras());
    }

    @Override
    public void onLoadChildren(final String parentId,
            final Result<List<android.support.v4.media.MediaBrowserCompat.MediaItem>> result) {
        if (!AutoLibrary.ROOT_ID.equals(parentId)) {
            result.sendResult(new ArrayList<android.support.v4.media.MediaBrowserCompat.MediaItem>());
            return;
        }
        result.detach();
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                List<android.support.v4.media.MediaBrowserCompat.MediaItem> items;
                try {
                    items = AutoLibrary.stations(app);
                } catch (Exception e) {
                    Log.w(LOGTAG, "could not load stations for media browser", e);
                    items = new ArrayList<android.support.v4.media.MediaBrowserCompat.MediaItem>();
                }
                result.sendResult(items);
            }
        }, "AutoLibrary").start();
    }

    private DetermineActionTask mStationTask;

    /** Android Auto's next button: next track, or the next saved station while a single station plays. */
    public void userNext() {
        if (!switchStation(1)) {
            gotoNext(true);
        }
    }

    /** Android Auto's previous button: previous track, or the previous saved station while a single station plays. */
    public void userPrev() {
        if (!switchStation(-1)) {
            prev();
        }
    }

    /**
     * With one saved station in the queue (normal radio listening), skipping moves
     * through the saved station list in its on-screen order, wrapping around.
     * Returns false when the queue holds a real playlist or nothing saved is playing.
     */
    public boolean switchStation(int direction) {
        List<UriBean> stations = new ArrayList<UriBean>();
        int index = stationIndex(stations);
        if (index < 0) {
            return false;
        }
        int size = stations.size();
        playStation(stations.get(((index + direction) % size + size) % size));
        return true;
    }

    /** True when the station buttons have somewhere to go: one saved station plays and there are others. */
    public boolean canSwitchStation() {
        return stationIndex(new ArrayList<UriBean>()) >= 0;
    }

    /** Fills in the saved stations and returns the place of the one that plays, or -1. */
    private int stationIndex(List<UriBean> out) {
        if (mPlayListLen > 1) {
            return -1;
        }
        UriBean current = net.sourceforge.servestream.utils.StationImages.findStation(this, getMediaUri());
        if (current == null) {
            return -1;
        }
        StreamDatabase db = new StreamDatabase(this);
        try {
            out.addAll(db.getUris());
        } finally {
            db.close();
        }
        if (out.size() < 2) {
            return -1;
        }
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).getId() == current.getId()) {
                return i;
            }
        }
        return -1;
    }

    /** Plays the station with this place in the list; 1 is the first. False when there is none. */
    public boolean playStation(int number) {
        List<UriBean> stations;
        StreamDatabase db = new StreamDatabase(this);
        try {
            stations = db.getUris();
        } finally {
            db.close();
        }
        if (number < 1 || number > stations.size()) {
            return false;
        }
        UriBean station = stations.get(number - 1);
        UriBean current = mPlayListLen > 1 ? null : net.sourceforge.servestream.utils.StationImages.findStation(this, getMediaUri());
        if (current != null && current.getId() == station.getId()) {
            play(); // (it is this one: nothing to open)
        } else {
            playStation(station);
        }
        return true;
    }

    /** Opens a saved station the same way tapping it in the app's list does. */
    private void playStation(final UriBean station) {
        if (station == null) {
            setErrorStatus(getString(R.string.url_not_opened_message));
            return;
        }
        if (mStationTask != null) {
            mStationTask.cancel(true);
        }
        // keep running after the car / assistant disconnects
        net.sourceforge.servestream.utils.ServiceStarter.startServiceSafely(this,
                new Intent(this, MediaPlaybackService.class));

        PlaybackStateCompat.Builder connecting = new PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_CONNECTING, 0, 1.0f)
                .setActions(sessionActions());
        mediaSession.setPlaybackState(connecting.build());

        mStationTask = new DetermineActionTask(this, station,
                new DetermineActionTask.MusicRetrieverPreparedListener() {
                    public void onMusicRetrieverPrepared(String action, UriBean uri, long[] list) {
                        mStationTask = null;
                        if (DetermineActionTask.URL_ACTION_PLAY.equals(action) && list != null && list.length > 0) {
                            if (mPreferences.getBoolean(PreferenceConstants.AUTOSAVE, true)) {
                                StreamDatabase db = new StreamDatabase(MediaPlaybackService.this);
                                db.touchUri(uri);
                                db.close();
                            }
                            open(list, 0);
                        } else {
                            setErrorStatus(getString(net.sourceforge.servestream.utils.Utils
                                    .notOpenedMessage(MediaPlaybackService.this, station)));
                        }
                    }
                });
        mStationTask.execute();
    }

    // ---- recording ------------------------------------------------------------

    private static final int RECORDING_RESULT_STATUS = 4;

    private net.sourceforge.servestream.recorder.Recorder mRecorder;
    private boolean mRecordingFailed; // the notification says so
    private boolean mDestroyed;

    /** The address the player has open, when it is a broadcast or a file on the network. */
    private String recordingSource() {
        String path;
        synchronized (this) {
            path = mFileToPlay != null ? mFileToPlay : getMediaUri();
        }
        if (path == null) {
            return null;
        }
        String lower = path.toLowerCase(java.util.Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mms://")
                || lower.startsWith("mmsh://") || lower.startsWith("mmst://") || lower.startsWith("rtsp://")
                || lower.startsWith("rtmp://") || lower.startsWith("rtmps://")
                || lower.startsWith("rtmpt://") || lower.startsWith("rtmpts://")) {
            return path;
        }
        return null;
    }

    public boolean canRecord() {
        return recordingSource() != null;
    }

    public boolean isRecording() {
        net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
        return recorder != null && recorder.isActive();
    }

    /**
     * SystemClock.elapsedRealtime() from which a clock counts to show what the file holds; 0 while
     * it connects or when nothing is recorded.
     */
    public long getRecordingStart() {
        net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
        return recorder == null ? 0 : recorder.clockStart();
    }

    /** "Missing: 24:36. ...", when a part of the broadcast is not in the file, else null. */
    private String lostInRecording(net.sourceforge.servestream.recorder.Recorder recorder) {
        return recorder.lostMs() <= 0 ? null : getString(
                recorder.lostAsleep() ? R.string.recording_lost : R.string.recording_lost_connection,
                net.sourceforge.servestream.utils.MusicUtils.makeTimeString(this, recorder.lostMs() / 1000));
    }

    /**
     * Records the broadcast that is playing, over a connection of its own:
     * the system player does not hand out what it receives. The recording
     * goes on while the player is paused and ends when it is stopped, when
     * another station or track is opened, or when playback is closed.
     */
    public void startRecording() {
        if (mDestroyed || isRecording()) {
            return;
        }
        String source = recordingSource();
        if (source == null) {
            return;
        }
        source = net.sourceforge.servestream.utils.StationPassword.into(this, source);
        String opened = mPlayer != null ? mPlayer.getOpenedAddress() : null;
        if (source.toLowerCase(java.util.Locale.US).startsWith("mms://")) {
            source = "mmsh://" + source.substring("mms://".length());
        }

        String name = null;
        try {
            UriBean station = net.sourceforge.servestream.utils.StationImages.findStation(this, getMediaUri());
            if (station != null) {
                name = station.getNickname();
            }
        } catch (RuntimeException e) {
            Log.w(LOGTAG, "could not look up the station name", e);
        }
        if (name == null || name.trim().length() == 0) {
            name = getTrackName();
        }
        if (name == null || name.trim().length() == 0 || name.equals(Media.UNKNOWN_STRING)) {
            name = Uri.parse(source).getHost();
        }

        // keep running without the app on screen
        net.sourceforge.servestream.utils.ServiceStarter.startServiceSafely(this,
                new Intent(this, MediaPlaybackService.class));
        mDelayedStopHandler.removeCallbacksAndMessages(null);

        if (mRecordingFailed) {
            // about an earlier try, perhaps of another station
            mRecordingFailed = false;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(RECORDING_RESULT_STATUS);
            }
        }

        mRecorder = new net.sourceforge.servestream.recorder.Recorder(this, source, opened, duration() <= 0,
                "ServeStream/" + net.sourceforge.servestream.BuildConfig.VERSION_NAME,
                name, getAudioId(), mRecorderListener);
        mRecorder.start();
        watchCar();
        updateNotification(false); // in the foreground, also while paused, and as a recorder
        showRecordingOnPlayerCard();
        notifyRecordingChanged(null);
    }

    public void stopRecording() {
        net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
        if (recorder != null) {
            recorder.stop();
        }
    }

    private final net.sourceforge.servestream.recorder.Recorder.Listener mRecorderListener =
            new net.sourceforge.servestream.recorder.Recorder.Listener() {
        @Override
        public void onRecorderChanged(net.sourceforge.servestream.recorder.Recorder recorder) {
            if (recorder != mRecorder) {
                return;
            }
            if (recorder.isActive()) {
                if (!mDestroyed) {
                    showRecordingOnPlayerCard();
                    notifyRecordingChanged(null);
                }
                return;
            }
            mRecorder = null;
            if (!isKeeping()) {
                unwatchCar();
            }
            showRecordingOnPlayerCard();
            showRecordingResult(recorder);
            notifyRecordingChanged(recorder);
            if (mDestroyed) {
                return;
            }
            if (isPlaying()) {
                updateNotification(false); // in the foreground as a player only, from now on
                return;
            }
            if (isKeeping()) {
                return; // a broadcast that is paused, and its card
            }
            // nothing holds the service in the foreground any more, unless a station is being opened
            if (mPausedByTransientLossOfFocus) {
                updateNotification(true); // the card stays: take the recording off it
                stopForeground(false);
            } else if (mFileToPlay == null || mPlayer == null || mPlayer.isInitialized() || mPlayerGone) {
                gotoIdleState();
            }
        }
    };

    private void notifyRecordingChanged(net.sourceforge.servestream.recorder.Recorder finished) {
        Intent i = new Intent(RECORDING_CHANGED);
        i.putExtra("recording", isRecording());
        if (finished != null) {
            i.putExtra("finished", true);
            i.putExtra("saved", finished.saved());
            i.putExtra("result", finished.result());
            i.putExtra("name", finished.name());
            i.putExtra("missing", finished.missing());
            String lost = lostInRecording(finished);
            boolean asleep = lost != null && finished.lostAsleep();
            if (asleep) {
                net.sourceforge.servestream.recorder.BackgroundPermission.noteGap(this);
            }
            i.putExtra("lost", lost);
            i.putExtra("asleep", asleep);
        }
        sendBroadcast(i);
    }

    private PendingIntent recordingContentIntent(Class<?> activity, int requestCode) {
        Intent intent = new Intent(this, activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Shown under the station's name while it is recorded: "Recording since 12:41". null when nothing is recorded. */
    private String recordingStatus() {
        net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
        if (recorder == null || !recorder.isActive()) {
            return null;
        }
        if (recorder.state() != net.sourceforge.servestream.recorder.Recorder.RECORDING) {
            return getString(R.string.record_start) + " \u00B7 " + getString(R.string.recording_connecting);
        }
        long started = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - recorder.startedAt());
        return getString(R.string.recording_since,
                android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(started)));
    }

    /** The recording, or that a paused broadcast is still received. null when there is nothing to tell. */
    private String cardStatus() {
        String recording = recordingStatus();
        if (recording != null) {
            return recording;
        }
        return isKeeping() && mPlayer.isReceiving() ? getString(R.string.shift_receiving) : null;
    }

    /**
     * The player's own card (notification, lock screen) carries the recording, or a paused broadcast
     * that is kept: its state and a stop button.
     */
    private void showRecordingOnPlayerCard() {
        if (mDestroyed) {
            return;
        }
        setPlayerStatus();
        updateMediaSessionMetadata();
        if (isPlaying() || isRecording() || isKeeping()) {
            updateNotification(true);
        }
    }

    // Android Auto shows every extra button of the media session, and there only the skip
    // buttons are wanted: the stop button is left out while a car is connected.
    private static final String ACTION_STOP_RECORDING = "net.sourceforge.servestream.STOP_RECORDING";
    private static final String ACTION_STOP_KEEPING = "net.sourceforge.servestream.STOP_KEEPING";
    private static final String CAR_CONNECTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private volatile boolean mCarConnected = true; // until we know better
    private BroadcastReceiver mCarListener;

    private void watchCar() {
        if (mCarListener == null) {
            mCarListener = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    askCar();
                }
            };
            try {
                androidx.core.content.ContextCompat.registerReceiver(this, mCarListener,
                        new IntentFilter(CAR_CONNECTION_UPDATED), androidx.core.content.ContextCompat.RECEIVER_EXPORTED);
            } catch (RuntimeException e) {
                Log.w(LOGTAG, "could not follow the car connection", e);
            }
        }
        askCar();
    }

    private void unwatchCar() {
        if (mCarListener != null) {
            try {
                unregisterReceiver(mCarListener);
            } catch (IllegalArgumentException e) {
                // was not registered
            }
            mCarListener = null;
        }
        mCarConnected = true;
    }

    /** Asks Android Auto whether a car is connected (what androidx.car.app.connection.CarConnection does). */
    private void askCar() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean connected = false;
                Cursor cursor = null;
                try {
                    cursor = getContentResolver().query(Uri.parse("content://androidx.car.app.connection"),
                            new String[] { "CarConnectionState" }, null, null, null);
                    if (cursor != null && cursor.moveToFirst()) {
                        int column = cursor.getColumnIndex("CarConnectionState");
                        connected = column >= 0 && cursor.getInt(column) != 0;
                    }
                } catch (RuntimeException e) {
                    Log.w(LOGTAG, "could not ask for the car connection", e);
                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }
                final boolean result = connected;
                new Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (mCarListener != null && mCarConnected != result) {
                            mCarConnected = result;
                            showRecordingOnPlayerCard();
                        }
                    }
                });
            }
        }, "CarConnection").start();
    }

    private boolean carShowsPlayer() {
        return mCarConnected || sCarForTest;
    }

    /** Tells where the recording went, or why there is none. */
    private void showRecordingResult(net.sourceforge.servestream.recorder.Recorder recorder) {
        String title;
        String text;
        int result = recorder.result();
        if (recorder.saved()) {
            boolean whole = result == net.sourceforge.servestream.recorder.Recorder.RESULT_STOPPED
                    || result == net.sourceforge.servestream.recorder.Recorder.RESULT_ENDED;
            title = getString(whole ? R.string.recording_saved : R.string.recording_saved_interrupted);
            text = recorder.name() + "\n" + getString(
                    net.sourceforge.servestream.recorder.RecordingStore.label(recorder.storage()))
                    + " \u203A " + net.sourceforge.servestream.recorder.RecordingStore.folderName(this, recorder.storage());
            if (recorder.missing() != null) {
                text += "\n" + getString(
                        net.sourceforge.servestream.recorder.RecordingStore.missingMessage(recorder.missing()));
            }
            String lost = lostInRecording(recorder);
            if (lost != null) {
                text = lost + "\n" + text; // first: a folded notification shows one line
            }
        } else if (result == net.sourceforge.servestream.recorder.Recorder.RESULT_NO_STORAGE) {
            title = getString(R.string.recording_failed);
            text = getString(R.string.recording_failed_storage);
        } else if (result == net.sourceforge.servestream.recorder.Recorder.RESULT_UNAVAILABLE) {
            title = getString(R.string.recording_failed);
            text = getString(R.string.recording_failed_unavailable);
        } else if (result == net.sourceforge.servestream.recorder.Recorder.RESULT_NO_CONNECTION
                || result == net.sourceforge.servestream.recorder.Recorder.RESULT_INTERRUPTED) {
            title = getString(R.string.recording_failed);
            text = getString(R.string.recording_failed_connection);
        } else {
            return; // stopped before anything was recorded
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        try {
            ensureNotificationChannel();
            androidx.core.app.NotificationCompat.Builder builder =
                    new androidx.core.app.NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(recordingContentIntent(
                            net.sourceforge.servestream.activity.RecordingsActivity.class, 6));
            nm.notify(RECORDING_RESULT_STATUS, builder.build());
            mRecordingFailed = !recorder.saved();
        } catch (RuntimeException e) {
            Log.w(LOGTAG, "could not show the recording result", e);
        }
    }

    private void setErrorStatus(String message) {
        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_ERROR, 0, 0f)
                .setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, message)
                .setActions(sessionActions())
                .build());
    }

    private static long sessionActions() {
        return PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                | PlaybackStateCompat.ACTION_PLAY
                | PlaybackStateCompat.ACTION_PAUSE
                | PlaybackStateCompat.ACTION_PLAY_PAUSE
                | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                | PlaybackStateCompat.ACTION_STOP
                | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
                | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH;
    }

    private OnAudioFocusChangeListener mAudioFocusListener = new OnAudioFocusChangeListener() {
        public void onAudioFocusChange(int focusChange) {
            mMediaplayerHandler.obtainMessage(FOCUSCHANGE, focusChange, 0).sendToTarget();
        }
    };

    public MediaPlaybackService() {
    }

    private boolean mKeepForegroundOnPause = false;
    private int mReconnectAttempts = 0;
    private static final int MAX_RECONNECT_ATTEMPTS = 10;

    private boolean scheduleLiveReconnect() {
        if (mMediaplayerHandler.hasMessages(RECONNECT_LIVE_STREAM)) {
            return true;
        }
        if (!shouldReconnect()) {
            return false;
        }
        if (!isNetworkConnected()) {
            // offline (Wi-Fi <-> mobile data switch, tunnel, airplane mode): try
            // again shortly without using up the reconnect attempts; opening
            // again also asks a station API for a fresh address
            Log.i(LOGTAG, "Live stream interrupted, waiting for the network");
            mMediaplayerHandler.sendEmptyMessageDelayed(RECONNECT_LIVE_STREAM, NETWORK_WAIT_MS);
            return true;
        }
        mReconnectAttempts++;
        Log.i(LOGTAG, "Live stream interrupted, reconnecting (" + mReconnectAttempts + ")");
        mMediaplayerHandler.sendEmptyMessageDelayed(RECONNECT_LIVE_STREAM, 2000L * mReconnectAttempts);
        return true;
    }

    private static final long NETWORK_WAIT_MS = 3000L;

    /** Held while a stream should be playing, refreshed well before it times out. */
    private static final long WAKELOCK_TIMEOUT_MS = 15 * 60 * 1000L;
    private static final long WAKELOCK_REFRESH_MS = 10 * 60 * 1000L;

    /**
     * Keeps the CPU running while a stream should be playing, also while it
     * waits for the network and reconnects with the screen off: without it the
     * phone could fall asleep in such a gap and the retry timers (which stop
     * during sleep) would not fire until the screen was turned on. Released as
     * soon as playback is paused or stopped.
     */
    private void updateWakeLock() {
        boolean active = mIsSupposedToBePlaying || (isKeeping() && mPlayer.isReceiving());
        if (mConnectivityManager != null) {
            mConnectivityManager.setInUse(active && isNetworkStream());
        }
        if (mWakeLock == null) {
            return;
        }
        if (active) {
            mWakeLock.acquire(WAKELOCK_TIMEOUT_MS); // also extends a lock already held
            if (!mMediaplayerHandler.hasMessages(WAKELOCK_REFRESH)) {
                mMediaplayerHandler.sendEmptyMessageDelayed(WAKELOCK_REFRESH, WAKELOCK_REFRESH_MS);
            }
        } else {
            mMediaplayerHandler.removeMessages(WAKELOCK_REFRESH);
            if (mWakeLock.isHeld()) {
                mWakeLock.release();
            }
        }
    }

    private boolean isNetworkConnected() {
        return net.sourceforge.servestream.utils.Utils.isOnline(this);
    }

    /** A live network stream (no duration) that stopped by itself while it should play. */
    private boolean shouldReconnect() {
        if (!mIsSupposedToBePlaying || mReconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            return false;
        }
        String path = mFileToPlay != null ? mFileToPlay : getMediaUri();
        if (path == null || !(path.startsWith("http") || path.startsWith("mms") || path.startsWith("rtsp"))) {
            return false;
        }
        // Decided from the length the player reported when the stream last started
        // (0 or less: a live stream). Asking the player now, right after a failure,
        // could read a stale length, and on an idle FFmpeg player the call itself
        // posts a stray "invalid operation" error (-38) that ended playback.
        return mPreparedDuration <= 0;
    }

    /** The system took the player away while nothing was playing (see MultiPlayer). */
    private boolean mPlayerGone;
    private long mPausedAt;
    private long mPausedId = -1;

    /** Length reported when the current item started; -1 until it has started. */
    private long mPreparedDuration = -1;

    /**
     * A live network stream that is meant to be playing. A network drop does
     * not pause it: pausing switched the live reconnect off, and when the
     * network came back in steps (mobile data, then Wi-Fi) the resume could
     * miss and playback stayed stopped.
     */
    private boolean isLiveNetworkStream() {
        return mIsSupposedToBePlaying && mPreparedDuration <= 0 && isNetworkStream();
    }

    /** Whether what is played, or paused, comes from the network. */
    private boolean isNetworkStream() {
        String path = mFileToPlay != null ? mFileToPlay : getMediaUri();
        return path != null && (path.startsWith("http") || path.startsWith("mms") || path.startsWith("rtsp"));
    }

    /**
     * Paused with a time shift: the broadcast goes on where it was. It is received in the meantime,
     * until all that may be kept is there (see RESTING). The service stays in the foreground for it,
     * and its card has a button that ends it.
     */
    private boolean isKeeping() {
        MultiPlayer player = mPlayer;
        return player != null && !mIsSupposedToBePlaying && player.isKeeping();
    }

    /** What is paused is not kept any longer, and nothing more is received. Play opens the station again. */
    public void letGo() {
        synchronized (this) {
            if (!isKeeping()) {
                return;
            }
            mPlayer.stop();
            updateWakeLock();
            showKeeping();
            gotoIdleState();
            notifyChange(PLAYSTATE_CHANGED);
        }
    }

    private boolean mShowsKeeping;

    /** Keeping what is paused began or ended, or nothing more is received for it: the card tells. */
    private void showKeeping() {
        boolean keeping = isKeeping();
        mMediaplayerHandler.removeMessages(KEPT_LONG);
        if (!keeping && !mShowsKeeping) {
            return;
        }
        mShowsKeeping = keeping;
        if (keeping) {
            watchCar();
        } else if (!isRecording()) {
            unwatchCar();
        }
        showRecordingOnPlayerCard();
    }

    /** Whether one can go back in the broadcast that is playing. */
    public boolean canShift() {
        MultiPlayer player = mPlayer;
        return player != null && player.canShift();
    }

    /** How far the listener is behind the broadcast, in milliseconds. */
    public long shiftBehind() {
        MultiPlayer player = mPlayer;
        return player == null ? 0 : player.shiftBehind();
    }

    /** How far back he could go now, in milliseconds. */
    public long shiftLimit() {
        MultiPlayer player = mPlayer;
        return player == null ? 0 : player.shiftLimit();
    }

    /** Goes on this far behind the broadcast; 0: back to live. */
    public void shiftTo(long ms) {
        MultiPlayer player = mPlayer;
        if (player != null) {
            player.shiftTo(ms);
        }
    }

    /** The song a station names while it plays, in the same place where ShoutCastRetrieverTask puts it. */
    private void showSong(String streamTitle) {
        if (!mRetrieveShoutCastMetadata || streamTitle == null || mPlayList == null || mPlayPos < 0) {
            return;
        }
        Metadata song = ShoutCastRetrieverTask.song(streamTitle);
        if (song != null) {
            onMetadataParsed(mPlayList[mPlayPos], song);
        }
    }

    private boolean pauseOnFocusLoss() {
        return mPreferences == null
                || mPreferences.getBoolean(PreferenceConstants.PAUSE_ON_FOCUS_LOSS, true);
    }

    private Intent scoped(Intent intent) {
        String action = intent.getAction();
        if (action != null && !action.startsWith("android.")
                && intent.getPackage() == null && intent.getComponent() == null) {
            intent.setPackage(getPackageName());
        }
        return intent;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void sendStickyBroadcast(Intent intent) {
        super.sendStickyBroadcast(scoped(intent));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void removeStickyBroadcast(Intent intent) {
        super.removeStickyBroadcast(scoped(intent));
    }

    @Override
    public void sendBroadcast(Intent intent) {
        // Android 14+: keep app-internal broadcasts package-scoped so the
        // not-exported receivers of our activities receive them.
        String action = intent.getAction();
        if (action != null && !action.startsWith("android.")
                && intent.getPackage() == null && intent.getComponent() == null) {
            intent.setPackage(getPackageName());
        }
        super.sendBroadcast(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ServeStream:playback");
            mWakeLock.setReferenceCounted(false);
        }

        int imageThumbSize = getResources().getDimensionPixelSize(R.dimen.image_notification_size);
        
        ImageCache.ImageCacheParams cacheParams =
    			new ImageCache.ImageCacheParams(this, NOTIFICATION_IMAGE_CACHE_DIR);

    	cacheParams.setMemCacheSizePercent(0.1f); // station pictures are few; a quarter of the app memory each was far more than needed
        
    	mNotificationImageFetcher = new DatabaseImageResizer(this, imageThumbSize);
    	mNotificationImageFetcher.addImageCache(cacheParams);
        
        cacheParams =
    			new ImageCache.ImageCacheParams(this, LOCK_SCREEN_IMAGE_CACHE_DIR);

    	cacheParams.setMemCacheSizePercent(0.1f); // station pictures are few; a quarter of the app memory each was far more than needed
    	
    	mLockScreenImageFetcher = new DatabaseImageResizer(this, 600);
    	mLockScreenImageFetcher.addImageCache(cacheParams);
    	
        mAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        mMediaButtonReceiverComponent = new ComponentName(this, MediaButtonIntentReceiver.class);

        mMediaButtonReceiverComponent = new ComponentName(this, MediaButtonIntentReceiver.class);

        ComponentName eventReceiver = new ComponentName(getPackageName(), MediaButtonIntentReceiver.class.getName());
        Intent mediaButtonIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        mediaButtonIntent.setComponent(eventReceiver);
        PendingIntent buttonReceiverIntent = net.sourceforge.servestream.utils.Compat.broadcast(this, 0, mediaButtonIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        mediaSession = new MediaSessionCompat(this, LOGTAG, eventReceiver, buttonReceiverIntent);

        try {
            mediaSession.setCallback(mMediaSessionCallback);
            mediaSession.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
            mediaSession.setActive(true);
        } catch (NullPointerException ex) {
            // on some devices (Huawei) setting active can cause a NullPointerException
            // even with correct use of the api.
            // See http://stackoverflow.com/questions/31556679/android-huawei-mediassessioncompat
            // and https://plus.google.com/+IanLake/posts/YgdTkKFxz7d
            Log.e(LOGTAG, "NullPointerException while setting up MediaSession");
            ex.printStackTrace();
        }

        // Android Auto and other media browsers attach to this session
        setSessionToken(mediaSession.getSessionToken());

        mPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mPreferences.registerOnSharedPreferenceChangeListener(this);

        // needs mPreferences to not be null
        updateMediaSessionMetadata();
        setPlayerStatus();

		final boolean lockingWifi = mPreferences.getBoolean(PreferenceConstants.WIFI_LOCK, true);
		mConnectivityManager = new ConnectivityReceiver(this, lockingWifi);
		
		mRetrieveShoutCastMetadata = mPreferences.getBoolean(PreferenceConstants.RETRIEVE_SHOUTCAST_METADATA, false);
		
        mMediaButtonReceiverComponent = new ComponentName(this, MediaButtonIntentReceiver.class);
		
        mCardId = MusicUtils.getCardId(this);
        
        registerExternalStorageListener();

        // Needs to be done in this thread, since otherwise ApplicationContext.getPowerManager() crashes.
        mPlayer = new MultiPlayer(this);
        mPlayer.setHandler(mMediaplayerHandler);

        reloadQueue();
        notifyChange(QUEUE_CHANGED);
        notifyChange(META_CHANGED);

        IntentFilter commandFilter = new IntentFilter();
        commandFilter.addAction(SERVICECMD);
        commandFilter.addAction(TOGGLEPAUSE_ACTION);
        commandFilter.addAction(PAUSE_ACTION);
        commandFilter.addAction(NEXT_ACTION);
        commandFilter.addAction(PREVIOUS_ACTION);
        commandFilter.addAction(CARD_GONE_ACTION);
        net.sourceforge.servestream.utils.Compat.register(this, mIntentReceiver, commandFilter);
        
        // If the service was idle, but got killed before it stopped itself, the
        // system will relaunch it. Make sure it gets stopped again in that case.
        Message msg = mDelayedStopHandler.obtainMessage();
        mDelayedStopHandler.sendMessageDelayed(msg, IDLE_DELAY);
    }

    /** Artist, and the state of a recording while there is one (not in the car). null when neither is known. */
    private String artistLine() {
        String artist = knownOrNull(getArtistName());
        String status = carShowsPlayer() ? null : cardStatus();
        if (status == null) {
            return artist;
        }
        return artist == null ? status : status + " \u00B7 " + artist;
    }

    private void updateMediaSessionMetadata() {
        MediaMetadataCompat.Builder builder = new MediaMetadataCompat.Builder();
        builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artistLine());
        builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, knownOrNull(getAlbumName()));
        builder.putString(MediaMetadataCompat.METADATA_KEY_TITLE, getTrackName());
        builder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, getDuration());
        UriBean saved = net.sourceforge.servestream.utils.StationImages.findStation(this, getMediaUri());
        if (saved != null) {
            builder.putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, AutoLibrary.mediaIdFor(saved.getId()));
            builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI,
                    AutoLibrary.iconFor(this, saved.getId()).toString());
        }
        Bitmap station = net.sourceforge.servestream.utils.StationImages.forPlaying(this, getMediaUri(), getTrackName());
        if (station != null) {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, station);
        } else if (mPreferences.getBoolean(PreferenceConstants.RETRIEVE_ALBUM_ART, false)) {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, getAlbumArt(false));
        }

        mediaSession.setMetadata(builder.build());
    }

    private void setPlayerStatus() {
        PlaybackStateCompat.Builder sessionState = new PlaybackStateCompat.Builder();

        int state;

        if (isPlaying()) {
            state = PlaybackStateCompat.STATE_PLAYING;
        } else {
            state = PlaybackStateCompat.STATE_PAUSED;
        }
        sessionState.setState(state, 1, 1.0f);
        sessionState.setActions(sessionActions());
        if (isRecording() && !carShowsPlayer()) {
            sessionState.addCustomAction(ACTION_STOP_RECORDING, getString(R.string.recording_stop),
                    R.drawable.ic_stop_recording);
        } else if (isKeeping() && !carShowsPlayer()) {
            sessionState.addCustomAction(ACTION_STOP_KEEPING, getString(R.string.stop),
                    R.drawable.ic_stop_recording);
        }
        mediaSession.setPlaybackState(sessionState.build());
    }

    @Override
    public void onDestroy() {
        mDestroyed = true;
        net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
        if (recorder != null) {
            // close the file before the process may go away
            recorder.stopAndWait(1500);
        }
        unwatchCar();
        mMediaplayerHandler.removeMessages(WAKELOCK_REFRESH);
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
        // Check that we're not being destroyed while something is still playing.
        if (isPlaying()) {
            Log.e(LOGTAG, "Service being destroyed while still playing.");
        }
        
        mAppWidgetProvider.notifyChange(this, PLAYER_CLOSED);
        
        mConnectivityManager.cleanup();
        
		if (mMetadataRetrieverTask != null &&
	    		mMetadataRetrieverTask.getStatus() != AsyncTask.Status.FINISHED) {
	    	mMetadataRetrieverTask.cancel();
	    	mMetadataRetrieverTask = null;
	    }
        
        // release all MediaPlayer resources, including the native player and wakelocks
        Intent i = new Intent("android.media.action.CLOSE_AUDIO_EFFECT_CONTROL_SESSION");
        i.putExtra("android.media.extra.AUDIO_SESSION", getAudioSessionId());
        i.putExtra("android.media.extra.PACKAGE_NAME", getPackageName());
        sendBroadcast(i);

        // Close the media session first: otherwise Bluetooth / headset / lock screen
        // buttons still reach this destroyed service and find no player.
        try {
            mediaSession.setCallback(null);
            mediaSession.setActive(false);
            mediaSession.release();
        } catch (RuntimeException e) {
            Log.w(LOGTAG, "media session release failed", e);
        }

        mPlayer.release();
        mPlayer = null;

        mAudioManager.abandonAudioFocus(mAudioFocusListener);

        // make sure there aren't any other messages coming
        mDelayedStopHandler.removeCallbacksAndMessages(null);
        mMediaplayerHandler.removeCallbacksAndMessages(null);

        if (mCursor != null) {
            mCursor.close();
            mCursor = null;
        }

        unregisterReceiver(mIntentReceiver);
        if (mUnmountReceiver != null) {
            unregisterReceiver(mUnmountReceiver);
            mUnmountReceiver = null;
        }
    	Utils.deleteAllFiles();
        
        mNotificationImageFetcher.closeCache();
        mLockScreenImageFetcher.closeCache();
        
        super.onDestroy();
    }
    
    private final char hexdigits [] = new char [] {
            '0', '1', '2', '3',
            '4', '5', '6', '7',
            '8', '9', 'a', 'b',
            'c', 'd', 'e', 'f'
    };

    private void saveQueue(boolean full) {
        if (!mQueueIsSaveable) {
            return;
        }

        Editor ed = mPreferences.edit();
        //long start = System.currentTimeMillis();
        if (full) {
            StringBuilder q = new StringBuilder();
            
            // The current playlist is saved as a list of "reverse hexadecimal"
            // numbers, which we can generate faster than normal decimal or
            // hexadecimal numbers, which in turn allows us to save the playlist
            // more often without worrying too much about performance.
            // (saving the full state takes about 40 ms under no-load conditions
            // on the phone)
            int len = mPlayListLen;
            for (int i = 0; i < len; i++) {
                long n = mPlayList[i];
                if (n < 0) {
                    continue;
                } else if (n == 0) {
                    q.append("0;");
                } else {
                    while (n != 0) {
                        int digit = (int)(n & 0xf);
                        n >>>= 4;
                        q.append(hexdigits[digit]);
                    }
                    q.append(";");
                }
            }
            //Log.i("@@@@ service", "created queue string in " + (System.currentTimeMillis() - start) + " ms");
            ed.putString("queue", q.toString());
            ed.putInt("cardid", mCardId);
            if (mShuffleMode != SHUFFLE_NONE) {
                // In shuffle mode we need to save the history too
                len = mHistory.size();
                q.setLength(0);
                for (int i = 0; i < len; i++) {
                    int n = mHistory.get(i);
                    if (n == 0) {
                        q.append("0;");
                    } else {
                        while (n != 0) {
                            int digit = (n & 0xf);
                            n >>>= 4;
                            q.append(hexdigits[digit]);
                        }
                        q.append(";");
                    }
                }
                ed.putString("history", q.toString());
            }
        }
        ed.putInt("curpos", mPlayPos);
        if (mPlayer.isInitialized()) {
            ed.putLong("seekpos", mPlayer.position());
        }
        ed.putInt("repeatmode", mRepeatMode);
        ed.putInt("shufflemode", mShuffleMode);
        ed.commit();

        //Log.i("@@@@ service", "saved state in " + (System.currentTimeMillis() - start) + " ms");
    }

    private void reloadQueue() {
        String q = null;
        
        boolean newstyle = false;
        int id = mCardId;
        if (mPreferences.contains("cardid")) {
            newstyle = true;
            id = mPreferences.getInt("cardid", ~mCardId);
        }
        if (id == mCardId) {
            // Only restore the saved playlist if the card is still
            // the same one as when the playlist was saved
            q = mPreferences.getString("queue", "");
        }
        int qlen = q != null ? q.length() : 0;
        if (qlen > 1) {
            //Log.i("@@@@ service", "loaded queue: " + q);
            int plen = 0;
            int n = 0;
            int shift = 0;
            for (int i = 0; i < qlen; i++) {
                char c = q.charAt(i);
                if (c == ';') {
                    ensurePlayListCapacity(plen + 1);
                    mPlayList[plen] = n;
                    plen++;
                    n = 0;
                    shift = 0;
                } else {
                    if (c >= '0' && c <= '9') {
                        n += ((c - '0') << shift);
                    } else if (c >= 'a' && c <= 'f') {
                        n += ((10 + c - 'a') << shift);
                    } else {
                        // bogus playlist data
                        plen = 0;
                        break;
                    }
                    shift += 4;
                }
            }
            mPlayListLen = plen;

            int pos = mPreferences.getInt("curpos", 0);
            if (pos < 0 || pos >= mPlayListLen) {
                // The saved playlist is bogus, discard it
                mPlayListLen = 0;
                return;
            }
            mPlayPos = pos;
            
            // When reloadQueue is called in response to a card-insertion,
            // we might not be able to query the media provider right away.
            // To deal with this, try querying for the current file, and if
            // that fails, wait a while and try again. If that too fails,
            // assume there is a problem and don't restore the state.
            Cursor crsr = MusicUtils.query(this,
            			Media.MediaColumns.CONTENT_URI,
                        new String [] {"_id"}, "_id=" + mPlayList[mPlayPos] , null, null);
            if (crsr == null || crsr.getCount() == 0) {
                // wait a bit and try again
                SystemClock.sleep(3000);
                crsr = getContentResolver().query(
                		Media.MediaColumns.CONTENT_URI,
                        mCursorCols, "_id=" + mPlayList[mPlayPos] , null, null);
            }
            if (crsr != null) {
                crsr.close();
            }

            // Make sure we don't auto-skip to the next song, since that
            // also starts playback. What could happen in that case is:
            // - music is paused
            // - go to UMS and delete some files, including the currently playing one
            // - come back from UMS
            // (time passes)
            // - music app is killed for some reason (out of memory)
            // - music service is restarted, service restores state, doesn't find
            //   the "current" file, goes to the next and: playback starts on its
            //   own, potentially at some random inconvenient time.
            mOpenFailedCounter = 20;
            mQuietMode = true;
            //openCurrentAndNext();
            mQuietMode = false;
            /*if (!mPlayer.isInitialized()) {
                // couldn't restore the saved state
                mPlayListLen = 0;
                return;
            }
            
            long seekpos = mPreferences.getLong("seekpos", 0);
            seek(seekpos >= 0 && seekpos < duration() ? seekpos : 0);
            Log.d(LOGTAG, "restored queue, currently at position "
                    + position() + "/" + duration()
                    + " (requested " + seekpos + ")");*/
            
            int repmode = mPreferences.getInt("repeatmode", REPEAT_NONE);
            if (repmode != REPEAT_ALL && repmode != REPEAT_CURRENT) {
                repmode = REPEAT_NONE;
            }
            mRepeatMode = repmode;

            int shufmode = mPreferences.getInt("shufflemode", SHUFFLE_NONE);
            if (shufmode != SHUFFLE_ON) {
                shufmode = SHUFFLE_NONE;
            }
            if (shufmode != SHUFFLE_NONE) {
                // in shuffle mode we need to restore the history too
                q = mPreferences.getString("history", "");
                qlen = q != null ? q.length() : 0;
                if (qlen > 1) {
                    plen = 0;
                    n = 0;
                    shift = 0;
                    mHistory.clear();
                    for (int i = 0; i < qlen; i++) {
                        char c = q.charAt(i);
                        if (c == ';') {
                            if (n >= mPlayListLen) {
                                // bogus history data
                                mHistory.clear();
                                break;
                            }
                            mHistory.add(n);
                            n = 0;
                            shift = 0;
                        } else {
                            if (c >= '0' && c <= '9') {
                                n += ((c - '0') << shift);
                            } else if (c >= 'a' && c <= 'f') {
                                n += ((10 + c - 'a') << shift);
                            } else {
                                // bogus history data
                                mHistory.clear();
                                break;
                            }
                            shift += 4;
                        }
                    }
                }
            }
            /*if (shufmode == SHUFFLE_AUTO) {
                if (! makeAutoShuffleList()) {
                    shufmode = SHUFFLE_NONE;
                }
            }*/
            mShuffleMode = shufmode;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (isBrowserIntent(intent)) {
            // Android Auto / media browsers: library + session, not the app's own interface
            return super.onBind(intent);
        }
        mDelayedStopHandler.removeCallbacksAndMessages(null);
        mServiceInUse = true;
        return mBinder;
    }

    @Override
    public void onRebind(Intent intent) {
        mDelayedStopHandler.removeCallbacksAndMessages(null);
        mServiceInUse = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        mServiceStartId = startId;
        mDelayedStopHandler.removeCallbacksAndMessages(null);

        if (intent != null) {
            String action = intent.getAction();
            String cmd = intent.getStringExtra("command");

            if ("refreshnotification".equals(cmd)) {
                // a station image was changed: refresh the lock screen / notification art
                if (mCursor != null) {
                    updateMediaSessionMetadata();
                    if (isPlaying()) {
                        updateNotification(true);
                    }
                }
            } else if (CMDSTOPRECORDING.equals(cmd)) {
                stopRecording();
            } else if (CMDNEXT.equals(cmd) || NEXT_ACTION.equals(action)) {
                gotoNext(true);
            } else if (CMDPREVIOUS.equals(cmd) || PREVIOUS_ACTION.equals(action)) {
                if (position() < 2000) {
                    prev();
                } else {
                    seek(0);
                    play();
                }
            } else if (CMDTOGGLEPAUSE.equals(cmd) || TOGGLEPAUSE_ACTION.equals(action)) {
                boolean remove_status_icon =  (intent.getIntExtra(CMDNOTIF, 0) != 1);
                if (isPlaying()) {
                    pause(remove_status_icon);
                    mPausedByTransientLossOfFocus = false;
                } else {
                    play();
                }
                
                if (!remove_status_icon) {
                	updateNotification(true);
                }
            } else if (CMDPAUSE.equals(cmd) || PAUSE_ACTION.equals(action)) {
                pause(true);
                mPausedByTransientLossOfFocus = false;
            } else if (CMDPLAY.equals(cmd)) {
                play();
            } else if (CMDSTOP.equals(cmd)) {
                stopRecording();
                pause(true);
                letGo();
                mPausedByTransientLossOfFocus = false;
                seek(0);
            } else if (BLUETOOTH_DEVICE_PAIRED.equals(action)) {
        		// Play the stream chosen in the Bluetooth options, never an address named
        		// by the sender: this service is exported (Android Auto), so any app can
        		// send it this command.
        		final Uri uri = TransportFactory.getUri(getSharedPreferences(
        				net.sourceforge.servestream.activity.BluetoothOptionsActivity.PREFS_NAME, MODE_PRIVATE)
        				.getString(net.sourceforge.servestream.activity.BluetoothOptionsActivity.PREF_AUTOSTART_STREAM, null));

        		if (uri != null) {
        			// Android Auto starts a few seconds after the car's Bluetooth connects.
        			// Car apps must not start playing on their own, so wait and skip in the car.
        			mMediaplayerHandler.postDelayed(new Runnable() {
        				public void run() {
        					if (isInCar()) {
        						Log.i(LOGTAG, "Bluetooth autostart skipped: Android Auto / car mode");
        						return;
        					}
        					UriBean uriBean = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
        					AbsTransport transport = TransportFactory.getTransport(uriBean.getProtocol());
        					transport.setUri(uriBean);
        					new DetermineActionTask(MediaPlaybackService.this, uriBean, MediaPlaybackService.this).execute();
        				}
        			}, BLUETOOTH_AUTOSTART_DELAY);
        		}
            }
        }
        
        // make sure the service will shut down on its own if it was
        // just started but not bound to and nothing is playing
        mDelayedStopHandler.removeCallbacksAndMessages(null);
        Message msg = mDelayedStopHandler.obtainMessage();
        mDelayedStopHandler.sendMessageDelayed(msg, IDLE_DELAY);
        return START_STICKY;
    }
    
    @Override
    public boolean onUnbind(Intent intent) {
        if (isBrowserIntent(intent)) {
            return false;
        }
        mServiceInUse = false;

        // Take a snapshot of the current playlist
        saveQueue(true);
        
        if (isPlaying() || mPausedByTransientLossOfFocus || isRecording() || isKeeping()) {
            // something is currently playing, or will be playing once 
            // an in-progress action requesting audio focus ends, so don't stop the service now.
            return true;
        }
        
        // If there is a playlist but playback is paused, then wait a while
        // before stopping the service, so that pause/resume isn't slow.
        // Also delay stopping the service if we're transitioning between tracks.
        if (mPlayListLen > 0  || mMediaplayerHandler.hasMessages(TRACK_ENDED)) {
            Message msg = mDelayedStopHandler.obtainMessage();
            mDelayedStopHandler.sendMessageDelayed(msg, IDLE_DELAY);
            return true;
        }
        
        // No active playlist, OK to stop the service right now
        stopSelf(mServiceStartId);
        return true;
    }
    
    private Handler mDelayedStopHandler = new Handler() {
        @Override
        public void handleMessage(Message msg) {
            // Check again to make sure nothing is playing right now
            if (isPlaying() || mPausedByTransientLossOfFocus || mServiceInUse
                    || mMediaplayerHandler.hasMessages(TRACK_ENDED) || isRecording() || isKeeping()) {
                return;
            }
            // save the queue again, because it might have changed
            // since the user exited the music app (because of
            // party-shuffle or because the play-position changed)
            saveQueue(true);
            stopSelf(mServiceStartId);
        }
    };

    /**
     * Called when we receive a ACTION_MEDIA_EJECT notification.
     *
     * @param storagePath path to mount point for the removed media
     */
    public void closeExternalStorageFiles(String storagePath) {
        // stop playback and clean up if the SD card is going to be unmounted.
        stopRecording();
        stop(true);
        notifyChange(QUEUE_CHANGED);
        notifyChange(META_CHANGED);
    }

    /**
     * Registers an intent to listen for ACTION_MEDIA_EJECT notifications.
     * The intent will call closeExternalStorageFiles() if the external media
     * is going to be ejected, so applications can clean up any files they have open.
     */
    public void registerExternalStorageListener() {
        if (mUnmountReceiver == null) {
            mUnmountReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    String action = intent.getAction();
                    if (action.equals(Intent.ACTION_MEDIA_EJECT)) {
                        saveQueue(true);
                        mQueueIsSaveable = false;
                        closeExternalStorageFiles(intent.getData().getPath());
                    } else if (action.equals(Intent.ACTION_MEDIA_MOUNTED)) {
                        mMediaMountedCount++;
                        mCardId = MusicUtils.getCardId(MediaPlaybackService.this);
                        reloadQueue();
                        mQueueIsSaveable = true;
                        notifyChange(QUEUE_CHANGED);
                        notifyChange(META_CHANGED);
                    }
                }
            };
            IntentFilter iFilter = new IntentFilter();
            iFilter.addAction(Intent.ACTION_MEDIA_EJECT);
            iFilter.addAction(Intent.ACTION_MEDIA_MOUNTED);
            iFilter.addDataScheme("file");
            net.sourceforge.servestream.utils.Compat.register(this, mUnmountReceiver, iFilter);
        }
    }

    /**
     * Notify the change-receivers that something has changed.
     * The intent that is sent contains the following data
     * for the currently playing track:
     * "id" - Integer: the database row ID
     * "artist" - String: the name of the artist
     * "album" - String: the name of the album
     * "track" - String: the name of the track
     * The intent has an action that is one of
     * "com.android.music.metachanged"
     * "com.android.music.queuechanged",
     * "com.android.music.playbackcomplete"
     * "com.android.music.playstatechanged"
     * respectively indicating that a new track has
     * started playing, that the playback queue has
     * changed, that playback has stopped because
     * the last file in the list has been played,
     * or that the play-state changed (paused/resumed).
     */
    private void notifyChange(String what) {

        if (META_CHANGED.equals(what) || QUEUE_CHANGED.equals(what)) {
            // a recording belongs to one broadcast: another station or track ends it
            net.sourceforge.servestream.recorder.Recorder recorder = mRecorder;
            if (recorder != null && recorder.isActive() && recorder.trackId() != getAudioId()) {
                recorder.stop();
            }
        }

        Intent i = new Intent(what);
        i.putExtra("id", Long.valueOf(getAudioId()));
        i.putExtra("artist", getArtistName());
        i.putExtra("album",getAlbumName());
        i.putExtra("track", getTrackName());
        i.putExtra("playing", isPlaying());
        sendStickyBroadcast(i);
        sendBroadcast(new Intent(i));
        
        bluetoothNotifyChange(what);

        if (what.equals(PLAYSTATE_CHANGED)) {
            setPlayerStatus();

            if (isPlaying() && mRetrieveShoutCastMetadata && !canShift()) {
    			mShoutCastRetrieverTask = new ShoutCastRetrieverTask(MediaPlaybackService.this, mPlayList[mPlayPos]);
    			mShoutCastRetrieverTask.start();
            } else {
                if (mShoutCastRetrieverTask != null) {
                	mShoutCastRetrieverTask.stop();
                	mShoutCastRetrieverTask = null;
                }
            }
        } else if (what.equals(META_CHANGED)) {
            // Update the remote controls
            updateMediaSessionMetadata();
        } else if (what.equals(PLAYBACK_STARTED)) {
            // switching stations while playing never changes the play state,
            // so leave the "connecting" state shown during the switch here
            setPlayerStatus();
        }

        if (what.equals(QUEUE_CHANGED)) {
            saveQueue(true);
        } else {
            saveQueue(false);
        }

        // Share this notification directly with our widgets
        mAppWidgetProvider.notifyChange(this, what);
    }

    private void bluetoothNotifyChange(String what) {
    	if (!mPreferences.getBoolean(PreferenceConstants.SEND_BLUETOOTH_METADATA, true)) {
    		return;
    	}
    	
    	Intent i = null;
    	
        if (what.equals(PLAYSTATE_CHANGED)) {
        	i = new Intent(AVRCP_PLAYSTATE_CHANGED);
        } else if (what.equals(META_CHANGED)) {
        	i = new Intent(AVRCP_META_CHANGED);
        } else {
        	return;
        }
        
        i.putExtra("id", Long.valueOf(getAudioId()));
        i.putExtra("artist", getArtistName());
        i.putExtra("album", getAlbumName());
        i.putExtra("track", getTrackName());
        i.putExtra("playing", isPlaying());        
        i.putExtra("ListSize", getQueue());
		i.putExtra("duration", duration());
		i.putExtra("position", position());
        sendBroadcast(i);
    }
    
    private void ensurePlayListCapacity(int size) {
        if (mPlayList == null || size > mPlayList.length) {
            // reallocate at 2x requested size so we don't
            // need to grow and copy the array for every
            // insert
            long [] newlist = new long[size * 2];
            int len = mPlayList != null ? mPlayList.length : mPlayListLen;
            for (int i = 0; i < len; i++) {
                newlist[i] = mPlayList[i];
            }
            mPlayList = newlist;
        }
        // FIXME: shrink the array when the needed size is much smaller
        // than the allocated size
    }
    
    // insert the list of songs at the specified position in the playlist
    private void addToPlayList(long [] list, int position) {
        int addlen = list.length;
        if (position < 0) { // overwrite
            mPlayListLen = 0;
            position = 0;
        }
        ensurePlayListCapacity(mPlayListLen + addlen);
        if (position > mPlayListLen) {
            position = mPlayListLen;
        }
        
        // move part of list after insertion point
        int tailsize = mPlayListLen - position;
        for (int i = tailsize ; i > 0 ; i--) {
            mPlayList[position + i] = mPlayList[position + i - addlen]; 
        }
        
        // copy list into playlist
        for (int i = 0; i < addlen; i++) {
            mPlayList[position + i] = list[i];
        }
        mPlayListLen += addlen;
        if (mPlayListLen == 0) {
            mCursor.close();
            mCursor = null;
            notifyChange(META_CHANGED);
        } else {
        	long [] newlist = list;
    		if (mPreferences.getBoolean(PreferenceConstants.RETRIEVE_METADATA, false)) {
    			if (mMetadataRetrieverTask != null &&
      	    			mMetadataRetrieverTask.getStatus() != AsyncTask.Status.FINISHED) {
      	    		mMetadataRetrieverTask.cancel();
      	    		mMetadataRetrieverTask = null;
      	    		newlist = mPlayList;
      	    	}
      	    	if (mPreferences.getBoolean(PreferenceConstants.RETRIEVE_METADATA, true)) {
      	    		mMetadataRetrieverTask = new MetadataRetrieverTask(this, newlist);
      	    		mMetadataRetrieverTask.execute();
      	    	}
        	}
        }
    }
    
    /**
     * Appends a list of tracks to the current playlist.
     * If nothing is playing currently, playback will be started at
     * the first track.
     * If the action is NOW, playback will switch to the first of
     * the new tracks immediately.
     * @param list The list of tracks to append.
     * @param action NOW, NEXT or LAST
     */
    public void enqueue(long [] list, int action) {
        synchronized(this) {
            if (action == NEXT && mPlayPos + 1 < mPlayListLen) {
                addToPlayList(list, mPlayPos + 1);
                notifyChange(QUEUE_CHANGED);
            } else {
                // action == LAST || action == NOW || mPlayPos + 1 == mPlayListLen
                addToPlayList(list, Integer.MAX_VALUE);
                notifyChange(QUEUE_CHANGED);
                if (action == NOW) {
                    mPlayPos = mPlayListLen - list.length;
                    openCurrentAndNext();
                    notifyChange(META_CHANGED);
                    return;
                }
            }
            if (mPlayPos < 0) {
                mPlayPos = 0;
                openCurrentAndNext();
                notifyChange(META_CHANGED);
            }
        }
    }

    /**
     * Replaces the current playlist with a new list,
     * and prepares for starting playback at the specified
     * position in the list, or a random position if the
     * specified position is 0.
     * @param list The new list of tracks.
     */
    public void open(long [] list, int position) {
        synchronized (this) {
            mPausedAt = 0; // chosen anew: from the beginning
            long oldId = getAudioId();
            int listlength = list.length;
            boolean newlist = true;
            if (mPlayListLen == listlength) {
                // possible fast path: list might be the same
                newlist = false;
                for (int i = 0; i < listlength; i++) {
                    if (list[i] != mPlayList[i]) {
                        newlist = true;
                        break;
                    }
                }
            }
            if (newlist) {
                addToPlayList(list, -1);
                notifyChange(QUEUE_CHANGED);
            }
            int oldpos = mPlayPos;
            if (position >= 0) {
                mPlayPos = position;
            } else {
                mPlayPos = mRand.nextInt(mPlayListLen);
            }
            mHistory.clear();

            openCurrentAndNext();
            if (oldId != getAudioId()) {
                notifyChange(META_CHANGED);
            }
        }
    }
    
    /**
     * Moves the item at index1 to index2.
     * @param index1
     * @param index2
     */
    public void moveQueueItem(int index1, int index2) {
        synchronized (this) {
            if (index1 >= mPlayListLen) {
                index1 = mPlayListLen - 1;
            }
            if (index2 >= mPlayListLen) {
                index2 = mPlayListLen - 1;
            }
            if (index1 < index2) {
                long tmp = mPlayList[index1];
                for (int i = index1; i < index2; i++) {
                    mPlayList[i] = mPlayList[i+1];
                }
                mPlayList[index2] = tmp;
                if (mPlayPos == index1) {
                    mPlayPos = index2;
                } else if (mPlayPos >= index1 && mPlayPos <= index2) {
                        mPlayPos--;
                }
            } else if (index2 < index1) {
                long tmp = mPlayList[index1];
                for (int i = index1; i > index2; i--) {
                    mPlayList[i] = mPlayList[i-1];
                }
                mPlayList[index2] = tmp;
                if (mPlayPos == index1) {
                    mPlayPos = index2;
                } else if (mPlayPos >= index2 && mPlayPos <= index1) {
                        mPlayPos++;
                }
            }
            notifyChange(QUEUE_CHANGED);
        }
    }

    /**
     * Returns the current play list
     * @return An array of integers containing the IDs of the tracks in the play list
     */
    public long [] getQueue() {
        synchronized (this) {
            int len = mPlayListLen;
            long [] list = new long[len];
            for (int i = 0; i < len; i++) {
                list[i] = mPlayList[i];
            }
            return list;
        }
    }

    private Cursor getCursorForId(long lid) {
        String id = String.valueOf(lid);

        Cursor c = getContentResolver().query(
                Media.MediaColumns.CONTENT_URI,
                mCursorCols, "_id=" + id , null, null);
        if (c != null) {
            c.moveToFirst();
        }
        return c;
    }

    private void openCurrentAndNext() {
        synchronized (this) {
            if (mCursor != null) {
                mCursor.close();
                mCursor = null;
            }

            if (mPlayListLen == 0) {
                return;
            }
            stop(false);
            mPreparedDuration = -1;

            // TODO is there a better place for this?
            //MusicUtils.clearAlbumArtCache();
            
            mCursor = getCursorForId(mPlayList[mPlayPos]);
            /*while(true) {
                if (mCursor != null && mCursor.getCount() != 0 &&
                		open(mCursor.getString(mCursor.getColumnIndex(Media.MediaColumns.URI)))) {
                    break;
                }
                // if we get here then opening the file failed. We can close the cursor now, because
                // we're either going to create a new one next, or stop trying
                if (mCursor != null) {
                    mCursor.close();
                    mCursor = null;
                }
                if (mOpenFailedCounter++ < 10 &&  mPlayListLen > 1) {
                    int pos = getNextPosition(false);
                    if (pos < 0) {
                        gotoIdleState();
                        if (mIsSupposedToBePlaying) {
                            mIsSupposedToBePlaying = false;
                            updateWakeLock();
                            notifyChange(PLAYSTATE_CHANGED);
                        }
                        return;
                    }
                    mPlayPos = pos;
                    stop(false);
                    mPlayPos = pos;
                    mCursor = getCursorForId(mPlayList[mPlayPos]);
                } else {
                    mOpenFailedCounter = 0;
                    if (!mQuietMode) {
                        Toast.makeText(this, R.string.playback_failed, Toast.LENGTH_SHORT).show();
                    }
                    Log.d(LOGTAG, "Failed to open file for playback");
                    gotoIdleState();
                    if (mIsSupposedToBePlaying) {
                        mIsSupposedToBePlaying = false;
                        updateWakeLock();
                        notifyChange(PLAYSTATE_CHANGED);
                    }
                    return;
                }
            }

            setNextTrack();
        }*/
        
            if (mCursor != null && mCursor.getCount() != 0) {
            	open(mCursor.getString(mCursor.getColumnIndex(Media.MediaColumns.URI)));
            	setNextTrack();
            }
        }
    }

    private void setNextTrack() {
        mNextPlayPos = getNextPosition(false);
        if (mNextPlayPos >= 0) {
            Cursor cursor = getCursorForId(mPlayList[mNextPlayPos]);
            mPlayer.setNextDataSource(cursor.getString(cursor.getColumnIndex(Media.MediaColumns.URI)));
            cursor.close();
        }
    }

    /**
     * Opens the specified file and readies it for playback.
     *
     * @param path The full path of the file to be opened.
     */
    public void open(String path) {
        synchronized (this) {
            if (path == null) {
                return;
            }
            mMediaplayerHandler.removeMessages(RECONNECT_LIVE_STREAM);
            
            // if mCursor is null, try to associate path with a database cursor
            if (mCursor == null) {

                ContentResolver resolver = getContentResolver();
                Uri uri;
                String where;
                String selectionArgs[];
                if (path.startsWith("content://media/")) {
                    uri = Uri.parse(path);
                    where = null;
                    selectionArgs = null;
                } else {
                   uri = MediaStore.Audio.Media.getContentUriForPath(path);
                   where = MediaStore.Audio.Media.DATA + "=?";
                   selectionArgs = new String[] { path };
                }
                
                try {
                    mCursor = resolver.query(uri, mCursorCols, where, selectionArgs, null);
                    if  (mCursor != null) {
                        if (mCursor.getCount() == 0) {
                            mCursor.close();
                            mCursor = null;
                        } else {
                            mCursor.moveToNext();
                            ensurePlayListCapacity(1);
                            mPlayListLen = 1;
                            mPlayList[0] = mCursor.getLong(IDCOLIDX);
                            mPlayPos = 0;
                        }
                    }
                } catch (UnsupportedOperationException ex) {
                }
            }
            
            mFileToPlay = path;
            
            Log.i(LOGTAG, "Opening: " + LogRedactor.text(mFileToPlay));
            
            sendStickyBroadcast(new Intent(START_DIALOG));

            // Become a foreground service now, while the user is still in the app.
            // Starting it later (when preparing finishes in the background) is not
            // allowed on Android 12+ and would stop playback.
            updateNotification(false);

            boolean isLocalFile = mPreferences.getBoolean(PreferenceConstants.PROGRESSIVE_DOWNLOAD, false);
            boolean useFFmpegPlayer = mPreferences.getBoolean(PreferenceConstants.USE_FFMPEG_PLAYER, false);   	
            mPlayer.setTimeShift(mPreferences.getBoolean(PreferenceConstants.TIME_SHIFT, false));
            if (isLocalFile) {
            	mPlayer.setDataSource(this, mPlayList[mPlayPos]);
            } else {
            	mPlayer.setDataSource(net.sourceforge.servestream.utils.StationPassword.into(this, mFileToPlay), useFFmpegPlayer);
            }
        }
    }

    /**
     * Starts playback of a previously opened file.
     */
    public void play() {
        if (mPlayer == null) {
            // service already shut down (late button press): nothing to play
            return;
        }
        mAudioManager.requestAudioFocus(mAudioFocusListener, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN);
        MediaButtonHelper.registerMediaButtonEventReceiverCompat(
                mAudioManager, mMediaButtonReceiverComponent);

        if (mPlayer.isInitialized()) {
            // if we are at the end of the song, go to the next song first
            /*long duration = mPlayer.duration();
            if (mRepeatMode != REPEAT_CURRENT && duration > 2000 &&
                mPlayer.position() >= duration - 2000) {
                gotoNext(true);
            }*/

            mPlayer.start();
            // make sure we fade in, in case a previous fadein was stopped because
            // of another focus loss
            mMediaplayerHandler.removeMessages(FADEDOWN);
            mMediaplayerHandler.sendEmptyMessage(FADEUP);

            updateNotification(false);
            if (!mIsSupposedToBePlaying) {
                mIsSupposedToBePlaying = true;
                showKeeping();
                notifyChange(PLAYSTATE_CHANGED);
            }
            updateWakeLock();

        } else {
        	openCurrentAndNext();
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID,
                        getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                nm.createNotificationChannel(channel);
            }
        }
    }

    /** null for a tag that is missing or empty. */
    private static String knownOrNull(String tag) {
        return tag == null || tag.trim().length() == 0 || tag.equals(Media.UNKNOWN_STRING) ? null : tag;
    }

    private void updateNotification(boolean updateNotification) {
        ensureNotificationChannel();
        String contentText;

        String trackName = getTrackName();
        if (trackName == null || trackName.equals(Media.UNKNOWN_STRING)) {
            trackName = getMediaUri();
        }

        // Radio stations rarely say who plays: then there is only the station's name.
        String artist = knownOrNull(getArtistName());
        String album = knownOrNull(getAlbumName());
        if (artist != null && album != null) {
            contentText = getString(R.string.notification_artist_album, artist, album);
        } else if (artist != null) {
            contentText = getString(R.string.notification_alt_info, artist);
        } else {
            contentText = album;
        }
        String status = cardStatus();
        if (status != null) {
            contentText = contentText == null ? status : status + " \u00B7 " + contentText;
        }

        TaskStackBuilder stackBuilder = TaskStackBuilder.create(this);
        stackBuilder.addNextIntentWithParentStack(new Intent(this, MediaPlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        // a fixed number: a new one each time leaves an entry behind in the system for every update
        PendingIntent contentIntent = stackBuilder.getPendingIntent(7, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.MediaStyle style = new NotificationCompat.MediaStyle();
        style.setMediaSession(mediaSession.getSessionToken());
        style.setShowCancelButton(true);
        style.setCancelButtonIntent(createPendingIntent(3, CMDSTOP));

        androidx.core.app.NotificationCompat.Builder builder = new androidx.core.app.NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(trackName)
                .setContentText(contentText)
                .setContentIntent(contentIntent)
                // (only a service that runs hears of it)
                .setDeleteIntent(net.sourceforge.servestream.utils.Compat.broadcast(this, 5,
                        new Intent(CARD_GONE_ACTION).setPackage(getPackageName()), 0))
                .setWhen(0)
                .setSmallIcon(R.drawable.ic_notification)
                .setLargeIcon(BitmapFactory.decodeResource(getResources(), R.drawable.albumart_mp_unknown_expanded));
                //.setColor(Color.BLACK);

        Bitmap stationImage = net.sourceforge.servestream.utils.StationImages.forPlaying(this, getMediaUri(), getTrackName());
        if (stationImage != null) {
            builder.setLargeIcon(stationImage);
        }

        int trackId = getTrackId();
        if (stationImage == null && mPreferences.getBoolean(PreferenceConstants.RETRIEVE_ALBUM_ART, false) && trackId != -1) {
            Bitmap bitmap = getAlbumArt(true);
            if (bitmap != null) {
                builder.setLargeIcon(bitmap);
            }
        }

        builder.addAction(createPendingIntent(android.R.drawable.ic_media_previous, "Previous", 0, CMDPREVIOUS));

        if (updateNotification) {
            if (isPlaying()) {
                builder.addAction(createPendingIntent(android.R.drawable.ic_media_pause, "Play", 1, CMDTOGGLEPAUSE));
            } else {
                builder.addAction(createPendingIntent(android.R.drawable.ic_media_play, "Pause", 1, CMDTOGGLEPAUSE));
            }
        } else {
            builder.addAction(createPendingIntent(android.R.drawable.ic_media_pause, "Play", 1, CMDTOGGLEPAUSE));
        }

        builder.addAction(createPendingIntent(android.R.drawable.ic_media_next, "Next", 2, CMDNEXT));

        if (isRecording()) {
            builder.addAction(createPendingIntent(R.drawable.ic_stop_recording, getString(R.string.recording_stop),
                    4, CMDSTOPRECORDING));
        } else if (isKeeping()) {
            builder.addAction(createPendingIntent(R.drawable.ic_stop_recording, getString(R.string.stop),
                    3, CMDSTOP));
        }

        style.setShowActionsInCompactView(0,1,2);

        builder.setStyle(style);

        if (!updateNotification || isKeeping()) { // (then the service gets its second job, see enterForeground)
            try {
                enterForeground(builder.build());
            } catch (RuntimeException e) {
                Log.w(LOGTAG, "startForeground not allowed now", e);
                ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE))
                        .notify(PLAYBACKSERVICE_STATUS, builder.build());
            }
        } else {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            notificationManager.notify(PLAYBACKSERVICE_STATUS, builder.build());
        }
    }

    /**
     * Android 15 and later take a service that only plays media out of the foreground ten minutes
     * after its player was paused, and then end it. A recording goes on while the player is paused
     * (or while another app plays), and so does a broadcast that is kept for a time shift: for that
     * time the service has a second job of its own.
     */
    private void enterForeground(android.app.Notification card) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(PLAYBACKSERVICE_STATUS, card);
            return;
        }
        int player = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (isRecording() || isKeeping())) {
            try {
                startForeground(PLAYBACKSERVICE_STATUS, card,
                        player | android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                return;
            } catch (RuntimeException e) {
                Log.w(LOGTAG, "this phone does not take the recorder as a second job", e);
            }
        }
        startForeground(PLAYBACKSERVICE_STATUS, card, player);
    }

    private androidx.core.app.NotificationCompat.Action createPendingIntent(int icon, String title, int requestCode, String command) {
        Intent intent = new Intent(this, MediaPlaybackService.class);
        intent.setAction(MediaPlaybackService.SERVICECMD);
        intent.putExtra(MediaPlaybackService.CMDNOTIF, requestCode);
        intent.putExtra(MediaPlaybackService.CMDNAME, command);
        PendingIntent pendingIntent = net.sourceforge.servestream.utils.Compat.service(this, requestCode, intent, 0);

        return new androidx.core.app.NotificationCompat.Action.Builder(icon, title, pendingIntent).build();
    }

    private PendingIntent createPendingIntent(int requestCode, String command) {
        Intent intent = new Intent(this, MediaPlaybackService.class);
        intent.setAction(MediaPlaybackService.SERVICECMD);
        intent.putExtra(MediaPlaybackService.CMDNOTIF, requestCode);
        intent.putExtra(MediaPlaybackService.CMDNAME, command);
		return net.sourceforge.servestream.utils.Compat.service(this, requestCode, intent, 0);
    }
    
    private void stop(boolean remove_status_icon) {
        mMediaplayerHandler.removeMessages(RECONNECT_LIVE_STREAM);
        if (mPlayer.isInitialized()) {
            mPlayer.stop();
        }
        mFileToPlay = null;
        if (mCursor != null) {
            mCursor.close();
            mCursor = null;
        }
        if (remove_status_icon) {
            gotoIdleState();
        } else {
            stopForeground(false);
        }
        if (remove_status_icon) {
            mIsSupposedToBePlaying = false;
            updateWakeLock();
        }
    }

    /**
     * Stops playback.
     */
    public void stop() {
        stopRecording();
        stop(true);
    }

    /**
     * Pauses playback (call play() to resume)
     */
    public void pause(boolean remove_status_icon) {
        synchronized(this) {
            mMediaplayerHandler.removeMessages(FADEUP);
            mMediaplayerHandler.removeMessages(RECONNECT_LIVE_STREAM);
            if (isPlaying()) {
                mPausedAt = position();
                mPausedId = getAudioId();
                mPlayer.pause();
                mIsSupposedToBePlaying = false;
                updateWakeLock();
                if (isKeeping()) {
                    showKeeping();
                } else if (mKeepForegroundOnPause || isRecording()) {
                    // a recording goes on while the player is paused and needs the service in the foreground
                    updateNotification(true);
                } else if (remove_status_icon) {
                    gotoIdleState();
                } else {
                    stopForeground(false);
                }
                notifyChange(PLAYSTATE_CHANGED);
            }
            mPausedByConnectivityReceiver = false;
        }
    }

    /** Returns whether something is currently playing
     *
     * @return true if something is playing (or will be playing shortly, in case
     * we're currently transitioning between tracks), false if not.
     */
    public boolean isPlaying() {
        return mIsSupposedToBePlaying;
    }

    /*
      Desired behavior for prev/next/shuffle:

      - NEXT will move to the next track in the list when not shuffling, and to
        a track randomly picked from the not-yet-played tracks when shuffling.
        If all tracks have already been played, pick from the full set, but
        avoid picking the previously played track if possible.
      - when shuffling, PREV will go to the previously played track. Hitting PREV
        again will go to the track played before that, etc. When the start of the
        history has been reached, PREV is a no-op.
        When not shuffling, PREV will go to the sequentially previous track (the
        difference with the shuffle-case is mainly that when not shuffling, the
        user can back up to tracks that are not in the history).

        Example:
        When playing an album with 10 tracks from the start, and enabling shuffle
        while playing track 5, the remaining tracks (6-10) will be shuffled, e.g.
        the final play order might be 1-2-3-4-5-8-10-6-9-7.
        When hitting 'prev' 8 times while playing track 7 in this example, the
        user will go to tracks 9-6-10-8-5-4-3-2. If the user then hits 'next',
        a random track will be picked again. If at any time user disables shuffling
        the next/previous track will be picked in sequential order again.
     */

    public void prev() {
        synchronized (this) {
            if (mPlayListLen <= 0) {
                Log.d(LOGTAG, "No play queue");
                return;
            }
        	
            if (mShuffleMode == SHUFFLE_ON) {
                // go to previously-played track and remove it from the history
                int histsize = mHistory.size();
                if (histsize == 0) {
                    // prev is a no-op
                    return;
                }
                Integer pos = mHistory.remove(histsize - 1);
                mPlayPos = pos.intValue();
            } else {
                if (mPlayPos > 0) {
                    mPlayPos--;
                } else {
                    mPlayPos = mPlayListLen - 1;
                }
            }
            stop(false);
            openCurrentAndNext();
            notifyChange(META_CHANGED);
        }
    }

    /**
     * Get the next position to play. Note that this may actually modify mPlayPos
     * if playback is in SHUFFLE_AUTO mode and the shuffle list window needed to
     * be adjusted. Either way, the return value is the next value that should be
     * assigned to mPlayPos;
     */
    private int getNextPosition(boolean force) {
        if (mRepeatMode == REPEAT_CURRENT) {
            if (mPlayPos < 0) return 0;
            return mPlayPos;
        } else if (mShuffleMode == SHUFFLE_ON) {
            // Pick random next track from the not-yet-played ones
            // TODO: make it work right after adding/removing items in the queue.

            // Store the current file in the history, but keep the history at a
            // reasonable size
            if (mPlayPos >= 0) {
                mHistory.add(mPlayPos);
            }
            if (mHistory.size() > MAX_HISTORY_SIZE) {
                mHistory.removeElementAt(0);
            }

            int numTracks = mPlayListLen;
            int[] tracks = new int[numTracks];
            for (int i=0;i < numTracks; i++) {
                tracks[i] = i;
            }

            int numHistory = mHistory.size();
            int numUnplayed = numTracks;
            for (int i=0;i < numHistory; i++) {
                int idx = mHistory.get(i).intValue();
                if (idx < numTracks && tracks[idx] >= 0) {
                    numUnplayed--;
                    tracks[idx] = -1;
                }
            }

            // 'numUnplayed' now indicates how many tracks have not yet
            // been played, and 'tracks' contains the indices of those
            // tracks.
            if (numUnplayed <=0) {
                // everything's already been played
                if (mRepeatMode == REPEAT_ALL || force) {
                    //pick from full set
                    numUnplayed = numTracks;
                    for (int i=0;i < numTracks; i++) {
                        tracks[i] = i;
                    }
                } else {
                    // all done
                    return -1;
                }
            }
            int skip = mRand.nextInt(numUnplayed);
            int cnt = -1;
            while (true) {
                while (tracks[++cnt] < 0)
                    ;
                skip--;
                if (skip < 0) {
                    break;
                }
            }
            return cnt;
        } else {
            if (mPlayPos >= mPlayListLen - 1) {
                // we're at the end of the list
                if (mRepeatMode == REPEAT_NONE && !force) {
                    // all done
                    return -1;
                } else if (mRepeatMode == REPEAT_ALL || force) {
                    return 0;
                }
                return -1;
            } else {
                return mPlayPos + 1;
            }
        }
    }

    public void gotoNext(boolean force) {
        synchronized (this) {
            if (mPlayListLen <= 0) {
                Log.d(LOGTAG, "No play queue");
                return;
            }

            int pos = getNextPosition(force);
            if (pos < 0) {
                gotoIdleState();
                if (mIsSupposedToBePlaying) {
                    mIsSupposedToBePlaying = false;
                    updateWakeLock();
                    notifyChange(PLAYSTATE_CHANGED);
                }
                return;
            }
            mPlayPos = pos;
            stop(false);
            mPlayPos = pos;
            openCurrentAndNext();
            notifyChange(META_CHANGED);
        }
    }
    
    private void gotoIdleState() {
        if (isKeeping()) {
            // paused, and the broadcast goes on where it was (letGo() ends that)
            mDelayedStopHandler.removeCallbacksAndMessages(null);
            return;
        }
        if (isRecording()) {
            // the recording keeps the service in the foreground; it goes idle when the file is closed
            mDelayedStopHandler.removeCallbacksAndMessages(null);
            return;
        }
        mDelayedStopHandler.removeCallbacksAndMessages(null);
        Message msg = mDelayedStopHandler.obtainMessage();
        mDelayedStopHandler.sendMessageDelayed(msg, IDLE_DELAY);
        stopForeground(true);
    }
    
    // A simple variation of Random that makes sure that the
    // value it returns is not equal to the value it returned
    // previously, unless the interval is 1.
    private static class Shuffler {
        private int mPrevious;
        private Random mRandom = new Random();
        public int nextInt(int interval) {
            int ret;
            do {
                ret = mRandom.nextInt(interval);
            } while (ret == mPrevious && interval > 1);
            mPrevious = ret;
            return ret;
        }
    };

    /**
     * Removes the range of tracks specified from the play list. If a file within the range is
     * the file currently being played, playback will move to the next file after the
     * range. 
     * @param first The first file to be removed
     * @param last The last file to be removed
     * @return the number of tracks deleted
     */
    public int removeTracks(int first, int last) {
        int numremoved = removeTracksInternal(first, last);
        if (numremoved > 0) {
            notifyChange(QUEUE_CHANGED);
        }
        return numremoved;
    }
    
    private int removeTracksInternal(int first, int last) {
        synchronized (this) {
            if (last < first) return 0;
            if (first < 0) first = 0;
            if (last >= mPlayListLen) last = mPlayListLen - 1;

            boolean gotonext = false;
            if (first <= mPlayPos && mPlayPos <= last) {
                mPlayPos = first;
                gotonext = true;
            } else if (mPlayPos > last) {
                mPlayPos -= (last - first + 1);
            }
            int num = mPlayListLen - last - 1;
            for (int i = 0; i < num; i++) {
                mPlayList[first + i] = mPlayList[last + 1 + i];
            }
            mPlayListLen -= last - first + 1;
            
            if (gotonext) {
                if (mPlayListLen == 0) {
                    stop(true);
                    mPlayPos = -1;
                    if (mCursor != null) {
                        mCursor.close();
                        mCursor = null;
                    }
                } else {
                    if (mPlayPos >= mPlayListLen) {
                        mPlayPos = 0;
                    }
                    boolean wasPlaying = isPlaying();
                    stop(false);
                    openCurrentAndNext();
                    if (wasPlaying) {
                        play();
                    }
                }
                notifyChange(META_CHANGED);
            }
            return last - first + 1;
        }
    }
    
    /**
     * Removes all instances of the track with the given id
     * from the playlist.
     * @param id The id to be removed
     * @return how many instances of the track were removed
     */
    public int removeTrack(long id) {
        int numremoved = 0;
        synchronized (this) {
            for (int i = 0; i < mPlayListLen; i++) {
                if (mPlayList[i] == id) {
                    numremoved += removeTracksInternal(i, i);
                    i--;
                }
            }
        }
        if (numremoved > 0) {
            notifyChange(QUEUE_CHANGED);
        }
        return numremoved;
    }
    
    public void setShuffleMode(int shufflemode) {
        synchronized(this) {
            if (mShuffleMode == shufflemode && mPlayListLen > 0) {
                return;
            }
            mShuffleMode = shufflemode;
            saveQueue(false);
        }
    }
    public int getShuffleMode() {
        return mShuffleMode;
    }
    
    public void setRepeatMode(int repeatmode) {
        synchronized(this) {
            mRepeatMode = repeatmode;
            setNextTrack();
            saveQueue(false);
        }
    }
    public int getRepeatMode() {
        return mRepeatMode;
    }

    public int getMediaMountedCount() {
        return mMediaMountedCount;
    }

    /**
     * Returns the path of the currently playing file, or null if
     * no file is currently playing.
     */
    public String getPath() {
        return mFileToPlay;
    }
    
    /**
     * Returns the rowid of the currently playing file, or -1 if
     * no file is currently playing.
     */
    public long getAudioId() {
        synchronized (this) {
            if (mPlayPos >= 0 && mPlayer.isInitialized()) {
                return mPlayList[mPlayPos];
            }
        }
        return -1;
    }
    
    /**
     * Returns the position in the queue 
     * @return the position in the queue
     */
    public int getQueuePosition() {
        synchronized(this) {
            return mPlayPos;
        }
    }
    
    /**
     * Starts playing the track at the given position in the queue.
     * @param pos The position in the queue of the track that will be played.
     */
    public void setQueuePosition(int pos) {
        synchronized(this) {
            stop(false);
            mPlayPos = pos;
            openCurrentAndNext();
            notifyChange(META_CHANGED);
        }
    }

    public String getArtistName() {
        synchronized(this) {
            if (mCursor == null) {
                return null;
            }
            return mCursor.getString(mCursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST));
        }
    }
    
    public long getArtistId() {
        synchronized (this) {
            if (mCursor == null) {
                return -1;
            }
            return mCursor.getLong(mCursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST_ID));
        }
    }

    public String getAlbumName() {
        synchronized (this) {
            if (mCursor == null) {
                return null;
            }
            return mCursor.getString(mCursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM));
        }
    }

    public long getAlbumId() {
        synchronized (this) {
            if (mCursor == null) {
                return -1;
            }
            return mCursor.getLong(mCursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID));
        }
    }

    public String getTrackName() {
        String title;
        String uri;
        synchronized (this) {
            if (mCursor == null) {
                return null;
            }
            title = mCursor.getString(mCursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE));
            uri = mCursor.getString(mCursor.getColumnIndexOrThrow(Media.MediaColumns.URI));
        }
        // Streams have no title of their own: show the name the user saved.
        if (title == null || title.length() == 0 || title.equals(Media.UNKNOWN_STRING) || title.equals(uri)) {
            String name = getStationName(uri);
            if (name != null) {
                return name;
            }
        }
        return title;
    }

    private String mStationUri;
    private String mStationName;

    private synchronized String getStationName(String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.equals(mStationUri)) {
            return mStationName;
        }
        String name = null;
        net.sourceforge.servestream.database.StreamDatabase db = null;
        try {
            db = new net.sourceforge.servestream.database.StreamDatabase(this);
            android.net.Uri target = android.net.Uri.parse(uri);
            for (net.sourceforge.servestream.bean.UriBean bean : db.getUris()) {
                String nick = bean.getNickname();
                if (nick != null && nick.trim().length() > 0 && sameStream(bean.getUri(), target)) {
                    name = nick.trim();
                    break;
                }
            }
        } catch (Exception e) {
            Log.w(LOGTAG, "station name lookup failed", e);
        } finally {
            if (db != null) {
                db.close();
            }
        }
        mStationUri = uri;
        mStationName = name;
        return name;
    }

    private static int effectivePort(android.net.Uri u) {
        int port = u.getPort();
        if (port != -1) return port;
        String s = u.getScheme();
        if ("https".equalsIgnoreCase(s)) return 443;
        if ("http".equalsIgnoreCase(s)) return 80;
        return -1;
    }

    private static String normPath(String p) {
        if (p == null || p.length() == 0) return "/";
        return p;
    }

    private static boolean sameStream(android.net.Uri a, android.net.Uri b) {
        if (a == null || b == null) return false;
        return a.getScheme() != null && a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b)
                && normPath(a.getPath()).equals(normPath(b.getPath()))
                && String.valueOf(a.getQuery()).equals(String.valueOf(b.getQuery()));
    }

    public int getDuration() {
    	synchronized(this) {
    		if (mCursor == null) {
    		    return -1;
    		}
    		
    		return mCursor.getInt(mCursor.getColumnIndexOrThrow(Media.MediaColumns.DURATION));
    	}
    }
    
    public Bitmap getAlbumArt(boolean small) {
    	synchronized(this) {
    		if (mCursor == null) {
    		    return null;
    		}
    		
    		if (small) {
    			return mNotificationImageFetcher.loadImage(getTrackId());
    		} else {
    			return mLockScreenImageFetcher.loadImage(getTrackId());
    		}
    	}
    }
    
    /**
     * Returns the duration of the file in milliseconds.
     * Currently this method returns -1 for the duration of MIDI files.
     */
    public long duration() {
        if (mPlayer.isInitialized()) {
            return mPlayer.duration();
        }
        return -1;
    }

    /**
     * Returns the current playback position in milliseconds
     */
    public long position() {
        if (mPlayer.isInitialized()) {
            return mPlayer.position();
        }
        return -1;
    }

    /**
     * Seeks to the position specified.
     *
     * @param pos The position to seek to, in milliseconds
     */
    public long seek(long pos) {
        if (mPlayer.isInitialized()) {
            if (pos < 0) pos = 0;
            if (pos > mPlayer.duration()) pos = mPlayer.duration();
            return mPlayer.seek(pos);
        }
        return -1;
    }

    /**
     * Sets the audio session ID.
     *
     * @param sessionId: the audio session ID.
     */
    public void setAudioSessionId(int sessionId) {
        synchronized (this) {
            mPlayer.setAudioSessionId(sessionId);
        }
    }

    /**
     * Returns the audio session ID.
     */
    public int getAudioSessionId() {
        synchronized (this) {
            return mPlayer.getAudioSessionId();
        }
    }

    /*
     * By making this a static class with a WeakReference to the Service, we
     * ensure that the Service can be GCd even when the system process still
     * has a remote reference to the stub.
     */
    static class ServiceStub extends IMediaPlaybackService.Stub {
        WeakReference<MediaPlaybackService> mService;
        
        ServiceStub(MediaPlaybackService service) {
            mService = new WeakReference<MediaPlaybackService>(service);
        }

        // The service is exported for Android Auto; its own control interface stays app-only.
        @Override
        public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
                throws android.os.RemoteException {
            if (android.os.Binder.getCallingUid() != android.os.Process.myUid()) {
                throw new SecurityException("not allowed");
            }
            return super.onTransact(code, data, reply, flags);
        }

        public void openFile(String path)
        {
            mService.get().open(path);
        }
        public void open(long [] list, int position) {
            mService.get().open(list, position);
        }
        public int getQueuePosition() {
            return mService.get().getQueuePosition();
        }
        public void setQueuePosition(int index) {
            mService.get().setQueuePosition(index);
        }
        public boolean isPlaying() {
            return mService.get().isPlaying();
        }
        public void stop() {
            mService.get().stop();
        }
        public void pause() {
            mService.get().pause(true);
        }
        public void play() {
            mService.get().play();
        }
        public void prev() {
            mService.get().prev();
        }
        public void next() {
            mService.get().gotoNext(true);
        }
        public boolean switchStation(int direction) {
            return mService.get().switchStation(direction);
        }
        public boolean canSwitchStation() {
            return mService.get().canSwitchStation();
        }
        public boolean playStation(int number) {
            return mService.get().playStation(number);
        }
        public boolean canRecord() {
            return mService.get().canRecord();
        }
        public void startRecording() {
            mService.get().startRecording();
        }
        public void stopRecording() {
            mService.get().stopRecording();
        }
        public boolean canShift() {
            return mService.get().canShift();
        }
        public long shiftBehind() {
            return mService.get().shiftBehind();
        }
        public long shiftLimit() {
            return mService.get().shiftLimit();
        }
        public void shiftTo(long ms) {
            mService.get().shiftTo(ms);
        }
        public void letGo() {
            mService.get().letGo();
        }
        public boolean isRecording() {
            return mService.get().isRecording();
        }
        public long getRecordingStart() {
            return mService.get().getRecordingStart();
        }
        public String getTrackName() {
            return mService.get().getTrackName();
        }
        public String getAlbumName() {
            return mService.get().getAlbumName();
        }
        public long getAlbumId() {
            return mService.get().getAlbumId();
        }
        public String getArtistName() {
            return mService.get().getArtistName();
        }
        public long getArtistId() {
            return mService.get().getArtistId();
        }
        public void enqueue(long [] list , int action) {
            mService.get().enqueue(list, action);
        }
        public long [] getQueue() {
            return mService.get().getQueue();
        }
        public void moveQueueItem(int from, int to) {
            mService.get().moveQueueItem(from, to);
        }
        public String getPath() {
            return mService.get().getPath();
        }
        public long getAudioId() {
            return mService.get().getAudioId();
        }
        public long position() {
            return mService.get().position();
        }
        public long duration() {
            return mService.get().duration();
        }
        public long seek(long pos) {
            return mService.get().seek(pos);
        }
        public void setShuffleMode(int shufflemode) {
            mService.get().setShuffleMode(shufflemode);
        }
        public int getShuffleMode() {
            return mService.get().getShuffleMode();
        }
        public int removeTracks(int first, int last) {
            return mService.get().removeTracks(first, last);
        }
        public int removeTrack(long id) {
            return mService.get().removeTrack(id);
        }
        public void setRepeatMode(int repeatmode) {
            mService.get().setRepeatMode(repeatmode);
        }
        public int getRepeatMode() {
            return mService.get().getRepeatMode();
        }
        public int getAudioSessionId() {
            return mService.get().getAudioSessionId();
        }
        
        // new
        public String getTrackNumber() {
        	return mService.get().getTrackNumber();
        }
        public int getTrackId() {
        	return mService.get().getTrackId();
        }
        public String getMediaUri() {
        	return mService.get().getMediaUri();
        }
        public void setSleepTimerMode(int sleepmode) {
        	mService.get().setSleepTimerMode(sleepmode);
        }
        public int getSleepTimerMode() {
        	return mService.get().getSleepTimerMode();
        }
    }

    @Override
    public void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        writer.println("" + mPlayListLen + " items in queue, currently at index " + mPlayPos);
        writer.println("Currently loaded:");
        writer.println(getArtistName());
        writer.println(getAlbumName());
        writer.println(getTrackName());
        writer.println(getPath());
        writer.println("playing: " + mIsSupposedToBePlaying);
        // TODO fix this!
        //writer.println("actual: " + mPlayer.mCurrentMediaPlayer.isPlaying());
        writer.println("shuffle mode: " + mShuffleMode);
    }

    private final IBinder mBinder = new ServiceStub(this);
    
    public String getTrackNumber() {
    	synchronized (this) {
    		return ((mPlayPos + 1) + " / " + mPlayListLen);
    	}
    }
    
    public int getTrackId() {
    	synchronized(this) {
            if (mCursor == null) {
                return -1;
            }
            return mCursor.getInt(mCursor.getColumnIndexOrThrow(Media.MediaColumns._ID));
        }
    }
    
    public String getMediaUri() {
        synchronized(this) {
            if (mCursor == null) {
                return null;
            }
            return mCursor.getString(mCursor.getColumnIndexOrThrow(Media.MediaColumns.URI));
        }
    }
    
    private int mSleepTimerMode = SLEEP_TIMER_OFF;
    
    private Handler mSleepTimerHandler = new Handler() {
    	@Override
    	public void handleMessage(Message msg) {
    		Log.v(LOGTAG, "mSleepTimerHandler called");
    		stop();
    	}
    };
    
    public void setSleepTimerMode(int minutes) {
    	synchronized(this) {
    		mSleepTimerHandler.removeCallbacksAndMessages(null);
    	
    		if (minutes != SLEEP_TIMER_OFF) {
    			Message msg = mSleepTimerHandler.obtainMessage();
    			mSleepTimerHandler.sendMessageDelayed(msg, minutes * 60000);
    		}
    		
    		mSleepTimerMode = minutes;
    	}
    }
    
    public int getSleepTimerMode() {
    	return mSleepTimerMode;
    }
    
    @Override
	public synchronized void onMetadataParsed(long id, Metadata metadata) {
    	if (updateMetadata(id, metadata) > 0) {
    		notifyChange(META_RETRIEVED);
    	}
    	
		if (mPlayList == null || id != mPlayList[mPlayPos]) {
			return;
		}
		
    	Cursor cursor;
    	Cursor tempCursor;
    	
    	if (mCursor == null) {
    		return;
    	}
    	
        cursor = getContentResolver().query(
                Media.MediaColumns.CONTENT_URI,
                mCursorCols, "_id=" + id , null, null);
        
        if (cursor != null) {
        	cursor.moveToFirst();
        	tempCursor = mCursor;
        	tempCursor.close();
        	mCursor = cursor;
        	
            notifyChange(META_CHANGED);
            notifyChange(ART_CHANGED);
            //MusicUtils.clearNotificationArtCache();
            updateNotification(true);
        }
    }
    
    private int updateMetadata(long id, Metadata metadata) {
		int rows = 0;
		
		// Form an array specifying which columns to return. 
		ContentValues values = new ContentValues();
		values.put(Media.MediaColumns.TITLE, validateAttribute(metadata.getString(Metadata.METADATA_KEY_TITLE)));
		values.put(Media.MediaColumns.ALBUM, validateAttribute(metadata.getString(Metadata.METADATA_KEY_ALBUM)));
		values.put(Media.MediaColumns.ARTIST, validateAttribute(metadata.getString(Metadata.METADATA_KEY_ARTIST)));
		values.put(Media.MediaColumns.DURATION, convertToInteger(metadata.getString(Metadata.METADATA_KEY_DURATION)));
		
		if (metadata.getByteArray(Metadata.METADATA_KEY_ARTWORK) != null) {
			values.put(Media.MediaColumns.ARTWORK, metadata.getByteArray(Metadata.METADATA_KEY_ARTWORK));
		}
		
		// Get the base URI for the Media Files table in the Media content provider.
        Uri mediaFile = ContentUris.withAppendedId(Media.MediaColumns.CONTENT_URI, id);
		
		// Execute the update.
		rows = getContentResolver().update(mediaFile, 
				values, 
				null,
				null);
	
		// return the number of rows updated.
		return rows;
	}
    
    private String validateAttribute(String attribute) {
		if (attribute == null) {
			return Media.UNKNOWN_STRING;
		}
		
		return attribute.trim();
	}
	
	private int convertToInteger(String attribute) {
		int integerAttribute = Media.UNKNOWN_INTEGER;
		
		String validatedAttribute = validateAttribute(attribute);
		
		if (!validatedAttribute.equals(Media.UNKNOWN_STRING)) {
			try {
				integerAttribute = Integer.valueOf(validatedAttribute);
			} catch(NumberFormatException e) {
				// there was a problem converting the string
			}
		}
		
		return integerAttribute;
	}
    
    private Handler mDelayedPlaybackHandler = new Handler() {
        @Override
        public void handleMessage(Message msg) {
            gotoNext(false);
            notifyChange(META_CHANGED);
        }
    };
	
	private void handleError() {
    	if (!mPlayer.isInitialized()) {
            Intent i = new Intent(STOP_DIALOG);
            sendBroadcast(i);
            
            boolean offline = isNetworkStream() && !isNetworkConnected();
            stop(true);
            mOpenFailedCounter++;
            
            if (mPlayListLen > 1) {
            	if (mOpenFailedCounter == mPlayListLen) {
            		mOpenFailedCounter = 0;
            	} else {
            		mDelayedPlaybackHandler.sendEmptyMessageDelayed(0, 2500);
            	}
            }
            
            if (!mQuietMode) {
            	Toast.makeText(this, offline ? R.string.no_internet_message : R.string.playback_failed, Toast.LENGTH_SHORT).show();
            }
            
            Log.d(LOGTAG, "Failed to open file for playback");
        } else {
        	mOpenFailedCounter = 0;
        }
    }

	@Override
	public void onMusicRetrieverPrepared(String action, UriBean uri, long[] list) {
		if (action.equals(DetermineActionTask.URL_ACTION_PLAY)) {
			open(list, 0);
		}
	}
}
