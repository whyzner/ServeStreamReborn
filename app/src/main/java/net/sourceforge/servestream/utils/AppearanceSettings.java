package net.sourceforge.servestream.utils;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

/** Theme (light, dark, classic, Metro dark, Metro light, e-ink) and in-app language settings. */
public final class AppearanceSettings {
    public static final String KEY_THEME = "ui_theme";
    public static final String KEY_LANGUAGE = "ui_language";

    /** The themes on offer, in the order of the settings list (arrays.xml ui_theme_values). */
    public static final String[] THEMES = {"light", "dark", "classic", "metro_dark", "metro_light", "eink", "eink_color"};

    private AppearanceSettings() {
    }

    /** Overlay style of the selected look (classic, Metro or e-ink), or 0 for the normal Material look. */
    private static volatile int sRetroStyle;

    /** True while the classic, a Metro or the e-ink look is selected: fixed colours, no wallpaper colours. */
    public static boolean isRetro() {
        return sRetroStyle != 0;
    }

    /** Metro Dark or Metro Light. */
    public static boolean isMetro() {
        return sRetroStyle == net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_MetroDark
                || sRetroStyle == net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_MetroLight;
    }

    /** The classic look (the look of ServeStream Classic). */
    public static boolean isClassic() {
        return sRetroStyle == net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Classic;
    }

    /** The black and white look for electronic paper: the light look without greys and movement. */
    public static boolean isEink() {
        return sRetroStyle == net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Eink || isEinkColor();
    }

    /** The same for electronic paper with colours. */
    public static boolean isEinkColor() {
        return sRetroStyle == net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Eink_Color;
    }

    public static int retroStyle() {
        return sRetroStyle;
    }

    /**
     * The theme to use for a stored value. Up to 2.15.8 the list also had "system" (follow the
     * phone), "platinum" and "real": "system" becomes light or dark as the phone is set right now,
     * the two removed 90s looks (both light) become light.
     */
    public static String normalize(String value) {
        for (String t : THEMES) {
            if (t.equals(value)) {
                return t;
            }
        }
        if (value == null || "system".equals(value)) {
            return systemIsDark() ? "dark" : "light";
        }
        if ("liquid_dark".equals(value)) {
            // from the test builds 2.16.3 and 2.16.4 (Liquid Light / Liquid Dark, never released)
            return "dark";
        }
        return "light";
    }

