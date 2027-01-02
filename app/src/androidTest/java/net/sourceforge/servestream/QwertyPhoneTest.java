package net.sourceforge.servestream;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import net.sourceforge.servestream.activity.MainActivity;
import net.sourceforge.servestream.activity.MediaPlayerActivity;
import net.sourceforge.servestream.activity.SettingsActivity;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Phones with a keyboard below a small, mostly square screen (the owner's list of 2027-01-02), in every theme.
 * Nobody here has one of them: what their screens are like is from the settings of their own firmware where
 * these are public, else taken from the phone most like it.
 */
@RunWith(AndroidJUnit4.class)
public class QwertyPhoneTest extends PhoneStage {
    /** What it is called here, its dots, and dots for an inch. */
    static final String[][] PHONES = {
            {"titan", "1430x1438", "480"},      // Unihertz Titan: 477x479 dp
            {"titan2", "1440x1440", "480"},     // Unihertz Titan 2: as the first one
            {"pocket", "716x720", "220"},       // Unihertz Titan Pocket: 521x524 dp
            {"slim", "768x1280", "320"},        // Unihertz Titan Slim: 384x640 dp, a guess
            {"q25", "720x720", "193"},          // Zinwa Q25: 597x597 dp
            {"p26", "1440x1440", "416"},        // Zinwa P26: 554x554 dp
            {"mp01", "600x800", "180"},         // Minimal Phone MP01: 533x711 dp
            {"q25large", "720x720", "320"},     // the Q25 or the Titan Pocket with everything as large as it gets: 360x360 dp
    };
    static final String[] THEMES = {"light", "dark", "classic", "eink", "eink_color", "metro_dark", "metro_light"};

    @Before
    public void moreStations() throws Exception {
        save("MBC FM4U 91.9", "/live6.mp3", logo("FM4U", 600, 600, 0xFF2A4B9B));
        save("KBS Cool FM 89.1", "/live7.mp3", logo("Cool FM", 600, 600, 0xFF2BA0A8));
        save("SBS 파워FM", "/live8.mp3", logo("파워FM", 600, 600, 0xFF1F6FD0));
        save("CBS 음악FM", "/live9.mp3", logo("음악FM", 600, 600, 0xFF7B3FA0));
        save("EBS 라디오", "/live10.mp3", logo("EBS", 600, 600, 0xFF2E8B57));
        save("국악방송", "/live11.mp3", null);
    }

    private Activity show(Class<?> screen) {
        return InstrumentationRegistry.getInstrumentation().startActivitySync(
                new Intent(ctx, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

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

    /** Every screen of these phones in every theme, for the eye. */
    private void pictures(String... phones) throws Exception {
        play("/live6.mp3");
        for (String[] phone : PHONES) {
            if (!java.util.Arrays.asList(phones).contains(phone[0])) continue;
            int density = Integer.parseInt(phone[2]);
            screen(phone[1], density, 1);
            for (String look : THEMES) {
                theme(look);
                String on = "qwerty_" + phone[0] + "_" + look;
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
                player.finish();
                if (phone[0].startsWith("q25")) {
                    Activity settings = show(SettingsActivity.class);
                    SystemClock.sleep(900);
                    shot(on + "_settings", density / 160f);
                    settings.finish();
                }
                SystemClock.sleep(300);
            }
        }
    }
}
