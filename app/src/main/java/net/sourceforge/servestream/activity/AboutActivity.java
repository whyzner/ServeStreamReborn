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

package net.sourceforge.servestream.activity;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.preference.UserPreferences;
import android.os.Bundle;
import androidx.appcompat.app.ActionBar;
import android.view.MenuItem;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class AboutActivity extends ActionBarActivity {

	@Override
	public void onCreate(Bundle savedInstanceState) {
        setTheme(UserPreferences.getTheme());
		super.onCreate(savedInstanceState);
		String html;
		try {
			java.io.InputStream in = getAssets().open("about.html");
			java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
			}
			in.close();
			html = out.toString("UTF-8").replace("{{VERSION}}", net.sourceforge.servestream.BuildConfig.VERSION_NAME);
		} catch (java.io.IOException e) {
			html = "ServeStream " + net.sourceforge.servestream.BuildConfig.VERSION_NAME;
		}
		try {
			setContentView(R.layout.activity_about);

			WebView webview = (WebView) findViewById(R.id.about_webview);
			// the page comes from the app's assets (still allowed); no other local files or providers
			webview.getSettings().setAllowFileAccess(false);
			webview.getSettings().setAllowContentAccess(false);
			webview.setWebViewClient(new WebViewClient() {

				@Override
				public boolean shouldOverrideUrlLoading(WebView view, String url) {
					view.loadUrl(url);
					return false;
				}

			});
			webview.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null);
		} catch (RuntimeException | LinkageError e) {
			showAsText(html, e);
		}

		ActionBar actionBar = getSupportActionBar();
		if (actionBar != null) {
			actionBar.setDisplayHomeAsUpEnabled(true);
		}
	}

	/**
	 * No usable WebView on this device (none installed, turned off or being
	 * updated: TV boxes, stripped-down systems, app containers). Inflating the
	 * page crashed the app there; it now shows the same page as plain text.
	 */
	private void showAsText(String html, Throwable why) {
		android.util.Log.w("AboutActivity", "No WebView, showing the page as text: " + why);
		String body = html.replaceAll("(?is)<head.*?</head>|<style.*?</style>|<script.*?</script>", "");
		android.widget.TextView text = new android.widget.TextView(this);
		int pad = Math.round(20 * getResources().getDisplayMetrics().density);
		text.setPadding(pad, pad, pad, pad);
		// selectable text, links not clickable: a device without WebView often has no browser either
		text.setTextIsSelectable(true);
		text.setText(androidx.core.text.HtmlCompat.fromHtml(body, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT));
		android.widget.ScrollView scroll = new android.widget.ScrollView(this);
		scroll.addView(text);
		setContentView(scroll);
	}
	
	@Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
    		case android.R.id.home:
    			finish();
    			return true;
            default:
                break;
        }
        return super.onOptionsItemSelected(item);
    }
}
