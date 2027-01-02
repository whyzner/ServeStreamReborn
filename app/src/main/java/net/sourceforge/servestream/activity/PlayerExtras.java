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

package net.sourceforge.servestream.activity;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.recorder.BackgroundPermission;
import net.sourceforge.servestream.recorder.Recorder;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.service.IMediaPlaybackService;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.Utils;

/**
 * A row of the player: previous station, record, next station. The skip
 * buttons of the player move through the tracks of a playlist; saved
 * stations are switched here.
 *
 * The station buttons show while one saved station plays and there are other
 * saved stations; the record button shows while a broadcast from the network
 * plays (or is being recorded). The row is not there when neither applies.
 *
 * The player screens get the row put into their layouts. The "now playing" page of Metro has these
 * buttons among its own and finds the places for them itself.
 */
public final class PlayerExtras {
    private static final String TAG = "PlayerExtras";
    private static final int METRO_RED = 0xFFE51400;

    /** A row of buttons with this tag takes ours, too: a phone on its side has no height for one more row. */
    public static final String TAKES_OURS = "takes_station_buttons";

    /** Android 6 - 9: the storage permission for Music on the internal storage. */
    public static final int REQUEST_RECORDING_PERMISSION = 71;

    private final Activity mActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private View mRow;
    private View[] mJoined; // our buttons in the row of previous / play / next, instead of a row of their own
    private boolean mOnPage; // the buttons belong to the page, there is no row
    private ImageButton mPrevious;
    private ImageButton mNext;
    private ImageButton mRecord;
    private View mRecordGroup;
    private TextView mRecordLabel;
    private boolean mMetroLabel;
    private int mRecordIcon;
    private IMediaPlaybackService mService;
    private boolean mStarted;
    private boolean mRecording;
    private long mRecordingStart;
    private Toast mResult;

