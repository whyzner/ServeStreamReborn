/*
 * ServeStream: A HTTP stream browser/player for Android
 * Copyright 2013 William Seemann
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

package net.sourceforge.servestream.receiver;


import net.sourceforge.servestream.service.MediaPlaybackService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.NetworkInfo.State;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiManager.WifiLock;
import android.util.Log;

public class ConnectivityReceiver extends BroadcastReceiver {
	private static final String TAG = ConnectivityReceiver.class.getName();

	private Context mContext = null;
	private boolean mIsConnected = false;
	final private WifiLock mWifiLock;
	private boolean mInUse;
	private boolean mLockingWifi;
	private Object[] mLock = new Object[0];

	public ConnectivityReceiver(Context context, boolean lockingWifi) {
		mContext = context;
		
		final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
		// the application's: before Android 7 a WifiManager kept the context it came from (a leak)
		final WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
		
		// devices without Wi-Fi (TV boxes on Ethernet, cars, some app containers) have no
		// WifiManager: play without the lock instead of failing to start the player
		WifiLock lock = null;
		if (wm != null) {
			try {
				// keeps Wi-Fi from being switched off with the screen, as Android 9 and older
				// may do. It lets Wi-Fi save power, which playing does not mind (Recorder has
				// a lock of its own that does not).
				lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, TAG);
				lock.setReferenceCounted(false);
			} catch (RuntimeException e) {
				android.util.Log.w(TAG, "No Wi-Fi lock on this device: " + e);
			}
		}
		mWifiLock = lock;

		final NetworkInfo info = cm.getActiveNetworkInfo();
		if (info != null) {
			mIsConnected = (info.getState() == State.CONNECTED);
		}

		mLockingWifi = lockingWifi;
		
		IntentFilter filter = new IntentFilter();
		filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
		net.sourceforge.servestream.utils.Compat.register(context, this, filter);
	}
	
	@Override
	public void onReceive(Context context, Intent intent) {
		final String action = intent.getAction();

		if (action.equals(ConnectivityManager.CONNECTIVITY_ACTION)) {
			boolean noConnectivity = intent.getBooleanExtra(ConnectivityManager.EXTRA_NO_CONNECTIVITY, false);
			boolean isFailover = intent.getBooleanExtra(ConnectivityManager.EXTRA_IS_FAILOVER, false);

			Log.d(TAG, "onReceived() called; noConnectivity? " + noConnectivity + "; isFailover? " + isFailover);

			if (noConnectivity && !isFailover && mIsConnected) {
				mIsConnected = false;
				Intent i = new Intent(MediaPlaybackService.PAUSE_ACTION);
				i.putExtra("from_connectivity_receiver", true);
				net.sourceforge.servestream.utils.Compat.sendInternal(context, i);
			} else if (!mIsConnected) {
				ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
			    NetworkInfo info = manager.getActiveNetworkInfo();
				
				if (info != null && (mIsConnected = (info.getState() == State.CONNECTED))) {
					Intent i = new Intent(MediaPlaybackService.TOGGLEPAUSE_ACTION);
					i.putExtra("from_connectivity_receiver", true);
					net.sourceforge.servestream.utils.Compat.sendInternal(context, i);
				}
			}
		}
	}

	/**
	 *
	 */
	public void cleanup() {
		if (mWifiLock != null && mWifiLock.isHeld()) {
			mWifiLock.release();
		}
		
		mContext.unregisterReceiver(this);
	}

	/** Whether something is received now: only then is Wi-Fi kept on. */
	public void setInUse(boolean inUse) {
		synchronized (mLock) {
			mInUse = inUse;
			holdOrRelease();
		}
	}

	/** The setting "Keep Wi-Fi active". */
	public void setWantWifiLock(boolean lockingWifi) {
		synchronized (mLock) {
			mLockingWifi = lockingWifi;
			holdOrRelease();
		}
	}

	/** @return whether Wi-Fi is kept on now */
	public boolean holdsWifiLock() {
		return mWifiLock != null && mWifiLock.isHeld();
	}

	private void holdOrRelease() {
		if (mWifiLock == null || (mInUse && mLockingWifi) == mWifiLock.isHeld()) {
			return;
		}
		try {
			if (mInUse && mLockingWifi) {
				mWifiLock.acquire();
			} else {
				mWifiLock.release();
			}
		} catch (RuntimeException e) {
			// the system has only so many of these locks for each app
			Log.w(TAG, "Wi-Fi lock: " + e);
		}
	}

	/**
	 * @return whether we're connected to a network
	 */
	public boolean isConnected() {
		return mIsConnected;
	}
}
