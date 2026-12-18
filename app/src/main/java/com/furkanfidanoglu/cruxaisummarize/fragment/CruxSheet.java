package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.core.view.ViewCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.furkanfidanoglu.cruxaisummarize.R;

/** Shared, scrollable editor with one primary action and a dedicated dismiss control. */
final class CruxSheet extends BottomSheetDialog {
    private final LinearLayout body;
    final Button action;
    final ImageButton close;
    private final Context ui;
    private View first;

    CruxSheet(Context context, int title, int actionText) {
        super(context);
        ui = getContext();
        var scroll = new androidx.core.widget.NestedScrollView(ui);
        body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(12), dp(22), dp(24));
        scroll.addView(body);
        var back = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                ui.getColor(R.color.crux_card_lilac), ui.getColor(R.color.crux_surface),
                ui.getColor(R.color.crux_card_mint)});
        float radius = dp(32);
        back.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0});
        scroll.setBackground(back);
        var grip = new View(ui);
        grip.setBackground(round(ui.getColor(R.color.crux_outline), 2));
        var gripParams = new LinearLayout.LayoutParams(dp(38), dp(4));
        gripParams.gravity = Gravity.CENTER;
        body.addView(grip, gripParams);
        var top = new LinearLayout(ui);
        top.setGravity(Gravity.CENTER_VERTICAL);
        var heading = text(title, 23, true);
        ViewCompat.setAccessibilityHeading(heading, true);
        top.addView(heading, new LinearLayout.LayoutParams(0,-2,1));
        close = new ImageButton(ui);
        close.setId(android.R.id.button2);
        close.setContentDescription(ui.getString(R.string.crux_close));
        close.setImageResource(R.drawable.crux_cross);
        close.setBackgroundResource(R.drawable.crux_voice_key);
        close.setScaleType(ImageView.ScaleType.FIT_CENTER);
        close.setPadding(dp(14),dp(14),dp(14),dp(14));
        close.setOnClickListener(v -> dismiss());
        top.addView(close,dp(48),dp(48));
        add(top,14);
        first = close;
        action = new androidx.appcompat.widget.AppCompatButton(ui);
        action.setId(android.R.id.button1);
        action.setText(actionText);
        action.setAllCaps(false);
        action.setTextSize(16);
        action.setTextColor(Color.WHITE);
        action.setBackgroundResource(R.drawable.crux_ink);
        action.setMinHeight(dp(54));
        action.setPadding(dp(12),dp(12),dp(12),dp(12));
        setContentView(scroll);
        getBehavior().setMaxWidth(dp(560));
        getBehavior().setSkipCollapsed(true);
        // The default window slide transforms touch coordinates even after STATE_EXPANDED.
        if (getWindow() != null) getWindow().setWindowAnimations(0);
        scroll.setAlpha(0f);
        getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        setOnShowListener(d -> {
            scroll.animate().alpha(1f).setDuration(160).start();
            View sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) sheet.setBackgroundColor(Color.TRANSPARENT);
            first.setFocusableInTouchMode(true);
            first.requestFocus();
            // A touch-focusable button consumes the first tap when the editor owns focus.
            first.setOnFocusChangeListener((v, focused) -> {
                if (!focused) v.setFocusableInTouchMode(false);
            });
        });
    }

    private int dp(int v) { return Math.round(v * ui.getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    TextView text(int res, int size, boolean strong) {
        TextView t = new TextView(ui);
        t.setText(res);
        t.setTextSize(size);
        t.setTextColor(ui.getColor(strong ? R.color.crux_text : R.color.crux_text_muted));
        if (strong) t.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(ui,R.font.crux_display),android.graphics.Typeface.BOLD);
        t.setLineSpacing(dp(2),1);
        return t;
    }

    void add(View child,int gap) {
        var params = new LinearLayout.LayoutParams(-1,-2);
        params.topMargin = dp(gap);
        body.addView(child,params);
    }

    void choices(int[] labels, int[] state, int slot, boolean themes) {
        LinearLayout row = new LinearLayout(ui);
        boolean stacked = ui.getResources().getConfiguration().fontScale >= 1.4f
                || ui.getResources().getConfiguration().screenWidthDp < 340;
        row.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        CheckedTextView[] options = new CheckedTextView[labels.length];
        Runnable render = () -> {
            for (int i=0;i<options.length;i++) {
                var option = options[i];
                boolean checked = i == state[slot];
                option.setChecked(checked);
                var tile = round(ui.getColor(checked ? R.color.crux_accent_soft : R.color.crux_surface),18);
                tile.setStroke(dp(checked ? 2 : 1),ui.getColor(checked ? R.color.crux_accent : R.color.crux_outline));
                option.setBackground(tile);
                option.setTextColor(ui.getColor(checked ? R.color.crux_accent : R.color.crux_text));
                option.setTypeface(null,checked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }
        };
        for (int i=0;i<labels.length;i++) {
            int index=i;
            var option = new CheckedTextView(ui);
            options[i] = option;
            option.setId(View.generateViewId());
            option.setText(labels[i]);
            option.setGravity(Gravity.CENTER);
            option.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            option.setTextSize(15);
            option.setMinHeight(dp(54));
            option.setFocusable(true);
            option.setPadding(dp(6),dp(14),dp(6),dp(14));
            if (!themes && !stacked) {
                int[] icons = slot == 0 ? new int[]{R.drawable.crux_lines_2,R.drawable.crux_lines_3,R.drawable.crux_lines_4}
                        : new int[]{R.drawable.crux_lines_4,R.drawable.crux_lines_list};
                option.setCompoundDrawablesWithIntrinsicBounds(0, icons[i], 0, 0);
                option.setCompoundDrawablePadding(dp(10));
            }
            if (themes && !stacked) {
                int icon = new int[]{R.drawable.crux_system_preview,R.drawable.crux_day_preview,R.drawable.crux_night_preview}[i];
                option.setCompoundDrawablesWithIntrinsicBounds(0,icon,0,0);
                option.setCompoundDrawablePadding(dp(12));
            }
            option.setOnClickListener(v -> {
                state[slot] = index;
                render.run();
            });
            if (slot==0 && state[slot]==i) first=option;
            var params = stacked ? new LinearLayout.LayoutParams(-1,-2) : new LinearLayout.LayoutParams(0,-1,1);
            if (i>0) {
                if (stacked) params.topMargin=dp(8);
                else params.setMarginStart(dp(8));
            }
            row.addView(option,params);
        }
        render.run();
        add(row,12);
    }

    void present(Runnable apply) {
        add(action,24);
        action.setOnClickListener(v -> { dismiss(); apply.run(); });
        show();
    }
}
