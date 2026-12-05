package io.github.neah4ha.ember;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Bottom sheet that wraps its content but never grows past 75% of the screen; the rest scrolls. */
public class SheetView extends ScrollView {
    private static final float MAX_FRACTION = 0.75f;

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
        int max = Math.round(avail * MAX_FRACTION);
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
    }
}
