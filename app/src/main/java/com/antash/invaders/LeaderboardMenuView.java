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
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.List;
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

    private static final int INK = Color.rgb(5, 6, 22);
    private static final int CYAN = Color.rgb(29, 235, 237);
    private static final int ORANGE = Color.rgb(255, 116, 45);
    private static final int YELLOW = Color.rgb(255, 236, 45);
    private static final int MAGENTA = Color.rgb(222, 65, 154);
    private static final int WHITE = Color.rgb(239, 242, 255);
    private static final int MUTED = Color.rgb(165, 174, 205);
    private static final int SILVER = Color.rgb(194, 204, 226);
    private static final int DANGER = Color.rgb(255, 86, 101);

    private final LeaderboardRepository repository;
    private final Host host;
    private final Typeface menuTypeface =
            Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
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
    private long acceptedBestScore;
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
        acceptedBestScore = submission.score;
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
        acceptedBestScore = bestScore;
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

        TextView game = text("STARSHIP 1999", 7, WHITE);
        game.setGravity(Gravity.CENTER);
        game.setLetterSpacing(0.08f);
        title.addView(game);

        TextView heading = text("LEADERBOARD", 20, CYAN);
        heading.setGravity(Gravity.CENTER);
        heading.setLetterSpacing(0.07f);
        title.addView(heading);

        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        bar.addView(title, titleParams);

        TextView back = text("BACK", 9, YELLOW);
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
                dp(70)));
        return bar;
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(getContext());
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(dp(54), 0, dp(54), dp(5));

        allTimeTab = tab("ALL TIME", LeaderboardRepository.Period.ALL_TIME);
        weeklyTab = tab("THIS WEEK", LeaderboardRepository.Period.THIS_WEEK);

        tabs.addView(allTimeTab, new LinearLayout.LayoutParams(0, dp(31), 1f));
        tabs.addView(weeklyTab, new LinearLayout.LayoutParams(0, dp(31), 1f));
        updateTabs();
        return tabs;
    }

    private TextView tab(String label, LeaderboardRepository.Period period) {
        TextView tab = text(label, 9, MUTED);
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
        tab.setTextColor(active ? YELLOW : MUTED);
        tab.setText(active ? "> " + stripTabMarkers(tab.getText().toString()) + " <"
                : stripTabMarkers(tab.getText().toString()));
        tab.setBackgroundColor(active
                ? Color.argb(26, 5, 6, 22)
                : Color.TRANSPARENT);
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
                11,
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
                11,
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
        LinearLayout content = beginContent(snapshot);

        content.addView(buildStatusLine(snapshot));

        if (snapshot.leaders.isEmpty()) {
            content.addView(buildEmptyState(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        } else {
            content.addView(buildTableHeader());

            ScrollView scroll = new ScrollView(getContext());
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);

            LinearLayout rows = new LinearLayout(getContext());
            rows.setOrientation(LinearLayout.VERTICAL);
            for (LeaderboardEntry entry : snapshot.leaders) {
                rows.addView(buildRow(entry, false));
            }
            scroll.addView(rows);
            content.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        }

        if (snapshot.currentPlayer != null
                && !containsCurrentPlayer(snapshot.leaders)) {
            content.addView(buildPinnedPlayer(snapshot.currentPlayer));
        }

        TextView footer = text("TAP BACK TO RETURN", 6, Color.argb(180, 239, 242, 255));
        footer.setGravity(Gravity.CENTER);
        footer.setLetterSpacing(0.12f);
        footer.setPadding(0, dp(6), 0, 0);
        content.addView(footer);
    }

    private LinearLayout beginContent() {
        return beginContent(null);
    }

    private LinearLayout beginContent(LeaderboardSnapshot snapshot) {
        contentFrame.removeAllViews();

        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(5), 0, 0);
        contentFrame.addView(content, fill());
        if (completedRun != null) {
            content.addView(buildCompletedRunSummary(snapshot));
        }
        return content;
    }

    private View buildCompletedRunSummary(LeaderboardSnapshot snapshot) {
        LinearLayout summary = new LinearLayout(getContext());
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setPadding(dp(10), dp(7), dp(10), dp(8));
        summary.setBackground(box(
                Color.argb(116, 5, 6, 22),
                runSubmissionState == RunSubmissionState.QUEUED ? ORANGE : CYAN,
                dp(1),
                dp(3)));

        LinearLayout heading = new LinearLayout(getContext());
        heading.setOrientation(LinearLayout.HORIZONTAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = text("RUN COMPLETE", 8, WHITE);
        title.setLetterSpacing(0.1f);
        heading.addView(title, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        TextView ranking = text(completedRunStatus(snapshot), 7, runStatusColor());
        ranking.setGravity(Gravity.END);
        ranking.setLetterSpacing(0.06f);
        heading.addView(ranking);
        summary.addView(heading);

        LinearLayout metrics = new LinearLayout(getContext());
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setGravity(Gravity.CENTER_VERTICAL);
        metrics.setPadding(0, dp(6), 0, 0);
        metrics.addView(
                buildRunMetric("SCORE", scoreFormat.format(completedRun.score), YELLOW),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f));
        metrics.addView(
                buildRunMetric("LEVEL", String.valueOf(completedRun.level), CYAN),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
        metrics.addView(
                buildRunMetric("TIME", formatDuration(completedRun.durationMs), WHITE),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        summary.addView(metrics);

        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.setMargins(0, 0, 0, dp(4));
        summary.setLayoutParams(summaryParams);
        if (submissionError != null) {
            summary.setContentDescription(
                    "Completed run score "
                            + completedRun.score
                            + ". Score queued. "
                            + submissionError);
        }
        return summary;
    }

    private View buildRunMetric(String label, String value, int valueColor) {
        LinearLayout metric = new LinearLayout(getContext());
        metric.setOrientation(LinearLayout.VERTICAL);

        TextView metricLabel = text(label, 6, MUTED);
        metricLabel.setLetterSpacing(0.08f);
        metric.addView(metricLabel);

        TextView metricValue = text(value, 13, valueColor);
        metricValue.setSingleLine(true);
        metric.addView(metricValue);
        return metric;
    }

    private String completedRunStatus(LeaderboardSnapshot snapshot) {
        if (runSubmissionState == RunSubmissionState.QUEUED) {
            return snapshot != null && snapshot.cached
                    ? "QUEUED // OFFLINE"
                    : "SCORE QUEUED";
        }
        if (runSubmissionState == RunSubmissionState.SUBMITTED) {
            if (snapshot != null
                    && snapshot.currentPlayer != null
                    && snapshot.currentPlayer.rank > 0) {
                return "RANK #"
                        + snapshot.currentPlayer.rank
                        + " // VERIFIED";
            }
            if (acceptedBestScore > completedRun.score) {
                return "BEST "
                        + scoreFormat.format(acceptedBestScore)
                        + " // VERIFIED";
            }
            return "RANKING UPDATED";
        }
        return "SUBMISSION PENDING";
    }

    private int runStatusColor() {
        if (runSubmissionState == RunSubmissionState.QUEUED) {
            return ORANGE;
        }
        if (runSubmissionState == RunSubmissionState.SUBMITTED) {
            return YELLOW;
        }
        return CYAN;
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

    private static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private View buildStatusLine(LeaderboardSnapshot snapshot) {
        LinearLayout status = new LinearLayout(getContext());
        status.setOrientation(LinearLayout.HORIZONTAL);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(6), dp(4), dp(6), dp(5));

        TextView label = text(
                selectedPeriod == LeaderboardRepository.Period.ALL_TIME
                        ? "TOP PILOTS"
                        : "WEEKLY TOP PILOTS",
                7,
                WHITE);
        label.setLetterSpacing(0.09f);
        status.addView(label, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        boolean stableIdentity = repository.hasStableIdentity();
        String connectionLabel = snapshot.cached ? "OFFLINE" : "ONLINE";
        TextView connection = text(
                stableIdentity
                        ? connectionLabel
                        : "GUEST // " + connectionLabel,
                6,
                snapshot.cached || !stableIdentity ? ORANGE : CYAN);
        connection.setGravity(Gravity.END);
        connection.setLetterSpacing(0.08f);
        status.addView(connection);
        return status;
    }

    private View buildEmptyState() {
        TextView empty = text(
                "NO SCORES YET\n\nFINISH A RUN TO TAKE FIRST PLACE",
                11,
                YELLOW);
        empty.setGravity(Gravity.CENTER);
        empty.setLetterSpacing(0.05f);
        return empty;
    }

    private View buildTableHeader() {
        LinearLayout header = rowContainer();
        header.setPadding(dp(8), dp(5), dp(8), dp(4));
        addCell(header, "RANK", 0.68f, 7, MUTED, Gravity.START);
        addCell(header, "PILOT", 1.62f, 7, MUTED, Gravity.START);
        addCell(header, "LVL", 0.55f, 7, MUTED, Gravity.CENTER);
        addCell(header, "SCORE", 1.05f, 7, MUTED, Gravity.END);
        return header;
    }

    private View buildRow(LeaderboardEntry entry, boolean pinned) {
        boolean highlighted = pinned || entry.currentPlayer;
        int rankColor = rankColor(entry.rank);
        int fill = highlighted
                ? Color.argb(98, 4, 40, 49)
                : entry.rank <= 3
                        ? Color.argb(72, 5, 6, 22)
                        : Color.argb(48, 5, 6, 22);

        LinearLayout row = rowContainer();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        row.setBackground(box(
                fill,
                highlighted ? CYAN : Color.TRANSPARENT,
                highlighted ? dp(1) : 0,
                dp(2)));

        addCell(
                row,
                entry.rank < 10 ? "0" + entry.rank : String.valueOf(entry.rank),
                0.68f,
                entry.rank <= 3 ? 11 : 9,
                rankColor,
                Gravity.START);
        addPlayerCell(row, entry, 1.62f);
        addCell(row, String.valueOf(entry.level), 0.55f, 9, WHITE, Gravity.CENTER);
        addCell(
                row,
                scoreFormat.format(entry.score),
                1.05f,
                entry.rank <= 3 ? 10 : 9,
                entry.rank <= 3 ? rankColor : YELLOW,
                Gravity.END);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                entry.rank <= 3 || highlighted ? dp(48) : dp(41));
        params.setMargins(0, 0, 0, dp(2));
        row.setLayoutParams(params);
        return row;
    }

    private View buildPinnedPlayer(LeaderboardEntry player) {
        LinearLayout block = new LinearLayout(getContext());
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(5), 0, 0);

        TextView label = text("YOUR POSITION", 6, MAGENTA);
        label.setLetterSpacing(0.1f);
        label.setPadding(dp(8), 0, 0, dp(3));
        block.addView(label);
        block.addView(buildRow(player, true));
        return block;
    }

    private static boolean containsCurrentPlayer(List<LeaderboardEntry> leaders) {
        for (LeaderboardEntry entry : leaders) {
            if (entry.currentPlayer) {
                return true;
            }
        }
        return false;
    }

    private int rankColor(int rank) {
        if (rank == 1) {
            return YELLOW;
        }
        if (rank == 2) {
            return SILVER;
        }
        if (rank == 3) {
            return ORANGE;
        }
        return CYAN;
    }

    private void addPlayerCell(
            LinearLayout row,
            LeaderboardEntry entry,
            float weight) {
        LinearLayout identity = new LinearLayout(getContext());
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);

        TextView playerName = text(entry.playerName, 9, WHITE);
        playerName.setGravity(Gravity.CENTER_VERTICAL);
        playerName.setSingleLine(true);
        playerName.setEllipsize(TextUtils.TruncateAt.END);
        identity.addView(playerName, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f));

        if (entry.currentPlayer) {
            TextView you = text("YOU", 6, CYAN);
            you.setGravity(Gravity.CENTER);
            you.setPadding(dp(4), 0, 0, 0);
            identity.addView(you);
        }

        row.addView(identity, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                weight));
    }

    private LinearLayout rowContainer() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void addCell(
            LinearLayout row,
            String value,
            float weight,
            int textSize,
            int color,
            int gravity) {
        TextView cell = text(value, textSize, color);
        cell.setGravity(Gravity.CENTER_VERTICAL | gravity);
        cell.setSingleLine(true);
        row.addView(cell, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                weight));
    }

    private TextView text(String value, int sizeSp, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextColor(color);
        text.setTypeface(menuTypeface);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * uiScale);
        text.setIncludeFontPadding(false);
        return text;
    }

    private GradientDrawable box(
            int fill,
            int stroke,
            int strokeWidth,
            int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) {
            drawable.setStroke(strokeWidth, stroke);
        }
        return drawable;
    }

    private GradientDrawable verticalGradient(int[] colors) {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                colors);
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
