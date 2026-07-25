package com.antash.invaders;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Local implementation used to build and validate the complete UI before cloud
 * credentials are introduced. The repository boundary is intentionally the same
 * one the Firebase implementation will use.
 */
final class MockLeaderboardRepository implements LeaderboardRepository {

    private static final String PREFS = "custom_leaderboard";
    private static final String KEY_PLAYER_NAME = "player_name";
    private static final String KEY_BEST_SCORE = "best_score";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences preferences;

    MockLeaderboardRepository(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public void load(Period period, LoadCallback callback) {
        mainHandler.postDelayed(() -> callback.onLoaded(buildSnapshot(period)), 420L);
    }

    @Override
    public void submitScore(ScoreSubmission submission, SubmitCallback callback) {
        if (submission.score < 0L) {
            callback.onError("INVALID SCORE");
            return;
        }

        long previousBest = preferences.getLong(KEY_BEST_SCORE, 2480L);
        long acceptedBest = Math.max(previousBest, submission.score);
        preferences.edit().putLong(KEY_BEST_SCORE, acceptedBest).apply();
        mainHandler.postDelayed(() -> callback.onSubmitted(acceptedBest), 180L);
    }

    @Override
    public String getPlayerName() {
        return preferences.getString(KEY_PLAYER_NAME, "NOVA 99");
    }

    @Override
    public void updatePlayerName(String playerName, PlayerNameCallback callback) {
        String normalized = playerName == null
                ? ""
                : playerName.trim().replaceAll("\\s+", " ");

        int characterCount = normalized.codePointCount(0, normalized.length());
        if (characterCount < 3 || characterCount > 24) {
            callback.onError("PLAYER NAME MUST USE 3-24 VISIBLE CHARACTERS");
            return;
        }

        preferences.edit().putString(KEY_PLAYER_NAME, normalized).apply();
        callback.onSaved(normalized);
    }

    private LeaderboardSnapshot buildSnapshot(Period period) {
        List<LeaderboardEntry> leaders = period == Period.ALL_TIME
                ? allTimeEntries()
                : weeklyEntries();

        long bestScore = preferences.getLong(
                KEY_BEST_SCORE,
                period == Period.ALL_TIME ? 2480L : 1320L);
        String playerName = getPlayerName();

        int rank = 1;
        for (LeaderboardEntry leader : leaders) {
            if (leader.score > bestScore) {
                rank++;
            }
        }

        // The mock list represents only the visible top ten. Keep a realistic
        // pinned rank while the local score remains outside that list.
        if (rank > leaders.size()) {
            rank = period == Period.ALL_TIME ? 18 : 12;
        }

        LeaderboardEntry current = new LeaderboardEntry(
                rank,
                playerName,
                period == Period.ALL_TIME ? 4 : 3,
                bestScore,
                true);

        if (rank <= 10) {
            List<LeaderboardEntry> merged = new ArrayList<>(leaders);
            merged.add(current);
            Collections.sort(
                    merged,
                    Comparator.comparingLong((LeaderboardEntry entry) -> entry.score).reversed());
            leaders = new ArrayList<>();
            for (int i = 0; i < Math.min(10, merged.size()); i++) {
                LeaderboardEntry entry = merged.get(i);
                leaders.add(new LeaderboardEntry(
                        i + 1,
                        entry.playerName,
                        entry.level,
                        entry.score,
                        entry.currentPlayer));
            }
            for (LeaderboardEntry entry : leaders) {
                if (entry.currentPlayer) {
                    current = entry;
                    break;
                }
            }
        }

        return new LeaderboardSnapshot(
                leaders,
                current,
                "LOCAL COMMAND CACHE  //  CLOUD UPLINK NEXT",
                true);
    }

    private static List<LeaderboardEntry> allTimeEntries() {
        return new ArrayList<>(Arrays.asList(
                new LeaderboardEntry(1, "VOIDWALKER", 10, 98240, false),
                new LeaderboardEntry(2, "ASTRA-X", 10, 87420, false),
                new LeaderboardEntry(3, "ORBITAL-7", 9, 79990, false),
                new LeaderboardEntry(4, "NIGHTBYTE", 9, 68350, false),
                new LeaderboardEntry(5, "RED_COMET", 8, 57210, false),
                new LeaderboardEntry(6, "STARFALL", 8, 44680, false),
                new LeaderboardEntry(7, "ION-RAIDER", 7, 33840, false),
                new LeaderboardEntry(8, "ECHO1999", 7, 22410, false),
                new LeaderboardEntry(9, "CYANACE", 6, 14780, false),
                new LeaderboardEntry(10, "MOONSHOT", 5, 8240, false)));
    }

    private static List<LeaderboardEntry> weeklyEntries() {
        return new ArrayList<>(Arrays.asList(
                new LeaderboardEntry(1, "RED_COMET", 8, 57210, false),
                new LeaderboardEntry(2, "ORBITAL-7", 7, 39880, false),
                new LeaderboardEntry(3, "GLITCHFOX", 7, 28760, false),
                new LeaderboardEntry(4, "ASTRA-X", 6, 19120, false),
                new LeaderboardEntry(5, "NEONRAVEN", 6, 14300, false),
                new LeaderboardEntry(6, "STARFALL", 5, 9980, false),
                new LeaderboardEntry(7, "PIXELPILOT", 5, 7420, false),
                new LeaderboardEntry(8, "DUSKBYTE", 4, 5310, false),
                new LeaderboardEntry(9, "ION-RAIDER", 4, 4180, false),
                new LeaderboardEntry(10, "MOONSHOT", 3, 2890, false)));
    }
}
