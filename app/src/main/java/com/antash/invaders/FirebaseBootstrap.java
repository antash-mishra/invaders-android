package com.antash.invaders;

import android.content.Context;
import android.util.Log;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.functions.FirebaseFunctions;

/**
 * Creates the cloud repository when production configuration or the local
 * emulator flag is present. Normal builds without google-services.json retain
 * the fully functional local mock rather than failing at startup.
 */
final class FirebaseBootstrap {
    private static final String TAG = "InvadersFirebase";
    private static final String FUNCTIONS_REGION = "asia-south1";

    private FirebaseBootstrap() {
    }

    static LeaderboardRepository createRepository(Context context) {
        if (!BuildConfig.FIREBASE_CONFIGURED && !BuildConfig.FIREBASE_USE_EMULATORS) {
            Log.i(TAG, "Firebase config absent; using local leaderboard repository");
            return new MockLeaderboardRepository(context);
        }

        try {
            FirebaseApp app = initializeApp(context);
            if (app == null) {
                Log.w(TAG, "Firebase initialization returned no app; using local repository");
                return new MockLeaderboardRepository(context);
            }

            FirebaseAuth auth = FirebaseAuth.getInstance(app);
            FirebaseFunctions functions = FirebaseFunctions.getInstance(FUNCTIONS_REGION);

            if (BuildConfig.FIREBASE_USE_EMULATORS) {
                auth.useEmulator("10.0.2.2", 9099);
                functions.useEmulator("10.0.2.2", 5001);
                Log.i(TAG, "Leaderboard connected to local Firebase emulators");
            } else {
                AppCheckInitializer.initialize();
            }

            return new FirebaseLeaderboardRepository(context, auth, functions);
        } catch (RuntimeException error) {
            Log.e(TAG, "Firebase unavailable; using local leaderboard repository", error);
            return new MockLeaderboardRepository(context);
        }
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
}
