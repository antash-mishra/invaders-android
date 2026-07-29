package com.antash.invaders;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.PlayGamesAuthProvider;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.FirebaseFunctionsException;

import java.util.HashMap;
import java.util.Map;

/**
 * Owns the process-wide Firebase clients used by startup authentication and the
 * leaderboard repository.
 */
final class FirebaseBootstrap {
    interface StartupCallback {
        void onFirebaseAccountReady();

        void onFailure(FailureStage stage, String message);
    }

    interface IdentityCallback {
        void onConnected(@Nullable String verifiedPlayerName);

        void onFailure(String message);
    }

    interface SecureLeaderboardCallback {
        void onReady();

        void onFailure(String message);
    }

    enum FailureStage {
        FIREBASE_ACCOUNT,
        SECURE_LEADERBOARD
    }

    private static final String TAG = "InvadersFirebase";
    private static final String FUNCTIONS_REGION = "asia-south1";
    private static final String PREFS = "custom_leaderboard";
    private static final String KEY_PENDING_MIGRATION_GRANT =
            "pending_identity_migration_grant";

    private static Services services;

    private FirebaseBootstrap() {
    }

    static LeaderboardRepository createRepository(Context context) {
        try {
            Services initialized = getServices(context);
            if (initialized == null) {
                Log.w(TAG, "Firebase unavailable; using local leaderboard repository");
                return new MockLeaderboardRepository(context);
            }
            return new FirebaseLeaderboardRepository(
                    context,
                    initialized.auth,
                    initialized.functions);
        } catch (RuntimeException error) {
            Log.e(TAG, "Firebase unavailable; using local leaderboard repository", error);
            return new MockLeaderboardRepository(context);
        }
    }

    /**
     * Verifies the same credentials the callable leaderboard will receive.
     * A local Firebase user alone is not enough: App Check and the callable
     * backend must also accept the installed build.
     */
    static void authenticateForStartup(Context context, StartupCallback callback) {
        final Services initialized;
        try {
            initialized = getServices(context);
        } catch (RuntimeException error) {
            Log.e(TAG, "Firebase initialization failed during startup", error);
            callback.onFailure(
                    FailureStage.FIREBASE_ACCOUNT,
                    "Firebase could not initialize: " + safeMessage(error));
            return;
        }

        if (initialized == null) {
            callback.onFailure(
                    FailureStage.FIREBASE_ACCOUNT,
                    "This build has no Firebase configuration.");
            return;
        }

        Runnable verifyAccount = () -> {
            if (initialized.auth.getCurrentUser() == null) {
                callback.onFailure(
                        FailureStage.FIREBASE_ACCOUNT,
                        "Firebase did not return a signed-in pilot.");
                return;
            }

            initialized.auth.getCurrentUser()
                    .getIdToken(true)
                    .addOnCompleteListener(tokenTask -> {
                        if (!tokenTask.isSuccessful()) {
                            Log.w(TAG, "Firebase ID token refresh failed", tokenTask.getException());
                            callback.onFailure(
                                    FailureStage.FIREBASE_ACCOUNT,
                                    "Firebase sign-in could not be verified: "
                                            + safeMessage(tokenTask.getException()));
                            return;
                        }
                        callback.onFirebaseAccountReady();
                    });
        };

        if (initialized.auth.getCurrentUser() != null) {
            verifyAccount.run();
            return;
        }

        initialized.auth.signInAnonymously().addOnCompleteListener(authTask -> {
            if (!authTask.isSuccessful()) {
                Log.w(TAG, "Firebase anonymous sign-in failed", authTask.getException());
                callback.onFailure(
                        FailureStage.FIREBASE_ACCOUNT,
                        "Firebase sign-in failed: " + safeMessage(authTask.getException()));
                return;
            }
            verifyAccount.run();
        });
    }

    static void connectPlayGamesIdentity(
            Context context,
            String serverAuthCode,
            IdentityCallback callback) {
        final Services initialized;
        try {
            initialized = getServices(context);
        } catch (RuntimeException error) {
            callback.onFailure(
                    "Firebase identity linking could not initialize: "
                            + safeMessage(error));
            return;
        }
        if (initialized == null || initialized.auth.getCurrentUser() == null) {
            callback.onFailure("A Firebase guest account is required before linking.");
            return;
        }

        AuthCredential credential =
                PlayGamesAuthProvider.getCredential(serverAuthCode);
        FirebaseUser current = initialized.auth.getCurrentUser();
        String pendingGrant = migrationPreferences(context)
                .getString(KEY_PENDING_MIGRATION_GRANT, null);

        if (pendingGrant != null || !current.isAnonymous()) {
            signInEstablishedAccount(
                    context,
                    initialized,
                    credential,
                    callback);
            return;
        }

        current.linkWithCredential(credential)
                .addOnCompleteListener(linkTask -> {
                    if (linkTask.isSuccessful()
                            && initialized.auth.getCurrentUser() != null) {
                        callback.onConnected(
                                initialized.auth.getCurrentUser().getDisplayName());
                        return;
                    }

                    Exception error = linkTask.getException();
                    if (!(error instanceof FirebaseAuthUserCollisionException)) {
                        Log.w(TAG, "Play Games account linking failed", error);
                        callback.onFailure(
                                "Firebase could not link this Play Games account: "
                                        + safeMessage(error));
                        return;
                    }

                    FirebaseAuthUserCollisionException collision =
                            (FirebaseAuthUserCollisionException) error;
                    AuthCredential updatedCredential =
                            collision.getUpdatedCredential();
                    beginAnonymousMigration(
                            context,
                            initialized,
                            updatedCredential == null
                                    ? credential
                                    : updatedCredential,
                            callback);
                });
    }

