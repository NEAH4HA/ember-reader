package io.github.neah4ha.ember;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Bottom sheet that wraps its content but never grows past a fraction (default 75%) of the screen; the rest scrolls. */
public class SheetView extends ScrollView {
    private float maxFraction = 0.75f;

    public void setMaxFraction(float f) {
        maxFraction = f;
        requestLayout();
    }

    public SheetView(Context c, AttributeSet a) {
        super(c, a);
        setFillViewport(false);
        setVerticalScrollBarEnabled(true);
        setScrollbarFadingEnabled(false);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int avail = MeasureSpec.getSize(heightSpec);
        if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED || avail == 0) {
            avail = getResources().getDisplayMetrics().heightPixels;
        }
        int max = Math.round(avail * maxFraction);
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
    }
}
