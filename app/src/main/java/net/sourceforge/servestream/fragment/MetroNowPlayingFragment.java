package net.sourceforge.servestream.fragment;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.NowPlayingActivity;
import net.sourceforge.servestream.activity.PlayerExtras;
import net.sourceforge.servestream.activity.ShiftBar;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StationImages;
import net.sourceforge.servestream.widgets.MetroNowPlayingLayout;

/**
 * Metro panorama "now playing" section (Windows Phone Xbox Music look).
 * Drives the playback service directly, like the mini controller does; the
 * full player screen (MediaPlayerActivity) is untouched. What it shows is asked
 * of the service, never kept: turning or folding the phone, another window size or
 * another theme build the page anew and do not touch what plays. Where the parts
 * stand is the business of MetroNowPlayingLayout.
 * Live radio (no known length) shows the time listened, a bar that is at its
 * end, and LIVE, never a made-up remaining time. With the time shift on the
 * bar can be moved (ShiftBar).
 */
public class MetroNowPlayingFragment extends Fragment {

    public static final String TAG = "metro_sec_now";

    private MetroNowPlayingLayout mPage;
    private TextView mBy, mElapsed, mRemaining, mQueuePos;
    private ImageButton mPlay, mShuffle, mRepeat;
    private SeekBar mSeek;
    private ShiftBar mShift;
    private boolean mDragging;
    private String mArtUri;
    private PlayerExtras mExtras;
    private long mResumed;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        public void run() {
            // The player answers a moment after the page has opened. Until then the page is empty:
            // "nothing playing" for half a second after each turn of the phone would be wrong.
            boolean waiting = MusicUtils.sService == null && SystemClock.elapsedRealtime() - mResumed < 2000;
            if (!waiting) refresh();
            mHandler.postDelayed(this, waiting ? 50 : 500);
        }
    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.fragment_metro_now_playing, container, false);
        mPage = (MetroNowPlayingLayout) v;
        mBy = v.findViewById(R.id.metro_np_by);
        mElapsed = v.findViewById(R.id.metro_np_elapsed);
        mRemaining = v.findViewById(R.id.metro_np_remaining);
        mQueuePos = v.findViewById(R.id.metro_np_queue_pos);
        mSeek = v.findViewById(R.id.metro_np_seek);
        mShift = new ShiftBar(mSeek, mElapsed, (TextView) v.findViewById(R.id.metro_np_live), true);
        mPlay = v.findViewById(R.id.metro_np_play);
        mShuffle = v.findViewById(R.id.metro_np_shuffle);
        mRepeat = v.findViewById(R.id.metro_np_repeat);
        // previous station / record / next station
        mExtras = new PlayerExtras(getActivity(), (ImageButton) v.findViewById(R.id.prev_station_button),
                (ImageButton) v.findViewById(R.id.record_button), (ImageButton) v.findViewById(R.id.next_station_button),
                (TextView) v.findViewById(R.id.record_label));

        mPlay.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                IMediaPlaybackService s = MusicUtils.sService;
                if (s == null) return;
                try {
                    if (s.isPlaying()) s.pause(); else s.play();
                } catch (Exception ignored) {
                }
                refresh();
            }
        });
        v.findViewById(R.id.metro_np_prev).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                try {
                    if (MusicUtils.sService != null) MusicUtils.sService.prev();
                } catch (Exception ignored) {
                }
            }
        });
        v.findViewById(R.id.metro_np_next).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                try {
                    if (MusicUtils.sService != null) MusicUtils.sService.next();
                } catch (Exception ignored) {
                }
            }
        });
        mShuffle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                try {
                    IMediaPlaybackService s = MusicUtils.sService;
                    if (s == null) return;
                    s.setShuffleMode(s.getShuffleMode() == MediaPlaybackService.SHUFFLE_NONE
                            ? MediaPlaybackService.SHUFFLE_ON : MediaPlaybackService.SHUFFLE_NONE);
                    view.announceForAccessibility(getString(s.getShuffleMode() == MediaPlaybackService.SHUFFLE_NONE
                            ? R.string.shuffle_off_notif : R.string.shuffle_on_notif));
                } catch (Exception ignored) {
                }
                refresh();
            }
        });
        mRepeat.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                try {
                    IMediaPlaybackService s = MusicUtils.sService;
                    if (s == null) return;
                    int mode = s.getRepeatMode();
                    // off -> all -> current -> off, as on the player screen
                    int next = mode == MediaPlaybackService.REPEAT_NONE ? MediaPlaybackService.REPEAT_ALL
                            : mode == MediaPlaybackService.REPEAT_ALL ? MediaPlaybackService.REPEAT_CURRENT
                            : MediaPlaybackService.REPEAT_NONE;
                    s.setRepeatMode(next);
                    view.announceForAccessibility(getString(repeatText(next)));
                } catch (Exception ignored) {
                }
                refresh();
            }
        });
        v.findViewById(R.id.metro_np_queue).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                startActivity(new Intent(getActivity(), NowPlayingActivity.class));
            }
        });
        mSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && mShift.isActive()) {
                    mShift.onProgress(progress);
                } else if (fromUser && !mDragging) {
                    seek(bar); // a key, not a finger
                }
            }
            public void onStartTrackingTouch(SeekBar bar) {
                mDragging = true;
                if (mShift.isActive()) {
                    mShift.onStart();
                }
            }
            public void onStopTrackingTouch(SeekBar bar) {
                mDragging = false;
                if (mShift.isActive()) {
                    mShift.onStop();
                } else {
                    seek(bar);
                }
            }
        });
        return v;
    }

    private static void seek(SeekBar bar) {
        try {
            IMediaPlaybackService s = MusicUtils.sService;
            if (s != null && s.duration() > 0) s.seek(s.duration() * bar.getProgress() / 1000);
        } catch (Exception ignored) {
        }
    }

    private static int repeatText(int mode) {
        return mode == MediaPlaybackService.REPEAT_ALL ? R.string.repeat_all_notif
                : mode == MediaPlaybackService.REPEAT_CURRENT ? R.string.repeat_current_notif
                : R.string.repeat_off_notif;
    }

    @Override
    public void onResume() {
        super.onResume();
        mArtUri = null;
        mResumed = SystemClock.elapsedRealtime();
        if (mExtras != null) {
            mExtras.onStart();
        }
        mHandler.post(mRefresh);
    }

    @Override
    public void onPause() {
        super.onPause();
        mHandler.removeCallbacks(mRefresh);
        if (mExtras != null) {
            mExtras.onStop();
        }
    }

    private void refresh() {
        if (mPage == null || getActivity() == null) return;
        IMediaPlaybackService s = MusicUtils.sService;
        if (mExtras != null) {
            mExtras.setService(s);
        }
        String path = null, title = null, artist = null, uri = null;
        boolean playing = false;
        long pos = 0, dur = 0;
        int shuffle = 0, repeat = 0, qpos = 0, qlen = 0;
        try {
            if (s != null) {
                path = s.getPath();
                if (path != null) {
                    title = s.getTrackName();
                    artist = s.getArtistName();
                    uri = s.getMediaUri();
                    playing = s.isPlaying();
                    pos = s.position();
                    dur = s.duration();
                    shuffle = s.getShuffleMode();
                    repeat = s.getRepeatMode();
                    qpos = s.getQueuePosition();
                    long[] q = s.getQueue();
                    qlen = q == null ? 0 : q.length;
                }
            }
        } catch (Exception ignored) {
            path = null;
        }
        boolean active = path != null;
        mPage.setName(active ? (title != null && title.trim().length() > 0 ? title.trim().replaceAll("\\s+", " ") : path)
                : getString(R.string.metro_tile_now_playing_none));
        say(mBy, active ? (artist != null && artist.length() > 0 && !"<unknown>".equals(artist)
                ? getString(R.string.metro_by, artist) : "") : getString(R.string.metro_np_hint));
        // (an empty line takes no room)
        mBy.setVisibility(mBy.length() == 0 ? View.GONE : View.VISIBLE);

        show(mPlay, playing ? R.drawable.metro_pause_line : R.drawable.metro_play_line, playing ? R.string.pause : R.string.play);
        mPlay.setEnabled(active);
        mPlay.setAlpha(active ? 1f : 0.4f);

        // what is on is said by a frame and a bold sign, not by a colour
        boolean shuffled = shuffle != MediaPlaybackService.SHUFFLE_NONE;
        show(mShuffle, shuffled ? R.drawable.metro_np_shuffle_on : R.drawable.ic_m3_shuffle,
                shuffled ? R.string.shuffle_on_notif : R.string.shuffle_off_notif);
        show(mRepeat, repeat == MediaPlaybackService.REPEAT_ALL ? R.drawable.metro_np_repeat_on
                : repeat == MediaPlaybackService.REPEAT_CURRENT ? R.drawable.metro_np_repeat_one_on : R.drawable.ic_m3_repeat, repeatText(repeat));

        mSeek.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        String rest = "";
        if (!mShift.refresh(active ? s : null)) {
            if (active && ShiftBar.isBroadcast(s)) {
                mShift.showLive(pos);
            } else {
                mShift.showFile();
                mSeek.setEnabled(active && dur > 0);
                say(mElapsed, active ? MusicUtils.makeTimeString(getActivity(), Math.max(0, pos) / 1000) : "");
                rest = active && dur > 0 ? "-" + MusicUtils.makeTimeString(getActivity(), Math.max(0, dur - pos) / 1000) : "";
                if (!mDragging) mSeek.setProgress(active && dur > 0 ? (int) (1000 * pos / dur) : 0);
            }
        }
        say(mRemaining, rest);
        mRemaining.setVisibility(rest.length() == 0 ? View.GONE : View.VISIBLE);
        say(mQueuePos, active && qlen > 0 ? (qpos + 1) + " / " + qlen : "");

        String key = uri == null ? "" : uri;
        if (!key.equals(mArtUri)) {
            mArtUri = key;
            mPage.setPicture(uri == null ? null : stationPicture(uri, title));
        }
    }

    /** (A text that is set is measured and laid out again, also when it is the same.) */
    private static void say(TextView where, String what) {
        if (!what.contentEquals(where.getText())) {
            where.setText(what);
        }
    }

    /** The sign of a button, and what a screen reader calls it. */
    private void show(ImageButton button, int sign, int name) {
        if (!Integer.valueOf(sign).equals(button.getTag())) {
            button.setTag(sign);
            button.setImageResource(sign);
            button.setContentDescription(getString(name));
        }
    }

    /** Picture of the saved station whose address is being played, or that this recording was made of. */
    private Bitmap stationPicture(String uri, String title) {
        StreamDatabase db = new StreamDatabase(getActivity());
        try {
            for (UriBean u : db.getUris()) {
                try {
                    if (uri.equals(u.getUri().toString()) || uri.equals(u.getScrubbedUri().toString())) {
                        return StationImages.load(getActivity(), u.getId());
                    }
                } catch (Exception ignored) {
                }
            }
        } finally {
            db.close();
        }
        return StationImages.forPlaying(getActivity(), uri, title);
    }
}
