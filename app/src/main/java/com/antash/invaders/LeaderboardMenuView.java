package com.antash.invaders;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * A lightweight leaderboard menu drawn directly over the native Mountain Dusk
 * scene. It deliberately avoids full-screen panels, podium cards, and dashboard
 * chrome so it reads as another screen in the existing game menu.
 */
final class LeaderboardMenuView extends FrameLayout {

    interface Host {
        void onCloseRequested();
    }

    private enum RunSubmissionState {
        PENDING,
        SUBMITTED,
        QUEUED
    }

    private static final int CYAN = Color.rgb(29, 235, 237);
    private static final int WHITE = Color.rgb(239, 242, 255);
    private static final int MUTED = Color.rgb(165, 174, 205);
    private static final int DANGER = Color.rgb(255, 86, 101);

    private final LeaderboardRepository repository;
    private final Host host;
    private final Typeface menuTypeface;
    private final NumberFormat scoreFormat =
            NumberFormat.getIntegerInstance(Locale.US);
    private final float density;
    private final float uiScale;

    private FrameLayout contentFrame;
    private FrameLayout.LayoutParams pageLayoutParams;
    private TextView allTimeTab;
    private TextView weeklyTab;
    private int safeTopInset;
    private int safeBottomInset;
    private ScoreSubmission completedRun;
    private RunSubmissionState runSubmissionState;
    private String submissionError;
    private int loadGeneration;
    private LeaderboardRepository.Period selectedPeriod =
            LeaderboardRepository.Period.ALL_TIME;

    LeaderboardMenuView(
            Context context,
            LeaderboardRepository repository,
            Host host) {
        super(context);
        this.repository = repository;
        this.host = host;
        menuTypeface = loadMenuTypeface(context);

        density = getResources().getDisplayMetrics().density;
        float widthDp = getResources().getDisplayMetrics().widthPixels / density;
        uiScale = Math.max(1f, Math.min(2.6f, widthDp / 420f));

        setVisibility(GONE);
        setClickable(true);
        setFocusable(true);
        setBackground(verticalGradient(
                new int[]{
                        Color.argb(18, 5, 6, 22),
                        Color.argb(42, 5, 6, 22),
                        Color.argb(92, 5, 6, 22)
                }));
        buildScreen();
        setOnApplyWindowInsetsListener((view, insets) -> {
            applySafeArea(insets);
            return insets;
        });
    }

    boolean isLeaderboardVisible() {
        return getVisibility() == VISIBLE;
    }

    void onPlayerIdentityChanged() {
        if (isLeaderboardVisible()) {
            refresh();
        }
    }

    void showLeaderboard() {
        completedRun = null;
        runSubmissionState = null;
        submissionError = null;
        openLeaderboard();
    }

    void showCompletedRun(ScoreSubmission submission) {
        completedRun = submission;
        runSubmissionState = RunSubmissionState.PENDING;
        submissionError = null;
        selectedPeriod = LeaderboardRepository.Period.ALL_TIME;
        updateTabs();
        openLeaderboard();
    }

    void onRunSubmissionComplete(String runId, long bestScore) {
        if (!isCurrentRun(runId)) {
            return;
        }
        runSubmissionState = RunSubmissionState.SUBMITTED;
        submissionError = null;
        if (isLeaderboardVisible()) {
            refresh();
        }
    }

    void onRunSubmissionQueued(String runId, String message) {
        if (!isCurrentRun(runId)) {
            return;
        }
        runSubmissionState = RunSubmissionState.QUEUED;
        submissionError = message;
        if (isLeaderboardVisible()) {
            refresh();
        }
    }

    private boolean isCurrentRun(String runId) {
        return completedRun != null && completedRun.runId.equals(runId);
    }

