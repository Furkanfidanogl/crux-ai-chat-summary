package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import com.furkanfidanoglu.cruxaisummarize.R;

/** Displays recent volume samples only. No microphone access or recorded audio. */
public final class VoiceWave extends View {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] levels = new float[128];
    private int cursor;
    private final float density = getResources().getDisplayMetrics().density;

    public VoiceWave(Context context, AttributeSet attrs) {
        super(context, attrs);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeWidth(1.6f * density);
        pen.setColor(context.getColor(R.color.crux_accent));
    }

    public void sample(float db) {
        levels[cursor++ % levels.length] = Math.max(0f, Math.min(1f, (db + 2f) / 14f));
        postInvalidateOnAnimation();
    }

    void clear() {
        cursor = 0;
        java.util.Arrays.fill(levels, 0f);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float center = getHeight() / 2f;
        int count = Math.min(levels.length, (int) (getWidth() / (4f * density)));
        for (int i = 0; i < count; i++) {
            float level = levels[(cursor + levels.length - count + i) % levels.length];
            float x = (i + 0.5f) * getWidth() / count;
            float h = density * 0.3f + level * center * 0.75f;
            pen.setAlpha(65 + (int) (190 * level));
            canvas.drawLine(x, center - h, x, center + h, pen);
        }
    }
}
