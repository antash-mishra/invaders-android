package com.antash.invaders;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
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
 * Full-screen, game-styled leaderboard UI layered over the OpenGL surface.
 */
final class LeaderboardOverlayView extends FrameLayout {

    interface Host {
        void onCloseRequested();
    }

    private static final int INK = Color.rgb(5, 6, 22);
    private static final int PANEL = Color.rgb(13, 14, 43);
    private static final int CYAN = Color.rgb(29, 235, 237);
    private static final int CYAN_DIM = Color.rgb(12, 128, 151);
    private static final int ORANGE = Color.rgb(255, 116, 45);
    private static final int GOLD = Color.rgb(255, 220, 72);
    private static final int MAGENTA = Color.rgb(222, 65, 154);
    private static final int WHITE = Color.rgb(239, 242, 255);
    private static final int MUTED = Color.rgb(142, 153, 190);
    private static final int DANGER = Color.rgb(255, 76, 93);

    private final LeaderboardRepository repository;
    private final Host host;
    private final Typeface displayTypeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private final NumberFormat scoreFormat = NumberFormat.getIntegerInstance(Locale.US);
    private final float density;
    private final float uiScale;

    private FrameLayout contentFrame;
    private FrameLayout.LayoutParams panelLayoutParams;
    private TextView allTimeTab;
    private TextView weeklyTab;
    private TextView pilotLabel;
    private int safeTopInset;
    private int safeBottomInset;
    private LeaderboardRepository.Period selectedPeriod =
            LeaderboardRepository.Period.ALL_TIME;

    LeaderboardOverlayView(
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
        setBackgroundColor(INK);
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
        updatePilotLabel();
        if (isLeaderboardVisible()) {
            refresh();
        }
    }

    void showLeaderboard() {
        if (isLeaderboardVisible()) {
            refresh();
            return;
        }

        setVisibility(VISIBLE);
        requestApplyInsets();
        bringToFront();
        setAlpha(0f);
        setScaleX(0.985f);
        setScaleY(0.985f);
        animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        refresh();
    }

