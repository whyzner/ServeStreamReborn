package net.sourceforge.servestream.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import net.sourceforge.servestream.utils.Glass;

/**
 * Content that the glass panels of the Liquid themes blur (Android 12 and newer). It records
 * its children once and lets {@link Glass} draw that recording a second time, blurred, behind
 * a panel that lies over it. A panel must not be inside the content it blurs.
 * On older versions, and when drawn into a bitmap, it is an ordinary FrameLayout.
 */
public class GlassTarget extends FrameLayout {
    /** android.graphics.RenderNode, kept as Object: that class does not exist before Android 10. */
    private Object mNode;

    public GlassTarget(Context context) {
        super(context);
    }

    public GlassTarget(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /** The recording of the children (a RenderNode), or null when there is none. */
    public Object recording() {
        return mNode;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (Build.VERSION.SDK_INT >= 31 && Glass.blurOn() && canvas.isHardwareAccelerated()
                && getWidth() > 0 && getHeight() > 0) {
            if (mNode == null) {
                mNode = Glass.Api31.newNode("GlassTarget");
            }
            Canvas recorder = Glass.Api31.begin(mNode, getWidth(), getHeight());
            try {
                super.dispatchDraw(recorder);
            } finally {
                Glass.Api31.end(mNode);
            }
            Glass.Api31.draw(mNode, canvas);
        } else {
            super.dispatchDraw(canvas);
        }
    }
}
