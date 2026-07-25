package com.antash.invaders;

import androidx.appcompat.app.AppCompatActivity;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Hosts the native OpenGL game and Android UI overlays.
 *
 * The game starts immediately and is deliberately independent from leaderboard
 * authentication or network availability.
 */
public class MainActivity extends AppCompatActivity {

    static {
        System.loadLibrary("invaders");
    }

    private FrameLayout gameRoot;
    private GLGameView glGameView;
    private LeaderboardRepository leaderboardRepository;
    private LeaderboardOverlayView leaderboardOverlay;
    private PlayGamesPlayerIdentity playerIdentity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        enableImmersiveMode();

        gameRoot = findViewById(R.id.game_root);
        leaderboardRepository = FirebaseBootstrap.createRepository(this);
        playerIdentity = new PlayGamesPlayerIdentity(this);

        // Gameplay must never wait for sign-in or network state.
        startGame();
        attachLeaderboardOverlay();
    }

    private void attachLeaderboardOverlay() {
        leaderboardOverlay = new LeaderboardOverlayView(
                this,
                leaderboardRepository,
                new LeaderboardOverlayView.Host() {
                    @Override
                    public void onCloseRequested() {
                        hideLeaderboard();
                    }
                });

        gameRoot.addView(
                leaderboardOverlay,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * JNI callback invoked after a run reaches a terminal state.
     */
    public void submitScoreJNI(long score, int level, long durationMs) {
        ScoreSubmission submission =
                ScoreSubmission.finishedRun(score, level, durationMs);
        runOnUiThread(() ->
                leaderboardRepository.submitScore(
                        submission,
                        new LeaderboardRepository.SubmitCallback() {
                            @Override
                            public void onSubmitted(long acceptedBestScore) {
                                if (leaderboardOverlay != null
                                        && leaderboardOverlay.isLeaderboardVisible()) {
                                    leaderboardOverlay.refresh();
                                }
                            }

                            @Override
                            public void onError(String message) {
                                Toast.makeText(
                                        MainActivity.this,
                                        message,
                                        Toast.LENGTH_SHORT).show();
                            }
                        }));
    }

    /**
     * JNI callback invoked by the native menu and game-over leaderboard buttons.
     */
    public void showLeaderboardJNI() {
        runOnUiThread(() -> {
            if (leaderboardOverlay != null) {
                leaderboardOverlay.showLeaderboard();
                playerIdentity.resolveWhenLeaderboardOpens(this::applyPlayerName);
                enableImmersiveMode();
            }
        });
    }

    private void applyPlayerName(String playerName) {
        leaderboardRepository.updatePlayerName(
                playerName,
                new LeaderboardRepository.PlayerNameCallback() {
                    @Override
                    public void onSaved(String ignored) {
                        if (leaderboardOverlay != null) {
                            leaderboardOverlay.onPlayerIdentityChanged();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        // The generated guest identity remains usable offline.
                    }
                });
    }

    private void hideLeaderboard() {
        if (leaderboardOverlay != null) {
            leaderboardOverlay.hideLeaderboard();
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
        submitScoreJNI(999, 2, 60_000L);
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
        leaderboardOverlay = null;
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
        if (leaderboardOverlay != null && leaderboardOverlay.isLeaderboardVisible()) {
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