    void hideLeaderboard() {
        animate()
                .alpha(0f)
                .scaleX(0.985f)
                .scaleY(0.985f)
                .setDuration(130L)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        setVisibility(GONE);
                        setAlpha(1f);
                        setScaleX(1f);
                        setScaleY(1f);
                        animate().setListener(null);
                    }
                })
                .start();
    }

    void refresh() {
        showLoading();
        repository.load(selectedPeriod, new LeaderboardRepository.LoadCallback() {
            @Override
            public void onLoaded(LeaderboardSnapshot snapshot) {
                renderSnapshot(snapshot);
            }

            @Override
            public void onError(String message) {
                renderError(message);
            }
        });
    }

    private void buildScreen() {
        addView(
                new StarfieldBackdrop(getContext()),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(8), dp(10), dp(8));
        panel.setBackground(gradient(
                new int[]{Color.rgb(18, 13, 48), PANEL, Color.rgb(8, 10, 31)},
                GradientDrawable.Orientation.TOP_BOTTOM,
                dp(14),
                CYAN_DIM,
                dp(1)));

        panelLayoutParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        panelLayoutParams.setMargins(dp(12), dp(18), dp(12), dp(18));
        addView(panel, panelLayoutParams);

        panel.addView(buildTopBar());
        panel.addView(buildTabs());

        View divider = new View(getContext());
        divider.setBackgroundColor(CYAN_DIM);
        panel.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1)));

        contentFrame = new FrameLayout(getContext());
        panel.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f));
    }

    private void applySafeArea(WindowInsets insets) {
        if (panelLayoutParams == null) {
            return;
        }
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
        // Some devices stop reporting cutout/navigation insets after immersive
        // mode is restored. Retain the largest safe area observed this session.
        safeTopInset = Math.max(safeTopInset, currentTopInset);
        safeBottomInset = Math.max(safeBottomInset, currentBottomInset);

        int topMargin = Math.max(dp(18), safeTopInset + dp(4));
        int bottomMargin = Math.max(dp(18), safeBottomInset + dp(4));
        if (panelLayoutParams.topMargin != topMargin
                || panelLayoutParams.bottomMargin != bottomMargin) {
            panelLayoutParams.topMargin = topMargin;
            panelLayoutParams.bottomMargin = bottomMargin;
            requestLayout();
        }
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(getContext());
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(2), dp(2), dp(4));

        LinearLayout titleColumn = new LinearLayout(getContext());
        titleColumn.setOrientation(LinearLayout.VERTICAL);

        TextView eyebrow = text("INVADERS 1999  //  COMMAND NETWORK", 6, MAGENTA);
        eyebrow.setLetterSpacing(0.08f);
        titleColumn.addView(eyebrow);

        TextView title = text("GALACTIC RANKINGS", 16, ORANGE);
        title.setLetterSpacing(0.025f);
        titleColumn.addView(title);

        bar.addView(titleColumn, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        pilotLabel = text("", 8, CYAN);
        pilotLabel.setGravity(Gravity.CENTER);
        pilotLabel.setSingleLine(true);
        pilotLabel.setMaxWidth(dp(112));
        pilotLabel.setEllipsize(TextUtils.TruncateAt.END);
        pilotLabel.setContentDescription("Leaderboard player name");
        pilotLabel.setPadding(dp(9), 0, dp(9), 0);
        pilotLabel.setBackground(box(Color.rgb(7, 44, 59), CYAN_DIM, dp(1), dp(7)));
        updatePilotLabel();
        LinearLayout.LayoutParams pilotParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(34));
        pilotParams.setMargins(0, 0, dp(6), 0);
        bar.addView(pilotLabel, pilotParams);

        TextView close = text("×", 28, WHITE);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close leaderboard");
        close.setBackground(box(Color.rgb(35, 21, 60), CYAN_DIM, dp(1), dp(8)));
        close.setOnClickListener(view -> host.onCloseRequested());
        bar.addView(close, new LinearLayout.LayoutParams(dp(38), dp(38)));
        return bar;
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(getContext());
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(0, dp(2), 0, dp(4));

        allTimeTab = tab("ALL TIME", LeaderboardRepository.Period.ALL_TIME);
        weeklyTab = tab("THIS WEEK", LeaderboardRepository.Period.THIS_WEEK);

        tabs.addView(allTimeTab, new LinearLayout.LayoutParams(
                0,
                dp(32),
                1f));
        LinearLayout.LayoutParams weeklyParams = new LinearLayout.LayoutParams(
                0,
                dp(32),
                1f);
        weeklyParams.setMargins(dp(5), 0, 0, 0);
        tabs.addView(weeklyTab, weeklyParams);
        updateTabs();
        return tabs;
    }

    private TextView tab(String label, LeaderboardRepository.Period period) {
        TextView tab = text(label, 10, WHITE);
        tab.setGravity(Gravity.CENTER);
        tab.setLetterSpacing(0.08f);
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
        tab.setTextColor(active ? INK : MUTED);
        tab.setBackground(box(
                active ? CYAN : Color.rgb(19, 22, 52),
                active ? CYAN : Color.rgb(49, 61, 92),
                dp(1),
                dp(6)));
    }

    private void showLoading() {
        contentFrame.removeAllViews();
        TextView loading = text("◈  SYNCING GALACTIC NETWORK  ◈", 12, CYAN);
        loading.setGravity(Gravity.CENTER);
        loading.setLetterSpacing(0.06f);
        contentFrame.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void renderError(String message) {
        contentFrame.removeAllViews();
        TextView error = text(
                "UPLINK LOST\n\n" + message + "\n\nTAP TO RETRY",
                12,
                DANGER);
        error.setGravity(Gravity.CENTER);
        error.setOnClickListener(view -> refresh());
        contentFrame.addView(error, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void renderSnapshot(LeaderboardSnapshot snapshot) {
        contentFrame.removeAllViews();

        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(6), 0, 0);
        contentFrame.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        boolean hasPodium = snapshot.leaders.size() >= 3;
        boolean currentPlayerVisible = containsCurrentPlayer(snapshot.leaders);

        if (hasPodium) {
            content.addView(buildPodium(snapshot.leaders));
        } else if (snapshot.leaders.isEmpty()) {
            TextView empty = text(
                    "NO SCORES YET\nFINISH A RUN TO CLAIM FIRST PLACE",
                    11,
                    CYAN);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(22), 0, dp(22));
            content.addView(empty);
        }

        int firstTableEntry = hasPodium ? 3 : 0;
        if (snapshot.leaders.size() > firstTableEntry) {
            content.addView(buildTableHeader());

            ScrollView scroll = new ScrollView(getContext());
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);

            LinearLayout rows = new LinearLayout(getContext());
            rows.setOrientation(LinearLayout.VERTICAL);
            for (int index = firstTableEntry; index < snapshot.leaders.size(); index++) {
                rows.addView(buildRow(snapshot.leaders.get(index), false));
            }
            scroll.addView(rows);
            content.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        } else {
            View spacer = new View(getContext());
            content.addView(spacer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f));
        }

        if (snapshot.currentPlayer != null
                && !currentPlayerVisible) {
            content.addView(buildPlayerSummary(snapshot.currentPlayer));
        }

        TextView status = text(
                (snapshot.cached ? "● OFFLINE READY   " : "● LIVE   ") + snapshot.status,
                7,
                snapshot.cached ? GOLD : CYAN);
        status.setGravity(Gravity.CENTER);
        status.setLetterSpacing(0.04f);
        status.setPadding(0, dp(5), 0, 0);
        content.addView(status);
    }

    private View buildPlayerSummary(LeaderboardEntry player) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(7), dp(10), dp(7));
        card.setBackground(box(
                Color.rgb(13, 45, 60),
                CYAN,
                dp(1),
                dp(7)));

        LinearLayout identity = new LinearLayout(getContext());
        identity.setOrientation(LinearLayout.VERTICAL);
        TextView label = text("YOUR RANK", 7, MAGENTA);
        label.setLetterSpacing(0.08f);
        identity.addView(label);
        identity.addView(buildPlayerIdentity(player, 11, Gravity.START));
        card.addView(identity, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        card.addView(summaryStat("#" + player.rank, "RANK", GOLD));
        card.addView(summaryStat(scoreFormat.format(player.score), "SCORE", ORANGE));
        card.addView(summaryStat(String.valueOf(player.level), "LEVEL", CYAN));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58));
        params.setMargins(0, dp(4), 0, dp(6));
        card.setLayoutParams(params);
        return card;
    }

    private View summaryStat(String value, String label, int color) {
        LinearLayout stat = new LinearLayout(getContext());
        stat.setOrientation(LinearLayout.VERTICAL);
        stat.setGravity(Gravity.CENTER);
        TextView valueView = text(value, 11, color);
        valueView.setGravity(Gravity.CENTER);
        stat.addView(valueView);
        TextView labelView = text(label, 6, MUTED);
        labelView.setGravity(Gravity.CENTER);
        stat.addView(labelView);
        stat.setPadding(dp(7), 0, 0, 0);
        return stat;
    }

    private static boolean containsCurrentPlayer(List<LeaderboardEntry> leaders) {
        for (LeaderboardEntry entry : leaders) {
            if (entry.currentPlayer) {
                return true;
            }
        }
        return false;
    }

    private View buildPodium(List<LeaderboardEntry> leaders) {
        LinearLayout block = new LinearLayout(getContext());
        block.setOrientation(LinearLayout.VERTICAL);

        TextView title = text("TOP COMMANDERS", 10, GOLD);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(0.11f);
        title.setPadding(0, dp(1), 0, dp(4));
        block.addView(title);

        LinearLayout podium = new LinearLayout(getContext());
        podium.setOrientation(LinearLayout.HORIZONTAL);
        podium.setGravity(Gravity.BOTTOM);

        int[] order = {1, 0, 2};
        int[] colors = {Color.rgb(166, 182, 211), GOLD, ORANGE};
        for (int i = 0; i < order.length; i++) {
            int index = order[i];
            if (leaders.size() <= index) {
                continue;
            }
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(
                    0,
                    index == 0 ? dp(104) : dp(91),
                    1f);
            if (i > 0) {
                cellParams.setMargins(dp(4), 0, 0, 0);
            }
            podium.addView(buildPodiumCell(leaders.get(index), colors[i]), cellParams);
        }

        block.addView(podium, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(106)));
        return block;
    }

    private View buildPodiumCell(LeaderboardEntry entry, int accent) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(3), dp(4), dp(3), dp(4));
        cell.setBackground(box(
                Color.rgb(25, 23, 60),
                accent,
                dp(1),
                dp(7)));

        TextView rank = text(entry.rank == 1 ? "◆  #1  ◆" : "#" + entry.rank, 11, accent);
        rank.setGravity(Gravity.CENTER);
        cell.addView(rank);

        cell.addView(buildPlayerIdentity(
                entry,
                entry.rank == 1 ? 10 : 9,
                Gravity.CENTER));

        TextView score = text(scoreFormat.format(entry.score), 9, CYAN);
        score.setGravity(Gravity.CENTER);
        cell.addView(score);

        TextView level = text("LEVEL " + entry.level, 7, MUTED);
        level.setGravity(Gravity.CENTER);
        cell.addView(level);
        return cell;
    }

    private View buildTableHeader() {
        LinearLayout header = rowContainer();
        header.setPadding(dp(5), dp(5), dp(5), dp(4));
        addCell(header, "RANK", 0.62f, 7, MUTED, Gravity.START);
        addCell(header, "PILOT", 1.55f, 7, MUTED, Gravity.START);
        addCell(header, "LVL", 0.58f, 7, MUTED, Gravity.CENTER);
        addCell(header, "SCORE", 1.12f, 7, MUTED, Gravity.END);
        return header;
    }

    private View buildRow(LeaderboardEntry entry, boolean pinned) {
        boolean highlighted = pinned || entry.currentPlayer;
        LinearLayout row = rowContainer();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(5), dp(4), dp(5), dp(4));
        row.setBackground(box(
                highlighted ? Color.rgb(13, 54, 68) : Color.rgb(19, 20, 50),
                highlighted ? CYAN : Color.rgb(45, 48, 82),
                dp(1),
                dp(5)));

        addCell(row, "#" + entry.rank, 0.62f, 9, highlighted ? GOLD : CYAN, Gravity.START);
        addPlayerCell(row, entry, 1.55f);
        addCell(row, String.valueOf(entry.level), 0.58f, 9, MUTED, Gravity.CENTER);
        addCell(
                row,
                scoreFormat.format(entry.score),
                1.12f,
                9,
                highlighted ? GOLD : ORANGE,
                Gravity.END);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                highlighted ? dp(42) : dp(37));
        params.setMargins(0, 0, 0, dp(3));
        row.setLayoutParams(params);
        return row;
    }

    private void addPlayerCell(
            LinearLayout row,
            LeaderboardEntry entry,
            float weight) {
        View identity = buildPlayerIdentity(entry, 9, Gravity.START);
        row.addView(identity, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                weight));
    }

    private View buildPlayerIdentity(
            LeaderboardEntry entry,
            int textSize,
            int gravity) {
        LinearLayout identity = new LinearLayout(getContext());
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL | gravity);

        TextView playerName = text(entry.playerName, textSize, WHITE);
        playerName.setGravity(Gravity.CENTER_VERTICAL | gravity);
        playerName.setSingleLine(true);
        playerName.setEllipsize(TextUtils.TruncateAt.END);

        if (!entry.currentPlayer) {
            identity.addView(playerName, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            return identity;
        }

        identity.addView(playerName, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f));

        TextView badge = text("YOU", 6, INK);
        badge.setGravity(Gravity.CENTER);
        badge.setSingleLine(true);
        badge.setPadding(dp(4), dp(1), dp(4), dp(1));
        badge.setBackground(box(CYAN, CYAN, 0, dp(3)));
        badge.setContentDescription("Current player");

        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(16));
        badgeParams.setMargins(dp(4), 0, 0, 0);
        identity.addView(badge, badgeParams);
        return identity;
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

    private void updatePilotLabel() {
        if (pilotLabel != null) {
            String playerName = repository.getPlayerName();
            boolean hasPublicIdentity = !playerName.isEmpty()
                    && !"YOU".equals(playerName)
                    && !playerName.startsWith("PILOT-");
            pilotLabel.setVisibility(hasPublicIdentity ? VISIBLE : GONE);
            if (hasPublicIdentity) {
                pilotLabel.setText(playerName);
            }
        }
    }

    private TextView text(String value, int sizeSp, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextColor(color);
        text.setTypeface(displayTypeface);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * uiScale);
        text.setIncludeFontPadding(false);
        return text;
    }

    private GradientDrawable box(int fill, int stroke, int strokeWidth, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    private GradientDrawable gradient(
            int[] colors,
            GradientDrawable.Orientation orientation,
            int radius,
            int stroke,
            int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable(orientation, colors);
        drawable.setCornerRadius(radius);
        drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * density * uiScale);
    }

    private final class StarfieldBackdrop extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scanlinePaint = new Paint();

        StarfieldBackdrop(Context context) {
            super(context);
            scanlinePaint.setColor(Color.argb(25, 36, 235, 237));
            scanlinePaint.setStrokeWidth(Math.max(1, dp(1)));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            paint.setShader(new LinearGradient(
                    0f,
                    0f,
                    getWidth(),
                    getHeight(),
                    new int[]{
                            Color.rgb(8, 5, 28),
                            Color.rgb(34, 11, 55),
                            Color.rgb(5, 15, 38)
                    },
                    null,
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            paint.setShader(null);

            for (int i = 0; i < 54; i++) {
                float x = ((i * 97) % 997) / 997f * getWidth();
                float y = ((i * 193 + 71) % 991) / 991f * getHeight();
                float radius = (i % 9 == 0) ? dp(2) : Math.max(1, dp(1));
                paint.setColor(i % 7 == 0 ? ORANGE : (i % 5 == 0 ? MAGENTA : CYAN));
                paint.setAlpha(i % 4 == 0 ? 210 : 120);
                canvas.drawCircle(x, y, radius, paint);
            }
            paint.setAlpha(255);

            int gap = Math.max(dp(9), 1);
            for (int y = 0; y < getHeight(); y += gap) {
                canvas.drawLine(0, y, getWidth(), y, scanlinePaint);
            }
        }
    }
}
