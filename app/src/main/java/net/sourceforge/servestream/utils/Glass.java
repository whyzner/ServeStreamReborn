package net.sourceforge.servestream.utils;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;

import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.widgets.GlassTarget;

/**
 * Glass of the Liquid themes (Liquid Light / Liquid Dark).
 *
 * A glass panel shows what lies behind it, blurred, under a see-through tint with a light rim.
 * The blur needs Android 12 (RenderEffect): the content behind is a {@link GlassTarget}, and the
 * panel draws the target's recording again through a blur. Android 5-11 get a nearly solid panel.
 */
public final class Glass {
    private Glass() {
    }

    // ---------------------------------------------------------------- start guard

    private static final String KEY_UNFINISHED = "liquid_unfinished_starts";
    /** Version code of the build in which a start with blur did not survive. */
    private static final String KEY_NO_BLUR = "liquid_no_blur_version";
    /** How long a Liquid screen must stay up before the start counts as good. */
    private static final long GOOD_START_MS = 3000;
    private static final android.os.Handler sMain = new android.os.Handler(android.os.Looper.getMainLooper());
    /** No blur behind glass in this process (a start did not survive, or drawing the blur failed). */
    private static volatile boolean sBlurOff;
    private static boolean sStartCounted;
    private static boolean sStartOpen;

    /**
     * Keeps a Liquid theme from locking the user out of the app. Called when the app starts,
     * with the stored theme; returns the theme to use. Every start that shows a Liquid screen
     * is counted until the screen has stayed up for three seconds or was left in the normal
     * way. One start that did not get that far: the blur is left out from then on (until the
     * app is updated). Two in a row: the theme goes back to light or dark (saved), so the app
     * opens again and the settings can be reached.
     */
    public static String startGuard(Context c, String theme) {
        if (theme == null || !theme.startsWith("liquid_")) {
            return theme;
        }
        android.content.SharedPreferences prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(c);
        int unfinished = prefs.getInt(KEY_UNFINISHED, 0);
        if (unfinished >= 2) {
            String safe = "liquid_dark".equals(theme) ? "dark" : "light";
            prefs.edit().putString(AppearanceSettings.KEY_THEME, safe).putInt(KEY_UNFINISHED, 0).apply();
            android.util.Log.w("Glass", "two starts with " + theme + " did not survive: back to " + safe);
            return safe;
        }
        int version = net.sourceforge.servestream.BuildConfig.VERSION_CODE;
        boolean noBlur = prefs.getInt(KEY_NO_BLUR, -1) == version;
        if (unfinished >= 1 && !noBlur) {
            noBlur = true;
            prefs.edit().putInt(KEY_NO_BLUR, version).apply();
            android.util.Log.w("Glass", "a start with " + theme + " did not survive: no blur from now on");
        }
        sBlurOff = noBlur;
        return theme;
    }

    /** A screen came to the front (every theme; only Liquid screens are counted, once per process). */
    public static void screenShown(final Context c) {
        if (sStartCounted || !AppearanceSettings.isLiquid()) {
            return;
        }
        sStartCounted = true;
        sStartOpen = true;
        final android.content.SharedPreferences prefs =
                android.preference.PreferenceManager.getDefaultSharedPreferences(c.getApplicationContext());
        // written before the first frame is drawn: a crash while drawing must find it on disk
        android.os.StrictMode.ThreadPolicy policy = android.os.StrictMode.allowThreadDiskWrites();
        try {
            prefs.edit().putInt(KEY_UNFINISHED, prefs.getInt(KEY_UNFINISHED, 0) + 1).commit();
        } finally {
            android.os.StrictMode.setThreadPolicy(policy);
        }
        sMain.postDelayed(new Runnable() {
            public void run() {
                startWasGood(prefs);
            }
        }, GOOD_START_MS);
    }

    /** A screen went to the background in the normal way. */
    public static void screenLeft(Context c) {
        if (sStartOpen) {
            startWasGood(android.preference.PreferenceManager.getDefaultSharedPreferences(c.getApplicationContext()));
        }
    }

    private static void startWasGood(android.content.SharedPreferences prefs) {
        if (sStartOpen) {
            sStartOpen = false;
            prefs.edit().putInt(KEY_UNFINISHED, 0).apply();
        }
    }

