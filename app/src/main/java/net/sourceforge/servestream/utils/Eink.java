package net.sourceforge.servestream.utils;

import android.graphics.Bitmap;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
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

    /** The filter of each picture: list rows ask again at every redraw. */
    private static final java.util.Map<Bitmap, ColorMatrixColorFilter> sFilters =
            new java.util.WeakHashMap<Bitmap, ColorMatrixColorFilter>();

    /** Colour paper shows colours pale and dark: a picture gets stronger colours and a little more light. */
    private static ColorMatrixColorFilter colours() {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(1.4f);
        m.postConcat(new ColorMatrix(new float[] {
                1.1f, 0, 0, 0, 0,
                0, 1.1f, 0, 0, 0,
                0, 0, 1.1f, 0, 0,
                0, 0, 0, 1, 0}));
        return new ColorMatrixColorFilter(m);
    }

    /** Shows the picture this view has now in greys (on colour paper: in stronger colours). To be called again for the next picture. */
    public static void picture(ImageView view) {
        if (!isOn() || view == null) {
            return;
        }
        if (AppearanceSettings.isEinkColor()) {
            view.setColorFilter(colours());
            return;
        }
        Drawable d = view.getDrawable();
        if (d instanceof LayerDrawable && ((LayerDrawable) d).getNumberOfLayers() > 0) {
            d = ((LayerDrawable) d).getDrawable(((LayerDrawable) d).getNumberOfLayers() - 1);
        }
        Bitmap b = d instanceof BitmapDrawable ? ((BitmapDrawable) d).getBitmap() : null;
        if (b == null || b.isRecycled()) {
            view.setColorFilter(filter(0));
            return;
        }
        ColorMatrixColorFilter f = sFilters.get(b);
        if (f == null) {
            f = filter(ground(b));
            sFilters.put(b, f);
        }
        view.setColorFilter(f);
    }

    /**
     * Signs of stations are colours on black or white. By their brightness alone a red on black
     * (77 of 255) and a yellow on white cannot be read: on black every colour becomes light, on
     * white every colour becomes dark. Anything else (photographs) keeps its brightness.
     */
    private static ColorMatrixColorFilter filter(int ground) {
        float r = 0.213f * CONTRAST, g = 0.715f * CONTRAST, b = 0.072f * CONTRAST;
        float shift = 127.5f * (1 - CONTRAST);
        if (ground != 0) {
            r = 0.8f;
            g = 0.7f;
            b = 0.8f;
            // (a little off, so that the noise of a JPEG on black or white stays invisible)
            shift = ground < 0 ? -16 : 255 * (1 - r - g - b) + 16;
        }
        return new ColorMatrixColorFilter(new ColorMatrix(new float[] {
                r, g, b, 0, shift,
                r, g, b, 0, shift,
                r, g, b, 0, shift,
                0, 0, 0, 1, 0}));
    }

    /** -1: a sign on black, 1: on white, 0: neither (most of the edge and much of the rest tell). */
    private static int ground(Bitmap picture) {
        final int n = 24;
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(picture, n, n, true);
        } catch (RuntimeException e) {
            return 0;
        }
        int edge = 0, blackEdge = 0, whiteEdge = 0, black = 0, white = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int c = small.getPixel(x, y);
                int red = c >> 16 & 255, green = c >> 8 & 255, blue = c & 255;
                boolean isBlack = Math.max(red, Math.max(green, blue)) < 40;
                boolean isWhite = Math.min(red, Math.min(green, blue)) > 225;
                if (isBlack) black++;
                if (isWhite) white++;
                if (x == 0 || y == 0 || x == n - 1 || y == n - 1) {
                    edge++;
                    if (isBlack) blackEdge++;
                    if (isWhite) whiteEdge++;
                }
            }
        }
        if (blackEdge * 4 >= edge * 3 && black * 5 >= n * n * 2) return -1;
        if (whiteEdge * 4 >= edge * 3 && white * 5 >= n * n * 2) return 1;
        return 0;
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