    private final BroadcastReceiver mListener = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            update();
            if (MediaPlaybackService.RECORDING_CHANGED.equals(intent.getAction())) {
                showResult(intent);
            }
        }
    };

    private final Runnable mBackFromSettings = new Runnable() {
        @Override
        public void run() {
            BackgroundPermission.backFromSettings(mActivity);
        }
    };

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            IMediaPlaybackService service = mService;
            if (!mRecording || service == null) {
                return;
            }
            try {
                // it may have started to fill its file, or ended, since the last look
                mRecording = service.isRecording();
                mRecordingStart = service.getRecordingStart();
            } catch (RemoteException | RuntimeException e) {
                mRecording = false;
            }
            showRecordLabel();
            if (mRecording) {
                mHandler.postDelayed(this, 1000);
            }
        }
    };

    /**
     * @param parent a vertical layout of the player, or null (no row then)
     * @param index  where in that layout the row goes
     * @param transport the row of previous / play / next below it, or null. In the Metro look
     *               everything stands in columns: there each button goes straight above its
     *               neighbour in that row.
     * @param time   the text with the playing time, or null. The Metro look says things in
     *               type, not next to buttons: "REC 0:12" follows the playing time while a
     *               recording runs, and the record button stands without a label.
     */
    public PlayerExtras(Activity activity, ViewGroup parent, int index, View transport, View time) {
        mActivity = activity;
        if (activity == null || parent == null) {
            return;
        }
        mRow = LayoutInflater.from(activity).inflate(R.layout.player_extra_row, parent, false);
        mPrevious = (ImageButton) mRow.findViewById(R.id.prev_station_button);
        mNext = (ImageButton) mRow.findViewById(R.id.next_station_button);
        mRecord = (ImageButton) mRow.findViewById(R.id.record_button);
        mRecordGroup = mRow.findViewById(R.id.record_group);
        mRecordLabel = (TextView) mRow.findViewById(R.id.record_label);
        if (transport instanceof LinearLayout && TAKES_OURS.equals(transport.getTag())) {
            join((LinearLayout) transport);
            labelAfter(time);
        } else {
            parent.addView(mRow, Math.max(0, Math.min(index, parent.getChildCount())));
            if (net.sourceforge.servestream.utils.AppearanceSettings.isMetro() && transport instanceof ViewGroup) {
                alignWith((ViewGroup) transport);
                labelAfter(time);
            }
        }
        listen();
    }

    /**
     * For a page with these buttons in its own layout. What nobody can use is invisible, and all of them
     * are gone while there is nothing for any of them to do; until the player has said so they stay as
     * they are.
     *
     * @param label where "REC 0:12" stands while a recording runs
     */
    public PlayerExtras(Activity activity, ImageButton previous, ImageButton record, ImageButton next, TextView label) {
        mActivity = activity;
        mOnPage = true;
        mRow = record;
        mPrevious = previous;
        mNext = next;
        mRecord = record;
        mRecordGroup = record;
        mRecordLabel = label;
        mMetroLabel = true;
        listen();
    }

    private void listen() {
        mPrevious.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchStation(-1);
            }
        });
        mNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchStation(1);
            }
        });
        mRecord.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleRecording();
            }
        });
        showRecordLabel();
    }

    /**
     * A row that has the whole width: record and the previous station go to its left end, the next
     * station to the right; play stays in the middle. A row of round buttons at the left edge (Metro):
     * ours follow them, with the same size and distance.
     */
    private void join(LinearLayout transport) {
        View previous = (View) mPrevious.getParent(), next = (View) mNext.getParent();
        ((ViewGroup) mRow).removeAllViews();
        int size = transport.getChildAt(0).getLayoutParams().width, before = transport.getChildCount();
        if (size > 0 && before > 1) {
            int gap = ((LinearLayout.LayoutParams) transport.getChildAt(1).getLayoutParams()).getMarginStart();
            // a window of 320 dp or less (split screen, pop-up): nearer to each other, and smaller if need be
            float dp = mActivity.getResources().getDisplayMetrics().density;
            int room = Math.round((mActivity.getResources().getConfiguration().screenWidthDp - 36) * dp), all = before + 3;
            if (all * size + (all - 1) * gap > room) {
                gap = Math.min(gap, Math.round(4 * dp));
                size = Math.min(size, (room - (all - 1) * gap) / all);
                for (int i = 0; i < before; i++) {
                    LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(size, size);
                    cell.setMarginStart(i == 0 ? 0 : gap);
                    transport.getChildAt(i).setLayoutParams(cell);
                }
            }
            mJoined = new View[] {mRecordGroup, previous, next};
            for (View ours : new View[] {previous, mRecordGroup, next}) {
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(size, ViewGroup.LayoutParams.WRAP_CONTENT);
                cell.setMarginStart(gap);
                ours.setVisibility(View.GONE); // until there is something for them, see update()
                transport.addView(ours, cell);
            }
            for (View button : new View[] {mPrevious, mRecord, mNext}) {
                setSize(button, size);
            }
            return;
        }
        mJoined = new View[] {mRecordGroup, previous, next, new Space(mActivity)};
        if (mActivity.getResources().getConfiguration().screenWidthDp < 520) {
            // half of a split screen: the places are narrower than the buttons
            for (View button : new View[] {mPrevious, mRecord, mNext}) {
                button.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
                button.setPadding(0, button.getPaddingTop(), 0, button.getPaddingBottom());
            }
        }
        for (int i = 0; i < mJoined.length; i++) {
            mJoined[i].setVisibility(View.GONE); // until there is something for them, see update()
            transport.addView(mJoined[i], i < 2 ? i : transport.getChildCount(),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
    }

    /**
     * Gives the three buttons the columns of previous / play / next in the row below, whether that
     * row keeps its buttons at the left edge (phone, upright) or spreads them over the whole width
     * with shuffle and repeat at its ends (tablet or foldable on its side).
     */
    private void alignWith(ViewGroup transport) {
        int count = transport.getChildCount();
        if (count < 3 || (count - 3) % 2 != 0) {
            return;
        }
        for (int i = 0; i < count; i++) {
            if (!(transport.getChildAt(i).getLayoutParams() instanceof LinearLayout.LayoutParams)) {
                return;
            }
        }
        View[] cells = {(View) mPrevious.getParent(), mRecordGroup, (View) mNext.getParent()};
        View[] buttons = {mPrevious, mRecord, mNext};
        int first = (count - 3) / 2; // what stands before "previous": shuffle
        int size = transport.getChildAt(first).getLayoutParams().width; // 0: shares the width with others
        for (int i = 0; i < count; i++) {
            LinearLayout.LayoutParams below = (LinearLayout.LayoutParams) transport.getChildAt(i).getLayoutParams();
            LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(below.width, ViewGroup.LayoutParams.WRAP_CONTENT, below.weight);
            cell.setMarginStart(below.getMarginStart());
            cell.setMarginEnd(below.getMarginEnd());
            int ours = i - first;
            if (ours < 0 || ours > 2) {
                ((ViewGroup) mRow).addView(new Space(mActivity), i, cell);
                continue;
            }
            cells[ours].setLayoutParams(cell);
            if (size > 0) {
                setSize(buttons[ours], size);
            }
        }
        int start = transport.getPaddingStart(), end = transport.getPaddingEnd();
        if (transport.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            start += ((ViewGroup.MarginLayoutParams) transport.getLayoutParams()).getMarginStart();
            end += ((ViewGroup.MarginLayoutParams) transport.getLayoutParams()).getMarginEnd();
        }
        mRow.setPaddingRelative(start, mRow.getPaddingTop(), end, 0);
    }

    private static void setSize(View button, int size) {
        ViewGroup.LayoutParams p = button.getLayoutParams();
        p.width = size;
        p.height = size;
        button.setLayoutParams(p);
    }

    private void labelAfter(View time) {
        if (!(time instanceof TextView)
                || !(time.getParent() instanceof LinearLayout || time.getParent() instanceof RelativeLayout)) {
            return;
        }
        ViewGroup line = (ViewGroup) time.getParent();
        ((ViewGroup) mRecordGroup).removeView(mRecordLabel);
        ViewGroup.MarginLayoutParams at;
        if (line instanceof RelativeLayout) {
            RelativeLayout.LayoutParams beside = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            beside.addRule(RelativeLayout.END_OF, time.getId());
            beside.addRule(RelativeLayout.ALIGN_BASELINE, time.getId());
            at = beside;
        } else {
            at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        at.setMarginStart(Math.round(14 * mActivity.getResources().getDisplayMetrics().density));
        line.addView(mRecordLabel, line.indexOfChild(time) + 1, at);
        mRecordLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ((TextView) time).getTextSize());
        mRecordLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        mRecordLabel.setTextColor(METRO_RED);
        mRecordLabel.setVisibility(View.GONE);
        mMetroLabel = true;
    }

    /** The screen became visible: follow the player service from now on. */
    public void onStart() {
        if (mRow == null || mStarted) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(MediaPlaybackService.META_CHANGED);
        filter.addAction(MediaPlaybackService.QUEUE_CHANGED);
        filter.addAction(MediaPlaybackService.RECORDING_CHANGED);
        net.sourceforge.servestream.utils.Compat.register(mActivity, mListener, filter);
        mStarted = true;
        update();
        // the phone needs a moment to put the app on its list
        mHandler.postDelayed(mBackFromSettings, 500);
    }

    /** The screen is gone: let go of the service. */
    public void onStop() {
        mHandler.removeCallbacks(mBackFromSettings);
        mHandler.removeCallbacks(mTick);
        mService = null;
        if (mStarted) {
            mStarted = false;
            try {
                mActivity.unregisterReceiver(mListener);
            } catch (IllegalArgumentException e) {
                // was not registered
            }
        }
    }

    /** The service the row asks and tells; may be given again and again. */
    public void setService(IMediaPlaybackService service) {
        if (service == mService) {
            return;
        }
        mService = service;
        update();
    }

    /** The answer to the storage permission that the record button asked for. */
    public void onPermissionResult(boolean granted) {
        if (mRow == null) {
            return;
        }
        if (granted) {
            startRecording();
        } else {
            Toast.makeText(mActivity, R.string.recording_permission_denied, Toast.LENGTH_LONG).show();
        }
    }

    /** Another track or station, a recording started or ended. */
    private void update() {
        if (mRow == null) {
            return;
        }
        boolean stations = false;
        boolean record = false;
        boolean recording = false;
        long start = 0;
        IMediaPlaybackService service = mService;
        if (service == null && mOnPage) {
            return; // (the page is not to change its shape twice each time it opens)
        }
        if (service != null) {
            try {
                stations = service.canSwitchStation();
                recording = service.isRecording();
                record = recording || service.canRecord();
                start = service.getRecordingStart();
            } catch (RemoteException | RuntimeException e) {
                Log.w(TAG, "could not ask the player service", e);
            }
        }
        mRecording = recording;
        mRecordingStart = start;
        int row = stations || record ? View.VISIBLE : View.GONE;
        int hidden = mOnPage && row == View.GONE ? View.GONE : View.INVISIBLE;
        mPrevious.setVisibility(stations ? View.VISIBLE : hidden);
        mNext.setVisibility(stations ? View.VISIBLE : hidden);
        mRecordGroup.setVisibility(record ? View.VISIBLE : hidden);
        mRecordLabel.setVisibility((mMetroLabel ? recording : record) ? View.VISIBLE : View.GONE);
        if (mOnPage) {
            // (no row)
        } else if (mJoined == null) {
            mRow.setVisibility(row);
        } else if (row == View.GONE) {
            mRecordGroup.setVisibility(row); // (else it keeps its place in the row)
        }
        for (int i = 1; mJoined != null && i < mJoined.length; i++) {
            mJoined[i].setVisibility(row);
        }
        showRecordLabel();
        mHandler.removeCallbacks(mTick);
        if (recording && mStarted) {
            mHandler.postDelayed(mTick, 1000);
        }
    }

    private void showRecordLabel() {
        if (mRecord == null) {
            return;
        }
        String text;
        String description;
        if (!mRecording) {
            text = mActivity.getString(R.string.record_start);
            description = mActivity.getString(R.string.record_start);
        } else if (mRecordingStart <= 0) {
            text = mActivity.getString(R.string.recording_connecting);
            description = mActivity.getString(R.string.recording_stop);
        } else {
            long seconds = Math.max(0, (SystemClock.elapsedRealtime() - mRecordingStart) / 1000);
            text = MusicUtils.makeTimeString(mActivity, seconds);
            description = mActivity.getString(R.string.recording_stop);
        }
        if (mMetroLabel) {
            text = mRecordingStart > 0 ? mActivity.getString(R.string.metro_rec) + "  " + text
                    : mActivity.getString(R.string.metro_rec) + " \u2026";
            mRecordLabel.setVisibility(mRecording ? View.VISIBLE : View.GONE);
        }
        mRecordLabel.setText(text);
        // each look has its own record and stop signs
        int icon = Utils.getThemedIcon(mRecord.getContext(), mRecording ? R.attr.ic_record_stop : R.attr.ic_record);
        if (icon != mRecordIcon) {
            mRecordIcon = icon;
            mRecord.setImageResource(icon);
        }
        mRecord.setContentDescription(description);
    }

    private void switchStation(int direction) {
        IMediaPlaybackService service = mService;
        if (service == null) {
            return;
        }
        try {
            service.switchStation(direction);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "could not switch the station", e);
        }
    }

    private void toggleRecording() {
        IMediaPlaybackService service = mService;
        if (service == null) {
            return;
        }
        boolean recording;
        try {
            recording = service.isRecording();
            if (recording) {
                service.stopRecording();
                return;
            }
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "could not stop the recording", e);
            return;
        }
        if (RecordingStore.needsPermission(mActivity)) {
            // the answer comes to the activity (onPermissionResult)
            ActivityCompat.requestPermissions(mActivity,
                    new String[] { Manifest.permission.WRITE_EXTERNAL_STORAGE }, REQUEST_RECORDING_PERMISSION);
            return;
        }
        startRecording();
    }

    private void startRecording() {
        IMediaPlaybackService service = mService;
        if (service == null) {
            return;
        }
        boolean behind;
        try {
            behind = service.canShift() && service.shiftBehind() >= ShiftBar.LIVE_WITHIN;
            service.startRecording();
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "could not start the recording", e);
            return;
        }
        if (mResult != null) {
            mResult.cancel(); // about an earlier try, perhaps of another station
            mResult = null;
        }
        if (behind) {
            // the recorder has a connection of its own, and gets what is on the air now
            mResult = Toast.makeText(mActivity, R.string.shift_records_live, Toast.LENGTH_LONG);
            mResult.show();
        }
        // the recording is running already: nobody has to answer first
        BackgroundPermission.askWithRecording(mActivity);
    }

    /** Says in the app what the notification says: where the recording went, or why there is none. */
    private void showResult(Intent intent) {
        if (!intent.getBooleanExtra("finished", false)) {
            return;
        }
        int result = intent.getIntExtra("result", Recorder.RESULT_STOPPED);
        String message;
        if (intent.getBooleanExtra("saved", false)) {
            boolean whole = result == Recorder.RESULT_STOPPED || result == Recorder.RESULT_ENDED;
            message = mActivity.getString(whole ? R.string.recording_saved : R.string.recording_saved_interrupted)
                    + "\n" + intent.getStringExtra("name");
            String missing = intent.getStringExtra("missing");
            if (missing != null) {
                message += "\n" + mActivity.getString(RecordingStore.missingMessage(missing));
            }
            String lost = intent.getStringExtra("lost");
            if (lost != null) {
                message += "\n" + lost;
                if (intent.getBooleanExtra("asleep", false)) {
                    BackgroundPermission.askAfterGap(mActivity, lost);
                }
            }
        } else if (result == Recorder.RESULT_NO_STORAGE) {
            message = mActivity.getString(R.string.recording_failed) + "\n"
                    + mActivity.getString(R.string.recording_failed_storage);
        } else if (result == Recorder.RESULT_UNAVAILABLE) {
            message = mActivity.getString(R.string.recording_failed) + "\n"
                    + mActivity.getString(R.string.recording_failed_unavailable);
        } else if (result == Recorder.RESULT_NO_CONNECTION || result == Recorder.RESULT_INTERRUPTED) {
            message = mActivity.getString(R.string.recording_failed) + "\n"
                    + mActivity.getString(R.string.recording_failed_connection);
        } else {
            return;
        }
        // Messages wait for each other: after several tries on a station that could not be
        // recorded, the last ones still came up while another station was being recorded.
        if (mResult != null) {
            mResult.cancel();
        }
        mResult = Toast.makeText(mActivity, message, Toast.LENGTH_LONG);
        mResult.show();
    }
}
