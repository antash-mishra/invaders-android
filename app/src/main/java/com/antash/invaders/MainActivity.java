package com.antash.invaders;

import androidx.appcompat.app.AppCompatActivity;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Hosts the startup identity gate, native OpenGL game, and Android UI overlays.
 */
public class MainActivity extends AppCompatActivity {
    private static final long STARTUP_TIMEOUT_MS = 30_000L;
    private static final long MINIMUM_SPLASH_MS = 1_400L;
    private static final long READY_HOLD_MS = 220L;

    static {
        System.loadLibrary("invaders");
    }

    private final Handler startupHandler = new Handler(Looper.getMainLooper());
    private FrameLayout gameRoot;
    private GLGameView glGameView;
    private LeaderboardRepository leaderboardRepository;
    private LeaderboardMenuView leaderboardMenu;
    private PostRunLeaderboardFlow postRunLeaderboardFlow;
    private PlayGamesPlayerIdentity playerIdentity;
    private StartupSplashView startupSplash;
    private int authenticationAttempt;
    private boolean firebaseAccountReady;
    private boolean playGamesReady;
    private boolean stableIdentityReady;
    private boolean identityConnectionStarted;
    private boolean secureCheckStarted;
    private boolean secureLeaderboardReady;
    private boolean startupFinished;
    private long splashAttemptStartedAtMs;
    private String playGamesPlayerName;
    private PlayGamesPlayerIdentity.VerifiedIdentity verifiedPlayGamesIdentity;
    private String firebaseFailure;
    private String playGamesFailure;
    private String secureLeaderboardFailure;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        enableImmersiveMode();

        gameRoot = findViewById(R.id.game_root);
        playerIdentity = new PlayGamesPlayerIdentity(this);
        nativeSetLeaderboardVisible(true);
        startGame();
        startupSplash = new StartupSplashView(this);
        gameRoot.addView(
                startupSplash,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        beginStartupAuthentication();
    }