    static void verifySecureLeaderboardForStartup(
            Context context,
            SecureLeaderboardCallback callback) {
        final Services initialized;
        try {
            initialized = getServices(context);
        } catch (RuntimeException error) {
            callback.onFailure(
                    "Firebase could not initialize: " + safeMessage(error));
            return;
        }
        if (initialized == null) {
            callback.onFailure("This build has no Firebase configuration.");
            return;
        }
        verifyAppCheckAndCallable(initialized, callback);
    }

    private static void beginAnonymousMigration(
            Context context,
            Services initialized,
            AuthCredential establishedCredential,
            IdentityCallback callback) {
        initialized.functions
                .getHttpsCallable("beginAnonymousAccountMigration")
                .call()
                .addOnCompleteListener(grantTask -> {
                    if (!grantTask.isSuccessful()
                            || grantTask.getResult() == null) {
                        Log.w(
                                TAG,
                                "Anonymous migration grant failed",
                                grantTask.getException());
                        callback.onFailure(
                                "The guest score could not be prepared for account linking: "
                                        + safeMessage(grantTask.getException()));
                        return;
                    }

                    Map<String, Object> result =
                            stringMap(grantTask.getResult().getData());
                    Object rawGrantId = result.get("grantId");
                    if (!(rawGrantId instanceof String)
                            || ((String) rawGrantId).trim().isEmpty()) {
                        callback.onFailure(
                                "The account migration service returned an invalid grant.");
                        return;
                    }

                    migrationPreferences(context)
                            .edit()
                            .putString(
                                    KEY_PENDING_MIGRATION_GRANT,
                                    (String) rawGrantId)
                            .apply();
                    signInEstablishedAccount(
                            context,
                            initialized,
                            establishedCredential,
                            callback);
                });
    }

    private static void signInEstablishedAccount(
            Context context,
            Services initialized,
            AuthCredential credential,
            IdentityCallback callback) {
        initialized.auth
                .signInWithCredential(credential)
                .addOnCompleteListener(signInTask -> {
                    if (!signInTask.isSuccessful()
                            || initialized.auth.getCurrentUser() == null) {
                        Log.w(
                                TAG,
                                "Established Play Games sign-in failed",
                                signInTask.getException());
                        callback.onFailure(
                                "Firebase could not restore this Play Games account: "
                                        + safeMessage(signInTask.getException()));
                        return;
                    }
                    completePendingMigration(context, initialized, callback);
                });
    }

    private static void completePendingMigration(
            Context context,
            Services initialized,
            IdentityCallback callback) {
        SharedPreferences preferences = migrationPreferences(context);
        String grantId = preferences.getString(
                KEY_PENDING_MIGRATION_GRANT,
                null);
        if (grantId == null) {
            callback.onConnected(
                    initialized.auth.getCurrentUser() == null
                            ? null
                            : initialized.auth.getCurrentUser().getDisplayName());
            return;
        }

        Map<String, Object> request = new HashMap<>();
        request.put("grantId", grantId);
        initialized.functions
                .getHttpsCallable("completeAnonymousAccountMigration")
                .call(request)
                .addOnCompleteListener(migrationTask -> {
                    if (!migrationTask.isSuccessful()) {
                        Log.w(
                                TAG,
                                "Anonymous account migration failed",
                                migrationTask.getException());
                        callback.onFailure(
                                "The guest score is safe, but account migration "
                                        + "must be retried: "
                                        + safeMessage(migrationTask.getException()));
                        return;
                    }
                    preferences.edit()
                            .remove(KEY_PENDING_MIGRATION_GRANT)
                            .apply();
                    callback.onConnected(
                            initialized.auth.getCurrentUser() == null
                                    ? null
                                    : initialized.auth.getCurrentUser().getDisplayName());
                });
    }

