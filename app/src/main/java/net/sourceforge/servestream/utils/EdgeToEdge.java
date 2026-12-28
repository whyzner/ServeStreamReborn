package net.sourceforge.servestream.utils;

import android.app.Activity;
import android.app.Application;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Android 15+ always draws apps edge-to-edge. This pads every activity's root
 * view by the system bar / cutout / keyboard insets so no content ends up
 * under the status or navigation bar, while the bars show the window background.
 */
public final class EdgeToEdge implements Application.ActivityLifecycleCallbacks {

    public static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new EdgeToEdge());
    }

    /** Behind white system bar icons where dark ones are not available (same as AndroidX's dark scrim). */
    private static final int LEGACY_SCRIM = 0x801b1b1b;

    /** Dark icons only on a light bar; a (nearly) transparent bar keeps the window's choice. */
    private static boolean iconsFor(int barColor, boolean windowIsLight) {
        if (android.graphics.Color.alpha(barColor) < 0x80) {
            return windowIsLight;
        }
        return androidx.core.graphics.ColorUtils.calculateLuminance(barColor | 0xFF000000) > 0.4;
    }

    private static void apply(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup) || ((ViewGroup) decor).getChildCount() == 0) {
            return;
        }
        View root = ((ViewGroup) decor).getChildAt(0);
        if (root.getTag(net.sourceforge.servestream.R.id.edge_to_edge_applied) != null) {
            return;
        }
        root.setTag(net.sourceforge.servestream.R.id.edge_to_edge_applied, Boolean.TRUE);

        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        boolean night = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(activity.getWindow(), decor);
        // dark icons on a light window, light icons on a dark one
        boolean light = !night;
        android.util.TypedValue tv = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(com.google.android.material.R.attr.colorSurface, tv, true)
                && tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            light = androidx.core.graphics.ColorUtils.calculateLuminance(tv.data) > 0.4;
        }
        boolean lightStatus = light;
        boolean lightNav = light;
        android.view.Window window = activity.getWindow();
        if (android.os.Build.VERSION.SDK_INT < 35) {
            // a theme may still paint a bar itself (e.g. black behind the status bar on
            // screens with an action bar): the icons must stand out against that colour
            lightStatus = iconsFor(window.getStatusBarColor(), lightStatus);
            lightNav = iconsFor(window.getNavigationBarColor(), lightNav);
        }
        // Android 5-6 cannot reliably draw dark status bar icons and Android 5-7 no dark
        // navigation icons: give their white icons a dark backdrop instead of leaving
        // them invisible on a light window
        if (lightStatus && android.os.Build.VERSION.SDK_INT < 24) {
            window.setStatusBarColor(Eink.isOn() ? 0xFF000000 : LEGACY_SCRIM);
            lightStatus = false;
        }
        if (lightNav && android.os.Build.VERSION.SDK_INT < 26) {
            window.setNavigationBarColor(Eink.isOn() ? 0xFF000000 : LEGACY_SCRIM);
            lightNav = false;
        }
        controller.setAppearanceLightStatusBars(lightStatus);
        controller.setAppearanceLightNavigationBars(lightNav);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });

        // AppCompat's window action bar (not a Toolbar in the layout) no longer
        // pushes the content down once insets are handled here, so keep the
        // content below it by its current height.
        final View bar = activity.findViewById(androidx.appcompat.R.id.action_bar_container);
        final View content = activity.findViewById(android.R.id.content);
        if (bar != null && content != null) {
            bar.addOnLayoutChangeListener((b, l, t, r, btm, ol, ot, or, ob) -> {
                int h = b.getVisibility() == View.VISIBLE ? b.getHeight() : 0;
                if (content.getPaddingTop() != h) {
                    content.setPadding(content.getPaddingLeft(), h,
                            content.getPaddingRight(), content.getPaddingBottom());
                }
            });
        }
        ViewCompat.requestApplyInsets(root);
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
    }

    @Override
    public void onActivityStarted(Activity activity) {
        apply(activity);
    }

    @Override
    public void onActivityResumed(Activity activity) {
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivityStopped(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
