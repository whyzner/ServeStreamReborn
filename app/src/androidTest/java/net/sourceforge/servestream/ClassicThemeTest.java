package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.TypedValue;
import android.view.View;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.SettingsActivity;
import net.sourceforge.servestream.utils.AppearanceSettings;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.FileInputStream;

/**
 * The classic theme (the look of ServeStream Classic) and the Metro themes really change the
 * screens, switching back works, and themes that are no longer offered are replaced.
 */
@RunWith(AndroidJUnit4.class)
public class ClassicThemeTest {
    private final Instrumentation inst = InstrumentationRegistry.getInstrumentation();

    private void setTheme(final String value) {
        PreferenceManager.getDefaultSharedPreferences(inst.getTargetContext()).edit()
                .putString(AppearanceSettings.KEY_THEME, value).commit();
        inst.runOnMainSync(new Runnable() {
            public void run() {
                AppearanceSettings.applyTheme(value);
            }
        });
    }

    private static int surface(Activity a) {
        TypedValue tv = new TypedValue();
        a.getTheme().resolveAttribute(com.google.android.material.R.attr.colorSurface, tv, true);
        return tv.data;
    }

    private void screenshot(String name) throws Exception {
        SystemClock.sleep(2500);
        ParcelFileDescriptor pfd = inst.getUiAutomation()
                .executeShellCommand("screencap -p /sdcard/Download/" + name + ".png");
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        byte[] buf = new byte[1024];
        while (in.read(buf) > 0) { }
        in.close();
        pfd.close();
    }

    @After
    public void tearDown() {
        setTheme("light");
    }

    /** Colour of a pixel of the view as drawn (left edge, middle). */
    private static int pixel(View v, int x) {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(
                Math.max(1, v.getWidth()), Math.max(1, v.getHeight()), android.graphics.Bitmap.Config.ARGB_8888);
        v.draw(new android.graphics.Canvas(b));
        int c = b.getPixel(Math.min(x, b.getWidth() - 1), b.getHeight() / 2);
        b.recycle();
        return c;
    }

    private Activity start(Class<?> cls) {
        android.content.Intent i = new android.content.Intent(inst.getTargetContext(), cls)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return inst.startActivitySync(i);
    }

    private void finish(final Activity a) {
        inst.runOnMainSync(new Runnable() {
            public void run() {
                a.finish();
            }
        });
        SystemClock.sleep(800);
    }