    /** For tests: is the blur behind glass in use in this process? */
    public static boolean blurOn() {
        return !sBlurOff && Build.VERSION.SDK_INT >= 31;
    }

    private static int dp(Context c, float dp) {
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }

    /**
     * Makes the view a glass panel over the target (its background becomes the glass).
     * radiusDp: corner radius. flatStart: the start edge has no round corners (a drawer that
     * comes out of the screen edge); such a panel does not clip what is inside it.
     */
    public static void attach(final View host, View target, float radiusDp, boolean flatStart) {
        if (host == null) {
            return;
        }
        final Panel panel = new Panel(host, target instanceof GlassTarget ? (GlassTarget) target : null,
                dp(host.getContext(), radiusDp), flatStart);
        host.setBackground(panel);
        host.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        host.setClipToOutline(!flatStart);
        // the blurred picture is placed by where the panel is: draw again when the panel moved
        final ViewTreeObserver.OnPreDrawListener follow = new ViewTreeObserver.OnPreDrawListener() {
            private final int[] at = new int[2];
            private int x = Integer.MIN_VALUE;
            private int y = Integer.MIN_VALUE;

            @Override
            public boolean onPreDraw() {
                host.getLocationInWindow(at);
                if (at[0] != x || at[1] != y) {
                    x = at[0];
                    y = at[1];
                    host.invalidate();
                }
                return true;
            }
        };
        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnPreDrawListener(follow);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnPreDrawListener(follow);
            }
        });
        if (host.isAttachedToWindow()) {
            host.getViewTreeObserver().addOnPreDrawListener(follow);
        }
    }

    /** Background of a station row that is not selected: a glass card in the Liquid themes, none otherwise. */
    public static void rowBackground(View row) {
        if (row == null) {
            return;
        }
        if (AppearanceSettings.isLiquid()) {
            row.setBackgroundResource(R.drawable.liquid_row);
        } else {
            row.setBackground(null);
        }
    }

    /** Rounds the corners of a picture (mini player cover). */
    public static void round(View v, final float radiusDp) {
        if (v == null) {
            return;
        }
        final int r = dp(v.getContext(), radiusDp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        v.setClipToOutline(true);
    }

    /**
     * Main screen of the Liquid themes (layout activity_main_liquid): the mini player floats
     * over the lists as a glass panel and the drawer is a glass panel. Lists run under the mini
     * player, so their last rows and the "+" button are kept clear of it, and rows fade out at
     * the top and bottom edge.
     */
    public static void installMain(final Activity a) {
        final View mini = a.findViewById(R.id.mini_controller);
        final View frame = a.findViewById(R.id.content_frame);
        if (mini != null) {
            attach(mini, a.findViewById(R.id.glass_content), 28, false);
            mini.setElevation(dp(a, 8));
            round(mini.findViewById(R.id.iconView), 10);
        }
        final View nav = a.findViewById(R.id.nav_view);
        if (nav != null) {
            attach(nav, a.findViewById(R.id.glass_main), 30, true);
            View drawer = a.findViewById(R.id.drawer_layout);
            if (drawer instanceof androidx.drawerlayout.widget.DrawerLayout) {
                // the blurred picture stays where the content is while the drawer slides over it
                ((androidx.drawerlayout.widget.DrawerLayout) drawer).addDrawerListener(
                        new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
                            @Override
                            public void onDrawerSlide(View drawerView, float slideOffset) {
                                nav.invalidate();
                            }
                        });
            }
        }
        if (frame == null) {
            return;
        }
        final int gap = dp(a, 12);
        final int fabMargin = a.getResources().getDimensionPixelSize(R.dimen.fab_margin);
        final int fade = dp(a, 28);
        frame.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                int inset = mini != null && mini.getVisibility() == View.VISIBLE && mini.getHeight() > 0
                        ? mini.getHeight() + 2 * gap : 0;
                keepClear(frame, inset, fabMargin, fade);
            }
        });
    }

    private static void keepClear(View v, int inset, int fabMargin, int fade) {
        if (v instanceof AbsListView) {
            AbsListView list = (AbsListView) v;
            if (list.getPaddingBottom() != inset) {
                list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), inset);
            }
            if (list.getClipToPadding()) {
                list.setClipToPadding(false);
            }
            if (list instanceof com.mobeta.android.dslv.DragSortListView && list.getTag(R.id.glass_main) == null) {
                // station rows are separate glass cards
                list.setTag(R.id.glass_main, Boolean.TRUE);
                android.widget.ListView rows = (android.widget.ListView) list;
                rows.setDivider(ContextCompat.getDrawable(list.getContext(), R.drawable.liquid_gap));
                rows.setDividerHeight(dp(list.getContext(), 8));
            }
            if (!list.isVerticalFadingEdgeEnabled()) {
                list.setVerticalFadingEdgeEnabled(true);
                list.setFadingEdgeLength(fade);
            }
            return;
        }
        if (v.getId() == R.id.fab && v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            if (lp.bottomMargin != fabMargin + inset) {
                lp.bottomMargin = fabMargin + inset;
                v.setLayoutParams(lp);
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                keepClear(g.getChildAt(i), inset, fabMargin, fade);
            }
        }
    }

    // ---------------------------------------------------------------- player backdrop

    /** The picture a view shows (station image, album art), or null for none or a placeholder. */
    public static Bitmap pictureOf(Drawable d) {
        if (d instanceof TransitionDrawable && ((TransitionDrawable) d).getNumberOfLayers() > 0) {
            TransitionDrawable t = (TransitionDrawable) d;
            d = t.getDrawable(t.getNumberOfLayers() - 1);
        }
        if (d instanceof BitmapDrawable && !d.getClass().getSimpleName().contains("Async")) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            return b != null && !b.isRecycled() ? b : null;
        }
        return null;
    }

    /**
     * Player screen of the Liquid themes: the window background becomes the picture, blurred,
     * richer in colour and darkened until white text is readable on it. Without a picture:
     * blue (Liquid Light) or charcoal (Liquid Dark).
     */
    public static void setPlayerBackdrop(Activity a, Bitmap picture) {
        if (a == null || a.isFinishing()) {
            return;
        }
        boolean night = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        Drawable backdrop = null;
        if (picture != null && !picture.isRecycled() && picture.getWidth() > 0 && picture.getHeight() > 0) {
            try {
                backdrop = blurred(a, picture, night);
            } catch (RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("Glass", "no backdrop from the picture", e);
            }
        }
        if (backdrop == null) {
            backdrop = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, night
                    ? new int[] {0xFF3A3A3C, 0xFF1C1C1E, 0xFF000000}
                    : new int[] {0xFF1558D6, 0xFF0A84FF, 0xFF14A9E0});
        }
        a.getWindow().setBackgroundDrawable(backdrop);
    }

    /** Luminance 0..1 a backdrop may have at most for white text (dark theme: darker). */
    private static float backdropLimit(boolean night) {
        return night ? 0.20f : 0.30f;
    }

    private static Drawable blurred(Context c, Bitmap picture, boolean night) {
        // a tiny copy stretched over the window (with filtering) is a smooth blur on every Android version
        Bitmap mid = Bitmap.createScaledBitmap(picture, 96, 96, true);
        Bitmap small = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(small);
        canvas.drawColor(night ? Color.BLACK : Color.WHITE);    // behind see-through pictures
        ColorMatrix richer = new ColorMatrix();
        richer.setSaturation(1.5f);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(richer));
        canvas.drawBitmap(mid, null, new Rect(0, 0, 24, 24), paint);
        if (mid != picture) {
            mid.recycle();
        }
        int n = 24 * 24;
        int[] px = new int[n];
        small.getPixels(px, 0, 24, 0, 0, 24, 24);
        px = soften(soften(colourful(px), 24), 24);
        long sum = 0;
        for (int p : px) {
            sum += Color.red(p) * 54 + Color.green(p) * 183 + Color.blue(p) * 19;
        }
        float luminance = sum / (float) n / 65280f;
        small.setPixels(px, 0, 24, 0, 0, 24, 24);
        Bitmap smooth = Bitmap.createScaledBitmap(small, 192, 192, true);
        if (smooth != small) {
            small.recycle();
        }
        float limit = backdropLimit(night);
        float dim = Math.max(night ? 0.30f : 0.12f, luminance > limit ? 1f - limit / luminance : 0f);
        dim = Math.min(dim, 0.88f);
        BitmapDrawable picturePart = new BitmapDrawable(c.getResources(), smooth);
        picturePart.setFilterBitmap(true);
        return new LayerDrawable(new Drawable[] {
                picturePart, new ColorDrawable(Color.argb(Math.round(dim * 255), 0, 0, 0))});
    }

    /**
     * White, grey and black parts of a picture (a logo on a white card) would make a grey
     * backdrop: they take the picture's own colours instead - the nearest strongly coloured
     * pixel in reading order, or blue when the picture has no colour at all.
     */
    private static int[] colourful(int[] px) {
        float[] hsv = new float[3];
        int[] out = new int[px.length];
        int last = 0;
        boolean found = false;
        for (int p : px) {
            Color.colorToHSV(p, hsv);
            if (hsv[1] > 0.35f && hsv[2] > 0.25f) {
                last = p;
                found = true;
                break;
            }
        }
        if (!found) {
            last = 0xFF0A84FF;
        }
        for (int i = 0; i < px.length; i++) {
            Color.colorToHSV(px[i], hsv);
            if (hsv[1] > 0.35f && hsv[2] > 0.25f) {
                last = px[i];
                out[i] = px[i];
            } else {
                out[i] = last;
            }
        }
        return out;
    }

    /** One pass of a 3x3 box blur on a square picture (edges repeat). */
    private static int[] soften(int[] px, int size) {
        int[] out = new int[px.length];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int r = 0, g = 0, b = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = Math.max(0, Math.min(size - 1, y + dy));
                    for (int dx = -1; dx <= 1; dx++) {
                        int p = px[yy * size + Math.max(0, Math.min(size - 1, x + dx))];
                        r += Color.red(p);
                        g += Color.green(p);
                        b += Color.blue(p);
                    }
                }
                out[y * size + x] = Color.rgb(r / 9, g / 9, b / 9);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the panel

    /** Background of a glass panel: blurred content (when it can be had), tint, rim. */
    static final class Panel extends Drawable {
        final View mHost;
        final GlassTarget mTarget;
        final int mRadius;
        private final boolean mFlatStart;
        /** The glass: the bounds, wider past the start edge when that edge is flat. */
        final RectF mArea = new RectF();
        final float mBlur;
        final int mBackdrop;
        private final int mTint;
        private final int mSolid;
        private final int mRimTop;
        private final int mRimBottom;
        private final float mRimWidth;
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mSheenColor;
        private final RectF mRect = new RectF();
        final int[] mHostAt = new int[2];
        final int[] mTargetAt = new int[2];
        final Outline mClip = new Outline();
        /** android.graphics.RenderNode holding the blurred copy (Android 12+). */
        Object mBlurNode;

        Panel(View host, GlassTarget target, int radiusPx, boolean flatStart) {
            Context c = host.getContext();
            mHost = host;
            mTarget = target;
            mRadius = radiusPx;
            mFlatStart = flatStart;
            mBlur = dp(c, 22);
            mBackdrop = ContextCompat.getColor(c, R.color.liquid_bg);
            mTint = ContextCompat.getColor(c, R.color.liquid_glass_tint);
            mSolid = ContextCompat.getColor(c, R.color.liquid_glass_solid);
            mRimTop = ContextCompat.getColor(c, R.color.liquid_glass_rim_top);
            mRimBottom = ContextCompat.getColor(c, R.color.liquid_glass_rim_bottom);
            mSheenColor = ContextCompat.getColor(c, R.color.liquid_glass_sheen);
            mRimWidth = Math.max(1f, c.getResources().getDisplayMetrics().density * 1.25f);
            mRim.setStyle(Paint.Style.STROKE);
            mRim.setStrokeWidth(mRimWidth);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            area(b);
            boolean blurred = false;
            if (Build.VERSION.SDK_INT >= 31 && !sBlurOff && mTarget != null && canvas.isHardwareAccelerated()
                    && mHost.isAttachedToWindow() && mTarget.isAttachedToWindow()) {
                try {
                    blurred = Api31.drawBlurred(this, canvas);
                } catch (RuntimeException e) {
                    // glass without blur from here on rather than a screen that cannot be drawn
                    sBlurOff = true;
                    android.util.Log.w("Glass", "blur failed, glass is drawn without it", e);
                }
            }
            mFill.setColor(blurred ? mTint : mSolid);
            canvas.drawRoundRect(mArea, mRadius, mRadius, mFill);
            // light falling on the upper part of the glass
            canvas.drawRoundRect(mArea, mRadius, mRadius, mSheen);
            float half = mRimWidth / 2f;
            mRect.set(mArea);
            mRect.inset(half, half);
            float r = Math.max(0f, mRadius - half);
            canvas.drawRoundRect(mRect, r, r, mRim);
        }

        /** Round corners on a flat start edge are pushed out of the view, where nothing is drawn. */
        private void area(Rect b) {
            mArea.set(b);
            if (mFlatStart) {
                if (mHost.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
                    mArea.right += mRadius;
                } else {
                    mArea.left -= mRadius;
                }
            }
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            // rim: bright where the light falls (top), faint at the bottom
            mRim.setShader(new LinearGradient(0, bounds.top, 0, bounds.bottom, mRimTop, mRimBottom,
                    Shader.TileMode.CLAMP));
            float sheenEnd = bounds.top + Math.min(bounds.height() * 0.55f, mBlur * 4f);
            mSheen.setShader(new LinearGradient(0, bounds.top, 0, sheenEnd, mSheenColor, mSheenColor & 0x00FFFFFF,
                    Shader.TileMode.CLAMP));
        }

        @Override
        public void getOutline(Outline outline) {
            area(getBounds());
            outline.setRoundRect(Math.round(mArea.left), Math.round(mArea.top), Math.round(mArea.right),
                    Math.round(mArea.bottom), mRadius);
            outline.setAlpha(1f);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---------------------------------------------------------------- Android 12+

    /** RenderNode and RenderEffect calls, kept apart so older versions never load them. */
    @RequiresApi(31)
    public static final class Api31 {
        private Api31() {
        }

        public static Object newNode(String name) {
            return new android.graphics.RenderNode(name);
        }

        /** Starts recording into the node; returns the canvas to draw on. */
        public static Canvas begin(Object node, int width, int height) {
            android.graphics.RenderNode n = (android.graphics.RenderNode) node;
            n.setPosition(0, 0, width, height);
            return n.beginRecording(width, height);
        }

        public static void end(Object node) {
            ((android.graphics.RenderNode) node).endRecording();
        }

        public static void draw(Object node, Canvas canvas) {
            canvas.drawRenderNode((android.graphics.RenderNode) node);
        }

        /** Draws the part of the target that lies behind the panel, blurred. False: nothing drawn. */
        static boolean drawBlurred(Panel p, Canvas canvas) {
            Object recording = p.mTarget.recording();
            if (!(recording instanceof android.graphics.RenderNode)
                    || !((android.graphics.RenderNode) recording).hasDisplayList()) {
                return false;
            }
            android.graphics.RenderNode node = (android.graphics.RenderNode) p.mBlurNode;
            if (node == null) {
                node = new android.graphics.RenderNode("GlassPanel");
                node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        p.mBlur, p.mBlur, Shader.TileMode.CLAMP));
                p.mBlurNode = node;
            }
            int w = Math.round(p.mArea.width());
            int h = Math.round(p.mArea.height());
            int left = Math.round(p.mArea.left);
            int top = Math.round(p.mArea.top);
            node.setPosition(0, 0, w, h);
            p.mClip.setRoundRect(0, 0, w, h, p.mRadius);
            node.setOutline(p.mClip);
            node.setClipToOutline(true);
            p.mHost.getLocationInWindow(p.mHostAt);
            p.mTarget.getLocationInWindow(p.mTargetAt);
            android.graphics.RecordingCanvas recorder = node.beginRecording(w, h);
            try {
                recorder.drawColor(p.mBackdrop);
                // the window's own background (the coloured backdrop), where it lies behind the panel
                Drawable window = p.mHost.getRootView().getBackground();
                if (window != null) {
                    recorder.save();
                    recorder.translate(-p.mHostAt[0] - left, -p.mHostAt[1] - top);
                    window.draw(recorder);
                    recorder.restore();
                }
                recorder.translate(p.mTargetAt[0] - p.mHostAt[0] - left, p.mTargetAt[1] - p.mHostAt[1] - top);
                recorder.drawRenderNode((android.graphics.RenderNode) recording);
            } finally {
                node.endRecording();
            }
            canvas.save();
            canvas.translate(left, top);
            canvas.drawRenderNode(node);
            canvas.restore();
            return true;
        }
    }
}
