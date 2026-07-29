package com.antash.invaders;

import android.app.Activity;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.games.PlayGames;
import com.google.android.gms.games.PlayGamesSdk;

/**
 * Authenticates the installed app with Play Games and reads the signed-in
 * player's public display name.
 */
final class PlayGamesPlayerIdentity {
    static final class VerifiedIdentity {
        @Nullable
        final String displayName;
        final String serverAuthCode;

        VerifiedIdentity(
                @Nullable String displayName,
                String serverAuthCode) {
            this.displayName = displayName;
            this.serverAuthCode = serverAuthCode;
        }
    }

    interface Callback {
        void onPlayerName(String playerName);
    }

    interface AuthenticationCallback {
        void onAuthenticated(VerifiedIdentity identity);

        void onFailure(String message);
    }

    private static final String TAG = "InvadersPlayGames";

    private final Activity activity;
    private boolean initialized;

    PlayGamesPlayerIdentity(Activity activity) {
        this.activity = activity;
    }

    void authenticateForStartup(AuthenticationCallback callback) {
        if (!initialize()) {
            callback.onFailure("Google Play Games could not initialize.");
            return;
        }

        try {
            PlayGames.getGamesSignInClient(activity)
                    .isAuthenticated()
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful()
                                && task.getResult() != null
                                && task.getResult().isAuthenticated()) {
                            requestVerifiedIdentity(callback);
                            return;
                        }
                        signIn(callback);
                    });
        } catch (RuntimeException error) {
            Log.w(TAG, "Play Games identity check unavailable", error);
            callback.onFailure(
                    "Google Play Games identity check failed: " + safeMessage(error));
        }
    }

    void resolveWhenLeaderboardOpens(Callback callback) {
        if (!initialize()) {
            return;
        }
        PlayGames.getGamesSignInClient(activity)
                .isAuthenticated()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful()
                            && task.getResult() != null
                            && task.getResult().isAuthenticated()) {
                        loadPlayer(callback);
                    }
                });
    }

    private boolean initialize() {
        if (initialized) {
            return true;
        }
        try {
            PlayGamesSdk.initialize(activity);
            initialized = true;
            return true;
        } catch (RuntimeException error) {
            Log.w(TAG, "Play Games initialization unavailable", error);
            return false;
        }
    }

    private void signIn(AuthenticationCallback callback) {
        PlayGames.getGamesSignInClient(activity)
                .signIn()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful()
                            && task.getResult() != null
                            && task.getResult().isAuthenticated()) {
                        requestVerifiedIdentity(callback);
                    } else {
                        Exception error = task.getException();
                        String message;
                        if (error instanceof ApiException) {
                            int statusCode = ((ApiException) error).getStatusCode();
                            Log.w(
                                    TAG,
                                    "Play Games sign-in failed with status " + statusCode,
                                    error);
                            message = "Google Play Games rejected this build (status "
                                    + statusCode
                                    + "). Check its package name and signing SHA-1.";
                        } else {
                            Log.w(TAG, "Play Games sign-in failed", error);
                            message = "Google Play Games did not authenticate this app. "
                                    + "Check its Play Console credential and tester access.";
                        }
                        callback.onFailure(message);
                    }
                });
    }

    private void requestVerifiedIdentity(AuthenticationCallback callback) {
        String webClientId = webClientId();
        if (webClientId == null) {
            callback.onFailure(
                    "Play Games server authentication is not configured. "
                            + "Refresh google-services.json after enabling the "
                            + "Firebase Play Games provider.");
            return;
        }

        PlayGames.getGamesSignInClient(activity)
                .requestServerSideAccess(webClientId, false)
                .addOnCompleteListener(codeTask -> {
                    if (!codeTask.isSuccessful()
                            || codeTask.getResult() == null
                            || codeTask.getResult().trim().isEmpty()) {
                        Log.w(
                                TAG,
                                "Play Games server auth code unavailable",
                                codeTask.getException());
                        callback.onFailure(
                                "Play Games could not verify this player with Firebase.");
                        return;
                    }
                    loadPlayerForAuthentication(
                            codeTask.getResult(),
                            callback);
                });
    }

    private void loadPlayerForAuthentication(
            String serverAuthCode,
            AuthenticationCallback callback) {
        PlayGames.getPlayersClient(activity)
                .getCurrentPlayer()
                .addOnCompleteListener(task -> {
                    String displayName = null;
                    if (task.isSuccessful() && task.getResult() != null) {
                        String rawName = task.getResult().getDisplayName();
                        if (rawName != null && !rawName.trim().isEmpty()) {
                            displayName = rawName.trim();
                        }
                    } else {
                        Log.w(TAG, "Signed-in Play Games player profile unavailable",
                                task.getException());
                    }
                    callback.onAuthenticated(new VerifiedIdentity(
                            displayName,
                            serverAuthCode));
                });
    }

    @Nullable
    private String webClientId() {
        int resourceId = activity.getResources().getIdentifier(
                "play_games_web_client_id",
                "string",
                activity.getPackageName());
        if (resourceId == 0) {
            resourceId = activity.getResources().getIdentifier(
                    "default_web_client_id",
                    "string",
                    activity.getPackageName());
        }
        if (resourceId == 0) {
            return null;
        }
        String value = activity.getString(resourceId).trim();
        return value.isEmpty() ? null : value;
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

    private static String safeMessage(RuntimeException error) {
        if (error.getLocalizedMessage() == null
                || error.getLocalizedMessage().trim().isEmpty()) {
            return "unknown error";
        }
        return error.getLocalizedMessage().trim();
    }
}