    /** Plays a real stream, waits for the player screen and checks its themed parts. */
    private void openPlayerAndCapture(String shot) throws Exception {
        // player screen dressed as a late-90s desktop player: metal body + LCD strip
        // open a real stream the way a link does; the app then shows the player
        android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(android.net.Uri.parse("https://stream1.rcast.net/73730"), "audio/mpeg")
                .setClass(inst.getTargetContext(), MainActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        inst.getTargetContext().startActivity(view);
        Activity found = null;
        long end = SystemClock.elapsedRealtime() + 40000;
        while (SystemClock.elapsedRealtime() < end && found == null) {
            SystemClock.sleep(1000);
            final Activity[] r = new Activity[1];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    for (Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                        if (a instanceof net.sourceforge.servestream.activity.MediaPlayerActivity) r[0] = a;
                    }
                }
            });
            found = r[0];
        }
        assertTrue("player screen did not open", found != null);
        SystemClock.sleep(6000);
        final Activity player = found;
        final String[] problem = new String[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                // ServeStream Classic's player: its own (bitmap) buttons, cyan seek bar, bold title
                android.widget.ImageView play = (android.widget.ImageView) player.findViewById(R.id.play_pause_button);
                android.widget.SeekBar seek = (android.widget.SeekBar) player.findViewById(R.id.seek_bar);
                android.widget.TextView title = (android.widget.TextView) player.findViewById(R.id.trackname);
                if (!(play.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)) {
                    problem[0] = "play button is not the Classic icon: " + play.getDrawable();
                } else if (!(seek.getThumb() instanceof android.graphics.drawable.LayerDrawable)) {
                    problem[0] = "seek bar thumb is not the Classic one: " + seek.getThumb();
                } else if (title.getTypeface() == null || !title.getTypeface().isBold()) {
                    problem[0] = "title is not bold";
                } else if (Math.abs(title.getTextSize() / player.getResources().getDisplayMetrics().scaledDensity - 17f) > 0.5f) {
                    problem[0] = "title is not 17sp: " + title.getTextSize();
                }
            }
        });
        screenshot(shot);
        finish(player);
        assertTrue(String.valueOf(problem[0]), problem[0] == null);
    }

    @Test
    public void classicThemeIsApplied() throws Exception {
        setTheme("classic");
        final Activity main = start(MainActivity.class);
        inst.waitForIdleSync();
        SystemClock.sleep(1000);
        final int[] colour = new int[4];
        final boolean[] header = new boolean[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                colour[0] = surface(main);
                colour[1] = pixel(main.findViewById(R.id.toolbar), 2);
                View fab = main.findViewById(R.id.fab);
                colour[2] = fab instanceof com.google.android.material.floatingactionbutton.FloatingActionButton
                        ? ((com.google.android.material.floatingactionbutton.FloatingActionButton) fab)
                                .getBackgroundTintList().getDefaultColor() : 0;
                colour[3] = AppearanceSettings.isClassic() ? 1 : 0;
                com.google.android.material.navigation.NavigationView nav =
                        (com.google.android.material.navigation.NavigationView) main.findViewById(R.id.nav_view);
                header[0] = nav != null && nav.getHeaderCount() > 0
                        && nav.getHeaderView(0).getBackground() instanceof android.graphics.drawable.GradientDrawable;
                androidx.drawerlayout.widget.DrawerLayout drawer =
                        (androidx.drawerlayout.widget.DrawerLayout) main.findViewById(R.id.drawer_layout);
                if (drawer != null) drawer.openDrawer(androidx.core.view.GravityCompat.START, false);
            }
        });
        screenshot("classic_drawer");
        inst.runOnMainSync(new Runnable() {
            public void run() {
                androidx.drawerlayout.widget.DrawerLayout drawer =
                        (androidx.drawerlayout.widget.DrawerLayout) main.findViewById(R.id.drawer_layout);
                if (drawer != null) drawer.closeDrawer(androidx.core.view.GravityCompat.START, false);
            }
        });
        screenshot("classic_main");
        finish(main);
        assertEquals("classic overlay", 1, colour[3]);
        assertEquals("light grey window like ServeStream Classic", 0xFFFAFAFA, colour[0]);
        assertEquals("dark grey title bar", 0xFF212121, colour[1]);
        assertEquals("dark grey floating button", 0xFF484848, colour[2]);
        assertTrue("drawer header is not the Classic one", header[0]);

        Activity settings = start(SettingsActivity.class);
        inst.waitForIdleSync();
        screenshot("classic_settings");
        finish(settings);

        openPlayerAndCapture("classic_player");
    }

    @Test
    public void switchingBackRestoresTheNormalLook() {
        setTheme("classic");
        setTheme("light");
        final Activity main = start(MainActivity.class);
        inst.waitForIdleSync();
        SystemClock.sleep(1000);
        final int[] colour = new int[2];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                colour[0] = pixel(main.findViewById(R.id.toolbar), 2);
                colour[1] = AppearanceSettings.isRetro() ? 1 : 0;
            }
        });
        finish(main);
        assertEquals("an overlay is still on", 0, colour[1]);
        assertNotEquals("title bar still dark grey", 0xFF212121, colour[0]);
    }

    private static boolean systemIsDark() {
        return (android.content.res.Resources.getSystem().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private static void assertOneLauncher(android.content.Context c, String what, String alias) {
        android.content.pm.PackageManager pm = c.getPackageManager();
        android.content.Intent launcher = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(c.getPackageName());
        java.util.List<android.content.pm.ResolveInfo> found = pm.queryIntentActivities(launcher, 0);
        assertEquals("launcher icons for " + what, 1, found.size());
        assertEquals(what, c.getPackageName() + ".Launcher" + alias, found.get(0).activityInfo.name);
        assertTrue(found.get(0).loadIcon(pm) != null);
    }

    /** The home screen shows exactly one icon, the one for the chosen theme. */
    @Test
    public void homeScreenIconFollowsTheTheme() {
        android.content.Context c = inst.getTargetContext();
        String[][] cases = {{"dark", "Dark"}, {"classic", "Classic"}, {"light", "Default"},
                {"metro_dark", "MetroDark"}, {"metro_light", "Metro"}, {"eink", "Eink"}, {"eink_color", "Eink"},
                // values of themes offered up to 2.15.8 only
                {"platinum", "Default"}, {"real", "Default"}, {"system", systemIsDark() ? "Dark" : "Default"},
                // values of the test builds 2.16.3 and 2.16.4
                {"liquid_light", "Default"}, {"liquid_dark", "Dark"}};
        for (String[] k : cases) {
            AppearanceSettings.applyIcon(c, k[0]);
            assertOneLauncher(c, k[0], k[1]);
        }
    }

    /**
     * A phone that had the platinum or real icon on keeps it (it now shows the normal icon), so
     * the update does not take the app off the home screen; choosing another theme moves on.
     */
    @Test
    public void iconOfARemovedThemeStaysUntilAnotherThemeIsChosen() {
        android.content.Context c = inst.getTargetContext();
        android.content.pm.PackageManager pm = c.getPackageManager();
        // whatever an earlier test left on
        AppearanceSettings.applyIcon(c, "dark");
        AppearanceSettings.applyIcon(c, "light");
        for (String old : new String[] {"Platinum", "Real", "LiquidLight", "LiquidDark"}) {
            // as left by 2.15.8 with that theme chosen
            pm.setComponentEnabledSetting(new android.content.ComponentName(c, c.getPackageName() + ".Launcher" + old),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            pm.setComponentEnabledSetting(new android.content.ComponentName(c, c.getPackageName() + ".LauncherDefault"),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            assertOneLauncher(c, old + " before the update", old);
            // first start after the update: the theme becomes light, the icon stays
            AppearanceSettings.applyIcon(c, old.toLowerCase(java.util.Locale.ROOT));
            assertOneLauncher(c, old + " after the update", old);
            AppearanceSettings.applyIcon(c, "light");
            assertOneLauncher(c, old + " with light chosen", old);
            AppearanceSettings.applyIcon(c, "dark");
            assertOneLauncher(c, old + " then dark", "Dark");
            AppearanceSettings.applyIcon(c, "light");
            assertOneLauncher(c, old + " then light", "Default");
        }
    }

    /** Stored values of themes that are no longer offered are replaced, and saved. */
    @Test
    public void oldThemeValuesAreReplaced() {
        android.content.Context c = inst.getTargetContext();
        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(c);
        String phone = systemIsDark() ? "dark" : "light";
        String[][] cases = {{"platinum", "light"}, {"real", "light"}, {"system", phone}, {null, phone},
                {"liquid_light", "light"}, {"liquid_dark", "dark"},
                {"something else", "light"}, {"light", "light"}, {"dark", "dark"}, {"classic", "classic"},
                {"metro_dark", "metro_dark"}, {"metro_light", "metro_light"}, {"eink", "eink"}, {"eink_color", "eink_color"}};
        for (String[] k : cases) {
            if (k[0] == null) {
                prefs.edit().remove(AppearanceSettings.KEY_THEME).commit();
            } else {
                prefs.edit().putString(AppearanceSettings.KEY_THEME, k[0]).commit();
            }
            assertEquals("stored " + k[0], k[1], AppearanceSettings.storedTheme(c));
            assertEquals("saved for " + k[0], k[1], prefs.getString(AppearanceSettings.KEY_THEME, null));
        }
        // the settings list offers exactly these seven
        String[] values = c.getResources().getStringArray(R.array.ui_theme_values);
        assertEquals(java.util.Arrays.asList(AppearanceSettings.THEMES), java.util.Arrays.asList(values));
        assertEquals(values.length, c.getResources().getStringArray(R.array.ui_theme_entries).length);
    }

    /** "System default" (up to 2.15.8) becomes dark or light as the phone is set when the app starts. */
    @Test
    public void oldSystemChoiceTakesThePhoneSetting() throws Exception {
        org.junit.Assume.assumeTrue("dark mode for the whole phone needs Android 10", android.os.Build.VERSION.SDK_INT >= 29);
        String before = shell("cmd uimode night");
        try {
            for (String mode : new String[] {"yes", "no"}) {
                shell("cmd uimode night " + mode);
                long end = SystemClock.elapsedRealtime() + 10000;
                while (systemIsDark() != "yes".equals(mode) && SystemClock.elapsedRealtime() < end) {
                    SystemClock.sleep(200);
                }
                assertEquals("phone dark mode " + mode, "yes".equals(mode), systemIsDark());
                assertEquals("system with phone dark mode " + mode, "yes".equals(mode) ? "dark" : "light",
                        AppearanceSettings.normalize("system"));
            }
        } finally {
            String restore = before.contains("yes") ? "yes" : before.contains("auto") ? "auto" : "no";
            shell("cmd uimode night " + restore);
            SystemClock.sleep(1500);
        }
    }

    private String shell(String command) throws Exception {
        ParcelFileDescriptor pfd = inst.getUiAutomation().executeShellCommand(command);
        java.io.InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private void checkMetro(String value, int surfaceColour, String shotPrefix) throws Exception {
        setTheme(value);
        final Activity main = start(MainActivity.class);
        inst.waitForIdleSync();
        final int[] colour = new int[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                colour[0] = surface(main);
            }
        });
        screenshot(shotPrefix + "_main");
        finish(main);
        assertEquals(value + " window colour", surfaceColour, colour[0]);
        final Activity settings = start(SettingsActivity.class);
        inst.waitForIdleSync();
        SystemClock.sleep(1000);
        final int[] found = new int[2];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                countMetroWidgets(settings.getWindow().getDecorView(), found);
            }
        });
        screenshot(shotPrefix + "_settings");
        finish(settings);
        assertTrue("settings have no on/off switches", found[0] > 0);
        assertTrue("theme / language have no drop-down box", found[1] > 0);
    }

    /** [0] = switches, [1] = drop-down boxes with text. */
    /** The view is on screen in full, not cut off by its parent. */
    private static boolean fullyShown(View v) {
        android.graphics.Rect vis = new android.graphics.Rect();
        // whole height on screen (a long title may still be shortened with "…")
        return v != null && v.getGlobalVisibleRect(vis) && vis.height() == v.getHeight();
    }

    private static void countMetroWidgets(View v, int[] found) {
        if (v instanceof com.google.android.material.materialswitch.MaterialSwitch) found[0]++;
        if (v.getId() == R.id.metro_value && ((android.widget.TextView) v).getText().length() > 0) found[1]++;
        if (found.length > 2 && v instanceof android.widget.CheckBox) found[2]++;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) countMetroWidgets(g.getChildAt(i), found);
        }
    }

    /** What is on the display, without the bars of the system: the most that red, green and blue differ anywhere. */
    static int mostColour(Instrumentation inst, Activity a) {
        android.graphics.Rect r = new android.graphics.Rect();
        a.getWindow().getDecorView().getWindowVisibleDisplayFrame(r);
        android.graphics.Bitmap whole = inst.getUiAutomation().takeScreenshot();
        android.graphics.Bitmap b = whole.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        int most = 0;
        for (int y = Math.max(0, r.top); y < Math.min(b.getHeight(), r.bottom); y += 2) {
            for (int x = Math.max(0, r.left); x < Math.min(b.getWidth(), r.right); x += 2) {
                int c = b.getPixel(x, y);
                int red = c >> 16 & 255, green = c >> 8 & 255, blue = c & 255;
                most = Math.max(most, Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)));
            }
        }
        return most;
    }

    /** E-ink: the light look in black and white. No colour on any screen, nothing dimmed behind the drawer. */
    @Test
    public void einkThemeIsBlackAndWhite() throws Exception {
        setTheme("eink");
        final Activity main = start(MainActivity.class);
        inst.waitForIdleSync();
        final int[] seen = new int[2];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                seen[0] = surface(main);
                seen[1] = AppearanceSettings.isEink() && !AppearanceSettings.isMetro() && !AppearanceSettings.isClassic() ? 1 : 0;
            }
        });
        screenshot("eink_main");
        int mainColour = mostColour(inst, main);
        inst.runOnMainSync(new Runnable() {
            public void run() {
                ((androidx.drawerlayout.widget.DrawerLayout) main.findViewById(R.id.drawer_layout))
                        .openDrawer(androidx.core.view.GravityCompat.START, false);
            }
        });
        screenshot("eink_drawer");
        int drawerColour = mostColour(inst, main);
        finish(main);
        Activity settings = start(SettingsActivity.class);
        inst.waitForIdleSync();
        screenshot("eink_settings");
        int settingsColour = mostColour(inst, settings);
        final android.app.AlertDialog[] window = new android.app.AlertDialog[1];
        final Activity host = settings;
        final androidx.appcompat.app.AlertDialog[] question = new androidx.appcompat.app.AlertDialog[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                window[0] = new android.app.AlertDialog.Builder(host).setTitle("Title").setMessage("Message")
                        .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).show();
            }
        });
        screenshot("eink_window");
        int windowColour = mostColour(inst, settings);
        inst.runOnMainSync(new Runnable() {
            public void run() {
                window[0].dismiss();
                question[0] = net.sourceforge.servestream.utils.Eink.frame(
                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(host)).setTitle("Title")
                        .setMessage("Message").setPositiveButton(android.R.string.ok, null).show();
            }
        });
        screenshot("eink_question");
        inst.runOnMainSync(new Runnable() {
            public void run() {
                question[0].dismiss();
            }
        });
        finish(settings);
        assertEquals("e-ink overlay", 1, seen[1]);
        assertEquals("white window", 0xFFFFFFFF, seen[0]);
        assertTrue("colour on the station list: " + mainColour, mainColour <= 8);
        assertTrue("colour with the drawer open: " + drawerColour, drawerColour <= 8);
        assertTrue("colour in the settings: " + settingsColour, settingsColour <= 8);
        assertTrue("colour in a window: " + windowColour, windowColour <= 8);
    }

    /** Colour e-ink: text and signs black as in the other one, pictures keep their colours, blue and red mean something. */
    @Test
    public void einkColourTheme() throws Exception {
        setTheme("eink_color");
        final Activity main = start(MainActivity.class);
        final int[] seen = new int[5];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                seen[0] = AppearanceSettings.isEink() && AppearanceSettings.isEinkColor() ? 1 : 0;
                android.widget.ImageView v = new net.sourceforge.servestream.bitmap.RecyclingImageView(main);
                v.setImageBitmap(sign(0xFF000000, 0xFFE60012));
                v.layout(0, 0, 100, 100);
                android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888);
                v.draw(new android.graphics.Canvas(out));
                seen[1] = out.getPixel(50, 50);
                int[] attrs = {R.attr.ic_record_stop, R.attr.ic_av_shuffle_on};
                for (int i = 0; i < 2; i++) {
                    android.graphics.drawable.Drawable d = androidx.core.content.ContextCompat.getDrawable(main,
                            net.sourceforge.servestream.utils.Utils.getThemedIcon(main, attrs[i]));
                    android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888);
                    d.setBounds(0, 0, 100, 100);
                    d.draw(new android.graphics.Canvas(b));
                    seen[2 + i] = b.getPixel(50, 8);
                }
                ((androidx.drawerlayout.widget.DrawerLayout) main.findViewById(R.id.drawer_layout))
                        .openDrawer(androidx.core.view.GravityCompat.START, false);
            }
        });
        screenshot("einkcolor_drawer");
        finish(main);
        Activity settings = start(SettingsActivity.class);
        inst.waitForIdleSync();
        screenshot("einkcolor_settings");
        finish(settings);
        assertEquals("colour e-ink overlay", 1, seen[0]);
        assertTrue("the picture lost its red: " + Integer.toHexString(seen[1]), (seen[1] >> 16 & 255) > 200 && (seen[1] & 255) < 60);
        assertEquals("recording", 0xFFCC0000, seen[2]);
        assertEquals("switched on", 0xFF0033CC, seen[3]);
    }

    private static android.graphics.Bitmap sign(int ground, int colour) {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(400, 400, android.graphics.Bitmap.Config.ARGB_8888);
        b.eraseColor(ground);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(colour);
        new android.graphics.Canvas(b).drawRect(150, 150, 250, 250, p);
        return b;
    }

    /** E-ink: a sign in any colour on black or white can be read; big pictures are not broken when drawn small. */
    @Test
    public void einkPicturesCanBeRead() throws Exception {
        setTheme("eink");
        final Activity main = start(MainActivity.class);
        final int[][] cases = {{0xFF000000, 0xFFE60012}, {0xFF000000, 0xFF005AC8}, {0xFFFFFFFF, 0xFFFFDC00}, {0xFFFFFFFF, 0xFFE60012}};
        final int[] middle = new int[cases.length], ground = new int[cases.length];
        final android.widget.ImageView[] stripes = new android.widget.ImageView[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                for (int i = 0; i < cases.length; i++) {
                    android.widget.ImageView v = new net.sourceforge.servestream.bitmap.RecyclingImageView(main);
                    v.setImageBitmap(sign(cases[i][0], cases[i][1]));
                    v.layout(0, 0, 100, 100);
                    android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888);
                    v.draw(new android.graphics.Canvas(out));
                    middle[i] = out.getPixel(50, 50) & 255;
                    ground[i] = out.getPixel(10, 10) & 255;
                }
                // thin lines, one dot in eight, in a picture drawn at a tenth of its size
                android.graphics.Bitmap lines = android.graphics.Bitmap.createBitmap(1000, 1000, android.graphics.Bitmap.Config.ARGB_8888);
                lines.eraseColor(0xFFFFFFFF);
                for (int x = 0; x < 1000; x += 8) for (int y = 0; y < 1000; y++) {
                    lines.setPixel(x, y, 0xFF000000);
                    lines.setPixel(x + 1, y, 0xFF000000);
                }
                java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
                lines.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, jpeg);
                net.sourceforge.servestream.utils.StationImages.saveBytes(main, 987654321L, jpeg.toByteArray());
                stripes[0] = new android.widget.ImageView(main);
                stripes[0].setImageBitmap(net.sourceforge.servestream.utils.StationImages.small(
                        net.sourceforge.servestream.utils.StationImages.load(main, 987654321L), 100));
                main.addContentView(stripes[0], new android.widget.FrameLayout.LayoutParams(100, 100, android.view.Gravity.CENTER));
            }
        });
        screenshot("eink_picture");
        android.graphics.Bitmap shot = inst.getUiAutomation().takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        int[] at = new int[2];
        stripes[0].getLocationOnScreen(at);
        int least = 255, most = 0;
        for (int x = 20; x < 80; x++) {
            int g = shot.getPixel(at[0] + x, at[1] + 50) >> 8 & 255;
            least = Math.min(least, g);
            most = Math.max(most, g);
        }
        net.sourceforge.servestream.utils.StationImages.delete(main, 987654321L);
        finish(main);
        for (int i = 0; i < cases.length; i++) {
            assertTrue("sign " + i + ": " + middle[i] + " on " + ground[i], Math.abs(middle[i] - ground[i]) > 150);
        }
        // every dot is a mixture of line and ground (191), none was left out
        assertTrue("lines are broken: " + least + " to " + most, most - least < 90);
    }

    @Test
    public void metroDarkThemeIsApplied() throws Exception {
        checkMetro("metro_dark", 0xFF0D1117, "metro_dark");
    }

    @Test
    public void metroLightThemeIsApplied() throws Exception {
        checkMetro("metro_light", 0xFFFAFAFA, "metro_light");
    }

    /** Metro station list: All / Favourites / Recent tabs, star, backup keeps the star. */
    @Test
    public void metroStationTabsAndFavorites() throws Exception {
        for (final String theme : new String[] {"metro_dark", "metro_light"}) {
            setTheme(theme);
            final Activity main = start(MainActivity.class);
            inst.waitForIdleSync();
            SystemClock.sleep(1000);
            inst.waitForIdleSync();
            SystemClock.sleep(2500);
            final String[] err = new String[1];
            final long[] starred = new long[] {-1};
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    View tabs = main.findViewById(R.id.metro_tabs);
                    android.widget.ListView list = main.findViewById(android.R.id.list);
                    if (tabs == null || !tabs.isShown()) { err[0] = "tabs not shown"; return; }
                    if (list.getChildCount() == 0) { err[0] = "no stations listed"; return; }
                    View star = list.getChildAt(0).findViewById(R.id.favorite_button);
                    if (star == null || !star.isShown()) { err[0] = "no star on the row"; return; }
                    net.sourceforge.servestream.bean.UriBean first =
                            (net.sourceforge.servestream.bean.UriBean) list.getItemAtPosition(0);
                    if (!first.isFavorite()) star.performClick();
                    starred[0] = first.getId();
                }
            });
            assertTrue(theme + ": " + err[0], err[0] == null);
            SystemClock.sleep(500);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    ((com.google.android.material.tabs.TabLayout) main.findViewById(R.id.metro_tabs)).getTabAt(1).select();
                }
            });
            inst.waitForIdleSync();
            SystemClock.sleep(800);
            final int[] counts = new int[3];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    android.widget.ListView list = main.findViewById(android.R.id.list);
                    for (int i = 0; i < list.getCount(); i++) {
                        net.sourceforge.servestream.bean.UriBean u =
                                (net.sourceforge.servestream.bean.UriBean) list.getItemAtPosition(i);
                        counts[0]++;
                        if (!u.isFavorite()) counts[1]++;
                        if (u.getId() == starred[0]) counts[2]++;
                    }
                }
            });
            screenshot(theme + "_favorites");
            assertTrue(theme + ": starred station missing from favourites", counts[2] == 1);
            assertEquals(theme + ": non-favourite in favourites tab", 0, counts[1]);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    ((com.google.android.material.tabs.TabLayout) main.findViewById(R.id.metro_tabs)).getTabAt(2).select();
                }
            });
            inst.waitForIdleSync();
            SystemClock.sleep(800);
            final boolean[] recentOk = new boolean[] {true};
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    android.widget.ListView list = main.findViewById(android.R.id.list);
                    long last = Long.MAX_VALUE;
                    for (int i = 0; i < list.getCount(); i++) {
                        net.sourceforge.servestream.bean.UriBean u =
                                (net.sourceforge.servestream.bean.UriBean) list.getItemAtPosition(i);
                        if (u.getLastConnect() <= 0 || u.getLastConnect() > last) recentOk[0] = false;
                        last = u.getLastConnect();
                    }
                    ((com.google.android.material.tabs.TabLayout) main.findViewById(R.id.metro_tabs)).getTabAt(0).select();
                }
            });
            assertTrue(theme + ": recent tab not played-only / newest first", recentOk[0]);
            inst.waitForIdleSync();
            SystemClock.sleep(800);
            screenshot(theme + "_list");

            // the star is saved and goes into the backup
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            net.sourceforge.servestream.utils.BackupUtils.writeBackup(inst.getTargetContext(), out);
            String json = out.toString("UTF-8");
            finish(main);
            assertTrue(theme + ": backup has no favourite", json.contains("\"favorite\":true"));

            net.sourceforge.servestream.database.StreamDatabase db =
                    new net.sourceforge.servestream.database.StreamDatabase(inst.getTargetContext());
            try {
                net.sourceforge.servestream.bean.UriBean u = db.findUri((int) starred[0]);
                assertTrue(theme + ": star not saved", u != null && u.isFavorite());
                db.setFavorite(u, false);
            } finally {
                db.close();
            }
        }
    }


    private Activity resumed(final Class<?> cls, long waitMs) {
        long end = SystemClock.elapsedRealtime() + waitMs;
        while (SystemClock.elapsedRealtime() < end) {
            final Activity[] r = new Activity[1];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    for (Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                        if (cls.isInstance(a)) r[0] = a;
                    }
                }
            });
            if (r[0] != null) return r[0];
            SystemClock.sleep(500);
        }
        return null;
    }

    private static boolean shown(Activity a, int id) {
        View v = a.findViewById(id);
        return v != null && v.isShown() && v.getWidth() > 0;
    }



    private static int section(final Activity a) {
        return ((MainActivity) a).metroSection();
    }

    private void showSection(final Activity a, final int section) {
        inst.runOnMainSync(new Runnable() {
            public void run() {
                ((MainActivity) a).metroShow(section);
            }
        });
        inst.waitForIdleSync();
        SystemClock.sleep(900);
    }

    /** Metro panorama: big title, section titles, each section, back returns to stations then closes. */
    @Test
    public void metroPanorama() throws Exception {
        for (final String theme : new String[] {"metro_dark", "metro_light"}) {
            setTheme(theme);
            final Activity main = start(MainActivity.class);
            inst.waitForIdleSync();
            SystemClock.sleep(2000);
            final String[] err = new String[1];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    if (!shown(main, R.id.metro_title)) err[0] = "no big title";
                    else if (((android.view.ViewGroup) main.findViewById(R.id.metro_pivot)).getChildCount() != 5) err[0] = "not 5 section titles";
                    else if (!shown(main, android.R.id.list) && !shown(main, android.R.id.empty)) err[0] = "station list not shown first";
                    else if (!shown(main, R.id.metro_appbar)) err[0] = "no round-icon bar";
                    else if (main.findViewById(R.id.toolbar) != null && main.findViewById(R.id.toolbar).isShown()) err[0] = "old tool bar shown";
                }
            });
            screenshot(theme + "_pano_stations");
            assertTrue(theme + ": " + err[0], err[0] == null);
            assertEquals(theme + ": first section", 0, section(main));

            showSection(main, 1);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    err[0] = shown(main, R.id.metro_np_play) && shown(main, R.id.metro_np_title) ? null : "now playing not shown";
                }
            });
            screenshot(theme + "_pano_now");
            assertTrue(theme + ": " + err[0], err[0] == null);

            showSection(main, 2);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    err[0] = shown(main, R.id.metro_single) && shown(main, R.id.metro_row_title) ? null : "explore rows not shown";
                }
            });
            screenshot(theme + "_pano_explore");
            assertTrue(theme + ": " + err[0], err[0] == null);

            showSection(main, 3);
            screenshot(theme + "_pano_alarms");
            showSection(main, 4);
            SystemClock.sleep(800);
            final int[] widgets = new int[2];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    countMetroWidgets(main.findViewById(R.id.metro_single), widgets);
                }
            });
            screenshot(theme + "_pano_settings");
            assertEquals(theme + ": settings section", 4, section(main));
            // the settings themselves, not a list of groups that open another window
            assertTrue(theme + ": settings not shown in the panorama", widgets[0] > 0 && widgets[1] > 0);
            final boolean[] bar = new boolean[1];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    bar[0] = shown(main, R.id.metro_appbar);
                }
            });
            assertTrue(theme + ": round-icon bar still shown under settings", !bar[0]);

            // back: to stations, then the screen closes (predictive back dispatcher)
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            SystemClock.sleep(1000);
            assertEquals(theme + ": back did not return to stations", 0, section(main));
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            SystemClock.sleep(1500);
            assertTrue(theme + ": back from stations did not close", main.isFinishing() || main.isDestroyed());
        }
    }

    /** Metro: playing a station shows the now playing section (LIVE for radio, pause button). */
    @Test
    public void metroNowPlaying() throws Exception {
        for (final String theme : new String[] {"metro_dark", "metro_light"}) {
            setTheme(theme);
            android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                    .setDataAndType(android.net.Uri.parse("https://stream1.rcast.net/73730"), "audio/mpeg")
                    .setClass(inst.getTargetContext(), MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            inst.getTargetContext().startActivity(view);
            final Activity main = resumed(MainActivity.class, 15000);
            assertTrue(theme + ": main screen did not open", main != null);
            long end = SystemClock.elapsedRealtime() + 40000;
            while (SystemClock.elapsedRealtime() < end && section(main) != 1) SystemClock.sleep(500);
            assertEquals(theme + ": playing did not show now playing", 1, section(main));
            SystemClock.sleep(6000);
            final String[] err = new String[1];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    android.widget.TextView title = main.findViewById(R.id.metro_np_title);
                    android.widget.TextView live = main.findViewById(R.id.metro_np_remaining);
                    View bar = main.findViewById(R.id.metro_np_seek);
                    View play = main.findViewById(R.id.metro_np_play);
                    if (title == null || title.getText().length() == 0) err[0] = "no title";
                    else if (live == null || !live.isShown() || !main.getString(R.string.metro_live).contentEquals(live.getText())) err[0] = "no LIVE for a radio stream";
                    else if (bar == null || !bar.isShown()) err[0] = "no bar for a radio stream";
                    else if (!main.getString(R.string.pause).contentEquals(play.getContentDescription())) err[0] = "button is not pause while playing";
                    else if (!shown(main, R.id.metro_np_queue)) err[0] = "no queue button";
                }
            });
            screenshot(theme + "_pano_playing");
            finish(main);
            assertTrue(theme + ": " + err[0], err[0] == null);
        }
    }

    /** Metro on wide windows (unfolded foldable, tablet both ways, phone on its side): one section at a time, now playing fills the screen, buttons never cut off. */
    @Test
    public void metroWideLikePhone() throws Exception {
        setTheme("metro_dark");
        // unfolded foldable, tablets both ways, bar phones on their side
        String[][] screens = {{"1840x1840", "420", "metro_dark_wide"}, {"2560x1600", "320", "metro_dark_tablet_land"},
                {"1600x2560", "320", "metro_dark_tablet_port"},
                // bar phones on their side: XCover5-like (360dp high) and X300 Ultra-like (about 335dp high)
                {"1480x720", "320", "metro_dark_phone_land"}, {"2576x1171", "560", "metro_dark_phone_land_low"},
                // a wide foldable that is closed, both ways: Galaxy Z Fold8
                {"1972x1248", "360", "metro_dark_fold8_land"}, {"1248x1972", "360", "metro_dark_fold8"}};
        try {
            for (String[] screen : screens) {
                inst.getUiAutomation().executeShellCommand("wm size " + screen[0]).close();
                inst.getUiAutomation().executeShellCommand("wm density " + screen[1]).close();
                SystemClock.sleep(3000);
                start(MainActivity.class);
                SystemClock.sleep(3000);
                final Activity m = resumed(MainActivity.class, 10000);
                showSection(m, 0);
                final boolean[] r = new boolean[6];
                final String[] size = new String[1];
                inst.runOnMainSync(new Runnable() {
                    public void run() {
                        // stations alone, like a phone: no now playing beside it
                        r[0] = shown(m, R.id.metro_left) && !shown(m, R.id.metro_right);
                    }
                });
                screenshot(screen[2] + "_main");
                showSection(m, 1);
                inst.runOnMainSync(new Runnable() {
                    public void run() {
                        r[1] = shown(m, R.id.metro_right) && !shown(m, R.id.metro_left);
                        r[2] = shown(m, R.id.metro_np_play);
                        // shuffle / repeat / queue sit right beside the picture
                        View art = m.findViewById(R.id.metro_np_art);
                        View side = m.findViewById(R.id.metro_np_side);
                        int[] a = new int[2], b = new int[2];
                        art.getLocationOnScreen(a);
                        side.getLocationOnScreen(b);
                        r[3] = Math.abs(b[0] - (a[0] + art.getWidth())) <= 2;
                        // the screen is filled: upright the picture spans the width
                        // (less the button column), sideways it fills the height and
                        // the progress line and buttons sit to its right
                        View root = m.getWindow().getDecorView();
                        boolean land = root.getWidth() >= root.getHeight() * 0.8f;
                        View info = m.findViewById(R.id.metro_np_info);
                        View play = m.findViewById(R.id.metro_np_play);
                        int[] p = new int[2];
                        play.getLocationOnScreen(p);
                        size[0] = "art " + art.getWidth() + "x" + art.getHeight() + " in " + root.getWidth() + "x" + root.getHeight();
                        // the round play button is fully on screen (not cut off)
                        android.graphics.Rect vis = new android.graphics.Rect();
                        boolean[] shown = {fullyShown(play), fullyShown(m.findViewById(R.id.metro_np_queue)),
                                fullyShown(m.findViewById(R.id.metro_np_title)), fullyShown(m.findViewById(R.id.metro_np_by))};
                        r[5] = shown[0] && shown[1] && shown[2] && shown[3];
                        size[0] += " shown play/queue/title/by " + shown[0] + "/" + shown[1] + "/" + shown[2] + "/" + shown[3];
                        if (land) {
                            // the picture fills the height of its area, the controls are to its right
                            View area = (View) art.getParent();
                            // (or, on a near-square window, reaches its width limit)
                            boolean big = art.getHeight() >= area.getHeight() * 0.95f
                                    || art.getWidth() >= area.getWidth() * 0.55f;
                            r[4] = big && info != null && p[0] > a[0] + art.getWidth();
                        } else {
                            // upright: as wide as the screen allows, or (near-square
                            // unfolded foldable) as tall as the space allows
                            r[4] = art.getWidth() >= root.getWidth() * 0.8f
                                    || art.getHeight() >= root.getHeight() * 0.45f;
                        }
                    }
                });
                screenshot(screen[2] + "_now");
                showSection(m, 2);
                finish(m);
                assertTrue(screen[0] + ": stations not alone like on a phone", r[0]);
                assertTrue(screen[0] + ": now playing not alone like on a phone", r[1]);
                assertTrue(screen[0] + ": now playing controls missing", r[2]);
                assertTrue(screen[0] + ": shuffle / repeat / queue not beside the picture", r[3]);
                assertTrue(screen[0] + ": now playing does not fill the screen (" + size[0] + ")", r[4]);
                assertTrue(screen[0] + ": play button, queue button or titles cut off (" + size[0] + ")", r[5]);
            }
        } finally {
            inst.getUiAutomation().executeShellCommand("wm size reset").close();
            inst.getUiAutomation().executeShellCommand("wm density reset").close();
            SystemClock.sleep(2000);
        }
    }

    /** Metro: swipe between sections; section and tab kept when unfolding. */
    @Test
    public void metroSwipeAndFold() throws Exception {
        setTheme("metro_dark");
        start(MainActivity.class);
        SystemClock.sleep(2000);
        Activity main = resumed(MainActivity.class, 10000);
        android.graphics.Point size = new android.graphics.Point();
        main.getWindowManager().getDefaultDisplay().getRealSize(size);
        int y = size.y * 55 / 100;
        String left = "input swipe " + (size.x * 85 / 100) + " " + y + " " + (size.x * 15 / 100) + " " + y + " 150";
        String right = "input swipe " + (size.x * 15 / 100) + " " + y + " " + (size.x * 85 / 100) + " " + y + " 150";
        inst.getUiAutomation().executeShellCommand(left).close();
        SystemClock.sleep(1500);
        assertEquals("swipe left did not go to now playing", 1, section(main));
        inst.getUiAutomation().executeShellCommand(left).close();
        SystemClock.sleep(1500);
        assertEquals("swipe left did not go to explore", 2, section(main));
        inst.getUiAutomation().executeShellCommand(right).close();
        SystemClock.sleep(1500);
        assertEquals("swipe right did not go back to now playing", 1, section(main));
        inst.getUiAutomation().executeShellCommand(right).close();
        SystemClock.sleep(1500);
        assertEquals("swipe right did not go back to stations", 0, section(main));

        final Activity list = main;
        inst.runOnMainSync(new Runnable() {
            public void run() {
                ((com.google.android.material.tabs.TabLayout) list.findViewById(R.id.metro_tabs)).getTabAt(1).select();
            }
        });
        showSection(main, 2);
        try {
            inst.getUiAutomation().executeShellCommand("wm size 1840x1840").close();
            inst.getUiAutomation().executeShellCommand("wm density 420").close();
            SystemClock.sleep(4000);
            final Activity wide = resumed(MainActivity.class, 10000);
            final int[] tab = new int[] {-1};
            showSection(wide, 0);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    com.google.android.material.tabs.TabLayout t = wide.findViewById(R.id.metro_tabs);
                    if (t != null) tab[0] = t.getSelectedTabPosition();
                }
            });
            assertEquals("tab lost when unfolding", 1, tab[0]);
        } finally {
            inst.getUiAutomation().executeShellCommand("wm size reset").close();
            inst.getUiAutomation().executeShellCommand("wm density reset").close();
            SystemClock.sleep(3000);
        }
        finish(resumed(MainActivity.class, 5000));
    }

    /** The settings switches and drop-down boxes are in every theme, not only Metro. */
    @Test
    public void settingsWidgetsInEveryTheme() throws Exception {
        for (final String theme : AppearanceSettings.THEMES) {
            setTheme(theme);
            final Activity settings = start(SettingsActivity.class);
            inst.waitForIdleSync();
            SystemClock.sleep(1200);
            final int[] found = new int[3];
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    countMetroWidgets(settings.getWindow().getDecorView(), found);
                }
            });
            screenshot("settings_" + theme);
            finish(settings);
            if ("classic".equals(theme)) {
                // the settings of ServeStream Classic: check boxes, plain rows
                assertTrue("classic: no check boxes", found[2] > 0);
                assertEquals("classic: on/off switches", 0, found[0]);
                assertEquals("classic: drop-down boxes", 0, found[1]);
            } else {
                assertTrue(theme + ": no on/off switches", found[0] > 0);
                assertTrue(theme + ": theme / language have no drop-down box", found[1] > 0);
            }
        }
    }

    /**
     * A station that finishes opening after the app went to the background used
     * to crash the Metro screen (IllegalStateException: Can not perform this action
     * after onSaveInstanceState). The switch to "now playing" now waits for the
     * app to come back.
     */
    @Test
    public void metroNowPlayingAfterStateSaved() throws Exception {
        setTheme("metro_dark");
        final MainActivity main = (MainActivity) start(MainActivity.class);
        inst.waitForIdleSync();
        SystemClock.sleep(2500);
        inst.runOnMainSync(new Runnable() {
            public void run() {
                main.metroShow(0);
            }
        });
        inst.getUiAutomation().executeShellCommand("input keyevent KEYCODE_HOME").close();
        final boolean[] saved = new boolean[1];
        for (int i = 0; i < 40 && !saved[0]; i++) {
            SystemClock.sleep(250);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    saved[0] = main.getSupportFragmentManager().isStateSaved();
                }
            });
        }
        assertTrue("activity state was not saved after leaving the app", saved[0]);
        final Throwable[] err = new Throwable[1];
        inst.runOnMainSync(new Runnable() {
            public void run() {
                try {
                    // what a station that just finished opening does
                    main.startActivity(new android.content.Intent(main,
                            net.sourceforge.servestream.activity.MediaPlayerActivity.class));
                } catch (Throwable t) {
                    err[0] = t;
                }
            }
        });
        assertTrue("switching to now playing in the background: " + err[0], err[0] == null);
        inst.getTargetContext().startActivity(new android.content.Intent(inst.getTargetContext(), MainActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        final int[] section = new int[] {-1};
        for (int i = 0; i < 40 && section[0] != 1; i++) {
            SystemClock.sleep(250);
            inst.runOnMainSync(new Runnable() {
                public void run() {
                    section[0] = main.metroSection();
                }
            });
        }
        screenshot("metro_now_playing_after_resume");
        assertEquals("now playing not shown after coming back", 1, section[0]);
        finish(main);
    }
}
