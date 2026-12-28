package net.sourceforge.servestream.utils;

import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import net.sourceforge.servestream.R;

/**
 * What a style (values/eink_theme.xml) cannot do for the "E-ink (black and white)" theme. Every
 * method does nothing in the other themes.
 */
public final class Eink {
    /** Greys only, with a little more contrast: electronic paper shows sixteen of them, and pale. */
    private static final float CONTRAST = 1.25f;

    private Eink() {
    }

    /** The e-ink theme is on: nothing may fade, slide, scroll by itself or blink. */
    public static boolean isOn() {
        return AppearanceSettings.isEink();
    }

    /** Shows whatever this view shows in greys. */
    public static void picture(ImageView view) {
        if (!isOn() || view == null) {
            return;
        }
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        float shift = 127.5f * (1 - CONTRAST);
        m.postConcat(new ColorMatrix(new float[] {
                CONTRAST, 0, 0, 0, shift,
                0, CONTRAST, 0, 0, shift,
                0, 0, CONTRAST, 0, shift,
                0, 0, 0, 1, 0}));
        view.setColorFilter(new ColorMatrixColorFilter(m));
    }

    /** A title too long for its line ends in "…" instead of running through it. */
    public static void still(TextView... views) {
        if (!isOn()) {
            return;
        }
        for (TextView view : views) {
            if (view != null) {
                view.setEllipsize(TextUtils.TruncateAt.END);
            }
        }
    }

    /** A black frame around a window of Material's builder, which draws its background itself. */
    public static <T extends com.google.android.material.dialog.MaterialAlertDialogBuilder> T frame(T builder) {
        if (isOn() && builder.getBackground() instanceof com.google.android.material.shape.MaterialShapeDrawable) {
            ((com.google.android.material.shape.MaterialShapeDrawable) builder.getBackground())
                    .setStroke(2 * builder.getContext().getResources().getDisplayMetrics().density, 0xFF000000);
        }
        return builder;
    }

    /** A selected row of a list: orange, or a frame. */
    public static void markRow(View row) {
        if (isOn()) {
            row.setBackgroundResource(R.drawable.eink_frame);
        } else {
            row.setBackgroundColor(row.getResources().getColor(R.color.selection_background_color_light));
        }
    }
}
