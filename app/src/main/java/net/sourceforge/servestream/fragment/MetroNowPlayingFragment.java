package net.sourceforge.servestream.fragment;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.Guideline;
import androidx.fragment.app.Fragment;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.NowPlayingActivity;
import net.sourceforge.servestream.activity.PlayerExtras;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.utils.MetroWindow;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.StationImages;

/**
 * Metro panorama "now playing" section (Windows Phone Xbox Music look).
 * Drives the playback service directly, like the mini controller does; the
 * full player screen (MediaPlayerActivity) is untouched.
 * Live radio (no known length) shows the time listened, a bar that is at its
 * end, and LIVE, never a made-up remaining time. With the time shift on the
 * bar can be moved (ShiftBar).
 */
public class MetroNowPlayingFragment extends Fragment {

    public static final String TAG = "metro_sec_now";

    private TextView mTitle, mBy, mElapsed, mRemaining, mQueuePos;
    private ImageView mArt;
    private ImageButton mPlay, mShuffle, mRepeat;
    private SeekBar mSeek;
    private net.sourceforge.servestream.activity.ShiftBar mShift;
    private boolean mDragging;
    private String mArtUri;
    private PlayerExtras mExtras;
    private boolean mLow;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        public void run() {
            refresh();
            mHandler.postDelayed(this, 500);
        }
    };

    /**
     * The upright arrangement in a window that is not high enough for it (a small phone, half of a
     * split screen): the round buttons are smaller, for all six to stand in one row, and what can be
     * seen elsewhere gives way to the picture.
     */
    private void compact(View page, ViewGroup transport, MetroWindow window) {
        float dp = getResources().getDisplayMetrics().density;
        for (int i = 0; i < transport.getChildCount(); i++) {
            View button = transport.getChildAt(i);
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) button.getLayoutParams();
            p.width = p.height = Math.round(42 * dp);
            p.setMarginStart(i == 1 ? Math.round(8 * dp) : 0);
            p.setMarginEnd(i == 1 ? Math.round(8 * dp) : 0);
            button.setLayoutParams(p);
            int padding = Math.round(10 * dp);
            button.setPadding(padding, padding, padding, padding);
        }
        page.findViewById(R.id.metro_np_queue_pos).setVisibility(View.GONE);
        if (!mLow) return;
        page.setPadding(page.getPaddingLeft(), Math.round(2 * dp), page.getPaddingRight(), Math.round(8 * dp));
        View time = page.findViewById(R.id.metro_np_time_row);
        time.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        time.setMinimumHeight(Math.round(28 * dp));
        for (int id : new int[] {R.id.metro_np_shuffle, R.id.metro_np_repeat}) {
            ViewGroup.LayoutParams p = page.findViewById(id).getLayoutParams();
            p.width = p.height = Math.round(36 * dp);
        }
        page.findViewById(R.id.metro_np_queue).setVisibility(View.GONE); // (the player has one, too)
        if (window.flat()) {
            LinearLayout side = page.findViewById(R.id.metro_np_side);
            side.setOrientation(LinearLayout.HORIZONTAL);
            side.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        // A window that is not clearly taller than wide (landscape, or an unfolded
        // near-square foldable) gets the picture at full height with the progress
        // line and buttons beside it, so the screen is filled; tall windows keep
        // the phone arrangement, and so do small ones, where nothing fits beside a
        // picture. Resizing recreates the activity, so this follows.
        MetroWindow window = new MetroWindow(getResources().getConfiguration());
        boolean side = window.sideBySide();
        mLow = window.low();
        View v = inflater.inflate(!side ? R.layout.fragment_metro_now_playing
                : mLow ? R.layout.fragment_metro_now_playing_side_low
                : R.layout.fragment_metro_now_playing_side, container, false);
        if (side) {
            ((Guideline) v.findViewById(R.id.metro_np_art_limit)).setGuidelinePercent(window.widestPicture());
            if (window.tallerThanPicture()) {
                ((ConstraintLayout.LayoutParams) v.findViewById(R.id.metro_np_info).getLayoutParams()).bottomToBottom =
                        ConstraintLayout.LayoutParams.PARENT_ID;
            }
        }
        // previous station / record / next station, above the round buttons
        mExtras = null;
        View previous = v.findViewById(R.id.metro_np_prev);
        if (previous != null && previous.getParent() instanceof View
                && ((View) previous.getParent()).getParent() instanceof ViewGroup) {
            View transport = (View) previous.getParent();
            ViewGroup column = (ViewGroup) transport.getParent();
            if (window.oneRow()) {
                transport.setTag(PlayerExtras.TAKES_OURS);
                if (side) {
                    ViewGroup.MarginLayoutParams play = (ViewGroup.MarginLayoutParams) v.findViewById(R.id.metro_np_play).getLayoutParams();
                    int gap = Math.round(12 * getResources().getDisplayMetrics().density);
                    play.setMarginStart(gap);
                    play.setMarginEnd(gap);
                } else {
                    compact(v, (ViewGroup) transport, window);
                }
            }
            mExtras = new PlayerExtras(getActivity(), column,
                    column.indexOfChild(transport), transport, v.findViewById(R.id.metro_np_elapsed));
        }
        mTitle = v.findViewById(R.id.metro_np_title);
        mBy = v.findViewById(R.id.metro_np_by);
        mArt = v.findViewById(R.id.metro_np_art);
        mElapsed = v.findViewById(R.id.metro_np_elapsed);
        mRemaining = v.findViewById(R.id.metro_np_remaining);
        mQueuePos = v.findViewById(R.id.metro_np_queue_pos);
        mSeek = v.findViewById(R.id.metro_np_seek);
        mShift = new net.sourceforge.servestream.activity.ShiftBar(mSeek, mElapsed, mRemaining);
        mPlay = v.findViewById(R.id.metro_np_play);
        mShuffle = v.findViewById(R.id.metro_np_shuffle);
        mRepeat = v.findViewById(R.id.metro_np_repeat);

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
        // the radio placeholder sits in the middle of the picture square, at any size
        mArt.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r - l != or - ol) fitPlaceholder();
            }
        });
        mSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && mShift.isActive()) {
                    mShift.onProgress(progress);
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
                    return;
                }
                try {
                    IMediaPlaybackService s = MusicUtils.sService;
                    if (s != null && s.duration() > 0) s.seek(s.duration() * bar.getProgress() / 1000);
                } catch (Exception ignored) {
                }
            }
        });
        return v;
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
        if (mTitle == null || getActivity() == null) return;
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
        mTitle.setText(active ? (title != null && title.length() > 0 ? title : path)
                : getString(R.string.metro_tile_now_playing_none));
        mBy.setText(active ? (artist != null && artist.length() > 0 && !"<unknown>".equals(artist)
                ? getString(R.string.metro_by, artist) : "") : getString(R.string.metro_np_hint));
        // (in a low window an empty line is wasted)
        mBy.setVisibility(mLow && mBy.length() == 0 ? View.GONE : View.VISIBLE);

        mPlay.setImageResource(playing ? R.drawable.metro_pause_line : R.drawable.metro_play_line);
        mPlay.setContentDescription(getString(playing ? R.string.pause : R.string.play));
        mPlay.setEnabled(active);
        mPlay.setAlpha(active ? 1f : 0.4f);

        mShuffle.setImageResource(shuffle != MediaPlaybackService.SHUFFLE_NONE ? R.drawable.ic_av_shuffle_selected : R.drawable.ic_m3_shuffle);
        mShuffle.setContentDescription(getString(shuffle != MediaPlaybackService.SHUFFLE_NONE ? R.string.shuffle_on_notif : R.string.shuffle_off_notif));
        mRepeat.setImageResource(repeat == MediaPlaybackService.REPEAT_ALL ? R.drawable.ic_av_repeat_selected
                : repeat == MediaPlaybackService.REPEAT_CURRENT ? R.drawable.ic_av_repeat_one_selected : R.drawable.ic_m3_repeat);
        mRepeat.setContentDescription(getString(repeatText(repeat)));

        mSeek.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        if (!mShift.refresh(active ? s : null)) {
            if (active && net.sourceforge.servestream.activity.ShiftBar.isBroadcast(s)) {
                mShift.showLive(pos);
            } else {
                mShift.showFile();
                mSeek.setEnabled(active && dur > 0);
                mElapsed.setText(active ? MusicUtils.makeTimeString(getActivity(), Math.max(0, pos) / 1000) : "");
                mRemaining.setText(active && dur > 0 ? "-" + MusicUtils.makeTimeString(getActivity(), Math.max(0, dur - pos) / 1000) : "");
                if (!mDragging) mSeek.setProgress(active && dur > 0 ? (int) (1000 * pos / dur) : 0);
            }
        }
        mQueuePos.setText(active && qlen > 0 ? (qpos + 1) + " / " + qlen : "");

        String key = uri == null ? "" : uri;
        if (!key.equals(mArtUri)) {
            mArtUri = key;
            Bitmap picture = uri == null ? null : stationPicture(uri, title);
            if (picture != null) {
                mPlaceholder = false;
                mArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
                mArt.clearColorFilter();
                mArt.setPadding(0, 0, 0, 0);
                mArt.setImageBitmap(picture);
            } else {
                mPlaceholder = true;
                mArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
                android.util.TypedValue tv = new android.util.TypedValue();
                requireContext().getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true);
                mArt.setColorFilter(tv.data);
                mArt.setImageResource(R.drawable.ic_m3_radio);
                fitPlaceholder();
            }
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

    private boolean mPlaceholder;

    private void fitPlaceholder() {
        if (!mPlaceholder || mArt == null) return;
        final int p = mArt.getWidth() / 4;
        if (mArt.getPaddingLeft() != p) {
            mArt.post(new Runnable() {
                public void run() {
                    mArt.setPadding(p, p, p, p);
                }
            });
        }
    }
}