    private void openLeaderboard() {
        if (isLeaderboardVisible()) {
            refresh();
            return;
        }

        setVisibility(VISIBLE);
        requestApplyInsets();
        bringToFront();
        setAlpha(0f);
        animate()
                .alpha(1f)
                .setDuration(150L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        refresh();
    }

    void hideLeaderboard() {
        animate()
                .alpha(0f)
                .setDuration(100L)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        setVisibility(GONE);
                        setAlpha(1f);
                        animate().setListener(null);
                    }
                })
                .start();
    }

    void refresh() {
        int generation = ++loadGeneration;
        showLoading();
        repository.load(selectedPeriod, new LeaderboardRepository.LoadCallback() {
            @Override
            public void onLoaded(LeaderboardSnapshot snapshot) {
                if (generation == loadGeneration) {
                    renderSnapshot(snapshot);
                }
            }

            @Override
            public void onError(String message) {
                if (generation == loadGeneration) {
                    renderError(message);
                }
            }
        });
    }

    private void buildScreen() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(6), dp(18), dp(10));

        pageLayoutParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        pageLayoutParams.setMargins(dp(8), dp(14), dp(8), dp(14));
        addView(page, pageLayoutParams);

        page.addView(buildTopBar());
        page.addView(buildTabs());

        contentFrame = new FrameLayout(getContext());
        page.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f));
    }

    private void applySafeArea(WindowInsets insets) {
        int currentTopInset = insets.getSystemWindowInsetTop();
        int currentBottomInset = Math.max(
                insets.getSystemWindowInsetBottom(),
                insets.getStableInsetBottom());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && insets.getDisplayCutout() != null) {
            currentTopInset = Math.max(
                    currentTopInset,
                    insets.getDisplayCutout().getSafeInsetTop());
        }

        safeTopInset = Math.max(safeTopInset, currentTopInset);
        safeBottomInset = Math.max(safeBottomInset, currentBottomInset);

        int topMargin = Math.max(dp(14), safeTopInset + dp(3));
        int bottomMargin = Math.max(dp(14), safeBottomInset + dp(3));
        if (pageLayoutParams.topMargin != topMargin
                || pageLayoutParams.bottomMargin != bottomMargin) {
            pageLayoutParams.topMargin = topMargin;
            pageLayoutParams.bottomMargin = bottomMargin;
            requestLayout();
        }
    }

    private View buildTopBar() {
        FrameLayout bar = new FrameLayout(getContext());

        LinearLayout title = new LinearLayout(getContext());
        title.setOrientation(LinearLayout.VERTICAL);
        title.setGravity(Gravity.CENTER);

        TextView game = text("STARSHIP 1999", 9, WHITE);
        game.setGravity(Gravity.CENTER);
        game.setLetterSpacing(0.08f);
        title.addView(game);

        TextView heading = text("LEADERBOARD", 23, CYAN);
        heading.setGravity(Gravity.CENTER);
        heading.setLetterSpacing(0.07f);
        title.addView(heading);

        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        bar.addView(title, titleParams);

        TextView back = text("BACK", 11, WHITE);
        back.setGravity(Gravity.CENTER);
        back.setLetterSpacing(0.08f);
        back.setPadding(dp(8), 0, dp(2), 0);
        back.setContentDescription("Back to game menu");
        back.setOnClickListener(view -> host.onCloseRequested());
        FrameLayout.LayoutParams backParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END);
        bar.addView(back, backParams);

        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(78)));
        return bar;
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(getContext());
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(dp(54), 0, dp(54), dp(7));

        allTimeTab = tab("ALL TIME", LeaderboardRepository.Period.ALL_TIME);
        weeklyTab = tab("THIS WEEK", LeaderboardRepository.Period.THIS_WEEK);

        tabs.addView(allTimeTab, new LinearLayout.LayoutParams(0, dp(38), 1f));
        tabs.addView(weeklyTab, new LinearLayout.LayoutParams(0, dp(38), 1f));
        updateTabs();
        return tabs;
    }

    private TextView tab(String label, LeaderboardRepository.Period period) {
        TextView tab = text(label, 11, MUTED);
        tab.setGravity(Gravity.CENTER);
        tab.setLetterSpacing(0.1f);
        tab.setOnClickListener(view -> {
            if (selectedPeriod != period) {
                selectedPeriod = period;
                updateTabs();
                refresh();
            }
        });
        return tab;
    }

    private void updateTabs() {
        styleTab(allTimeTab, selectedPeriod == LeaderboardRepository.Period.ALL_TIME);
        styleTab(weeklyTab, selectedPeriod == LeaderboardRepository.Period.THIS_WEEK);
    }

    private void styleTab(TextView tab, boolean active) {
        tab.setTextColor(active ? CYAN : MUTED);
        tab.setText(active ? "> " + stripTabMarkers(tab.getText().toString()) + " <"
                : stripTabMarkers(tab.getText().toString()));
        tab.setBackgroundColor(Color.TRANSPARENT);
    }

    private static String stripTabMarkers(String value) {
        return value.replace("> ", "").replace(" <", "");
    }

    private void showLoading() {
        LinearLayout content = beginContent();
        TextView loading = text(
                completedRun == null
                        ? "LOADING RANKINGS..."
                        : "RANKING YOUR RUN...",
                14,
                CYAN);
        loading.setGravity(Gravity.CENTER);
        loading.setLetterSpacing(0.08f);
        content.addView(loading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f));
    }

    private void renderError(String message) {
        LinearLayout content = beginContent();

        TextView error = text(
                completedRun == null
                        ? "CONNECTION LOST\n\n" + message + "\n\nTAP TO RETRY"
                        : completedRunError(message),
                14,
                DANGER);
        error.setGravity(Gravity.CENTER);
        error.setLetterSpacing(0.05f);
        error.setOnClickListener(view -> refresh());
        content.addView(error, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f));
    }

    private void renderSnapshot(LeaderboardSnapshot snapshot) {
        LinearLayout content = beginContent();

        if (snapshot.leaders.isEmpty()) {
            content.addView(buildEmptyState(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        } else {
            LinearLayout rows = new LinearLayout(getContext());
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setGravity(Gravity.CENTER_VERTICAL);
            rows.setBackground(focusGlow());
            int visibleCount = Math.min(5, snapshot.leaders.size());
            for (int index = 0; index < visibleCount; index++) {
                View row = buildRow(snapshot.leaders.get(index), false);
                prepareRowEntrance(row, index);
                rows.addView(row);
            }
            content.addView(rows, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        }

        TextView footer = text("TAP BACK TO RETURN", 8, Color.argb(180, 239, 242, 255));
        footer.setGravity(Gravity.CENTER);
        footer.setLetterSpacing(0.12f);
        footer.setPadding(0, dp(6), 0, 0);
        content.addView(footer);
    }

    private LinearLayout beginContent() {
        contentFrame.removeAllViews();

        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(5), 0, 0);
        contentFrame.addView(content, fill());
        if (completedRun != null) {
            content.addView(buildCompletedRunScore());
        }
        return content;
    }

    private View buildCompletedRunScore() {
        LinearLayout scoreStrip = new LinearLayout(getContext());
        scoreStrip.setOrientation(LinearLayout.HORIZONTAL);
        scoreStrip.setGravity(Gravity.CENTER_VERTICAL);
        scoreStrip.setPadding(dp(16), 0, dp(16), 0);
        scoreStrip.setBackground(completedRunGlow());

        TextView label = text("THIS RUN", 11, MUTED);
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setLetterSpacing(0.1f);
        scoreStrip.addView(label, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f));

        TextView score = text(scoreFormat.format(completedRun.score), 19, WHITE);
        score.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        score.setLetterSpacing(-0.02f);
        score.setShadowLayer(dp(2), 0f, 0f, Color.argb(145, 239, 242, 255));
        scoreStrip.addView(score, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(56));
        params.setMargins(dp(62), dp(1), dp(62), dp(7));
        scoreStrip.setLayoutParams(params);
        scoreStrip.setContentDescription("Current run score " + completedRun.score);
        return scoreStrip;
    }

    private String completedRunError(String message) {
        if (runSubmissionState == RunSubmissionState.QUEUED) {
            return "RANKINGS UNAVAILABLE\n\n"
                    + "SCORE SAVED ON DEVICE\n\n"
                    + message
                    + "\n\nTAP TO RETRY";
        }
        return "RANKINGS UNAVAILABLE\n\n"
                + "SUBMISSION STILL IN PROGRESS\n\n"
                + message
                + "\n\nTAP TO RETRY";
    }

    private View buildEmptyState() {
        TextView empty = text(
                "NO SCORES YET\n\nFINISH A RUN TO TAKE FIRST PLACE",
                14,
                WHITE);
        empty.setGravity(Gravity.CENTER);
        empty.setLetterSpacing(0.05f);
        return empty;
    }

    private View buildRow(LeaderboardEntry entry, boolean pinned) {
        boolean highlighted = pinned || entry.currentPlayer;

        LinearLayout row = rowContainer();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(52), dp(6), dp(52), dp(6));

        addPlayerCell(row, entry, 2.1f);
        addScoreCell(row, entry, scoreFormat.format(entry.score), 1f);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                entry.rank <= 3 || highlighted ? dp(60) : dp(54));
        params.setMargins(0, dp(2), 0, dp(2));
        row.setLayoutParams(params);
        row.setContentDescription(
                (highlighted ? "Your position. " : "")
                        + entry.playerName
                        + ", score "
                        + entry.score);
        return row;
    }

    private void prepareRowEntrance(View row, int index) {
        row.setAlpha(0f);
        row.setTranslationY(dp(6));
        row.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(Math.min(index, 10) * 28L)
                .setDuration(190L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void addPlayerCell(
            LinearLayout row,
            LeaderboardEntry entry,
            float weight) {
        LinearLayout identity = new LinearLayout(getContext());
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);

        TextView playerName = text(
                entry.playerName,
                playerTextSize(entry.rank),
                WHITE);
        playerName.setGravity(Gravity.CENTER_VERTICAL);
        playerName.setSingleLine(true);
        playerName.setEllipsize(TextUtils.TruncateAt.END);
        if (entry.currentPlayer) {
            applyCurrentPlayerGlow(playerName);
        }
        identity.addView(playerName, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f));

        if (entry.currentPlayer) {
            TextView you = text("YOU", 8, CYAN);
            you.setGravity(Gravity.CENTER);
            you.setPadding(dp(4), 0, 0, 0);
            identity.addView(you);
        }

        row.addView(identity, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                weight));
    }

    private int playerTextSize(int rank) {
        if (rank == 1) {
            return 17;
        }
        if (rank <= 3) {
            return 16;
        }
        return 15;
    }

    private int scoreTextSize(int rank) {
        if (rank == 1) {
            return 18;
        }
        if (rank == 2) {
            return 17;
        }
        if (rank == 3) {
            return 16;
        }
        return 15;
    }

    private void addScoreCell(
            LinearLayout row,
            LeaderboardEntry entry,
            String value,
            float weight) {
        TextView score = text(value, scoreTextSize(entry.rank), WHITE);
        score.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        score.setSingleLine(true);
        score.setLetterSpacing(-0.02f);
        if (entry.currentPlayer) {
            applyCurrentPlayerGlow(score);
        }
        row.addView(score, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                weight));
    }

    private void applyCurrentPlayerGlow(TextView text) {
        text.setShadowLayer(
                dp(2),
                0f,
                0f,
                Color.argb(150, 29, 235, 237));
    }

    private LinearLayout rowContainer() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private TextView text(String value, int sizeSp, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextColor(color);
        text.setTypeface(menuTypeface);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * uiScale);
        text.setIncludeFontPadding(false);
        text.getPaint().setAntiAlias(false);
        text.getPaint().setSubpixelText(false);
        text.setShadowLayer(dp(1), 0f, dp(1), Color.argb(220, 5, 6, 22));
        return text;
    }

    private static Typeface loadMenuTypeface(Context context) {
        try {
            return Typeface.createFromAsset(
                    context.getAssets(),
                    "fonts/Tiny5-Regular.ttf");
        } catch (RuntimeException ignored) {
            return Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL);
        }
    }

    private GradientDrawable verticalGradient(int[] colors) {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                colors);
    }

    private GradientDrawable focusGlow() {
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.5f, 0.32f);
        glow.setGradientRadius(dp(250));
        glow.setColors(new int[]{
                Color.argb(58, 5, 6, 22),
                Color.argb(30, 5, 6, 22),
                Color.TRANSPARENT
        });
        return glow;
    }

    private GradientDrawable completedRunGlow() {
        GradientDrawable glow = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        Color.argb(22, 29, 235, 237),
                        Color.argb(62, 5, 6, 22),
                        Color.argb(22, 29, 235, 237)
                });
        glow.setCornerRadius(dp(12));
        return glow;
    }

    private FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(int value) {
        return Math.round(value * density * uiScale);
    }
}
