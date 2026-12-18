package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import com.furkanfidanoglu.cruxaisummarize.R;

public final class TypingDots extends View {
    private final android.graphics.drawable.Drawable bubble;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TypingDots(Context context, AttributeSet attrs) {
        super(context, attrs);
        bubble = context.getDrawable(R.drawable.crux_answer).mutate();
    }

    private final android.view.ViewTreeObserver.OnPreDrawListener followMessage = () -> {
        if (isShown()) {
            androidx.recyclerview.widget.RecyclerView list = ((View) getParent()).findViewById(R.id.chatRecyclerView);
            var adapter = list.getAdapter();
            var last = adapter == null ? null : list.findViewHolderForAdapterPosition(adapter.getItemCount() - 1);
            float y = last == null ? getTop() : list.getTop() + last.itemView.getBottom();
            setTranslationY(Math.min(0, y - getTop()));
        }
        return true;
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(followMessage);
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(followMessage);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        float dp = getResources().getDisplayMetrics().density;
        boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled();
        bubble.setBounds(0, Math.round(6*dp), getWidth()-Math.round(8*dp), getHeight()-Math.round(6*dp));
        bubble.draw(canvas);
        ink.setColor(getContext().getColor(R.color.crux_accent));
        long time = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < 3; i++) {
            float phase = ((time + 960 - i * 120) % 960) / 960f;
            float lift = animate && phase < .42f ? (float) Math.sin(Math.PI * phase / .42) : 0;
            ink.setAlpha(160 + Math.round(95 * lift));
            canvas.drawCircle((22+i*10)*dp, (24-lift*4)*dp, 2.8f*dp, ink);
        }
        if (animate) postInvalidateOnAnimation();
    }
}
