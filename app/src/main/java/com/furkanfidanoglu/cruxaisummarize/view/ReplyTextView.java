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
    private Layout measuredLayout;
    private int widthSpec, heightSpec, fullWidth, fullHeight;

    @Override public void requestLayout() {
        // Any outside change (content, font, padding, configuration) requires a full measure.
        measuredLayout = null;
        super.requestLayout();
    }

    public ReplyTextView(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    public int visibleLength() { return Math.min(end, length()); }

    public void revealTo(int offset) {
        if (offset == end) return;
        Layout layout = getLayout();
        int before = lastLine(layout);
        end = offset;
        // Only the clip grows. The text, its spans and line breaks are unchanged.
        if (layout == null || before != lastLine(layout)) super.requestLayout();
        invalidate();
    }

    private int lastLine(Layout layout) {
        if (layout == null) return -1;
        return end >= length() ? layout.getLineCount() - 1
                : layout.getLineForOffset(Math.max(0, end - 1));
    }

    @Override protected void onMeasure(int width, int height) {
        if (end >= length() || measuredLayout == null || measuredLayout != getLayout()
                || width != widthSpec || height != heightSpec) {
            super.onMeasure(width, height);
            measuredLayout = end < length() ? getLayout() : null;
            if (measuredLayout == null) return;
            widthSpec = width;
            heightSpec = height;
            fullWidth = getMeasuredWidthAndState();
            fullHeight = getMeasuredHeight();
        }
        int rows = measuredLayout.getLineBottom(lastLine(measuredLayout));
        setMeasuredDimension(fullWidth, Math.min(fullHeight,
                rows + getCompoundPaddingTop() + getCompoundPaddingBottom()));
    }

    private static boolean isSimpleLine(Layout layout, int line) {
        for (int i = layout.getLineStart(line); i < layout.getLineEnd(line); i++) {
            if (layout.isRtlCharAt(i)) return false;
        }
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null || end >= length()) {
            super.onDraw(canvas);
            return;
        }
        if (end <= 0) return;
        int line = lastLine(layout);
        int top = getExtendedPaddingTop() + layout.getLineTop(line);
        int save = canvas.save();
        // Rectangular clips avoid a new full-bubble stencil mask at each word.
        // A mixed-direction line can have disjoint visual runs, so keep its exact selection.
        if (end == layout.getLineEnd(line)) {
            super.onDraw(canvas);
        } else if (layout.getParagraphDirection(line) == Layout.DIR_LEFT_TO_RIGHT && !layout.isRtlCharAt(end)
                && isSimpleLine(layout, line)) {
            int edge = getCompoundPaddingLeft() + (int) Math.ceil(layout.getPrimaryHorizontal(end));
            if (top > 0) {
                canvas.clipRect(0, 0, getWidth(), top);
                super.onDraw(canvas);
                canvas.restoreToCount(save);
                save = canvas.save();
            }
            canvas.clipRect(0, top, edge, getHeight());
            super.onDraw(canvas);
        } else {
            visible.reset();
            layout.getSelectionPath(layout.getLineStart(line), end, visible);
            visible.offset(getCompoundPaddingLeft(), getExtendedPaddingTop());
            visible.addRect(0, 0, getWidth(), top, Path.Direction.CW);
            canvas.clipPath(visible);
            super.onDraw(canvas);
        }
        canvas.restoreToCount(save);
    }
}
