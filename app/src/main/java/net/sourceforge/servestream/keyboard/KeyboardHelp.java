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

package net.sourceforge.servestream.keyboard;

import android.app.Activity;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.utils.Eink;

/** A window that says what the keys do (see Shortcuts). */
public final class KeyboardHelp {
    private static final Object[][] IN_LIST = {
            {"A \u2013 Z", R.string.keyboard_find},
            {"Enter", R.string.keyboard_play_found},
            {"1 \u2013 0", R.string.keyboard_number},
            {"Space", R.string.keyboard_play_pause},
            {"Shift+Enter", R.string.keyboard_menu},
    };
    private static final Object[][] IN_PLAYER = {
            {"Space", R.string.keyboard_play_pause},
            {"N", R.string.station_next},
            {"P", R.string.station_previous},
            {"1 \u2013 0", R.string.keyboard_number},
            {"R", R.string.keyboard_record},
            {"J  L", R.string.keyboard_steps},
            {"G", R.string.shift_back_to_live},
            {"S  E", R.string.keyboard_shuffle_repeat},
            {"Q", R.string.now_playing_label},
            {"Z", R.string.sleep_timer_label},
            {"H", R.string.keyboard_help},
    };

    private KeyboardHelp() {
    }

    public static void show(Activity activity) {
        if (activity.isFinishing()) {
            return;
        }
        MaterialAlertDialogBuilder window = Eink.frame(new MaterialAlertDialogBuilder(activity));
        int dp = Math.round(activity.getResources().getDisplayMetrics().density);
        TableLayout table = new TableLayout(window.getContext());
        table.setPadding(24 * dp, 4 * dp, 24 * dp, 4 * dp);
        table.setColumnShrinkable(1, true);
        add(table, R.string.metro_tile_stations, IN_LIST, dp);
        TextView digits = text(table, R.string.keyboard_digits, com.google.android.material.R.attr.textAppearanceBodySmall,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        digits.setPadding(0, 4 * dp, 0, 0);
        table.addView(digits);
        add(table, R.string.media_player_label, IN_PLAYER, dp);
        ScrollView scroll = new ScrollView(window.getContext());
        scroll.addView(table);
        if (Build.VERSION.SDK_INT >= 26) {
            scroll.setDefaultFocusHighlightEnabled(false); // (arrows and the space bar move it, there is nothing to press)
        }
        // (no button: the screens it is for are low, and the key that opens it closes it as well)
        window.setTitle(R.string.keyboard_title).setView(scroll).setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface dialog, int key, KeyEvent event) {
                boolean closes = key == KeyEvent.KEYCODE_H || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_DEL;
                if (closes && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    dialog.dismiss();
                }
                return closes;
            }
        }).show();
    }

    private static void add(TableLayout table, int title, Object[][] keys, int dp) {
        TextView head = text(table, title, com.google.android.material.R.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary);
        head.setPadding(0, (table.getChildCount() == 0 ? 4 : 18) * dp, 0, 4 * dp);
        table.addView(head);
        for (Object[] key : keys) {
            TableRow row = new TableRow(table.getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(38 * dp);
            LinearLayout caps = new LinearLayout(table.getContext());
            for (String name : ((String) key[0]).split("  ")) {
                TextView cap = text(table, 0, com.google.android.material.R.attr.textAppearanceLabelLarge, com.google.android.material.R.attr.colorOnSurface);
                cap.setText(name);
                cap.setTypeface(Typeface.DEFAULT_BOLD);
                cap.setGravity(Gravity.CENTER);
                cap.setMinimumWidth(28 * dp);
                cap.setPadding(8 * dp, 4 * dp, 8 * dp, 4 * dp);
                cap.setBackgroundResource(resource(table, R.attr.settingsDropdownBackground));
                LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                place.setMarginEnd(6 * dp);
                caps.addView(cap, place);
            }
            row.addView(caps);
            TextView does = text(table, (Integer) key[1], com.google.android.material.R.attr.textAppearanceBodyMedium,
                    com.google.android.material.R.attr.colorOnSurface);
            does.setPadding(8 * dp, 4 * dp, 0, 4 * dp);
            row.addView(does);
            table.addView(row);
        }
    }

    private static TextView text(View in, int what, int appearance, int colour) {
        TextView text = new TextView(in.getContext());
        androidx.core.widget.TextViewCompat.setTextAppearance(text, resource(in, appearance));
        if (what != 0) {
            text.setText(what);
        }
        TypedValue v = new TypedValue();
        in.getContext().getTheme().resolveAttribute(colour, v, true);
        text.setTextColor(v.resourceId != 0 ? androidx.core.content.ContextCompat.getColor(in.getContext(), v.resourceId) : v.data);
        return text;
    }

    private static int resource(View in, int attribute) {
        TypedValue v = new TypedValue();
        in.getContext().getTheme().resolveAttribute(attribute, v, true);
        return v.resourceId;
    }
}
