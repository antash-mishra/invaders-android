package com.antash.invaders;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * Local implementation used to build and validate the complete UI before cloud
 * credentials are introduced. The repository boundary is intentionally the same
 * one the Firebase implementation will use.
 */
final class MockLeaderboardRepository implements LeaderboardRepository {

    static final String PREFS = "custom_leaderboard";
    static final String KEY_PLAYER_NAME = "player_name";
    static final String KEY_BEST_SCORE = "best_score";
    static final String KEY_BEST_LEVEL = "best_level";
    private static final String KEY_DATA_VERSION = "local_data_version";
    private static final int DATA_VERSION_WITHOUT_FIXTURES = 3;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences preferences;

    MockLeaderboardRepository(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        migrateFixtureData();
        ensureGuestPlayerName();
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

        long previousBest = preferences.getLong(KEY_BEST_SCORE, 0L);
        int previousLevel = preferences.getInt(KEY_BEST_LEVEL, 1);
        boolean improved = submission.score > previousBest
                || (submission.score == previousBest && submission.level > previousLevel);
        long acceptedBest = improved ? submission.score : previousBest;
        if (improved) {
            preferences.edit()
                    .putLong(KEY_BEST_SCORE, submission.score)
                    .putInt(KEY_BEST_LEVEL, submission.level)
                    .apply();
        }
        mainHandler.postDelayed(() -> callback.onSubmitted(acceptedBest), 180L);
    }

    @Override
    public String getPlayerName() {
        return preferences.getString(KEY_PLAYER_NAME, "");
    }

    @Override
    public boolean hasStableIdentity() {
        return false;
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
        List<LeaderboardEntry> leaders = new ArrayList<>();
        long bestScore = preferences.getLong(KEY_BEST_SCORE, 0L);
        int bestLevel = preferences.getInt(KEY_BEST_LEVEL, 1);
        String playerName = getPlayerName();

        LeaderboardEntry current = null;
        if (bestScore > 0L) {
            current = new LeaderboardEntry(
                    1,
                    playerName,
                    bestLevel,
                    bestScore,
                    true);
            leaders.add(current);
        }

        return new LeaderboardSnapshot(
                leaders,
                current,
                "ON-DEVICE SCORE  //  FIREBASE NOT CONFIGURED",
                true);
    }

    private void migrateFixtureData() {
        int dataVersion = preferences.getInt(KEY_DATA_VERSION, 1);
        if (dataVersion >= DATA_VERSION_WITHOUT_FIXTURES) {
            return;
        }

        SharedPreferences.Editor migration = preferences.edit()
                .putInt(KEY_DATA_VERSION, DATA_VERSION_WITHOUT_FIXTURES);
        if (!preferences.contains(KEY_BEST_LEVEL)
                && preferences.getLong(KEY_BEST_SCORE, 0L) == 2480L) {
            migration.remove(KEY_BEST_SCORE);
        }
        String storedName = preferences.getString(KEY_PLAYER_NAME, "");
        if ("NOVA 99".equals(storedName) || storedName.startsWith("PILOT-")) {
            migration.remove(KEY_PLAYER_NAME);
        }
        migration.apply();
    }

    private void ensureGuestPlayerName() {
        if (!getPlayerName().isEmpty()) {
            return;
        }
        preferences.edit().putString(KEY_PLAYER_NAME, "YOU").apply();
    }
}
