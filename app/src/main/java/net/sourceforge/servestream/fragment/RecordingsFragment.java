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

package net.sourceforge.servestream.fragment;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.ListFragment;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.recorder.RecordingStore.Recording;
import net.sourceforge.servestream.service.MediaPlaybackService;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.MusicUtils.ServiceToken;

/**
 * The recorded broadcasts, newest first. A recording is played in the app's
 * own player; the row menu plays or deletes it.
 */
public class RecordingsFragment extends ListFragment {

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final List<Recording> mRecordings = new ArrayList<Recording>();
    private RecordingsAdapter mAdapter;
    private SwipeRefreshLayout mSwipeRefresh;
    private ServiceToken mToken;
    private int mLoadGeneration;
    private boolean mReceiverRegistered;

    private final BroadcastReceiver mRecordingListener = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // a recording that just ended belongs in the list
            if (intent.getBooleanExtra("finished", false)) {
                load();
            }
        }
    };

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_recordings, container, false);
        ListView list = (ListView) view.findViewById(android.R.id.list);
        list.setEmptyView(view.findViewById(android.R.id.empty));
        mSwipeRefresh = (SwipeRefreshLayout) view.findViewById(R.id.swiperefresh);
        return view;
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mAdapter = new RecordingsAdapter();
        setListAdapter(mAdapter);
        mSwipeRefresh.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
                load();
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        // the player service has to be connected before a recording can be handed to it
        mToken = MusicUtils.bindToService(activity);
        net.sourceforge.servestream.utils.Compat.register(activity, mRecordingListener,
                new IntentFilter(MediaPlaybackService.RECORDING_CHANGED));
        mReceiverRegistered = true;
        load();
    }

    @Override
    public void onStop() {
        Activity activity = getActivity();
        if (mReceiverRegistered && activity != null) {
            try {
                activity.unregisterReceiver(mRecordingListener);
            } catch (IllegalArgumentException e) {
                // was not registered
            }
        }
        mReceiverRegistered = false;
        if (mToken != null) {
            MusicUtils.unbindFromService(mToken);
            mToken = null;
        }
        mLoadGeneration++;
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        mSwipeRefresh = null;
        mAdapter = null;
        super.onDestroyView();
    }

    /** Reads the list off the main thread: the media store can be slow. */
    private void load() {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final Context app = activity.getApplicationContext();
        final int generation = ++mLoadGeneration;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Recording> found = RecordingStore.list(app);
                mMain.post(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != mLoadGeneration || !isAdded()) {
                            return;
                        }
                        mRecordings.clear();
                        mRecordings.addAll(found);
                        if (mAdapter != null) {
                            mAdapter.notifyDataSetChanged();
                        }
                        if (mSwipeRefresh != null) {
                            mSwipeRefresh.setRefreshing(false);
                        }
                    }
                });
            }
        }, "Recordings").start();
    }

    @Override
    public void onListItemClick(ListView l, View v, int position, long id) {
        if (position >= 0 && position < mRecordings.size()) {
            play(mRecordings.get(position));
        }
    }

    private void play(Recording recording) {
        final Activity activity = getActivity();
        final String uri = recording.playUri();
        final String title = recording.title();
        if (activity == null) {
            return;
        }
        if (uri == null) {
            Toast.makeText(activity, R.string.url_not_opened_message, Toast.LENGTH_SHORT).show();
            return;
        }
        final Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                // a row for the file in the app's own media table, which is what the player is given
                final long[] list = MusicUtils.storeFile(app, uri, title);
                mMain.post(new Runnable() {
                    @Override
                    public void run() {
                        Activity now = getActivity();
                        if (now == null || !isAdded() || now.isFinishing()) {
                            return;
                        }
                        MusicUtils.playAll(now, list, 0);
                    }
                });
            }
        }, "PlayRecording").start();
    }

    private void confirmDelete(final Recording recording) {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setMessage(getString(R.string.recording_delete_confirm, recording.title()))
                .setPositiveButton(R.string.delete_label, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        delete(recording);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create().show();
    }

    private void delete(final Recording recording) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        final Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean deleted = RecordingStore.delete(app, recording);
                mMain.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAdded()) {
                            return;
                        }
                        if (!deleted) {
                            Toast.makeText(app, R.string.recording_delete_failed, Toast.LENGTH_LONG).show();
                        }
                        load();
                    }
                });
            }
        }, "DeleteRecording").start();
    }

    private void showMenu(View anchor, final Recording recording) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        PopupMenu popup = new PopupMenu(activity, anchor);
        popup.getMenuInflater().inflate(R.menu.recording_actions, popup.getMenu());
        popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.menu_recording_play) {
                    play(recording);
                    return true;
                } else if (id == R.id.menu_recording_delete) {
                    confirmDelete(recording);
                    return true;
                }
                return false;
            }
        });
        popup.show();
    }

    private String describe(Context context, Recording recording) {
        StringBuilder text = new StringBuilder();
        if (recording.modified > 0) {
            text.append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(new Date(recording.modified)));
        }
        if (recording.durationMs >= 1000) {
            text.append(text.length() > 0 ? "  ·  " : "")
                    .append(MusicUtils.makeTimeString(context, recording.durationMs / 1000));
        }
        if (recording.size > 0) {
            text.append(text.length() > 0 ? "  ·  " : "")
                    .append(Formatter.formatShortFileSize(context, recording.size));
        }
        if (!RecordingStore.INTERNAL.equals(recording.storage)) {
            text.append(text.length() > 0 ? "  ·  " : "")
                    .append(context.getString(RecordingStore.label(recording.storage)));
        }
        return text.toString();
    }

    private final class RecordingsAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mRecordings.size();
        }

        @Override
        public Object getItem(int position) {
            return mRecordings.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item_browse, parent, false);
            }
            final Recording recording = mRecordings.get(position);
            ((TextView) row.findViewById(android.R.id.text1)).setText(recording.title());
            ((TextView) row.findViewById(android.R.id.text2)).setText(describe(parent.getContext(), recording));
            View menu = row.findViewById(R.id.overflow_menu_button);
            menu.setContentDescription(parent.getContext().getString(R.string.recording_menu));
            menu.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showMenu(v, recording);
                }
            });
            return row;
        }
    }
}
