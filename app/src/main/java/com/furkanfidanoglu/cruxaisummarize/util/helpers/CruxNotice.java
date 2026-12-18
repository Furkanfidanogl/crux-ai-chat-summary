package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.furkanfidanoglu.cruxaisummarize.R;

/** One transient notice per foreground window, above its keyboard and navigation bar. */
public final class CruxNotice {
    private final Context context;
    private final CharSequence message;
    private final int duration;
    private View banner;
    private final Runnable dismiss = this::cancel;

    private CruxNotice(Context context, CharSequence message, int duration) {
        this.context = context;
        this.message = message;
        this.duration = duration;
    }

    public static CruxNotice makeText(Context context, int message, int duration) {
        return makeText(context, context.getText(message), duration);
    }

    public static CruxNotice makeText(Context context, CharSequence message, int duration) {
        return new CruxNotice(context, message, duration);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public void cancel() {
        if (banner == null) return;
        banner.removeCallbacks(dismiss);
        if (banner.getParent() instanceof ViewGroup) ((ViewGroup) banner.getParent()).removeView(banner);
        banner = null;
    }

    public void show() {
        Context owner = context;
        while (owner instanceof ContextWrapper && !(owner instanceof Activity))
            owner = ((ContextWrapper) owner).getBaseContext();
        if (!(owner instanceof Activity)) {
            Toast.makeText(context, message, duration).show();
            return;
        }
        Activity activity = (Activity) owner;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        FrameLayout root = activity.findViewById(android.R.id.content);
        View previous = root.findViewWithTag(CruxNotice.class);
        if (previous != null) root.removeView(previous);
        LinearLayout row = new LinearLayout(context);
        row.setTag(CruxNotice.class);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.crux_auth_action);
        row.setElevation(dp(6));
        row.setPadding(dp(12), dp(10), dp(18), dp(10));
        ImageView mark = new ImageView(context);
        mark.setImageResource(R.drawable.logo);
        mark.setScaleX(2f);
        mark.setScaleY(2f);
        row.addView(mark, dp(30), dp(30));
        TextView label = new TextView(context);
        label.setMaxWidth(dp(380));
        label.setPaddingRelative(dp(10), 0, 0, 0);
        label.setTextColor(android.graphics.Color.WHITE);
        label.setTextSize(14);
        row.addView(label, -2, -2);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        var insets = androidx.core.view.ViewCompat.getRootWindowInsets(root);
        int bottom = insets == null ? 0 : insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()
                | androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
        params.setMargins(dp(16), dp(16), dp(16), bottom + dp(24));
        root.addView(row, params);
        banner = row;
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        label.setText(message);
        int delay = duration == Toast.LENGTH_LONG ? 3800 : 2200;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            delay = context.getSystemService(AccessibilityManager.class)
                    .getRecommendedTimeoutMillis(delay, AccessibilityManager.FLAG_CONTENT_TEXT);
        }
        row.postDelayed(dismiss, delay);
    }
}
