/*
 * ServeStream: A HTTP stream browser/player for Android
 * Copyright 2014 William Seemann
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

package net.sourceforge.servestream.utils;

import net.sourceforge.servestream.bitmap.RecyclingImageView;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import androidx.fragment.app.Fragment;
import android.util.AttributeSet;
import android.view.View;

public final class CoverView extends RecyclingImageView {
	
	private CoverViewListener mListener;
	private Drawable mSign;
	
	public CoverView(Context context, AttributeSet attributes) {
		super(context, attributes);
	}

	public void setup(Fragment fragment) {
		// Verify that the host activity implements the callback interface
	    try {
	    	// Instantiate the CoverViewListener so we can send events to the host
	        mListener = (CoverViewListener) fragment;
	    } catch (ClassCastException e) {
	        // The activity doesn't implement the interface, throw exception
	        throw new ClassCastException(fragment.toString()
	        	+ " must implement CoverViewListener");
	    }
	}

	/** What is drawn in the middle, half as wide as the view, for as long as there is no picture. */
	public void setSign(Drawable sign) {
		mSign = sign;
		invalidate();
	}

	@Override
	protected void onDraw(Canvas canvas) {
		super.onDraw(canvas);
		if (mSign == null) {
			return;
		}
		Drawable picture = getDrawable();
		// (while a picture is looked for, there is one without anything in it)
		if (picture == null || picture instanceof BitmapDrawable && ((BitmapDrawable) picture).getBitmap() == null) {
			int width = getWidth(), height = getHeight();
			mSign.setBounds(width / 4, height / 4, width - width / 4, height - height / 4);
			mSign.draw(canvas);
		}
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldw, int oldh) {
		if (w != 0 && h != 0) {
			if (mListener != null) {
				mListener.onCoverViewInitialized(w, h);
			}
		}
	}
	
	@Override
	protected void onMeasure(int widthSpec, int heightSpec) {
		int width = View.MeasureSpec.getSize(widthSpec);
		int height = View.MeasureSpec.getSize(heightSpec);

		if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.EXACTLY
			&& View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.EXACTLY) {
			setMeasuredDimension(width, height);
		} else {
			int size = Math.min(width, height);
			setMeasuredDimension(size, size);
		}
	}
	
    /* The activity that creates an instance of this class must
     * implement this interface in order to receive event callbacks. */
    public interface CoverViewListener {
        public void onCoverViewInitialized(int width, int height);
    }
}