    private static boolean systemIsDark() {
        // the phone's own setting: the app's resources may already carry the app's choice
        int night = android.content.res.Resources.getSystem().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * The stored theme. A value that is no longer offered (or none, on the first start) is
     * replaced by {@link #normalize} and saved, so the settings list shows what is in use.
     */
    public static String storedTheme(android.content.Context c) {
        android.content.SharedPreferences prefs =
                android.preference.PreferenceManager.getDefaultSharedPreferences(c);
        String stored = null;
        try {
            stored = prefs.getString(KEY_THEME, null);
        } catch (ClassCastException ignored) {
            // not a string (should not happen): start again from the default
        }
        String theme = normalize(stored);
        if (!theme.equals(stored)) {
            // also drops what the Liquid test builds (2.16.3, 2.16.4) kept beside their themes
            prefs.edit().putString(KEY_THEME, theme)
                    .remove("liquid_unfinished_starts").remove("liquid_no_blur_version").apply();
        }
        return theme;
    }

    private static int retroStyleFor(String value) {
        if ("classic".equals(value)) {
            return net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Classic;
        }
        if ("metro_dark".equals(value)) {
            return net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_MetroDark;
        }
        if ("metro_light".equals(value)) {
            return net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_MetroLight;
        }
        if ("eink".equals(value)) {
            return net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Eink;
        }
        if ("eink_color".equals(value)) {
            return net.sourceforge.servestream.R.style.ThemeOverlay_ServeStream_Eink_Color;
        }
        return 0;
    }

    /**
     * Applies the theme choice. Returns true when the day/night mode changed,
     * in which case AppCompat recreates the open screens by itself.
     */
    public static boolean applyTheme(String value) {
        String theme = normalize(value);
        sRetroStyle = retroStyleFor(theme);
        int mode = "dark".equals(theme) || "metro_dark".equals(theme)
                ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO;
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
            return true;
        }
        return false;
    }

    /** Home screen icons, one per look (activity-alias .Launcher<name> in the manifest). */
    private static final String[] LAUNCHERS = {"Default", "Dark", "Classic", "Metro", "MetroDark", "Eink"};
    /**
     * Icons of looks that are gone: Platinum and Real (offered up to 2.15.8), LiquidLight and
     * LiquidDark (test builds 2.16.3 and 2.16.4 only). They stay in the manifest with the normal
     * icon, so a phone that had one of them on does not lose the app from the home screen with
     * the update.
     */
    private static final String[] OLD_LAUNCHERS = {"Platinum", "Real", "LiquidLight", "LiquidDark"};

    private static volatile String sPendingIcon;
    private static int sStartedScreens;
    private static final android.os.Handler sMain = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * Asks for the icon of this theme. Android closes screens that were opened
     * from an icon when that icon is switched off, so the switch waits until
     * none of the app's screens is on display.
     */
    public static void requestIcon(final android.content.Context c, String value) {
        sPendingIcon = value;
        final android.content.Context app = c.getApplicationContext();
        sMain.post(new Runnable() {
            public void run() {
                maybeApplyPendingIcon(app);
            }
        });
    }

    private static void maybeApplyPendingIcon(final android.content.Context app) {
        if (sPendingIcon == null || sStartedScreens > 0) {
            return;
        }
        // let a screen that is just being replaced (rotation, theme redraw) come back first
        sMain.postDelayed(new Runnable() {
            public void run() {
                final String value = sPendingIcon;
                if (value == null || sStartedScreens > 0) {
                    return;
                }
                sPendingIcon = null;
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            applyIcon(app, value);
                        } catch (RuntimeException e) {
                            android.util.Log.w("AppearanceSettings", "icon switch failed", e);
                        }
                    }
                }, "IconSwitch").start();
            }
        }, 1500);
    }

    /** For tests: is an icon switch still waiting for the app to leave the screen? */
    public static boolean iconSwitchPending() {
        return sPendingIcon != null;
    }

    private static android.content.ComponentName launcher(android.content.Context c, String name) {
        return new android.content.ComponentName(c.getPackageName(), c.getPackageName() + ".Launcher" + name);
    }

    private static boolean launcherOn(android.content.pm.PackageManager pm, android.content.Context c, String name) {
        int now = pm.getComponentEnabledSetting(launcher(c, name));
        return now == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || (now == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && "Default".equals(name));
    }

    /**
     * Shows the home screen icon that goes with the theme: dark, classic, Metro, e-ink,
     * or the normal one for light.
     */
    public static void applyIcon(android.content.Context c, String value) {
        String theme = normalize(value);
        String wanted = "Default";
        if ("dark".equals(theme)) wanted = "Dark";
        else if ("classic".equals(theme)) wanted = "Classic";
        else if ("metro_dark".equals(theme)) wanted = "MetroDark";
        else if ("metro_light".equals(theme)) wanted = "Metro";
        else if ("eink".equals(theme) || "eink_color".equals(theme)) wanted = "Eink";
        android.content.pm.PackageManager pm = c.getPackageManager();
        if ("Default".equals(wanted)) {
            // the icon of a removed look already shows the normal icon: keep it, so the
            // home screen shortcut made from it stays
            for (String old : OLD_LAUNCHERS) {
                if (launcherOn(pm, c, old)) {
                    wanted = old;
                    break;
                }
            }
        }
        String[] all = new String[LAUNCHERS.length + OLD_LAUNCHERS.length];
        System.arraycopy(LAUNCHERS, 0, all, 0, LAUNCHERS.length);
        System.arraycopy(OLD_LAUNCHERS, 0, all, LAUNCHERS.length, OLD_LAUNCHERS.length);
        // enable the new icon first so the app never has no launcher entry
        for (int pass = 0; pass < 2; pass++) {
            for (String name : all) {
                boolean on = name.equals(wanted);
                if ((pass == 0) != on) continue;
                if (launcherOn(pm, c, name) != on) {
                    pm.setComponentEnabledSetting(launcher(c, name),
                            on ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            android.content.pm.PackageManager.DONT_KILL_APP);
                }
            }
        }
    }

    /**
     * Puts the classic, Metro or e-ink look on every screen as it is created, and recreates a
     * screen that comes back to the front after the look was switched.
     */
    public static void install(final android.app.Application app) {
        app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            private final java.util.WeakHashMap<android.app.Activity, Integer> applied =
                    new java.util.WeakHashMap<android.app.Activity, Integer>();

            private void style(android.app.Activity a) {
                if (!(a instanceof androidx.appcompat.app.AppCompatActivity)) {
                    return;
                }
                int style = sRetroStyle;
                if (style != 0) {
                    a.getTheme().applyStyle(style, true);
                }
                applied.put(a, style);
            }

            @Override
            public void onActivityPreCreated(android.app.Activity a, android.os.Bundle b) {
                style(a);
            }

            @Override
            public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
                if (android.os.Build.VERSION.SDK_INT < 29) {
                    style(a);
                }
            }

            @Override
            public void onActivityResumed(android.app.Activity a) {
                Integer was = applied.get(a);
                if (was != null && was != sRetroStyle) {
                    a.recreate();
                }
            }

            @Override public void onActivityStarted(android.app.Activity a) {
                sStartedScreens++;
            }
            @Override public void onActivityPaused(android.app.Activity a) { }
            @Override public void onActivityStopped(android.app.Activity a) {
                if (sStartedScreens > 0) sStartedScreens--;
                maybeApplyPendingIcon(app);
            }
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(android.app.Activity a) {
                applied.remove(a);
            }
        });
    }

    public static void applyLanguage(String value) {
        LocaleListCompat locales = (value == null || "system".equals(value))
                ? LocaleListCompat.getEmptyLocaleList()
                : LocaleListCompat.forLanguageTags(value);
        AppCompatDelegate.setApplicationLocales(locales);
    }

    private static final String[] SUPPORTED = {
            "en", "ko", "ko-KP", "ja", "zh-CN", "zh-TW", "ru", "fr", "de", "es", "pl"};

    /** Value for the language list: "system" or one of the supported tags. */
    public static String currentLanguage() {
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
        if (locales.isEmpty() || locales.get(0) == null) {
            return "system";
        }
        java.util.Locale l = locales.get(0);
        String tag = l.toLanguageTag();
        for (String s : SUPPORTED) {
            if (s.equalsIgnoreCase(tag)) return s;
        }
        if ("zh".equals(l.getLanguage())) {
            String script = l.getScript();
            String country = l.getCountry();
            boolean trad = "Hant".equals(script) || "TW".equals(country) || "HK".equals(country) || "MO".equals(country);
            return trad ? "zh-TW" : "zh-CN";
        }
        for (String s : SUPPORTED) {
            if (s.equals(l.getLanguage())) return s;
        }
        return "system";
    }
}
