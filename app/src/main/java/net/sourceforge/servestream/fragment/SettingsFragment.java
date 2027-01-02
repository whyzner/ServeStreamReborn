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

package net.sourceforge.servestream.fragment;

import java.math.BigInteger;
import java.security.SecureRandom;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.activity.AboutActivity;
import net.sourceforge.servestream.activity.BluetoothOptionsActivity;
import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.keyboard.KeyboardFocus;
import net.sourceforge.servestream.keyboard.KeyboardHelp;
import net.sourceforge.servestream.utils.BackupUtils;
import net.sourceforge.servestream.utils.Constants;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.recorder.RecordingStore;
import net.sourceforge.servestream.recorder.UsbStorage;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.Preference.OnPreferenceChangeListener;
import android.preference.Preference.OnPreferenceClickListener;
import android.preference.PreferenceScreen;
import android.util.Log;
import android.widget.Toast;

public class SettingsFragment extends net.sourceforge.servestream.preference.PreferenceFragment {
	private static final String TAG = SettingsFragment.class.getName();

	
	private static final String PREF_BLUETOOTH_OPTIONS = "bluetooth_options";
	private static final String PREF_BACKUP = "backup";
	private static final String PREF_RESTORE = "restore";
	private static final String PREF_ABOUT = "about";
	private static final String PREF_KEYBOARD = "keyboard";
	
