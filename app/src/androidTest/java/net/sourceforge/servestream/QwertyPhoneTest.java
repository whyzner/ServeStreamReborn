package net.sourceforge.servestream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.AboutActivity;
import net.sourceforge.servestream.activity.AddUrlActivity;
import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.activity.NowPlayingActivity;
import net.sourceforge.servestream.activity.SetAlarmActivity;
import net.sourceforge.servestream.activity.SettingsActivity;
import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.keyboard.KeyboardFocus;
import net.sourceforge.servestream.preference.PreferenceConstants;
import net.sourceforge.servestream.service.MediaPlaybackService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Phones with a keyboard below a small, mostly square screen (the owner's list of 2027-01-02), in every theme:
 * what is on their screens, and what their keys do.
 * Nobody here has one of them: what their screens are like is from the settings of their own firmware where
 * these are public, else taken from the phone most like it.
 */
@RunWith(AndroidJUnit4.class)
public class QwertyPhoneTest extends PhoneStage {
    /** What it is called here, its dots, and dots for an inch. */
    static final String[][] PHONES = {
            {"titan", "1430x1438", "480"},      // Unihertz Titan: 477x479 dp
            {"titan2", "1440x1440", "480"},     // Unihertz Titan 2: as the first one, a guess
            {"pocket", "716x720", "220"},       // Unihertz Titan Pocket: 521x524 dp
            {"slim", "768x1280", "320"},        // Unihertz Titan Slim: 384x640 dp, a guess
            {"q25", "720x720", "193"},          // Zinwa Q25: 597x597 dp
            {"p26", "1440x1440", "416"},        // Zinwa P26: 554x554 dp
            {"mp01", "600x800", "180"},         // Minimal Phone MP01: 533x711 dp
            {"q25large", "720x720", "320"},     // the Q25 or the Titan Pocket with everything as large as it gets: 360x360 dp
    };
    static final String[] THEMES = {"light", "dark", "classic", "eink", "eink_color", "metro_dark", "metro_light"};
    static final String FM4U = "MBC FM4U 91.9";

    @Before
    public void moreStations() throws Exception {
        KeyboardFocus.sForTest = true;
        // (a phone with keys does not show others on its screen; some emulators are set to do so)
        shell("settings put secure show_ime_with_hard_keyboard 0");
        // (the pictures are for somebody who reads Korean; and that is the longest text on some buttons)
        language("ko-KR");
        // (what the checks before this one have opened)
        StreamDatabase db = new StreamDatabase(ctx);
        for (UriBean u : db.getUris()) if (u.getNickname().startsWith("http")) db.deleteUri(u);
        db.close();
        save(FM4U, "/live6.mp3", logo("FM4U", 600, 600, 0xFF2A4B9B));
        save("KBS Cool FM 89.1", "/live7.mp3", logo("Cool FM", 600, 600, 0xFF2BA0A8));
        save("SBS 파워FM", "/live8.mp3", logo("파워FM", 600, 600, 0xFF1F6FD0));
        save("CBS 음악FM", "/live9.mp3", logo("음악FM", 600, 600, 0xFF7B3FA0));
        save("EBS 라디오", "/live10.mp3", logo("EBS", 600, 600, 0xFF2E8B57));
        save("국악방송", "/live11.mp3", null);
    }

    @After
    public void noKeyboard() throws Exception {
        KeyboardFocus.sForTest = false;
        language(null);
    }

    /** The language of the app alone, as it can be set from Android 13 on; null: that of the phone. */
    private void language(String tag) throws Exception {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            shell("cmd locale set-app-locales " + ctx.getPackageName() + " --user 0" + (tag == null ? "" : " --locales " + tag));
            SystemClock.sleep(500);
        }
    }

    private Activity show(Class<?> screen) {
        return InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ---- what is on the screen

    @Test
    public void picturesTitan() throws Exception {
        pictures("titan", "titan2");
    }

    @Test
    public void picturesPocketAndSlim() throws Exception {
        pictures("pocket", "slim");
    }

    @Test
    public void picturesZinwa() throws Exception {
        pictures("q25", "p26");
    }

    @Test
    public void picturesMinimalAndLargest() throws Exception {
        pictures("mp01", "q25large");
    }

    private static String[] phone(String name) {
        for (String[] phone : PHONES) if (phone[0].equals(name)) return phone;
        throw new IllegalArgumentException(name);
    }

    /** Every screen of these phones in every theme, for the eye; and that no part of the player is missing. */
    private void pictures(String... phones) throws Exception {
        StringBuilder wrong = new StringBuilder();
        play("/live6.mp3");
        for (String name : phones) {
            int density = Integer.parseInt(phone(name)[2]);
            screen(phone(name)[1], density, 1);
            for (String look : THEMES) {
                theme(look);
                String on = "qwerty_" + name + "_" + look;
                touched(); // (no frame: nobody has used the keys yet)
                final Activity main = show(MainActivity.class);
                SystemClock.sleep(1500);
                shot(on + "_list", density / 160f);
                if (look.startsWith("metro")) {
                    onMain(new Call() {
                        public void run() {
                            ((MainActivity) main).metroShow(1);
                        }
                    });
                    SystemClock.sleep(900);
                    shot(on + "_page", density / 160f);
                } else {
                    onMain(new Call() {
                        public void run() {
                            ((DrawerLayout) main.findViewById(R.id.drawer_layout)).openDrawer(GravityCompat.START, false);
                        }
                    });
                    SystemClock.sleep(500);
                    shot(on + "_drawer", density / 160f);
                }
                main.finish();
                final Activity player = show(MediaPlayerActivity.class);
                await(on + ": the player", 10000, new Check() {
                    public boolean ok() {
                        View record = player.findViewById(R.id.record_button);
                        return record != null && record.isShown();
                    }
                });
                SystemClock.sleep(900);
                shot(on + "_player", density / 160f);
                // (360 dp is too little for a picture as well)
                wrong.append(parts(on, player, look.startsWith("metro") ? R.id.pager : R.id.album_art, name.equals("q25large") ? 0 : 0.36f));
                player.finish();
                if (name.startsWith("q25")) {
                    Activity settings = show(SettingsActivity.class);
                    SystemClock.sleep(900);
                    shot(on + "_settings", density / 160f);
                    settings.finish();
                }
                SystemClock.sleep(300);
            }
        }
        assertEquals("", wrong.toString());
    }

    private static final int[] PARTS = {R.id.prev_station_button, R.id.record_button, R.id.next_station_button, R.id.shuffle_button,
            R.id.previous_button, R.id.play_pause_button, R.id.next_button, R.id.repeat_button, R.id.seek_bar};

    /** Each button is there, whole and by itself; the picture is at least this part of the shorter side of the screen. */
    private static String parts(String on, final Activity player, final int picture, final float share) throws Exception {
        final StringBuilder wrong = new StringBuilder();
        onMain(new Call() {
            public void run() {
                View decor = player.getWindow().getDecorView();
                List<Rect> places = new ArrayList<Rect>();
                for (int part : PARTS) {
                    View v = player.findViewById(part);
                    String name = player.getResources().getResourceEntryName(part);
                    Rect at = new Rect();
                    if (v == null || !v.isShown() || !v.getGlobalVisibleRect(at) || at.width() < v.getWidth() || at.height() < v.getHeight()) {
                        wrong.append(" ").append(name).append(" is not all there");
                        continue;
                    }
                    at.inset(2, 2); // (where they only touch each other)
                    for (Rect other : places) {
                        if (Rect.intersects(other, at)) wrong.append(" ").append(name).append(" covers another");
                    }
                    places.add(at);
                }
                int seen = 0;
                for (View v : all(decor, picture, new ArrayList<View>())) {
                    Rect at = new Rect();
                    if (v.isShown() && v.getGlobalVisibleRect(at)) seen = Math.max(seen, Math.min(at.width(), at.height()));
                }
                int least = Math.round(share * Math.min(decor.getWidth(), decor.getHeight()));
                if (seen < least) wrong.append(" a picture of ").append(seen).append(" dots, not ").append(least);
            }
        });
        return wrong.length() == 0 ? "" : "\n" + on + ":" + wrong;
    }

    private static List<View> all(View in, int id, List<View> out) {
        if (in.getId() == id) out.add(in);
        for (int i = 0; in instanceof ViewGroup && i < ((ViewGroup) in).getChildCount(); i++) all(((ViewGroup) in).getChildAt(i), id, out);
        return out;
    }

    /** The other screens, for the eye. */
    @Test
    public void picturesOfOtherScreens() throws Exception {
        play("/live6.mp3");
        for (String name : new String[] {"titan2", "q25large"}) {
            int density = Integer.parseInt(phone(name)[2]);
            screen(phone(name)[1], density, 1);
            for (String look : new String[] {"light", "eink", "classic", "metro_dark"}) {
                theme(look);
                touched();
                for (Class<?> screen : new Class<?>[] {AddUrlActivity.class, SetAlarmActivity.class, NowPlayingActivity.class, AboutActivity.class}) {
                    Activity a = show(screen);
                    SystemClock.sleep(900);
                    shot("qwerty_" + name + "_" + look + "_" + screen.getSimpleName().replace("Activity", "").toLowerCase(java.util.Locale.US), density / 160f);
                    a.finish();
                    SystemClock.sleep(200);
                }
            }
        }
    }

    // ---- what the keys do

    @Test
    public void keysInLightAndDark() throws Exception {
        keys("light", "dark");
    }

    @Test
    public void keysInClassic() throws Exception {
        keys("classic");
    }

    @Test
    public void keysOnPaper() throws Exception {
        keys("eink", "eink_color");
    }

    @Test
    public void keysInMetro() throws Exception {
        keys("metro_dark", "metro_light");
    }

    /** J and L go ten seconds back and on, in a file and in a broadcast that is kept; G is what is on the air now. */
    @Test
    public void keysMoveInTime() throws Exception {
        theme("light");
        touched();
        play("/file.mp3");
        Activity player = show(MediaPlayerActivity.class);
        await("the player", 8000, new Check() {
            public boolean ok() throws Exception {
                return front() instanceof MediaPlayerActivity && front().hasWindowFocus() && service.position() > 2500;
            }
        });
        press(false);
        key(KeyEvent.KEYCODE_J);
        await("J goes back in a file", 5000, new Check() {
            public boolean ok() throws Exception {
                return service.position() < 1000;
            }
        });
        key(KeyEvent.KEYCODE_L);
        await("L goes on in a file", 5000, new Check() {
            public boolean ok() throws Exception {
                return service.position() > 7000;
            }
        });
        player.finish();
        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(ctx);
        settings.edit().putBoolean(PreferenceConstants.TIME_SHIFT, true).commit();
        try {
            play("/live1.mp3");
            player = show(MediaPlayerActivity.class);
            await("twelve seconds are kept", 40000, new Check() {
                public boolean ok() throws Exception {
                    return service.canShift() && service.shiftLimit() > 12000;
                }
            });
            key(KeyEvent.KEYCODE_J);
            await("J goes back in a broadcast", 8000, new Check() {
                public boolean ok() throws Exception {
                    return service.shiftBehind() > 8000;
                }
            });
            shot("qwerty_keys_light_behind", player.getResources().getDisplayMetrics().density);
            key(KeyEvent.KEYCODE_G);
            await("G is live", 8000, new Check() {
                public boolean ok() throws Exception {
                    return service.shiftBehind() < 3000;
                }
            });
            player.finish();
        } finally {
            settings.edit().putBoolean(PreferenceConstants.TIME_SHIFT, false).commit();
        }
    }

    /** Some keyboard apps send on the two halves of an Enter by two ways, and the second half comes first (Gboard on Android 16). */
    @Test
    public void enterInTheWrongOrder() throws Exception {
        for (final String look : new String[] {"light", "metro_dark"}) {
            theme(look);
            play("/live1.mp3");
            touched();
            final Activity main = show(MainActivity.class);
            await(look + ": the list", 10000, new Check() {
                public boolean ok() throws Exception {
                    return names(main).contains(FM4U) && main.hasWindowFocus();
                }
            });
            SystemClock.sleep(500);
            follow(main);
            type("rmrehd"); // (극동)
            await(look + ": found", 3000, new Check() {
                public boolean ok() throws Exception {
                    return names(main).equals(Arrays.asList(PLAIN));
                }
            });
            onMain(new Call() {
                public void run() {
                    long now = SystemClock.uptimeMillis();
                    main.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
                    main.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
                }
            });
            plays(look + ": Enter whose second half came first", "/live5.mp3");
            for (Activity a = front(); a != null; a = front()) {
                a.finish();
                SystemClock.sleep(500);
            }
        }
    }

    private void keys(String... looks) throws Exception {
        float density = Integer.parseInt(phone("titan2")[2]) / 160f;
        screen(phone("titan2")[1], Integer.parseInt(phone("titan2")[2]), 1);
        for (String look : looks) {
            theme(look);
            play("/live1.mp3");
            inTheList(look, density);
            whereItPlays(look, density);
            withArrows(look, density);
            for (Activity a = front(); a != null; a = front()) {
                a.finish();
                SystemClock.sleep(500);
            }
        }
    }

    private static ListView list(Activity in) {
        return (ListView) KeyboardFocus.shown(in.getWindow().getDecorView(), android.R.id.list);
    }

    private static List<String> names(final Activity in) throws Exception {
        final List<String> names = new ArrayList<String>();
        onMain(new Call() {
            public void run() {
                ListView list = list(in);
                for (int i = 0; list != null && i < list.getCount(); i++) names.add(((UriBean) list.getItemAtPosition(i)).getNickname());
            }
        });
        return names;
    }

    private static boolean sees(final Activity in, final int part) throws Exception {
        final boolean[] seen = new boolean[1];
        onMain(new Call() {
            public void run() {
                seen[0] = KeyboardFocus.shown(in.getWindow().getDecorView(), part) != null;
            }
        });
        return seen[0];
    }

    private void plays(String what, final String path) throws Exception {
        try {
            await(what, 20000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() && String.valueOf(service.getMediaUri()).endsWith(path) && service.position() > 200;
                }
            });
        } catch (AssertionError e) {
            shot("qwerty_failed_" + what.replaceAll("[^A-Za-z0-9]+", "_"), 1);
            throw new AssertionError(e.getMessage() + "; plays " + service.getMediaUri() + went());
        }
        // (until the window that says "opening" is gone: on its way out it hears no key)
        await(what + ", and its window is gone", 5000, new Check() {
            public boolean ok() {
                return front() == null || front().hasWindowFocus();
            }
        });
    }

    private void playing(String what, final boolean plays) throws Exception {
        try {
            await(what, 5000, new Check() {
                public boolean ok() throws Exception {
                    return service.isPlaying() == plays;
                }
            });
        } catch (AssertionError e) {
            shot("qwerty_failed_" + what.replaceAll("[^A-Za-z0-9]+", "_"), 1);
            throw new AssertionError(e.getMessage() + went());
        }
    }

    /** A window of its own is open above the screen, or no longer. */
    private static void window(String what, final Activity below, final boolean open) throws Exception {
        await(what, 5000, new Check() {
            public boolean ok() {
                return below.hasWindowFocus() != open;
            }
        });
        SystemClock.sleep(400);
    }

    /** What had the keyboard one after the other, who gave it to the last one, and the keys that came to the window. */
    private static final StringBuilder WENT = new StringBuilder();

    private static void follow(final Activity in) throws Exception {
        WENT.setLength(0);
        final android.content.res.Configuration is = in.getResources().getConfiguration();
        WENT.append("\n(keyboard ").append(is.keyboard).append(", hidden ").append(is.hardKeyboardHidden).append(')');
        onMain(new Call() {
            public void run() {
                in.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener(new android.view.ViewTreeObserver.OnGlobalFocusChangeListener() {
                    public void onGlobalFocusChanged(View before, View after) {
                        StringBuilder who = new StringBuilder();
                        StackTraceElement[] stack = new Throwable().getStackTrace();
                        for (int i = 1; i < stack.length && i < 26; i++) who.append(" < ").append(stack[i].getMethodName());
                        WENT.append("\n").append(name(before)).append(" -> ").append(name(after)).append(who);
                    }
                });
                final android.view.Window.Callback real = in.getWindow().getCallback();
                in.getWindow().setCallback((android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                        QwertyPhoneTest.class.getClassLoader(), new Class<?>[] {android.view.Window.Callback.class}, new java.lang.reflect.InvocationHandler() {
                            public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Throwable {
                                Object said;
                                try {
                                    said = method.invoke(real, args);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                                if ("dispatchKeyEvent".equals(method.getName())) {
                                    KeyEvent key = (KeyEvent) args[0];
                                    WENT.append("\n").append(KeyEvent.keyCodeToString(key.getKeyCode())).append(key.getAction() == KeyEvent.ACTION_DOWN ? " down " : " up ").append(said);
                                } else if ("onWindowFocusChanged".equals(method.getName())) {
                                    WENT.append("\nthe window is in front: ").append(args[0]);
                                }
                                return said;
                            }
                        }));
            }
        });
    }

    /** What happened before something did not come. */
    private static String went() {
        Activity at = front();
        return "\nin front: " + (at == null ? "nothing" : at.getClass().getSimpleName() + ", keyboard at " + name(at.getCurrentFocus())
                + ", window in front: " + at.hasWindowFocus()) + WENT;
    }

    private static String name(View v) {
        return v == null ? "nobody" : v.getClass().getSimpleName() + (v.getId() == View.NO_ID ? "" : " " + v.getResources().getResourceEntryName(v.getId()));
    }

    /** A finger on the screen, and off it again without having pressed anything: one does not use the keys any more. */
    private void touched() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true); // (for what is opened after this)
        Activity at = front();
        if (at != null) {
            // (up to Android 12 the line above says nothing to the window that is there)
            float dp = at.getResources().getDisplayMetrics().density;
            long now = SystemClock.uptimeMillis();
            for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL}) {
                MotionEvent finger = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, at.getWindow().getDecorView().getWidth() / 2f, 56 * dp, 0);
                finger.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                ui.injectInputEvent(finger, true);
                finger.recycle();
            }
        }
        SystemClock.sleep(300);
    }

    /** The place of a station in the list, 1 is the first. */
    private int number(String name) {
        StreamDatabase db = new StreamDatabase(ctx);
        try {
            List<UriBean> all = db.getUris();
            for (int i = 0; i < all.size(); i++) if (name.equals(all.get(i).getNickname())) return i + 1;
        } finally {
            db.close();
        }
        return -1;
    }

    private void inTheList(final String look, float density) throws Exception {
        final boolean metro = look.startsWith("metro");
        final int box = metro ? R.id.metro_search : R.id.find_text;
        touched();
        final Activity main = show(MainActivity.class);
        await(look + ": the list", 10000, new Check() {
            public boolean ok() throws Exception {
                return names(main).contains(FM4U) && main.hasWindowFocus();
            }
        });
        SystemClock.sleep(500);
        final int all = names(main).size();
        follow(main);

        // the first key after the screen was touched counts
        touched();
        key(KeyEvent.KEYCODE_SPACE);
        playing(look + ": the space bar pauses", false);
        key(KeyEvent.KEYCODE_SPACE);
        playing(look + ": and goes on", true);

        // as long as Alt is held the rows show their digits
        send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ALT_LEFT);
        SystemClock.sleep(300);
        assertTrue(look + ": no digits", sees(main, R.id.row_number));
        shot("qwerty_keys_" + look + "_digits", density);
        send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ALT_LEFT);
        SystemClock.sleep(300);
        assertTrue(look + ": digits without Alt", !sees(main, R.id.row_number));

        // letters find a station: as it is written, and by the keys of a Korean keyboard
        type("radio");
        await(look + ": radio", 3000, new Check() {
            public boolean ok() throws Exception {
                List<String> found = names(main);
                return sees(main, box) && found.size() == 2 && found.contains(KOREA) && found.contains(SEOUL);
            }
        });
        for (int i = 0; i < 5; i++) key(KeyEvent.KEYCODE_DEL);
        assertEquals(look + ": all letters are gone", all, names(main).size());
        assertTrue(look + ": the box stays for one more key", sees(main, box));
        key(KeyEvent.KEYCODE_DEL);
        assertTrue(look + ": the box is gone", !sees(main, box));
        type("rmrehd"); // (극동)
        await(look + ": by the keys of a Korean keyboard", 3000, new Check() {
            public boolean ok() throws Exception {
                return names(main).equals(Arrays.asList(PLAIN));
            }
        });
        shot("qwerty_keys_" + look + "_find", density);
        key(KeyEvent.KEYCODE_ENTER);
        plays(look + ": Enter plays what was found", "/live5.mp3");
        assertTrue(look + ": the list is whole again", !sees(main, box));

        // a digit plays the station at that place
        if (!metro) {
            await(look + ": the player opens", 10000, new Check() {
                public boolean ok() {
                    return front() instanceof MediaPlayerActivity;
                }
            });
            front().finish();
        } else {
            onMain(new Call() {
                public void run() {
                    ((MainActivity) main).metroShow(0);
                }
            });
        }
        await(look + ": back in the list", 5000, new Check() {
            public boolean ok() {
                return front() == main && main.hasWindowFocus();
            }
        });
        int second = number(SEOUL);
        if (second > 0 && second < 10) {
            key(KeyEvent.KEYCODE_0 + second);
            plays(look + ": a digit", "/live2.mp3");
        }
    }

    private void whereItPlays(final String look, float density) throws Exception {
        final boolean metro = look.startsWith("metro");
        await(look + ": the player", 10000, new Check() {
            public boolean ok() throws Exception {
                Activity a = front();
                return a != null && a.hasWindowFocus() && (metro ? ((MainActivity) a).metroSection() == 1 : a instanceof MediaPlayerActivity)
                        && sees(a, R.id.next_station_button);
            }
        });
        final Activity player = front();
        final View play = player.findViewById(metro ? R.id.metro_np_play : R.id.play_pause_button);
        if (!metro) follow(player); // (in Metro it is the same screen)
        touched();
        key(KeyEvent.KEYCODE_SPACE);
        playing(look + ": the space bar pauses in the player", false);
        key(KeyEvent.KEYCODE_SPACE);
        playing(look + ": and goes on in the player", true);
        key(KeyEvent.KEYCODE_N);
        plays(look + ": N is the next station", "/live3.mp3");
        key(KeyEvent.KEYCODE_P);
        plays(look + ": P is the one before", "/live2.mp3");
        int sixth = number(FM4U);
        if (sixth < 10) {
            key(KeyEvent.KEYCODE_0 + sixth);
            plays(look + ": a digit in the player", "/live6.mp3");
        }
        key(KeyEvent.KEYCODE_S);
        assertEquals(look + ": S shuffles", MediaPlaybackService.SHUFFLE_ON, service.getShuffleMode());
        key(KeyEvent.KEYCODE_S);
        assertEquals(look + ": and no more", MediaPlaybackService.SHUFFLE_NONE, service.getShuffleMode());
        key(KeyEvent.KEYCODE_E);
        assertEquals(look + ": E repeats", MediaPlaybackService.REPEAT_ALL, service.getRepeatMode());
        key(KeyEvent.KEYCODE_E);
        key(KeyEvent.KEYCODE_E);
        assertEquals(look + ": and no more", MediaPlaybackService.REPEAT_NONE, service.getRepeatMode());
        SystemClock.sleep(600); // (the record button knows of the new station)
        key(KeyEvent.KEYCODE_R);
        await(look + ": R records", 15000, new Check() {
            public boolean ok() throws Exception {
                return service.isRecording() && service.getRecordingStart() > 0;
            }
        });
        SystemClock.sleep(1500);
        key(KeyEvent.KEYCODE_R);
        await(look + ": and no more", 15000, new Check() {
            public boolean ok() throws Exception {
                return !service.isRecording();
            }
        });

        SystemClock.sleep(3500); // (until "recording saved" has gone)
        key(KeyEvent.KEYCODE_H);
        window(look + ": H says what the keys do", player, true);
        shot("qwerty_keys_" + look + "_help", density);
        key(KeyEvent.KEYCODE_BACK);
        window(look + ": the help goes", player, false);
        assertTrue(look + ": the keyboard went to " + name(player.getCurrentFocus()) + WENT,
                player.getCurrentFocus() == play || KeyboardFocus.isAtRest(player));
        key(KeyEvent.KEYCODE_Z);
        window(look + ": Z is the sleep timer", player, true);
        shot("qwerty_keys_" + look + "_timer", density);
        key(KeyEvent.KEYCODE_BACK);
        window(look + ": the timer goes", player, false);
        key(KeyEvent.KEYCODE_Q);
        await(look + ": Q is the queue", 8000, new Check() {
            public boolean ok() {
                return front() instanceof NowPlayingActivity;
            }
        });
        front().finish();
        await(look + ": the player again", 8000, new Check() {
            public boolean ok() {
                return front() == player && player.hasWindowFocus();
            }
        });
    }

    /** The trackpad of a Zinwa Q25 sends arrows. */
    private void withArrows(final String look, float density) throws Exception {
        final boolean metro = look.startsWith("metro");
        final Activity player = front();
        touched();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        View play = player.findViewById(metro ? R.id.metro_np_play : R.id.play_pause_button);
        assertTrue(look + ": the first arrow shows play, and not " + name(player.getCurrentFocus()) + WENT, player.getCurrentFocus() == play);
        shot("qwerty_keys_" + look + "_arrows", density);
        key(KeyEvent.KEYCODE_ENTER);
        playing(look + ": Enter presses it", false);
        key(KeyEvent.KEYCODE_ENTER);
        playing(look + ": and again", true);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(look + ": the next one", player.findViewById(metro ? R.id.metro_np_next : R.id.next_button), player.getCurrentFocus());
        final Activity main;
        if (metro) {
            // at its edge an arrow goes on to the next section
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            SystemClock.sleep(600);
            assertEquals(look + ": the section to the right", 2, ((MainActivity) player).metroSection());
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            SystemClock.sleep(600);
            key(KeyEvent.KEYCODE_BACK);
            main = player;
        } else {
            player.finish();
            await(look + ": the list", 8000, new Check() {
                public boolean ok() {
                    return front() instanceof MainActivity && front().hasWindowFocus();
                }
            });
            main = front();
        }
        SystemClock.sleep(1000);
        touched();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        final int first = selected(main);
        assertTrue(look + ": no row is selected", first >= 0);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals(look + ": the row below", first + 1, selected(main));
        // (the list is read again whenever it comes back or a station has been played)
        onMain(new Call() {
            public void run() {
                for (androidx.fragment.app.Fragment f : ((androidx.fragment.app.FragmentActivity) main).getSupportFragmentManager().getFragments()) {
                    if (f instanceof net.sourceforge.servestream.fragment.UrlListFragment) {
                        ((net.sourceforge.servestream.fragment.UrlListFragment) f).updateList();
                    }
                }
            }
        });
        SystemClock.sleep(1500);
        assertEquals(look + ": the same row after the list was read again", first + 1, selected(main));
        shot("qwerty_keys_" + look + "_row", density);
        key(KeyEvent.KEYCODE_MENU);
        window(look + ": the menu of the row", main, true);
        shot("qwerty_keys_" + look + "_menu", density);
        key(KeyEvent.KEYCODE_BACK);
        window(look + ": the menu goes", main, false);
        String name = names(main).get(first + 1);
        key(KeyEvent.KEYCODE_ENTER);
        StreamDatabase db = new StreamDatabase(ctx);
        String path = null;
        for (UriBean u : db.getUris()) if (name.equals(u.getNickname())) path = u.getUri().getPath();
        db.close();
        if (path != null && path.startsWith("/live")) plays(look + ": Enter plays the row", path);
    }

    private static int selected(final Activity main) throws Exception {
        final int[] at = new int[1];
        onMain(new Call() {
            public void run() {
                at[0] = list(main) == null ? -1 : list(main).getSelectedItemPosition();
            }
        });
        return at[0];
    }
}