    private void beginStartupAuthentication() {
        int attempt = ++authenticationAttempt;
        splashAttemptStartedAtMs = SystemClock.elapsedRealtime();
        firebaseAccountReady = false;
        playGamesReady = false;
        stableIdentityReady = false;
        identityConnectionStarted = false;
        secureCheckStarted = false;
        secureLeaderboardReady = false;
        playGamesPlayerName = null;
        verifiedPlayGamesIdentity = null;
        firebaseFailure = null;
        playGamesFailure = null;
        secureLeaderboardFailure = null;
        startupSplash.reset();

        FirebaseBootstrap.authenticateForStartup(
                this,
                new FirebaseBootstrap.StartupCallback() {
                    @Override
                    public void onFirebaseAccountReady() {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            firebaseAccountReady = true;
                            maybeConnectPlayerIdentity(attempt);
                        });
                    }

                    @Override
                    public void onFailure(
                            FirebaseBootstrap.FailureStage stage,
                            String message) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            if (stage == FirebaseBootstrap.FailureStage.FIREBASE_ACCOUNT) {
                                firebaseFailure = message;
                            } else {
                                secureLeaderboardFailure = message;
                            }
                            showStartupFailures(attempt);
                        });
                    }
                });

        playerIdentity.authenticateForStartup(
                new PlayGamesPlayerIdentity.AuthenticationCallback() {
                    @Override
                    public void onAuthenticated(
                            PlayGamesPlayerIdentity.VerifiedIdentity identity) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            playGamesReady = true;
                            verifiedPlayGamesIdentity = identity;
                            playGamesPlayerName = identity.displayName;
                            maybeConnectPlayerIdentity(attempt);
                        });
                    }

                    @Override
                    public void onFailure(String message) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            // Play Games is an account upgrade, not a gameplay
                            // prerequisite. Continue as a clearly labeled guest.
                            playGamesReady = true;
                            stableIdentityReady = true;
                            playGamesFailure = message;
                            maybeVerifySecureLeaderboard(attempt);
                        });
                    }
                });

        startupHandler.postDelayed(
                () -> {
                    if (!isCurrentAttempt(attempt)) {
                        return;
                    }
                    String timeoutMessage =
                            "This check timed out. Check your connection.";
                    if (!firebaseAccountReady && firebaseFailure == null) {
                        firebaseFailure = timeoutMessage;
                    }
                    if (!playGamesReady && playGamesFailure == null) {
                        playGamesReady = true;
                        stableIdentityReady = true;
                        playGamesFailure = timeoutMessage;
                        maybeVerifySecureLeaderboard(attempt);
                    }
                    if (secureCheckStarted
                            && !secureLeaderboardReady
                            && secureLeaderboardFailure == null) {
                        secureLeaderboardFailure = timeoutMessage;
                    }
                    if (firebaseFailure != null
                            || secureLeaderboardFailure != null) {
                        showStartupFailures(attempt);
                    }
                },
                STARTUP_TIMEOUT_MS);
    }

    private void maybeConnectPlayerIdentity(int attempt) {
        if (!isCurrentAttempt(attempt)
                || !firebaseAccountReady
                || !playGamesReady
                || identityConnectionStarted) {
            return;
        }
        if (stableIdentityReady) {
            maybeVerifySecureLeaderboard(attempt);
            return;
        }
        if (verifiedPlayGamesIdentity == null) {
            stableIdentityReady = true;
            maybeVerifySecureLeaderboard(attempt);
            return;
        }

        identityConnectionStarted = true;
        FirebaseBootstrap.connectPlayGamesIdentity(
                this,
                verifiedPlayGamesIdentity.serverAuthCode,
                new FirebaseBootstrap.IdentityCallback() {
                    @Override
                    public void onConnected(String verifiedPlayerName) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            identityConnectionStarted = false;
                            stableIdentityReady = true;
                            if (verifiedPlayerName != null
                                    && !verifiedPlayerName.trim().isEmpty()) {
                                playGamesPlayerName = verifiedPlayerName.trim();
                            }
                            maybeVerifySecureLeaderboard(attempt);
                        });
                    }

                    @Override
                    public void onFailure(String message) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            // Preserve guest play and the local score queue.
                            // A pending collision grant is retried next launch.
                            identityConnectionStarted = false;
                            stableIdentityReady = true;
                            playGamesFailure = message;
                            maybeVerifySecureLeaderboard(attempt);
                        });
                    }
                });
    }

    private void maybeVerifySecureLeaderboard(int attempt) {
        if (!isCurrentAttempt(attempt)
                || !firebaseAccountReady
                || !stableIdentityReady
                || secureCheckStarted) {
            return;
        }
        secureCheckStarted = true;
        FirebaseBootstrap.verifySecureLeaderboardForStartup(
                this,
                new FirebaseBootstrap.SecureLeaderboardCallback() {
                    @Override
                    public void onReady() {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            secureLeaderboardReady = true;
                            maybeFinishStartup(attempt);
                        });
                    }

                    @Override
                    public void onFailure(String message) {
                        runOnUiThread(() -> {
                            if (!isCurrentAttempt(attempt)) {
                                return;
                            }
                            secureLeaderboardFailure = message;
                            showStartupFailures(attempt);
                        });
                    }
                });
    }

    private boolean isCurrentAttempt(int attempt) {
        return !isFinishing()
                && !isDestroyed()
                && !startupFinished
                && attempt == authenticationAttempt
                && startupSplash != null;
    }

    private void showStartupFailures(int attempt) {
        if (!isCurrentAttempt(attempt)) {
            return;
        }
        startupSplash.showFailure(
                ignored -> beginStartupAuthentication());
    }

    private void maybeFinishStartup(int attempt) {
        if (!isCurrentAttempt(attempt)
                || !firebaseAccountReady
                || !playGamesReady
                || !stableIdentityReady
                || !secureLeaderboardReady) {
            return;
        }

        startupFinished = true;
        startupSplash.showReady();
        long elapsed = SystemClock.elapsedRealtime() - splashAttemptStartedAtMs;
        long remainingSplashTime = Math.max(
                READY_HOLD_MS,
                MINIMUM_SPLASH_MS - elapsed);
        startupHandler.postDelayed(this::openMainMenu, remainingSplashTime);
    }

    private void openMainMenu() {
        if (isFinishing() || isDestroyed()) {
            return;
        }

        leaderboardRepository = FirebaseBootstrap.createRepository(this);
        startGame();
        attachLeaderboardMenu();
        nativeSetLeaderboardVisible(false);
        if (playGamesPlayerName != null) {
            applyPlayerName(playGamesPlayerName);
        }

        StartupSplashView splash = startupSplash;
        if (splash == null) {
            return;
        }
        splash.animate()
                .alpha(0f)
                .setDuration(300L)
                .withEndAction(() -> {
                    gameRoot.removeView(splash);
                    if (startupSplash == splash) {
                        startupSplash = null;
                    }
                })
                .start();
    }

    private void attachLeaderboardMenu() {
        leaderboardMenu = new LeaderboardMenuView(
                this,
                leaderboardRepository,
                new LeaderboardMenuView.Host() {
                    @Override
                    public void onCloseRequested() {
                        hideLeaderboard();
                    }
                });

        gameRoot.addView(
                leaderboardMenu,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        postRunLeaderboardFlow = new PostRunLeaderboardFlow(
                leaderboardRepository,
                new PostRunLeaderboardFlow.Display() {
                    @Override
                    public void showSubmissionPending(ScoreSubmission submission) {
                        if (leaderboardMenu == null) {
                            return;
                        }
                        nativeSetLeaderboardVisible(true);
                        leaderboardMenu.showCompletedRun(submission);
                        enableImmersiveMode();
                    }

                    @Override
                    public void showSubmissionComplete(
                            ScoreSubmission submission,
                            long acceptedBestScore) {
                        if (leaderboardMenu != null) {
                            leaderboardMenu.onRunSubmissionComplete(
                                    submission.runId,
                                    acceptedBestScore);
                        }
                    }

                    @Override
                    public void showSubmissionQueued(
                            ScoreSubmission submission,
                            String message) {
                        if (leaderboardMenu != null) {
                            leaderboardMenu.onRunSubmissionQueued(
                                    submission.runId,
                                    message);
                        }
                    }
                });
    }

    /**
     * JNI callback invoked after a run reaches a terminal state.
     */
    public void onRunCompletedJNI(long score, int level, long durationMs) {
        runOnUiThread(() -> {
            if (postRunLeaderboardFlow != null) {
                postRunLeaderboardFlow.onRunCompleted(score, level, durationMs);
            }
        });
    }

    /**
     * JNI callback invoked by the native menu and game-over leaderboard buttons.
     */
    public void showLeaderboardJNI() {
        runOnUiThread(() -> {
            if (leaderboardMenu != null) {
                nativeSetLeaderboardVisible(true);
                leaderboardMenu.showLeaderboard();
                playerIdentity.resolveWhenLeaderboardOpens(this::applyPlayerName);
                enableImmersiveMode();
            }
        });
    }

    private void applyPlayerName(String playerName) {
        if (leaderboardRepository == null) {
            playGamesPlayerName = playerName;
            return;
        }
        leaderboardRepository.updatePlayerName(
                playerName,
                new LeaderboardRepository.PlayerNameCallback() {
                    @Override
                    public void onSaved(String ignored) {
                        if (leaderboardMenu != null) {
                            leaderboardMenu.onPlayerIdentityChanged();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        // The generated guest identity remains usable offline.
                    }
                });
    }

    private void hideLeaderboard() {
        nativeSetLeaderboardVisible(false);
        if (leaderboardMenu != null) {
            leaderboardMenu.hideLeaderboard();
        }
        enableImmersiveMode();
    }

    /**
     * Kept as a compatibility JNI endpoint while the backend connection is added.
     */
    public void refreshConnectionJNI() {
        // Repositories retry authentication/network work on their next operation.
    }

    public void testLeaderboardAccessJNI() {
        showLeaderboardJNI();
    }

    public void testScoreSubmissionJNI() {
        onRunCompletedJNI(999, 2, 60_000L);
    }

    public void forceRefreshGameStateJNI() {
        runOnUiThread(this::startGame);
    }

    /**
     * Adds the OpenGL surface once and keeps it underneath Android overlays.
     */
    public void startGame() {
        if (glGameView != null) {
            return;
        }

        glGameView = new GLGameView(this);
        gameRoot.addView(
                glGameView,
                0,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (glGameView != null) {
            glGameView.onPause();
            nativeOnPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (glGameView != null) {
            glGameView.onResume();
            nativeOnResume();
        }
        enableImmersiveMode();
    }

    @Override
    protected void onDestroy() {
        authenticationAttempt++;
        startupHandler.removeCallbacksAndMessages(null);
        nativeSetLeaderboardVisible(false);
        startupSplash = null;
        leaderboardMenu = null;
        postRunLeaderboardFlow = null;
        leaderboardRepository = null;
        playerIdentity = null;
        glGameView = null;
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enableImmersiveMode();
        }
    }

    private void enableImmersiveMode() {
        View decorView = getWindow().getDecorView();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN);
        } else {
            decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }

        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    /* ===================== JNI BRIDGE ===================== */
    public native void nativeSetAssetManager(AssetManager mgr);
    public native void nativeOnSurfaceCreated();
    public native void nativeOnSurfaceChanged(int width, int height);
    public native void nativeOnDrawFrame();

    public native void nativeOnTouchDown(float ndcX, float ndcY);
    public native void nativeOnTouchMove(float ndcX, float ndcY);
    public native void nativeOnTouchUp(float ndcX, float ndcY);

    public native void nativeOnPause();
    public native void nativeOnResume();
    public native void nativeSetLeaderboardVisible(boolean visible);

    public native String stringFromJNI();

    public void vibrateJNI(int durationMs) {
        android.os.Vibrator vib =
                (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib == null) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vib.vibrate(android.os.VibrationEffect.createOneShot(
                    durationMs,
                    android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            //noinspection deprecation
            vib.vibrate(durationMs);
        }
    }

    public void forceExit() {
        finish();
        System.exit(0);
    }

    @Override
    public void onBackPressed() {
        if (leaderboardMenu != null && leaderboardMenu.isLeaderboardVisible()) {
            hideLeaderboard();
            return;
        }

        // Keep accidental back gestures from minimizing an active game.
        if (glGameView != null) {
            return;
        }
        super.onBackPressed();
    }
}
