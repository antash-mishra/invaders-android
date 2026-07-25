package com.antash.invaders;

import android.app.Activity;
import android.util.Log;

import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.games.PlayGames;
import com.google.android.gms.games.PlayGamesSdk;

/**
 * Reads the signed-in player's public Play Games display name. This class never
 * gates game startup; interactive authentication is attempted only when the
 * player opens the leaderboard.
 */
final class PlayGamesPlayerIdentity {
    interface Callback {
        void onPlayerName(String playerName);
    }

    private static final String TAG = "InvadersPlayGames";

    private final Activity activity;
    private boolean initialized;
    private boolean interactiveAttempted;

    PlayGamesPlayerIdentity(Activity activity) {
        this.activity = activity;
    }

    void resolveWhenLeaderboardOpens(Callback callback) {
        initialize();
        resolve(callback);
    }

    private void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            PlayGamesSdk.initialize(activity);
        } catch (RuntimeException error) {
            Log.w(TAG, "Play Games initialization unavailable", error);
        }
    }

    private void resolve(Callback callback) {
        try {
            PlayGames.getGamesSignInClient(activity)
                    .isAuthenticated()
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful()
                                && task.getResult() != null
                                && task.getResult().isAuthenticated()) {
                            loadPlayer(callback);
                            return;
                        }
                        if (!interactiveAttempted) {
                            interactiveAttempted = true;
                            signIn(callback);
                        }
                    });
        } catch (RuntimeException error) {
            Log.w(TAG, "Play Games identity check unavailable", error);
        }
    }

    private void signIn(Callback callback) {
        PlayGames.getGamesSignInClient(activity)
                .signIn()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful()
                            && task.getResult() != null
                            && task.getResult().isAuthenticated()) {
                        loadPlayer(callback);
                    } else {
                        Exception error = task.getException();
                        if (error instanceof ApiException) {
                            Log.w(
                                    TAG,
                                    "Play Games sign-in failed with status "
                                            + ((ApiException) error).getStatusCode(),
                                    error);
                        } else {
                            Log.w(TAG, "Play Games sign-in failed", error);
                        }
                    }
                });
    }

    private void loadPlayer(Callback callback) {
        PlayGames.getPlayersClient(activity)
                .getCurrentPlayer()
                .addOnCompleteListener(task -> {
                    if (!task.isSuccessful() || task.getResult() == null) {
                        Log.w(TAG, "Signed-in Play Games player profile unavailable");
                        return;
                    }
                    String displayName = task.getResult().getDisplayName();
                    if (displayName == null || displayName.trim().isEmpty()) {
                        return;
                    }
                    activity.runOnUiThread(() -> callback.onPlayerName(displayName.trim()));
                });
    }
}
