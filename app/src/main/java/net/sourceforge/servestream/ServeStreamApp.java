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

package net.sourceforge.servestream;

import net.sourceforge.servestream.preference.UserPreferences;
import android.app.Application;

/** Main application class. */
public class ServeStreamApp extends Application {

	private static ServeStreamApp sInstance;

	/** The application, for the few places that are created without a context (may be null in tests). */
	public static android.content.Context context() {
		return sInstance;
	}

	@Override
	public void onCreate() {
		super.onCreate();
		sInstance = this;
		net.sourceforge.servestream.utils.CrashReporter.install(this);
		net.sourceforge.servestream.utils.EdgeToEdge.install(this);
		// wallpaper colours, except in the classic and Metro looks which have fixed colours
		com.google.android.material.color.DynamicColors.applyToActivitiesIfAvailable(this,
				new com.google.android.material.color.DynamicColorsOptions.Builder()
						.setPrecondition(new com.google.android.material.color.DynamicColors.Precondition() {
							@Override
							public boolean shouldApplyDynamicColors(android.app.Activity activity, int theme) {
								return !net.sourceforge.servestream.utils.AppearanceSettings.isRetro();
							}
						}).build());
		net.sourceforge.servestream.utils.AppearanceSettings.install(this);
		net.sourceforge.servestream.keyboard.KeyboardFocus.install(this);
		UserPreferences.createInstance(this);
		// a theme offered up to 2.15.8 only (system, platinum, real) is replaced and saved here
		final String theme = net.sourceforge.servestream.utils.AppearanceSettings.storedTheme(this);
		net.sourceforge.servestream.utils.AppearanceSettings.applyTheme(theme);
		// keep the home screen icon in step with the theme (e.g. after an update);
		// applied once no screen of the app is showing
		net.sourceforge.servestream.utils.AppearanceSettings.requestIcon(this, theme);
	}
}