    private static void verifyAppCheckAndCallable(
            Services initialized,
            SecureLeaderboardCallback callback) {
        Runnable verifyCallable = () -> {
            Map<String, Object> request = new HashMap<>();
            request.put("period", "all_time");
            initialized.functions
                    .getHttpsCallable("getPlayerRank")
                    .call(request)
                    .addOnCompleteListener(callTask -> {
                        if (!callTask.isSuccessful()) {
                            Exception error = callTask.getException();
                            Log.w(TAG, "Secure leaderboard startup check failed", error);
                            if (error instanceof FirebaseFunctionsException) {
                                FirebaseFunctionsException functionsError =
                                        (FirebaseFunctionsException) error;
                                Log.w(
                                        TAG,
                                        "Callable rejection code="
                                                + functionsError.getCode()
                                                + ", message="
                                                + functionsError.getMessage()
                                                + ", details="
                                                + functionsError.getDetails());
                            }
                            callback.onFailure(callableFailureMessage(error));
                            return;
                        }
                        callback.onReady();
                    });
        };

        if (BuildConfig.FIREBASE_USE_EMULATORS) {
            verifyCallable.run();
            return;
        }

        FirebaseAppCheck.getInstance()
                .getAppCheckToken(true)
                .addOnCompleteListener(appCheckTask -> {
                    if (!appCheckTask.isSuccessful()) {
                        Log.w(TAG, "Firebase App Check verification failed",
                                appCheckTask.getException());
                        callback.onFailure(
                                "This app build was rejected by Firebase App Check. "
                                        + "Verify its App Check registration.");
                        return;
                    }
                    verifyCallable.run();
                });
    }

    private static String callableFailureMessage(Exception error) {
        if (error instanceof FirebaseFunctionsException) {
            FirebaseFunctionsException functionsError =
                    (FirebaseFunctionsException) error;
            if (functionsError.getCode()
                    == FirebaseFunctionsException.Code.UNAUTHENTICATED) {
                return "The leaderboard rejected this identity. "
                        + "Check Firebase Auth and App Check registration.";
            }
            if (functionsError.getCode()
                    == FirebaseFunctionsException.Code.UNAVAILABLE) {
                return "The secure leaderboard is unavailable. Check your connection.";
            }
        }
        return "Secure leaderboard check failed: " + safeMessage(error);
    }

    private static String safeMessage(Exception error) {
        if (error == null || error.getLocalizedMessage() == null
                || error.getLocalizedMessage().trim().isEmpty()) {
            return "unknown error";
        }
        return error.getLocalizedMessage().trim();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stringMap(Object value) {
        if (!(value instanceof Map)) {
            return new HashMap<>();
        }
        return (Map<String, Object>) value;
    }

    private static SharedPreferences migrationPreferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized Services getServices(Context context) {
        if (services != null) {
            return services;
        }
        if (!BuildConfig.FIREBASE_CONFIGURED && !BuildConfig.FIREBASE_USE_EMULATORS) {
            Log.i(TAG, "Firebase config absent");
            return null;
        }

        FirebaseApp app = initializeApp(context.getApplicationContext());
        if (app == null) {
            return null;
        }

        FirebaseAuth auth = FirebaseAuth.getInstance(app);

        if (BuildConfig.FIREBASE_USE_EMULATORS) {
            FirebaseFunctions functions =
                    FirebaseFunctions.getInstance(app, FUNCTIONS_REGION);
            auth.useEmulator("10.0.2.2", 9099);
            functions.useEmulator("10.0.2.2", 5001);
            Log.i(TAG, "Leaderboard connected to local Firebase emulators");
            services = new Services(auth, functions);
        } else {
            // Install App Check before constructing Functions so its context
            // provider can attach the accepted attestation token on the first
            // callable request. Use the same explicit FirebaseApp as Auth.
            AppCheckInitializer.initialize();
            services = new Services(
                    auth,
                    FirebaseFunctions.getInstance(app, FUNCTIONS_REGION));
        }

        return services;
    }

    private static FirebaseApp initializeApp(Context context) {
        if (!FirebaseApp.getApps(context).isEmpty()) {
            return FirebaseApp.getInstance();
        }

        if (BuildConfig.FIREBASE_USE_EMULATORS && !BuildConfig.FIREBASE_CONFIGURED) {
            FirebaseOptions options = new FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:demo-invaders")
                    // Shape-valid placeholder used only by the local Auth emulator.
                    .setApiKey("AIzaSyAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
                    .setProjectId("demo-invaders")
                    .build();
            return FirebaseApp.initializeApp(context, options);
        }

        return FirebaseApp.initializeApp(context);
    }

    private static final class Services {
        final FirebaseAuth auth;
        final FirebaseFunctions functions;

        Services(FirebaseAuth auth, FirebaseFunctions functions) {
            this.auth = auth;
            this.functions = functions;
        }
    }
}
