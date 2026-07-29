package com.antash.invaders;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Minimal input-blocking layer shown over the game's animated menu background
 * while startup authentication runs.
 */
final class StartupSplashView extends FrameLayout {
    private static final int TEXT = Color.rgb(238, 234, 220);
    private static final int MUTED = Color.rgb(190, 191, 203);
    private static final int ACCENT = Color.rgb(255, 212, 42);
    private static final int SUCCESS = Color.rgb(88, 220, 171);

    private final TextView loadingLabel;
    private final ProgressBar progressBar;
    private final Button retryButton;

    StartupSplashView(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);

        View readabilityWash = new View(context);
        readabilityWash.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.argb(12, 5, 6, 22),
                        Color.argb(22, 5, 6, 22),
                        Color.argb(88, 5, 6, 22)
                }));
        addView(readabilityWash, matchParent());

        LinearLayout footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);

        loadingLabel = new TextView(context);
        loadingLabel.setTextColor(MUTED);
        loadingLabel.setTextSize(10);
        loadingLabel.setLetterSpacing(0.22f);
        loadingLabel.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        footer.addView(loadingLabel, wrapContent());

        progressBar = new ProgressBar(
                context,
                null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        }
        LinearLayout.LayoutParams progressParams =
                new LinearLayout.LayoutParams(dp(150), dp(3));
        progressParams.topMargin = dp(12);
        footer.addView(progressBar, progressParams);

        retryButton = new Button(context);
        retryButton.setText("TRY AGAIN");
        retryButton.setTextColor(TEXT);
        retryButton.setTextSize(11);
        retryButton.setLetterSpacing(0.12f);
        retryButton.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        retryButton.setAllCaps(false);
        retryButton.setGravity(Gravity.CENTER);
        retryButton.setVisibility(GONE);
        retryButton.setPadding(dp(18), 0, dp(18), 0);
        retryButton.setBackground(outlinedButton());
        LinearLayout.LayoutParams retryParams =
                new LinearLayout.LayoutParams(dp(178), dp(44));
        retryParams.topMargin = dp(17);
        footer.addView(retryButton, retryParams);

        LayoutParams footerParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        footerParams.setMargins(dp(24), 0, dp(24), dp(48));
        addView(footer, footerParams);

        reset();
    }

    void reset() {
        loadingLabel.setText("LOADING");
        loadingLabel.setTextColor(MUTED);
        progressBar.setVisibility(VISIBLE);
        retryButton.setVisibility(GONE);
        retryButton.setOnClickListener(null);
    }

    void showFailure(OnClickListener retryListener) {
        loadingLabel.setText("CONNECTION INTERRUPTED");
        loadingLabel.setTextColor(TEXT);
        progressBar.setVisibility(GONE);
        retryButton.setVisibility(VISIBLE);
        retryButton.setOnClickListener(retryListener);
    }

    void showReady() {
        loadingLabel.setText("READY");
        loadingLabel.setTextColor(SUCCESS);
        progressBar.setVisibility(VISIBLE);
        retryButton.setVisibility(GONE);
    }

    private GradientDrawable outlinedButton() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.argb(58, 5, 6, 22));
        drawable.setCornerRadius(dp(4));
        drawable.setStroke(dp(1), Color.argb(220, 255, 212, 42));
        return drawable;
    }

    private LayoutParams matchParent() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrapContent() {
        return new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