	@Override
	public void onActivityCreated(Bundle savedInstanceState) {
		super.onActivityCreated(savedInstanceState);
		
		// Always (re)build: after a theme or language change the activity is
		// recreated and the restored fragment starts with an empty screen.
		{
			addPreferencesFromResource(R.xml.preferences);

			findPreference(PREF_BLUETOOTH_OPTIONS).setOnPreferenceClickListener(
					new OnPreferenceClickListener() {

						@Override
						public boolean onPreferenceClick(Preference preference) {
							getActivity().startActivity(new Intent(
									getActivity(), BluetoothOptionsActivity.class));
							return true;
						}

					});

			findPreference(PREF_ABOUT).setOnPreferenceClickListener(
					new OnPreferenceClickListener() {

						@Override
						public boolean onPreferenceClick(Preference preference) {
							getActivity().startActivity(new Intent(
									getActivity(), AboutActivity.class));
							return true;
						}

					});

			if (KeyboardFocus.hasKeyboard(getActivity())) {
				findPreference(PREF_KEYBOARD).setOnPreferenceClickListener(new OnPreferenceClickListener() {
					@Override
					public boolean onPreferenceClick(Preference preference) {
						KeyboardHelp.show(getActivity());
						return true;
					}
				});
			} else {
				((android.preference.PreferenceGroup) findPreference("other")).removePreference(findPreference(PREF_KEYBOARD));
			}

			// switches and drop-down boxes (first made for Metro); the classic theme keeps the
			// check boxes and plain rows of ServeStream Classic
			metroWidgets(getPreferenceScreen());

			android.preference.ListPreference themePref = (android.preference.ListPreference)
					findPreference(net.sourceforge.servestream.utils.AppearanceSettings.KEY_THEME);
			themePref.setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference preference, Object newValue) {
					int wasRetro = net.sourceforge.servestream.utils.AppearanceSettings.retroStyle();
					// switched when the user leaves the app: doing it now would close this screen
					net.sourceforge.servestream.utils.AppearanceSettings.requestIcon(getActivity(), (String) newValue);
					boolean modeChanged = net.sourceforge.servestream.utils.AppearanceSettings.applyTheme((String) newValue);
					if (wasRetro != net.sourceforge.servestream.utils.AppearanceSettings.retroStyle() && !modeChanged) {
						// same day/night mode: redraw this screen ourselves (after the choice is saved)
						final android.app.Activity activity = getActivity();
						new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
							public void run() {
								if (activity != null && !activity.isFinishing()) activity.recreate();
							}
						});
					}
					return true;
				}
			});

			findPreference(PreferenceConstants.TIME_SHIFT).setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference preference, Object newValue) {
					if (Boolean.TRUE.equals(newValue) && getActivity() != null) {
						net.sourceforge.servestream.recorder.BackgroundPermission.askWithTimeShift(getActivity());
					}
					return true;
				}
			});

			mStoragePref = (android.preference.ListPreference) findPreference(PreferenceConstants.RECORDING_STORAGE);
			// The list shows what is plugged in now; the choice itself is kept (by us) while the
			// card or drive is away, and counts again when it is back.
			mStoragePref.setPersistent(false);
			mStoragePref.setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference preference, Object newValue) {
					if (RecordingStore.USB.equals(newValue) && !UsbStorage.isReady(getActivity())) {
						// Android lets apps write to a USB drive only after it was picked once
						Toast.makeText(getActivity(), R.string.recording_usb_pick, Toast.LENGTH_LONG).show();
						startPicker(UsbStorage.pickerIntent(getActivity()), REQUEST_USB,
								new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE));
						return false;
					}
					saveStorage((String) newValue);
					return true;
				}
			});
			showStorages();

			android.preference.ListPreference languagePref = (android.preference.ListPreference)
					findPreference(net.sourceforge.servestream.utils.AppearanceSettings.KEY_LANGUAGE);
			languagePref.setValue(net.sourceforge.servestream.utils.AppearanceSettings.currentLanguage());
			languagePref.setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference preference, Object newValue) {
					net.sourceforge.servestream.utils.AppearanceSettings.applyLanguage((String) newValue);
					return true;
				}
			});

			/*findPreference(PreferenceConstants.THEME).setOnPreferenceChangeListener(
                    new OnPreferenceChangeListener() {

                        @Override
                        public boolean onPreferenceChange(Preference preference, Object newValue) {
                			Intent intent = new Intent(getActivity(), MainActivity.class);
                			intent.putExtra("restart_app", true);
                			intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                			startActivity(intent);
                			getActivity().finish();
                            return true;
                        }
                    });*/
		}
	}

	private static final int REQUEST_BACKUP = 0x5b01;
	private static final int REQUEST_RESTORE = 0x5b02;
	private static final int REQUEST_USB = 0x5b03;

	private android.preference.ListPreference mStoragePref;
	private boolean mStorageReceiver;
	private final android.os.Handler mStorageHandler = new android.os.Handler(android.os.Looper.getMainLooper());
	private final Runnable mShowStorages = new Runnable() {
		@Override
		public void run() {
			showStorages();
		}
	};
	private final android.content.BroadcastReceiver mStorageListener = new android.content.BroadcastReceiver() {
		@Override
		public void onReceive(android.content.Context context, Intent intent) {
			// a USB drive is ready to use only some seconds after it was plugged in
			mStorageHandler.removeCallbacks(mShowStorages);
			for (int delay : new int[] {0, 2000, 5000, 10000}) {
				mStorageHandler.postDelayed(mShowStorages, delay);
			}
		}
	};

	private void saveStorage(String storage) {
		android.preference.PreferenceManager.getDefaultSharedPreferences(getActivity()).edit()
				.putString(PreferenceConstants.RECORDING_STORAGE, storage).apply();
	}

	/** SD card and USB drive are in the list only while they are there. */
	private void showStorages() {
		android.app.Activity activity = getActivity();
		if (mStoragePref == null || activity == null) {
			return;
		}
		java.util.List<String> storages = RecordingStore.available(activity);
		CharSequence[] entries = new CharSequence[storages.size()];
		for (int i = 0; i < entries.length; i++) {
			entries[i] = getString(RecordingStore.label(storages.get(i)));
		}
		mStoragePref.setEntries(entries);
		mStoragePref.setEntryValues(storages.toArray(new CharSequence[0]));
		String chosen = RecordingStore.chosen(activity);
		mStoragePref.setValue(storages.contains(chosen) ? chosen : RecordingStore.INTERNAL);
	}

	@Override
	public void onResume() {
		super.onResume();
		if (getActivity() != null) {
			net.sourceforge.servestream.recorder.BackgroundPermission.backFromSettings(getActivity());
		}
		showStorages();
		if (getActivity() == null || mStorageReceiver) {
			return;
		}
		android.content.IntentFilter card = new android.content.IntentFilter();
		card.addAction(Intent.ACTION_MEDIA_MOUNTED);
		card.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
		card.addAction(Intent.ACTION_MEDIA_REMOVED);
		card.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
		card.addDataScheme("file");
		net.sourceforge.servestream.utils.Compat.register(getActivity(), mStorageListener, card);
		android.content.IntentFilter usb = new android.content.IntentFilter();
		usb.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
		usb.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
		net.sourceforge.servestream.utils.Compat.register(getActivity(), mStorageListener, usb);
		mStorageReceiver = true;
	}

	@Override
	public void onPause() {
		mStorageHandler.removeCallbacks(mShowStorages);
		if (mStorageReceiver && getActivity() != null) {
			try {
				getActivity().unregisterReceiver(mStorageListener);
			} catch (IllegalArgumentException e) {
				// was not registered
			}
		}
		mStorageReceiver = false;
		super.onPause();
	}

	@Override
	public void onActivityResult(int requestCode, int resultCode, Intent data) {
		if (requestCode == REQUEST_USB) {
			if (resultCode == android.app.Activity.RESULT_OK && data != null && getActivity() != null) {
				if (UsbStorage.accept(getActivity(), data.getData())) {
					saveStorage(RecordingStore.USB);
					showStorages();
				} else {
					Toast.makeText(getActivity(), R.string.recording_usb_wrong, Toast.LENGTH_LONG).show();
				}
			}
			return;
		}
		if ((requestCode == REQUEST_BACKUP || requestCode == REQUEST_RESTORE)) {
			if (resultCode == android.app.Activity.RESULT_OK && data != null && data.getData() != null) {
				if (requestCode == REQUEST_BACKUP) {
					BackupUtils.backup(getActivity(), data.getData());
				} else {
					BackupUtils.restore(getActivity(), data.getData());
				}
			}
			return;
		}
		super.onActivityResult(requestCode, resultCode, data);
	}

	/** Opens the file picker; some devices have none (TV boxes, Android Go, some tablets). */
	private void startPicker(Intent intent, int request, Intent fallback) {
		try {
			startActivityForResult(intent, request);
			return;
		} catch (android.content.ActivityNotFoundException | SecurityException e) {
			// try the fallback below
		}
		if (fallback != null) {
			try {
				startActivityForResult(fallback, request);
				return;
			} catch (android.content.ActivityNotFoundException | SecurityException e) {
				// tell the user below
			}
		}
		net.sourceforge.servestream.utils.SafeIntents.noApp(getActivity());
	}

	@Override
	public boolean onPreferenceTreeClick (PreferenceScreen preferenceScreen, Preference preference) {
		if (preference.getKey() != null) {
			if (preference.getKey().equals(PREF_BACKUP)) {
				Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
						.addCategory(Intent.CATEGORY_OPENABLE)
						.setType("application/json")
						.putExtra(Intent.EXTRA_TITLE, BackupUtils.SUGGESTED_NAME);
				startPicker(intent, REQUEST_BACKUP, null);
			} else if (preference.getKey().equals(PREF_RESTORE)) {
				Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
						.addCategory(Intent.CATEGORY_OPENABLE)
						.setType("*/*");
				// without the system file picker, any app that hands out a file
				startPicker(intent, REQUEST_RESTORE, new Intent(Intent.ACTION_GET_CONTENT)
						.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"));
			} 
		}
		
		return true;
	}


	/**
	 * Switches instead of check boxes, drop-down boxes for theme and language. The classic theme
	 * has the settings of ServeStream Classic instead: check boxes, and theme / language as
	 * plain rows with the current choice under the title (a tap opens the list as before).
	 */
	private static void metroWidgets(android.preference.PreferenceGroup group) {
		boolean classic = net.sourceforge.servestream.utils.AppearanceSettings.isClassic();
		for (int i = 0; i < group.getPreferenceCount(); i++) {
			Preference p = group.getPreference(i);
			if (p instanceof android.preference.PreferenceGroup) {
				metroWidgets((android.preference.PreferenceGroup) p);
			} else if (p instanceof android.preference.CheckBoxPreference) {
				p.setWidgetLayoutResource(classic ? R.layout.classic_pref_checkbox : R.layout.metro_pref_switch);
			} else if (p instanceof net.sourceforge.servestream.preference.ValueBoxListPreference) {
				if (!classic) {
					p.setWidgetLayoutResource(R.layout.metro_pref_dropdown);
				}
			}
		}
	}
}
