package com.antash.invaders;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.PlayGamesAuthProvider;
import com.google.firebase.auth.UserInfo;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.FirebaseFunctionsException;
import com.google.firebase.functions.HttpsCallableResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Production repository backed by anonymous Firebase Authentication and trusted
 * callable functions. Authentication and retries are always asynchronous and
 * never block game startup.
 */
final class FirebaseLeaderboardRepository implements LeaderboardRepository {
    private static final String PREFS = "custom_leaderboard";
    private static final String KEY_PLAYER_NAME = "player_name";
    private static final String KEY_CACHE_ALL_TIME = "cache_all_time";
    private static final String KEY_CACHE_THIS_WEEK = "cache_this_week";
    private static final String KEY_PENDING_SCORE = "pending_score";

    private final FirebaseAuth auth;
    private final FirebaseFunctions functions;
    private final SharedPreferences preferences;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<AuthWaiter> authWaiters = new ArrayList<>();
    private final List<SubmitCallback> submissionWaiters = new ArrayList<>();
    private final PendingScoreStore pendingScoreStore;
    private boolean authenticationInFlight;
    private boolean submissionInFlight;

    FirebaseLeaderboardRepository(
            Context context,
            FirebaseAuth auth,
            FirebaseFunctions functions) {
        this.auth = auth;
        this.functions = functions;
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        pendingScoreStore = new PendingScoreStore(preferences);

        if (getPlayerName().isEmpty()) {
            String guestName = "PILOT-"
                    + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.US);
            preferences.edit().putString(KEY_PLAYER_NAME, guestName).apply();
        }
        updatePlayerName(
                getPlayerName(),
                new PlayerNameCallback() {
                    @Override
                    public void onSaved(String ignored) {
                        flushPendingScore();
                    }

                    @Override
                    public void onError(String ignored) {
                        // Gameplay and cached leaderboard data remain available.
                    }
                });
    }

    @Override
    public void load(Period period, LoadCallback callback) {
        ensureAuthenticated(
                () -> loadRemote(period, callback),
                error -> deliverCachedOrError(period, callback, error));
    }

    @Override
    public void submitScore(ScoreSubmission submission, SubmitCallback callback) {
        pendingScoreStore.saveHighest(submission);
        if (callback != null) {
            submissionWaiters.add(callback);
        }
        flushPendingScore();
    }

    @Override
    public String getPlayerName() {
        return preferences.getString(KEY_PLAYER_NAME, "");
    }

    @Override
    public boolean hasStableIdentity() {
        if (auth.getCurrentUser() == null) {
            return false;
        }
        for (UserInfo identity : auth.getCurrentUser().getProviderData()) {
            if (PlayGamesAuthProvider.PROVIDER_ID.equals(
                    identity.getProviderId())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void updatePlayerName(String playerName, PlayerNameCallback callback) {
        String normalized = playerName == null
                ? ""
                : playerName.trim().replaceAll("\\s+", " ");
        int characterCount = normalized.codePointCount(0, normalized.length());
        if (characterCount < 3
                || characterCount > 24
                || normalized.matches(".*\\p{Cntrl}.*")) {
            callback.onError("PLAYER NAME MUST USE 3-24 VISIBLE CHARACTERS");
            return;
        }

        preferences.edit().putString(KEY_PLAYER_NAME, normalized).apply();
        ensureAuthenticated(
                () -> {
                    Map<String, Object> data = new HashMap<>();
                    data.put("playerName", normalized);
                    functions.getHttpsCallable("setPlayerName")
                            .call(data)
                            .addOnCompleteListener(task -> mainHandler.post(() -> {
                                if (!task.isSuccessful()) {
                                    callback.onError(readableError(task.getException()));
                                    return;
                                }
                                String latestName = getPlayerName();
                                if (!latestName.equals(normalized)) {
                                    updatePlayerName(latestName, callback);
                                    return;
                                }
                                callback.onSaved(normalized);
                                flushPendingScore();
                            }));
                },
                error -> callback.onError(readableError(error)));
    }

    private void loadRemote(Period period, LoadCallback callback) {
        Map<String, Object> request = new HashMap<>();
        request.put("period", period == Period.ALL_TIME ? "all_time" : "this_week");
        request.put("limit", 25);

        functions.getHttpsCallable("getLeaderboard")
                .call(request)
                .addOnCompleteListener(task -> mainHandler.post(() -> {
                    if (!task.isSuccessful()) {
                        deliverCachedOrError(period, callback, task.getException());
                        return;
                    }

                    try {
                        LeaderboardSnapshot snapshot = parseSnapshot(
                                task.getResult(),
                                false,
                                "SECURE FIREBASE UPLINK");
                        saveCache(period, snapshot);
                        callback.onLoaded(snapshot);
                    } catch (RuntimeException error) {
                        deliverCachedOrError(period, callback, error);
                    }
                }));
    }

    private void flushPendingScore() {
        ScoreSubmission pending = pendingScoreStore.get();
        if (pending == null) {
            return;
        }
        if (getPlayerName().isEmpty()) {
            deliverSubmissionError("PLAYER IDENTITY IS STILL CONNECTING");
            return;
        }
        if (submissionInFlight) {
            return;
        }

        ensureAuthenticated(
                () -> {
                    ScoreSubmission current = pendingScoreStore.get();
                    if (current == null || submissionInFlight) {
                        return;
                    }
                    submissionInFlight = true;
                    functions.getHttpsCallable("submitScore")
                            .call(current.toCallableData())
                            .addOnCompleteListener(task -> mainHandler.post(() -> {
                                submissionInFlight = false;
                                if (!task.isSuccessful()) {
                                    deliverSubmissionError(
                                            readableError(task.getException()));
                                    return;
                                }

                                Map<String, Object> result = resultMap(task.getResult());
                                long acceptedBest = longValue(
                                        result.get("acceptedBestScore"),
                                        current.score);
                                pendingScoreStore.removeIfRun(current.runId);
                                if (pendingScoreStore.get() != null) {
                                    flushPendingScore();
                                } else {
                                    deliverSubmissionSuccess(acceptedBest);
                                }
                            }));
                },
                error -> deliverSubmissionError(readableError(error)));
    }

    private void deliverSubmissionSuccess(long acceptedBestScore) {
        List<SubmitCallback> callbacks = new ArrayList<>(submissionWaiters);
        submissionWaiters.clear();
        for (SubmitCallback callback : callbacks) {
            callback.onSubmitted(acceptedBestScore);
        }
    }

    private void deliverSubmissionError(String message) {
        List<SubmitCallback> callbacks = new ArrayList<>(submissionWaiters);
        submissionWaiters.clear();
        for (SubmitCallback callback : callbacks) {
            callback.onError(message);
        }
    }

    private void ensureAuthenticated(Runnable success, ErrorConsumer failure) {
        if (auth.getCurrentUser() != null) {
            success.run();
            return;
        }

        authWaiters.add(new AuthWaiter(success, failure));
        if (authenticationInFlight) {
            return;
        }

        authenticationInFlight = true;
        auth.signInAnonymously().addOnCompleteListener(task -> mainHandler.post(() -> {
            authenticationInFlight = false;
            List<AuthWaiter> waiters = new ArrayList<>(authWaiters);
            authWaiters.clear();

            for (AuthWaiter waiter : waiters) {
                if (task.isSuccessful() && auth.getCurrentUser() != null) {
                    waiter.success.run();
                } else {
                    waiter.failure.accept(task.getException());
                }
            }
        }));
    }

    private LeaderboardSnapshot parseSnapshot(
            HttpsCallableResult callableResult,
            boolean cached,
            String status) {
        Map<String, Object> result = resultMap(callableResult);
        String currentUid = auth.getCurrentUser() == null
                ? ""
                : auth.getCurrentUser().getUid();

        List<LeaderboardEntry> leaders = new ArrayList<>();
        Object rawEntries = result.get("entries");
        if (rawEntries instanceof List) {
            for (Object value : (List<?>) rawEntries) {
                if (!(value instanceof Map)) {
                    continue;
                }
                Map<String, Object> entry = stringMap(value);
                leaders.add(parseEntry(entry, currentUid));
            }
        }

        LeaderboardEntry currentPlayer = null;
        Object rawPlayer = result.get("player");
        if (rawPlayer instanceof Map) {
            Map<String, Object> player = stringMap(rawPlayer);
            currentPlayer = parseEntry(player, currentUid);
            String playerName = stringValue(player.get("playerName"), "");
            if (!playerName.isEmpty()) {
                preferences.edit().putString(KEY_PLAYER_NAME, playerName).apply();
            }
        }

        return new LeaderboardSnapshot(leaders, currentPlayer, status, cached);
    }

    private LeaderboardEntry parseEntry(Map<String, Object> data, String currentUid) {
        String uid = stringValue(data.get("uid"), "");
        return new LeaderboardEntry(
                intValue(data.get("rank"), 0),
                stringValue(data.get("playerName"), "UNKNOWN"),
                intValue(data.get("highestLevel"), 1),
                longValue(data.get("bestScore"), 0L),
                !currentUid.isEmpty() && currentUid.equals(uid));
    }

    private void saveCache(Period period, LeaderboardSnapshot snapshot) {
        try {
            JSONObject root = new JSONObject();
            JSONArray leaders = new JSONArray();
            for (LeaderboardEntry entry : snapshot.leaders) {
                leaders.put(entryToJson(entry));
            }
            root.put("leaders", leaders);
            if (snapshot.currentPlayer != null) {
                root.put("currentPlayer", entryToJson(snapshot.currentPlayer));
            }
            preferences.edit()
                    .putString(cacheKey(period), root.toString())
                    .apply();
        } catch (JSONException ignored) {
            // A cache failure must never break the live leaderboard.
        }
    }

    private LeaderboardSnapshot loadCache(Period period) {
        String encoded = preferences.getString(cacheKey(period), null);
        if (encoded == null) {
            return null;
        }

        try {
            JSONObject root = new JSONObject(encoded);
            JSONArray rawLeaders = root.getJSONArray("leaders");
            List<LeaderboardEntry> leaders = new ArrayList<>();
            for (int index = 0; index < rawLeaders.length(); index++) {
                leaders.add(entryFromJson(rawLeaders.getJSONObject(index)));
            }
            LeaderboardEntry current = root.has("currentPlayer")
                    ? entryFromJson(root.getJSONObject("currentPlayer"))
                    : null;
            return new LeaderboardSnapshot(
                    leaders,
                    current,
                    "CACHED RANKINGS // RETRY UPLINK",
                    true);
        } catch (JSONException error) {
            preferences.edit().remove(cacheKey(period)).apply();
            return null;
        }
    }

    private void deliverCachedOrError(
            Period period,
            LoadCallback callback,
            Exception error) {
        LeaderboardSnapshot cached = loadCache(period);
        if (cached != null) {
            callback.onLoaded(cached);
        } else {
            callback.onError(readableError(error));
        }
    }

    private static JSONObject entryToJson(LeaderboardEntry entry) throws JSONException {
        return new JSONObject()
                .put("rank", entry.rank)
                .put("playerName", entry.playerName)
                .put("level", entry.level)
                .put("score", entry.score)
                .put("current", entry.currentPlayer);
    }

    private static LeaderboardEntry entryFromJson(JSONObject value) throws JSONException {
        return new LeaderboardEntry(
                value.getInt("rank"),
                value.getString("playerName"),
                value.getInt("level"),
                value.getLong("score"),
                value.getBoolean("current"));
    }

    private static String cacheKey(Period period) {
        return period == Period.ALL_TIME ? KEY_CACHE_ALL_TIME : KEY_CACHE_THIS_WEEK;
    }

    private static Map<String, Object> resultMap(HttpsCallableResult result) {
        return stringMap(result.getData());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stringMap(Object value) {
        if (!(value instanceof Map)) {
            throw new IllegalStateException("Leaderboard returned malformed data");
        }
        return (Map<String, Object>) value;
    }

    private static String stringValue(Object value, String fallback) {
        return value instanceof String ? (String) value : fallback;
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private static long longValue(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    private static String readableError(Exception error) {
        if (error instanceof FirebaseFunctionsException) {
            FirebaseFunctionsException functionsError =
                    (FirebaseFunctionsException) error;
            String message = functionsError.getMessage();
            if (message != null && !message.trim().isEmpty()) {
                return message.toUpperCase(Locale.US);
            }
            return functionsError.getCode().name().replace('_', ' ');
        }
        if (error != null && error.getMessage() != null) {
            return error.getMessage().toUpperCase(Locale.US);
        }
        return "GALACTIC UPLINK UNAVAILABLE";
    }

    private interface ErrorConsumer {
        void accept(Exception error);
    }

    private static final class AuthWaiter {
        final Runnable success;
        final ErrorConsumer failure;

        AuthWaiter(Runnable success, ErrorConsumer failure) {
            this.success = success;
            this.failure = failure;
        }
    }

    private static final class PendingScoreStore {
        private final SharedPreferences preferences;

        PendingScoreStore(SharedPreferences preferences) {
            this.preferences = preferences;
        }

        void saveHighest(ScoreSubmission next) {
            ScoreSubmission current = get();
            if (current != null
                    && (current.score > next.score
                    || (current.score == next.score && current.level >= next.level))) {
                return;
            }

            JSONObject encoded = new JSONObject();
            try {
                encoded.put("runId", next.runId);
                encoded.put("score", next.score);
                encoded.put("level", next.level);
                encoded.put("durationMs", next.durationMs);
                encoded.put("appVersion", next.appVersion);
                preferences.edit()
                        .putString(KEY_PENDING_SCORE, encoded.toString())
                        .apply();
            } catch (JSONException ignored) {
                // Values are primitive and should always serialize.
            }
        }

        ScoreSubmission get() {
            String encoded = preferences.getString(KEY_PENDING_SCORE, null);
            if (encoded == null) {
                return null;
            }
            try {
                JSONObject value = new JSONObject(encoded);
                return new ScoreSubmission(
                        value.getString("runId"),
                        value.getLong("score"),
                        value.getInt("level"),
                        value.getLong("durationMs"),
                        value.getString("appVersion"));
            } catch (JSONException error) {
                preferences.edit().remove(KEY_PENDING_SCORE).apply();
                return null;
            }
        }

        void removeIfRun(String runId) {
            ScoreSubmission current = get();
            if (current != null && current.runId.equals(runId)) {
                preferences.edit().remove(KEY_PENDING_SCORE).apply();
            }
        }
    }
}
