/*
 * ServeStream: A HTTP stream browser/player for Android
 * Copyright 2013 William Seemann
 * 
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this.getActivity() file except in compliance with the License.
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

import java.util.ArrayList;
import java.util.List;

import net.sourceforge.servestream.transport.AbsTransport;
import net.sourceforge.servestream.transport.TransportFactory;
import net.sourceforge.servestream.utils.LoadingDialog;
import net.sourceforge.servestream.utils.LoadingDialog.LoadingDialogListener;
import net.sourceforge.servestream.utils.MusicUtils;
import net.sourceforge.servestream.utils.OverflowClickListener;
import net.sourceforge.servestream.utils.RateDialog;
import net.sourceforge.servestream.utils.UriBeanLoader;
import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.AddUrlActivity;
import net.sourceforge.servestream.activity.BluetoothOptionsActivity;
import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.UriEditorActivity;
import net.sourceforge.servestream.adapter.UrlListAdapter;
import net.sourceforge.servestream.alarm.Alarm;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import com.mobeta.android.dslv.DragSortController;
import com.mobeta.android.dslv.DragSortListView;
import net.sourceforge.servestream.preference.PreferenceConstants;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences.Editor;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.preference.PreferenceManager;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.fragment.app.ListFragment;
import androidx.loader.app.LoaderManager;
import androidx.loader.content.Loader;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.PopupMenu;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import net.sourceforge.servestream.keyboard.KeyboardHelp;
import net.sourceforge.servestream.keyboard.Keys;
import net.sourceforge.servestream.keyboard.Shortcuts;
import net.sourceforge.servestream.keyboard.StationFinder;
import net.sourceforge.servestream.utils.DetermineActionTask;

public class UrlListFragment extends ListFragment implements
				DetermineActionTask.MusicRetrieverPreparedListener,
				LoadingDialogListener,
				OverflowClickListener,
				LoaderManager.LoaderCallbacks<List<UriBean>> {

	/** For work that finishes after the screen has gone (opening a URL in the background). */
	private android.content.Context mAppContext;
	
	public final static String TAG = UrlListFragment.class.getName();	
	
    public static final String UPDATE_LIST = "net.sourceforge.servestream.updatelist";
	
    private final static String LOADING_DIALOG = "loading_dialog";
	private final static String RATE_DIALOG = "rate_dialog";
	
	public static final String ARG_TARGET_URI = "target_uri";
	
	private StreamDatabase mStreamdb = null;
	
	private SharedPreferences mPreferences = null;
    private DetermineActionTask mDetermineActionTask;
    
    private UrlListAdapter mAdapter;
    
    private BrowseIntentListener mListener;
    
    private UriBean mSelectedMenuItem;
    
    private int mId = 0;
    
    private ActionMode mActionMode;
    private SparseBooleanArray mChecked;

	private FloatingActionButton mFab;

	@SuppressLint("HandlerLeak")
	private Handler mQueueHandler = new Handler() {
		@Override
		public void handleMessage(Message msg) {
			MusicUtils.addToCurrentPlaylist(UrlListFragment.this.getActivity(), (long []) msg.obj);
		}
	};
	
    @Override
    public void onAttach(Activity activity) {
    	super.onAttach(activity);
		mAppContext = getActivity() != null ? getActivity().getApplicationContext() : null;
       
        try {
        	mListener = (BrowseIntentListener) activity;
        } catch (ClassCastException e) {
            throw new ClassCastException(activity.toString() + " must implement BrowseIntentListener");
        }
       
		// connect with streams database and populate list
		mStreamdb = new StreamDatabase(getActivity());
    }
	
    private long mImageTarget = -1;
    private static final String STATE_IMAGE_TARGET = "station_image_target";

    private static final int REQUEST_STATION_IMAGE = 0x51a;

    private void pickStationImage() {
        Intent intent;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // system photo picker, no storage permission needed
            intent = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
        } else {
            intent = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE);
        }
        try {
            startActivityForResult(intent, REQUEST_STATION_IMAGE);
        } catch (android.content.ActivityNotFoundException e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                        .addCategory(Intent.CATEGORY_OPENABLE), REQUEST_STATION_IMAGE);
            } catch (android.content.ActivityNotFoundException | SecurityException e2) {
                // no picture picker at all (TV boxes, some tablets)
                net.sourceforge.servestream.utils.SafeIntents.noApp(getActivity());
            }
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_STATION_IMAGE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        final long target = mImageTarget;
        mImageTarget = -1;
        final Uri picked = (resultCode == Activity.RESULT_OK && data != null) ? data.getData() : null;
        if (picked == null || target < 0 || getActivity() == null) {
            return;
        }
        final Context app = getActivity().getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = net.sourceforge.servestream.utils.StationImages.save(app, target, picked);
                mUiHandler.post(new Runnable() {
                    public void run() {
                        if (ok) {
                            updateList();
                            stationImageChanged(app);
                        } else if (getActivity() != null) {
                            Toast.makeText(getActivity(), R.string.station_image_failed, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private final Handler mUiHandler = new Handler(android.os.Looper.getMainLooper());

    /** Lets the player, mini player and notification pick up the new image. */
    private static void stationImageChanged(Context c) {
        net.sourceforge.servestream.utils.Compat.sendInternal(c,
                new Intent(net.sourceforge.servestream.service.MediaPlaybackService.META_CHANGED));
        Intent refresh = new Intent(c, net.sourceforge.servestream.service.MediaPlaybackService.class);
        refresh.setAction(net.sourceforge.servestream.service.MediaPlaybackService.SERVICECMD);
        refresh.putExtra(net.sourceforge.servestream.service.MediaPlaybackService.CMDNAME, "refreshnotification");
        net.sourceforge.servestream.utils.ServiceStarter.startServiceSafely(c, refresh);
    }

    // list scroll position kept across rotation, folding/unfolding and resizing:
    // the list reloads asynchronously, so the system cannot restore it by itself
    private int mScrollPos = -1;
    private int mScrollTop;
    private static final String STATE_SCROLL_POS = "list_scroll_pos";
    private static final String STATE_SCROLL_TOP = "list_scroll_top";

    private void rememberScroll() {
        if (getView() == null) {
            return;
        }
        android.widget.ListView list = getListView();
        if (list.getCount() == 0) {
            return;
        }
        mScrollPos = list.getFirstVisiblePosition();
        View first = list.getChildAt(0);
        mScrollTop = first == null ? 0 : first.getTop() - list.getPaddingTop();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong(STATE_IMAGE_TARGET, mImageTarget);
        rememberScroll();
        outState.putInt(STATE_SCROLL_POS, mScrollPos);
        outState.putInt(STATE_SCROLL_TOP, mScrollTop);
    }

    @Override
    public void onDestroyView() {
        rememberScroll();
        showWhatPlays(true);
        super.onDestroyView();
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        setRetainInstance(true);
        if (savedInstanceState != null && mScrollPos < 0) {
            mScrollPos = savedInstanceState.getInt(STATE_SCROLL_POS, -1);
            mScrollTop = savedInstanceState.getInt(STATE_SCROLL_TOP, 0);
        }
        if (savedInstanceState != null && mImageTarget < 0) {
            // the picker may outlive our process (big photo apps, low memory)
            mImageTarget = savedInstanceState.getLong(STATE_IMAGE_TARGET, -1);
        }
    }
	
	@Override
	public View onCreateView(LayoutInflater inflater, ViewGroup container,
			Bundle savedInstanceState) {
		View view = inflater.inflate(R.layout.fragment_uri_list, container, false);
		ListView list = (ListView) view.findViewById(android.R.id.list);
		list.setEmptyView(view.findViewById(android.R.id.empty));

		setUpFindBar(view);

		mFab = (FloatingActionButton) view.findViewById(R.id.fab);
		if (net.sourceforge.servestream.utils.AppearanceSettings.isMetro()) {
			// Metro panorama: adding is on the round-icon bar at the bottom
			mFab.setVisibility(View.GONE);
		}

		if (net.sourceforge.servestream.utils.AppearanceSettings.isMetro()) {
			setHasOptionsMenu(true);
			com.google.android.material.tabs.TabLayout tabs = view.findViewById(R.id.metro_tabs);
			tabs.setVisibility(View.VISIBLE);
			tabs.addTab(tabs.newTab().setText(R.string.metro_tab_all), mTab == TAB_ALL);
			tabs.addTab(tabs.newTab().setText(R.string.metro_tab_favorites), mTab == TAB_FAVORITES);
			tabs.addTab(tabs.newTab().setText(R.string.metro_tab_recent), mTab == TAB_RECENT);
			tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
				public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
					mTab = tab.getPosition();
					applyFilter();
				}
				public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
				public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
			});
		}

		return view;
	}
	
	@Override
	public void onViewCreated(View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		
		mPreferences = PreferenceManager.getDefaultSharedPreferences(getActivity());
		
		DragSortListView list = (DragSortListView) getListView();
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
		list.setDropListener(dropListener);
		list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
			public synchronized void onItemClick(AdapterView<?> parent, View view, int position, long id) {

				if (mActionMode == null) {
					UriBean uriBean = (UriBean) parent.getItemAtPosition(position);
					processUri(uriBean.getUri().toString());
				} else {
					for (int i = 0; i < mChecked.size(); i++) {
			            if (mChecked.keyAt(i) == position && mChecked.valueAt(i)) {
			            	view.setBackgroundResource(0);
			            	getListView().setItemChecked(position, false);
			            	mAdapter.notifyDataSetChanged();
			            }
					}
					
					// Notice how the ListView api is lame
					// You can use mListView.getCheckedItemIds() if the adapter
					// has stable ids, e.g you're using a CursorAdaptor
					SparseBooleanArray checked = getListView().getCheckedItemPositions();
					boolean hasCheckedElement = false;
					
					checked = getListView().getCheckedItemPositions();
					
					for (int i = 0; i < checked.size(); i++) {
			            if (checked.valueAt(i)) {
			            	View v = getListView().getChildAt(checked.keyAt(i));
			            	if (v != null) {
			            		net.sourceforge.servestream.utils.Eink.markRow(v);
			            	}
			            }
			        }
					
					mAdapter.notifyDataSetChanged();
					
					for (int i = 0 ; i < checked.size() && ! hasCheckedElement ; i++) {
						hasCheckedElement = checked.valueAt(i);
					}

					if (hasCheckedElement) {
						if (mActionMode == null) {
							mActionMode = ((AppCompatActivity) getActivity()).startSupportActionMode(mActionModeCallback);
						}
					} else {
						if (mActionMode != null) {
							mActionMode.finish();
							mActionMode = null;
						}
					}
					
					mChecked = getListView().getCheckedItemPositions().clone();
				}
			}
		});
		list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {

			@Override
			public boolean onItemLongClick(AdapterView<?> parent, View view,
					int position, long id) {
				if (mActionMode == null) {
					mActionMode = ((AppCompatActivity) getActivity()).startSupportActionMode(mActionModeCallback);
				    getListView().setItemChecked(position, true);
				    net.sourceforge.servestream.utils.Eink.markRow(view);
				    mChecked = getListView().getCheckedItemPositions().clone();
				    return true;
		        }
				return false;
			}
		});
		
		DragSortController controller = new DragSortController(list);
		controller.setDragInitMode(DragSortController.ON_DRAG);
		// Metro: no separate handle (as in the design); the station picture is the handle
		controller.setDragHandleId(net.sourceforge.servestream.utils.AppearanceSettings.isMetro()
				? R.id.station_image : R.id.drag_handle);
		list.setOnTouchListener(controller);

		mFab.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View view) {
				Intent intent = new Intent(getActivity(), AddUrlActivity.class);
				startActivity(intent);
			}
		});

		mAdapter = new UrlListAdapter(getActivity(), new ArrayList<UriBean>(), this);
		mAdapter.setOnFavoriteChanged(new Runnable() {
			public void run() {
				if (mTab == TAB_FAVORITES) applyFilter();
			}
		});
		setListAdapter(mAdapter);
		getActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mFindBack);
	}
	
	@Override
	public void onActivityCreated (Bundle savedInstanceState) {
		super.onActivityCreated(savedInstanceState);
		
		if (getArguments().getString(ARG_TARGET_URI) != null) {
			String targetUri = getArguments().getString(ARG_TARGET_URI);
			processUri(targetUri);
			getArguments().putString("target_uri", null);
		} else {
			// see if the user wants to rate the application after 5 uses
			int rateApplicationFlag = mPreferences.getInt(PreferenceConstants.RATE_APPLICATION_FLAG, 0);
			if (rateApplicationFlag != -1) {
				rateApplicationFlag++;
				Editor ed = mPreferences.edit();
				ed.putInt(PreferenceConstants.RATE_APPLICATION_FLAG, rateApplicationFlag);
				ed.commit();
				// The rating prompt opened the original ServeStream's Play Store page,
				// which is not this app: it stays off.
			}
		}
	}
	
	@Override
	public void onStart() {
		super.onStart();
		
		 IntentFilter f = new IntentFilter();
	     f.addAction(UPDATE_LIST);
	     net.sourceforge.servestream.utils.Compat.register(getActivity(), mUpdateListListener, f);
	}
	
	@Override
	public void onResume() {
		super.onResume();
		
		updateList();
	}
	
	@Override
	public void onPause() {
		super.onPause();
		mAdapter.showNumbers(false); // (another window hears that Alt is let go)
	}

	@Override
	public void onStop() {
		super.onStop();
		
        getActivity().unregisterReceiver(mUpdateListListener);
	}
	
	@Override
	public void onDetach () {
		super.onDetach();
		
		mStreamdb.close();
	}
	
	private boolean processUri(String input) {
		Uri uri = TransportFactory.getUri(input);

		if (uri == null) {
			return false;
		}

		UriBean uriBean = TransportFactory.findUri(mStreamdb, uri);
		if (uriBean == null) {
			uriBean = TransportFactory.getTransport(uri.getScheme()).createUri(uri);
			
			AbsTransport transport = TransportFactory.getTransport(uriBean.getProtocol());
			transport.setUri(uriBean);
			if (mPreferences.getBoolean(PreferenceConstants.AUTOSAVE, true)) {
				mStreamdb.saveUri(uriBean);
				updateList();
			}
		}
		
	    showDialog(LOADING_DIALOG);
	    mDetermineActionTask = new DetermineActionTask(getActivity(), uriBean, this);
	    mDetermineActionTask.execute();
		
		return true;
	}
	
	public void updateList() {
		getLoaderManager().initLoader(mId++, null, this);
	}
	
	private void showUrlNotOpenedToast(UriBean uri) {
		if (getActivity() != null) {
			Toast.makeText(getActivity(), net.sourceforge.servestream.utils.Utils.notOpenedMessage(getActivity(), uri), Toast.LENGTH_SHORT).show();
		}
	}
	
	@Override
	public void onMusicRetrieverPrepared(String action, UriBean uri, long[] list) {
		dismissDialog(LOADING_DIALOG);
		
		if (action.equals(DetermineActionTask.URL_ACTION_UNDETERMINED)) {
			showUrlNotOpenedToast(uri);
		} else if (action.equals(DetermineActionTask.URL_ACTION_BROWSE)) {
			if (mPreferences.getBoolean(PreferenceConstants.AUTOSAVE, true)) {
				mStreamdb.touchUri(uri);
			}
			
			if (!isStateSaved() && mListener != null) {
				mListener.browseToUri(uri.getScrubbedUri());
			}
		} else if (action.equals(DetermineActionTask.URL_ACTION_PLAY)) {
			if (mPreferences.getBoolean(PreferenceConstants.AUTOSAVE, true)) {
				mStreamdb.touchUri(uri);
			}
			
			MusicUtils.playAll(getActivity() != null ? getActivity() : mAppContext, list, 0);        
		}
	}

	private void showDialog(String tag) {
		if (!isAdded()) return; // (the screen was closed while an address was being opened)
		// DialogFragment.show() will take care of adding the fragment
		// in a transaction.  We also want to remove any currently showing
		// dialog, so make our own transaction and take care of that here.
		FragmentTransaction ft = getChildFragmentManager().beginTransaction();
		Fragment prev = getChildFragmentManager().findFragmentByTag(tag);
		if (prev != null) {
			ft.remove(prev);
		}

		DialogFragment newFragment = null;

		// Create and show the dialog.
		if (tag.equals(LOADING_DIALOG)) {
			newFragment = LoadingDialog.newInstance(this, getString(R.string.opening_url_message));
		} else if (tag.equals(RATE_DIALOG)) {
			newFragment = RateDialog.newInstance();
		}

		ft.add(0, newFragment, tag);
		ft.commitAllowingStateLoss();
	}

	private void dismissDialog(String tag) {
		if (!isAdded()) return; // (the screen was closed while an address was being opened)
		FragmentTransaction ft = getChildFragmentManager().beginTransaction();
		DialogFragment prev = (DialogFragment) getChildFragmentManager().findFragmentByTag(tag);
		if (prev != null) {
			prev.dismissAllowingStateLoss();
			ft.remove(prev);
		}
		ft.commitAllowingStateLoss();
	}
	
	@Override
	public void onLoadingDialogCancelled(DialogFragment dialog) {
		if (mDetermineActionTask != null) {
			mDetermineActionTask.cancel(true);
			mDetermineActionTask = null;
		}
	}
	
	private BroadcastReceiver mUpdateListListener = new BroadcastReceiver() {
		@Override
	    public void onReceive(Context context, Intent intent) {
			updateList();
	    }
	};
	
	// Container Activity must implement this interface
    public interface BrowseIntentListener {
        public void browseToUri(Uri uri);
    }
    
    private void showPopup(View v, UriBean uri) {
    	mSelectedMenuItem = uri;
    	
        PopupMenu popup = new PopupMenu(getActivity(), v);
        Menu menu = popup.getMenu();
        MenuInflater inflater = popup.getMenuInflater();
        inflater.inflate(R.menu.uri_list_uri_actions, menu);
		BluetoothAdapter bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
		if (bluetoothAdapter == null) {
			menu.removeItem(R.id.menu_autostart_on_bluetooth);
		}
		if (!net.sourceforge.servestream.utils.StationImages.has(getActivity(), mSelectedMenuItem.getId())) {
			menu.removeItem(R.id.menu_item_remove_image);
		}
        popup.setOnMenuItemClickListener(mPopupMenuOnMenuItemClickListener);
        if (mStar != null) {
        	final View star = mStar;
        	menu.add(star.getContentDescription()).setOnMenuItemClickListener(new MenuItem.OnMenuItemClickListener() {
        		public boolean onMenuItemClick(MenuItem item) {
        			star.performClick();
        			return true;
        		}
        	});
        }
        popup.show();
    }

    private PopupMenu.OnMenuItemClickListener mPopupMenuOnMenuItemClickListener = new PopupMenu.OnMenuItemClickListener() {

		@Override
		public boolean onMenuItemClick(MenuItem item) {
		    Intent intent;
			
			switch (item.getItemId()) {
				case R.id.menu_item_edit:
					intent = new Intent(getActivity(), UriEditorActivity.class);
					intent.putExtra(Intent.EXTRA_TITLE, mSelectedMenuItem.getId());
					getActivity().startActivity(intent);
					return true;
				case R.id.menu_item_delete:
					// prompt user to make sure they really want this.getActivity()
					new AlertDialog.Builder(getActivity())
					.setMessage(getString(R.string.url_delete_confirmation_msg, mSelectedMenuItem.getNickname()))
					.setPositiveButton(R.string.confirm_label, new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int which) {
							mStreamdb.deleteUri(mSelectedMenuItem);
							net.sourceforge.servestream.utils.StationImages.delete(getActivity(), mSelectedMenuItem.getId());
							ContentResolver resolver = getActivity().getContentResolver();
							resolver.update(
									Alarm.Columns.CONTENT_URI,
									null, null, new String[] { String.valueOf(mSelectedMenuItem.getId()) });
							updateList();
						}
					})
					.setNegativeButton(R.string.cancel_label, null).create().show();
					return true;
				case R.id.menu_item_add_to_playlist_label:
					MusicUtils.addToCurrentPlaylistFromURL(getActivity(), mSelectedMenuItem, mQueueHandler);
					return true;
				case R.id.menu_item_share:
					String url = mSelectedMenuItem.getUri().toString();
					String appName = getString(R.string.app_name);

					intent = new Intent(Intent.ACTION_SEND);
					intent.setType("text/plain");
					intent.putExtra(Intent.EXTRA_TEXT, getString(R.string.share_signature, url, appName));
					net.sourceforge.servestream.utils.SafeIntents.start(getActivity(), Intent.createChooser(intent, getString(R.string.share_label)));
					return true;
				case R.id.menu_item_set_image:
					mImageTarget = mSelectedMenuItem.getId();
					pickStationImage();
					return true;
				case R.id.menu_item_remove_image:
					net.sourceforge.servestream.utils.StationImages.delete(getActivity(), mSelectedMenuItem.getId());
					updateList();
					stationImageChanged(getActivity().getApplicationContext());
					return true;
				case R.id.menu_autostart_on_bluetooth:
			        SharedPreferences prefs = getActivity().getSharedPreferences(BluetoothOptionsActivity.PREFS_NAME, Context.MODE_PRIVATE);
			        Editor editor = prefs.edit();
			        editor.putString(BluetoothOptionsActivity.PREF_AUTOSTART_STREAM, mSelectedMenuItem.getUri().toString());
			        editor.commit();		
					return true;
				default:
					return false;
		    }
		}
    	
    };
    
	@Override
	public void onClick(View view, UriBean uri) {
		showPopup(view, uri);
	}

	@Override
	public Loader<List<UriBean>> onCreateLoader(int id, Bundle args) {
        // This is called when a new Loader needs to be created.  This
        // sample only has one Loader with no arguments, so it is simple.
        return new UriBeanLoader(getActivity());
	}

	@Override
	public void onLoadFinished(Loader<List<UriBean>> loader, List<UriBean> data) {
		// keep the scroll position: a saved one after the screen was recreated,
		// otherwise the current one (the list reloads every time it comes back)
		final android.widget.ListView list = getView() != null ? getListView() : null;
		int keepPos = -1;
		int keepTop = 0;
		if (mScrollPos >= 0) {
			keepPos = mScrollPos;
			keepTop = mScrollTop;
		} else if (list != null && list.getChildCount() > 0 && mAdapter.getCount() > 0) {
			keepPos = list.getFirstVisiblePosition();
			keepTop = list.getChildAt(0).getTop() - list.getPaddingTop();
		}
		// who moves with the keys stays on the same station (what is set below is also the row that Enter plays)
		long station = -1;
		int at = list == null || list.isInTouchMode() ? -1 : list.getSelectedItemPosition();
		if (mScrollPos < 0 && at >= 0 && at < mAdapter.getCount() && list.getSelectedView() != null) {
			station = mAdapter.getItem(at).getId();
			keepPos = at;
			keepTop = list.getSelectedView().getTop() - list.getPaddingTop();
		}

		// Set the new data in the adapter (Metro: only what the tab / search shows).
		mAll = new ArrayList<UriBean>(data);
		data = filtered();
        mAdapter.setNotifyOnChange(false);
        mAdapter.clear();
		for (int i = 0; i < data.size(); i++) {
			mAdapter.add(data.get(i));
			if (station != -1 && data.get(i).getId() == station) keepPos = i;
		}
		mAdapter.notifyDataSetChanged();
		updateListState();

		if (list != null && keepPos >= 0 && data.size() > 0) {
			final int pos = Math.min(keepPos, data.size() - 1);
			final int top = keepTop;
			list.setSelectionFromTop(pos, top);
			// once more after the list has been laid out with the new items
			list.post(new Runnable() {
				public void run() {
					list.setSelectionFromTop(pos, top);
					mScrollPos = -1;
				}
			});
		}
	}

	// ---- Metro: tabs, favourites, search ----

	public static final int TAB_ALL = 0, TAB_FAVORITES = 1, TAB_RECENT = 2;
	private int mTab = TAB_ALL;
	private String mQuery = "";
	private List<UriBean> mAll = new ArrayList<UriBean>();

	/** What was typed to find a station (Metro: in the search box of the panorama). */
	public void setMetroQuery(String query) {
		mQuery = query == null ? "" : query;
		applyFilter();
		if (getView() != null) getListView().setSelection(0);
	}

	/** Metro panorama: show a tab (All / Favourites / Recent). */
	public void selectMetroTab(int tab) {
		mTab = tab;
		if (getView() != null) {
			com.google.android.material.tabs.TabLayout tabs = getView().findViewById(R.id.metro_tabs);
			if (tabs != null && tabs.getTabAt(tab) != null) tabs.getTabAt(tab).select();
		}
		applyFilter();
	}

	/** Metro panorama: open an address the way a link does. */
	public void openMetroUri(String uri) {
		if (uri != null && getView() != null) processUri(uri);
	}

	/** For tests: the tab shown. */
	public int getMetroTab() {
		return mTab;
	}

	private List<UriBean> filtered() {
		boolean metro = net.sourceforge.servestream.utils.AppearanceSettings.isMetro();
		String typed = mQuery == null ? "" : mQuery.trim();
		if (!metro && typed.length() == 0) {
			return mAll;
		}
		List<UriBean> out = new ArrayList<UriBean>();
		for (UriBean u : mAll) {
			if (metro && mTab == TAB_FAVORITES && !u.isFavorite()) continue;
			if (metro && mTab == TAB_RECENT && u.getLastConnect() <= 0) continue;
			out.add(u);
		}
		if (metro && mTab == TAB_RECENT) {
			java.util.Collections.sort(out, new java.util.Comparator<UriBean>() {
				public int compare(UriBean a, UriBean b) {
					return Long.compare(b.getLastConnect(), a.getLastConnect());
				}
			});
		}
		return typed.length() == 0 ? out : found(out, typed);
	}

	/** Those that fit what was typed, the best first: Enter plays that one. */
	private static List<UriBean> found(List<UriBean> in, String typed) {
		java.util.TreeMap<Integer, List<UriBean>> found = new java.util.TreeMap<Integer, List<UriBean>>();
		for (UriBean u : in) {
			int fit = StationFinder.fit(u.getNickname(), u.getUri() == null ? null : u.getUri().toString(), typed);
			if (fit < 0) continue;
			if (!found.containsKey(fit)) found.put(fit, new ArrayList<UriBean>());
			found.get(fit).add(u);
		}
		List<UriBean> out = new ArrayList<UriBean>();
		for (List<UriBean> some : found.values()) out.addAll(some);
		return out;
	}

	private void applyFilter() {
		if (mAdapter == null) return;
		List<UriBean> data = filtered();
		mAdapter.setNotifyOnChange(false);
		mAdapter.clear();
		for (UriBean u : data) mAdapter.add(u);
		mAdapter.notifyDataSetChanged();
		updateListState();
	}

	/** Drag sorting only on the full list (it writes down the places of all that it holds); an empty text that fits. */
	private void updateListState() {
		if (getView() == null) return;
		boolean finding = mQuery != null && mQuery.trim().length() > 0;
		boolean metro = net.sourceforge.servestream.utils.AppearanceSettings.isMetro();
		((DragSortListView) getListView()).setDragEnabled(!finding && (!metro || mTab == TAB_ALL));
		android.widget.TextView empty = getView().findViewById(android.R.id.empty);
		if (empty != null) {
			int text = R.string.no_urls_label;
			if (finding) text = R.string.metro_empty_search;
			else if (metro && mTab == TAB_FAVORITES) text = R.string.metro_empty_favorites;
			else if (metro && mTab == TAB_RECENT) text = R.string.metro_empty_recent;
			empty.setText(text);
		}
		showFound(finding);
	}

	// ---- a keyboard: letters find a station, digits play one ----

	private View mFindBar;
	private EditText mFindText;
	private final androidx.activity.OnBackPressedCallback mFindBack = new androidx.activity.OnBackPressedCallback(false) {
		@Override
		public void handleOnBackPressed() {
			find(false);
		}
	};

	private static boolean isMetro() {
		return net.sourceforge.servestream.utils.AppearanceSettings.isMetro();
	}

	private void setUpFindBar(View view) {
		mFindBar = view.findViewById(R.id.find_bar);
		mFindText = (EditText) view.findViewById(R.id.find_text);
		if (isMetro()) {
			// (there the box is above the sections)
			if (net.sourceforge.servestream.keyboard.KeyboardFocus.hasKeyboard(getActivity()) && findBox() != null) {
				findBox().setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
				findBox().setOnEditorActionListener(mEnter);
			}
			return;
		}
		mQuery = "";
		mFindBack.setEnabled(false);
		mFindText.setCursorVisible(!net.sourceforge.servestream.utils.Eink.isOn()); // (it would blink)
		mFindText.addTextChangedListener(new TextWatcher() {
			public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
			public void onTextChanged(CharSequence s, int start, int before, int count) { }
			public void afterTextChanged(Editable s) {
				if (!s.toString().equals(mQuery)) setMetroQuery(s.toString());
			}
		});
		mFindText.setOnEditorActionListener(mEnter);
		view.findViewById(R.id.find_close).setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				find(false);
			}
		});
	}

	/** Enter that came by way of the keyboard app: some of them make an order of it (Go) and keep the key. */
	private final TextView.OnEditorActionListener mEnter = new TextView.OnEditorActionListener() {
		public boolean onEditorAction(TextView v, int action, KeyEvent event) {
			if (event == null || (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)) playFound();
			return true;
		}
	};

	/** Where one types what to find. */
	private EditText findBox() {
		return !isMetro() ? mFindText
				: getActivity() == null ? null : (EditText) getActivity().findViewById(R.id.metro_search);
	}

	private boolean isFinding() {
		EditText box = findBox();
		return box != null && box.isShown();
	}

	private void find(boolean on) {
		if (getView() == null) return;
		if (isMetro() && getActivity() instanceof MainActivity) {
			((MainActivity) getActivity()).metroFind(on);
		} else {
			mFindBar.setVisibility(on ? View.VISIBLE : View.GONE);
			mFindBack.setEnabled(on);
			// (they give their place to what was found)
			showWhatPlays(!on);
			mFab.setVisibility(on ? View.GONE : View.VISIBLE);
			if (!on) {
				mFindText.setText("");
				((android.view.inputmethod.InputMethodManager) getActivity().getSystemService(Context.INPUT_METHOD_SERVICE))
						.hideSoftInputFromWindow(mFindText.getWindowToken(), 0);
			}
		}
		if (on) {
			findBox().requestFocus();
			findBox().setSelection(findBox().length());
		} else {
			getListView().requestFocus();
		}
	}

	/** The small player below the list, if this screen has one. */
	private void showWhatPlays(boolean on) {
		View place = getActivity() == null ? null : getActivity().findViewById(R.id.mini_controller_place);
		if (place != null) place.setVisibility(on ? View.VISIBLE : View.GONE);
	}

	/** How many there are, and what was typed as a Korean keyboard would write it, when it was found by that. */
	private void showFound(boolean finding) {
		if (mFindBar == null) return;
		String said = "";
		if (finding) {
			String typed = mQuery.trim();
			said = String.valueOf(mAdapter.getCount());
			if (mAdapter.getCount() > 0 && !StationFinder.isLatin(mAdapter.getItem(0).getNickname(), typed)
					&& StationFinder.fit(mAdapter.getItem(0).getNickname(), null, typed) >= 0) {
				said = StationFinder.hangul(typed) + "  " + said;
			}
		}
		((TextView) mFindBar.findViewById(R.id.find_count)).setText(said);
	}

	private void playFound() {
		if (mQuery != null && mQuery.trim().length() > 0 && mAdapter.getCount() > 0) {
			String uri = mAdapter.getItem(0).getUri().toString();
			find(false);
			processUri(uri);
		}
	}

	/** A key was pressed while the list is on the screen (the activity asks before its views hear of it). */
	public boolean onKey(KeyEvent event) {
		if (getView() == null) return false;
		int key = event.getKeyCode();
		if (key == KeyEvent.KEYCODE_ALT_LEFT || key == KeyEvent.KEYCODE_ALT_RIGHT) {
			mAdapter.showNumbers(event.getAction() == KeyEvent.ACTION_DOWN && !isFinding());
			return false;
		}
		return mKeys.onKey(event);
	}

	private final Keys mKeys = new Keys() {
		@Override
		protected boolean onUpFirst(KeyEvent event) {
			if (!isEnter(event.getKeyCode()) || !isFinding() || getActivity().getCurrentFocus() != findBox()) return false;
			playFound();
			return true;
		}

		@Override
		protected boolean onDown(KeyEvent event) {
			if (mActionMode != null) {
				return false; // (rows are being chosen: they are to stay where they are)
			}
			int key = event.getKeyCode(), letter = event.getUnicodeChar();
			EditText box = findBox();
			View focus = getActivity().getCurrentFocus();
			boolean finding = isFinding(), typing = finding && focus == box;
			if (!typing && focus != null && focus.onCheckIsTextEditor()) {
				return false;
			}
			if (isEnter(key)) {
				if (typing) {
					if (event.getRepeatCount() == 0) playFound();
					return true;
				}
				return event.isShiftPressed() && showMenuOfSelected();
			}
			switch (key) {
				case KeyEvent.KEYCODE_MENU:
					return showMenuOfSelected();
				case KeyEvent.KEYCODE_ESCAPE:
					if (finding) find(false);
					return finding;
				case KeyEvent.KEYCODE_DEL:
					if (finding && box.length() == 0) {
						find(false);
						return true;
					}
					if (finding && !typing) {
						find(true);
						box.getText().delete(box.length() - 1, box.length());
						return true;
					}
					return false;
			}
			switch (Shortcuts.inList(key, letter, finding, isHeld(event))) {
				case Shortcuts.FIND:
					if (typing) return false; // (it goes there by itself)
					find(true);
					// (a stroke only opens it. A view that has just come does not hear of this key any more)
					if (finding || letter != '/') box.append(new String(Character.toChars(letter == 0 ? ' ' : letter)));
					return true;
				case Shortcuts.STATION:
					int number = Shortcuts.number(key, letter);
					if (event.getRepeatCount() == 0 && number <= mAdapter.getCount()) {
						mAdapter.showNumbers(false);
						processUri(mAdapter.getItem(number - 1).getUri().toString());
					}
					return true;
				case Shortcuts.PLAY_OR_PAUSE:
					if (event.getRepeatCount() == 0) MusicUtils.playOrPause();
					return true;
				case Shortcuts.HELP:
					KeyboardHelp.show(getActivity());
					return true;
				default:
					return false;
			}
		}
	};

	/** The menu at the end of a row, for the one that is selected with the keys. */
	private boolean showMenuOfSelected() {
		View row = getListView().isFocused() ? getListView().getSelectedView() : null;
		View dots = row == null ? null : row.findViewById(R.id.overflow_menu_button);
		if (dots == null) return false;
		mStar = isMetro() ? row.findViewById(R.id.favorite_button) : null;
		dots.performClick();
		mStar = null;
		return true;
	}

	/** Metro: the star of the row whose menu was opened with a key. The keys cannot get to it otherwise. */
	private View mStar;

	@Override
	public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
		super.onCreateOptionsMenu(menu, inflater);
		if (!net.sourceforge.servestream.utils.AppearanceSettings.isMetro()
				|| menu.findItem(R.id.menu_item_search_stations) != null) {
			return;
		}
		MenuItem item = menu.add(Menu.NONE, R.id.menu_item_search_stations, 0, R.string.metro_search_stations);
		item.setIcon(R.drawable.ic_m3_search);
		item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
		androidx.appcompat.widget.SearchView search = new androidx.appcompat.widget.SearchView(
				((androidx.appcompat.app.AppCompatActivity) getActivity()).getSupportActionBar().getThemedContext());
		search.setQueryHint(getString(R.string.metro_search_stations));
		search.setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
			public boolean onQueryTextSubmit(String query) {
				return true;
			}
			public boolean onQueryTextChange(String text) {
				mQuery = text;
				applyFilter();
				return true;
			}
		});
		item.setActionView(search);
		item.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
			public boolean onMenuItemActionExpand(MenuItem i) {
				return true;
			}
			public boolean onMenuItemActionCollapse(MenuItem i) {
				mQuery = "";
				applyFilter();
				return true;
			}
		});
	}

	@Override
	public void onLoaderReset(Loader<List<UriBean>> loader) {
		// Clear the data in the adapter.
		mAdapter.clear();
	}
	
	private ActionMode.Callback mActionModeCallback = new ActionMode.Callback() {

	    // Called when the action mode is created; startActionMode() was called
	    @Override
	    public boolean onCreateActionMode(ActionMode mode, Menu menu) {
	        // Inflate a menu resource providing context menu items
	        MenuInflater inflater = mode.getMenuInflater();
	        inflater.inflate(R.menu.main_activity_action_mode_menu, menu);
	        return true;
	    }

	    // Called each time the action mode is shown. Always called after onCreateActionMode, but
	    // may be called multiple times if the mode is invalidated.
	    @Override
	    public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
	        return false; // Return false if nothing is done
	    }

	    // Called when the user selects a contextual menu item
	    @Override
	    public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
	        switch (item.getItemId()) {
	        	case R.id.menu_item_delete:
	        		SparseBooleanArray checked = getListView().getCheckedItemPositions();
					List<UriBean> selectedItems = new ArrayList<UriBean>();
			        for (int i = 0; i < checked.size(); i++) {
			            // Item position in adapter
			            int position = checked.keyAt(i);
			            // Add sport if it is checked i.e.) == TRUE!
			            if (checked.valueAt(i)) {
			                selectedItems.add(mAdapter.getItem(position));
			            }
			        }
			        
			        for (int i = 0; i < selectedItems.size(); i++) {
			        	mStreamdb.deleteUri(selectedItems.get(i));
			        	// the picture goes with the station (a new station may reuse its number)
			        	net.sourceforge.servestream.utils.StationImages.delete(getActivity(), selectedItems.get(i).getId());
			        }
			        
					mode.finish(); // Action picked, so close the CAB
					
					updateList();
	        		return true;
	            default:
	                return false;
	        }
	    }

	    // Called when the user exits the action mode
	    @Override
	    public void onDestroyActionMode(ActionMode mode) {
	        mActionMode = null;
	        
	        for (int i = 0; i < getListView().getCount(); i++) {
	        	View view = getListView().getChildAt(i);
	        	if (view != null) {
	        		view.setBackgroundResource(0);
	        		getListView().setItemChecked(i, false);
	        	}
	        }
            
	        mAdapter.notifyDataSetChanged();
	    }
	};
	
	private DragSortListView.DropListener dropListener = new DragSortListView.DropListener() {

		@Override
		public void drop(int from, int to) {
			int listPosition = 1;
			
			UriBean item = mAdapter.getItem(from);
			
            mAdapter.remove(item);
            mAdapter.insert(item, to);
            
    		List<UriBean> uris = new ArrayList<UriBean>(mAdapter.getCount());
			
    		for (int i = 0; i < mAdapter.getCount(); i++) {
    			uris.add(mAdapter.getItem(i));
    		}
    		
			StreamDatabase database = new StreamDatabase(getActivity());
			SQLiteDatabase db = database.getWritableDatabase();
			
			ContentValues values = new ContentValues();
			
			for (int i = 0; i < uris.size(); i++) {
				values.clear();
				values.put(StreamDatabase.FIELD_STREAM_LIST_POSITION, listPosition);
				listPosition++;
				
				mStreamdb.updateUri(uris.get(i), values);
			}
			
			db.close();
			database.close();
			
			updateList();
		}
	};
}
