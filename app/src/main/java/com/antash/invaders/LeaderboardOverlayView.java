package com.antash.invaders;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

/**
 * Full-screen, game-styled leaderboard UI layered over the OpenGL surface.
 */
final class LeaderboardOverlayView extends FrameLayout {

    interface Host {
        void onCloseRequested();
        void onOverlayNeedsImmersiveMode();
    }

    private static final int INK = Color.rgb(5, 6, 22);
    private static final int PANEL = Color.rgb(13, 14, 43);
    private static final int PANEL_SOFT = Color.rgb(24, 25, 62);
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
    private TextView allTimeTab;
    private TextView weeklyTab;
    private TextView pilotLabel;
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
    }

    boolean isLeaderboardVisible() {
        return getVisibility() == VISIBLE;
    }

    void showLeaderboard() {
        if (isLeaderboardVisible()) {
            refresh();
            return;
        }

        setVisibility(VISIBLE);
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
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));
        panel.setBackground(gradient(
                new int[]{Color.rgb(18, 13, 48), PANEL, Color.rgb(8, 10, 31)},
                GradientDrawable.Orientation.TOP_BOTTOM,
                dp(14),
                CYAN_DIM,
                dp(1)));

        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        panelParams.setMargins(dp(10), dp(10), dp(10), dp(10));
        addView(panel, panelParams);

        panel.addView(buildTopBar());
        panel.addView(buildPilotBar());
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

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(getContext());
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(2), dp(2), dp(4));

        LinearLayout titleColumn = new LinearLayout(getContext());
        titleColumn.setOrientation(LinearLayout.VERTICAL);

        TextView eyebrow = text("INVADERS 1999  //  COMMAND NETWORK", 8, MAGENTA);
        eyebrow.setLetterSpacing(0.08f);
        titleColumn.addView(eyebrow);

        TextView title = text("GALACTIC RANKINGS", 25, ORANGE);
        title.setLetterSpacing(0.025f);
        titleColumn.addView(title);

        bar.addView(titleColumn, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        TextView close = text("×", 28, WHITE);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close leaderboard");
        close.setBackground(box(Color.rgb(35, 21, 60), CYAN_DIM, dp(1), dp(8)));
        close.setOnClickListener(view -> host.onCloseRequested());
        bar.addView(close, new LinearLayout.LayoutParams(dp(42), dp(42)));
        return bar;
    }

    private View buildPilotBar() {
        LinearLayout pilotBar = new LinearLayout(getContext());
        pilotBar.setOrientation(LinearLayout.HORIZONTAL);
        pilotBar.setGravity(Gravity.CENTER_VERTICAL);
        pilotBar.setPadding(dp(10), dp(5), dp(8), dp(5));
        pilotBar.setBackground(box(PANEL_SOFT, Color.rgb(75, 49, 112), dp(1), dp(7)));

        pilotLabel = text("", 10, WHITE);
        updatePilotLabel();
        pilotBar.addView(pilotLabel, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        TextView edit = text("EDIT CALLSIGN", 8, CYAN);
        edit.setGravity(Gravity.CENTER);
        edit.setPadding(dp(9), dp(5), dp(9), dp(5));
        edit.setBackground(box(Color.rgb(7, 44, 59), CYAN_DIM, dp(1), dp(5)));
        edit.setOnClickListener(view -> showCallsignDialog());
        pilotBar.addView(edit);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(3), 0, dp(5));
        pilotBar.setLayoutParams(params);
        return pilotBar;
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(getContext());
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(0, dp(2), 0, dp(4));

        allTimeTab = tab("ALL TIME", LeaderboardRepository.Period.ALL_TIME);
        weeklyTab = tab("THIS WEEK", LeaderboardRepository.Period.THIS_WEEK);

        tabs.addView(allTimeTab, new LinearLayout.LayoutParams(
                0,
                dp(34),
                1f));
        LinearLayout.LayoutParams weeklyParams = new LinearLayout.LayoutParams(
                0,
                dp(34),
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

        content.addView(buildPodium(snapshot.leaders));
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

        TextView marker = text("YOUR FLIGHT RECORD", 8, MAGENTA);
        marker.setLetterSpacing(0.08f);
        marker.setPadding(dp(5), dp(5), 0, dp(3));
        content.addView(marker);
        content.addView(buildRow(snapshot.currentPlayer, true));

        TextView status = text(
                (snapshot.cached ? "● OFFLINE READY   " : "● LIVE   ") + snapshot.status,
                7,
                snapshot.cached ? GOLD : CYAN);
        status.setGravity(Gravity.CENTER);
        status.setLetterSpacing(0.04f);
        status.setPadding(0, dp(5), 0, 0);
        content.addView(status);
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

        TextView callsign = text(entry.callsign, entry.rank == 1 ? 10 : 9, WHITE);
        callsign.setGravity(Gravity.CENTER);
        callsign.setSingleLine(true);
        cell.addView(callsign);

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
        LinearLayout row = rowContainer();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(5), dp(4), dp(5), dp(4));
        row.setBackground(box(
                pinned ? Color.rgb(13, 54, 68) : Color.rgb(19, 20, 50),
                pinned ? CYAN : Color.rgb(45, 48, 82),
                dp(1),
                dp(5)));

        addCell(row, "#" + entry.rank, 0.62f, 9, pinned ? GOLD : CYAN, Gravity.START);
        addCell(row, entry.callsign, 1.55f, 9, WHITE, Gravity.START);
        addCell(row, String.valueOf(entry.level), 0.58f, 9, MUTED, Gravity.CENTER);
        addCell(
                row,
                scoreFormat.format(entry.score),
                1.12f,
                9,
                pinned ? GOLD : ORANGE,
                Gravity.END);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                pinned ? dp(42) : dp(37));
        params.setMargins(0, 0, 0, dp(3));
        row.setLayoutParams(params);
        return row;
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

    private void showCallsignDialog() {
        final EditText input = new EditText(getContext());
        input.setSingleLine(true);
        input.setText(repository.getCallsign());
        input.setSelectAllOnFocus(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setFilters(new InputFilter[]{
                new InputFilter.AllCaps(),
                new InputFilter.LengthFilter(12)
        });
        input.setTextColor(WHITE);
        input.setHintTextColor(MUTED);
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(CYAN));
        input.setPadding(dp(9), dp(5), dp(9), dp(5));

        LinearLayout dialogContent = new LinearLayout(getContext());
        dialogContent.setOrientation(LinearLayout.VERTICAL);
        dialogContent.setPadding(dp(14), dp(12), dp(14), dp(12));
        dialogContent.setBackground(box(PANEL, CYAN, dp(1), dp(9)));

        TextView title = text("PILOT CALLSIGN", 15, ORANGE);
        title.setLetterSpacing(0.05f);
        dialogContent.addView(title);

        TextView guidance = text("3-12 LETTERS, NUMBERS, _ OR -", 8, MUTED);
        guidance.setPadding(0, dp(3), 0, dp(8));
        dialogContent.addView(guidance);

        dialogContent.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = new LinearLayout(getContext());
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        actions.setPadding(0, dp(10), 0, 0);

        TextView cancel = text("CANCEL", 9, MUTED);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(box(Color.rgb(25, 25, 57), Color.rgb(55, 60, 91), dp(1), dp(5)));

        TextView save = text("SAVE CALLSIGN", 9, INK);
        save.setGravity(Gravity.CENTER);
        save.setBackground(box(CYAN, CYAN, dp(1), dp(5)));

        actions.addView(cancel, new LinearLayout.LayoutParams(dp(82), dp(34)));
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(dp(116), dp(34));
        saveParams.setMargins(dp(6), 0, 0, 0);
        actions.addView(save, saveParams);
        dialogContent.addView(actions);

        FrameLayout wrapper = new FrameLayout(getContext());
        wrapper.setPadding(dp(8), dp(8), dp(8), dp(8));
        wrapper.addView(dialogContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setView(wrapper)
                .create();

        cancel.setOnClickListener(view -> dialog.dismiss());
        save.setOnClickListener(view -> repository.updateCallsign(
                input.getText().toString(),
                new LeaderboardRepository.CallsignCallback() {
                    @Override
                    public void onSaved(String callsign) {
                        updatePilotLabel();
                        dialog.dismiss();
                        refresh();
                    }

                    @Override
                    public void onError(String message) {
                        input.setError(message);
                    }
                }));
        dialog.setOnShowListener(ignored -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            }
        });
        dialog.setOnDismissListener(ignored -> host.onOverlayNeedsImmersiveMode());
        dialog.show();
    }

    private void updatePilotLabel() {
        if (pilotLabel != null) {
            pilotLabel.setText("PILOT  //  " + repository.getCallsign());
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
