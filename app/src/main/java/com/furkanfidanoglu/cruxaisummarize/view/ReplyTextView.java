package com.furkanfidanoglu.cruxaisummarize.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.text.Layout;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatTextView;

/** Keep one shaped text layout. Only a new line changes the row height. */
public final class ReplyTextView extends AppCompatTextView {
    private final Path visible = new Path();
    private int end = Integer.MAX_VALUE;

    public ReplyTextView(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    public int visibleLength() { return Math.min(end, length()); }

    public void revealTo(int offset) {
        if (offset == end) return;
        Layout layout = getLayout();
        int before = lastLine(layout);
        end = offset;
        if (layout == null || before != lastLine(layout)) requestLayout();
        invalidate();
    }

    private int lastLine(Layout layout) {
        if (layout == null) return -1;
        return end >= length() ? layout.getLineCount() - 1
                : layout.getLineForOffset(Math.max(0, end - 1));
    }

    @Override protected void onMeasure(int width, int height) {
        super.onMeasure(width, height);
        Layout layout = getLayout();
        if (layout == null || end >= length()) return;
        int rows = layout.getLineBottom(lastLine(layout));
        setMeasuredDimension(getMeasuredWidth(), Math.min(getMeasuredHeight(),
                rows + getCompoundPaddingTop() + getCompoundPaddingBottom()));
    }

    @Override protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null || end >= length()) {
            super.onDraw(canvas);
            return;
        }
        if (end <= 0) return;
        int line = lastLine(layout);
        visible.reset();
        layout.getSelectionPath(layout.getLineStart(line), end, visible);
        visible.offset(getCompoundPaddingLeft(), getExtendedPaddingTop());
        visible.addRect(0, 0, getWidth(), getExtendedPaddingTop() + layout.getLineTop(line), Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(visible);
        super.onDraw(canvas);
        canvas.restoreToCount(save);
    }
}
