package com.antash.invaders;

import androidx.appcompat.app.AppCompatActivity;

import android.content.Intent;
import android.os.Bundle;
import android.content.res.AssetManager;
import android.content.Context;
import android.view.View;
import android.view.WindowManager;
import android.os.Build;

// Add Google Play Games
import com.google.android.gms.games.PlayGamesSdk;

public class MainActivity extends AppCompatActivity {

    // Used to load the 'invaders' library on application startup.
    static {
        System.loadLibrary("invaders");
    }

    private GameServicesManager gameServicesManager;
    private GLGameView glGameView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Enable immersive full-screen mode - hide status bar and navigation
        enableImmersiveMode();

        // Initialize Play Games SDK first
        PlayGamesSdk.initialize(this);
        
        // Initialize Play Games sign-in helper
        gameServicesManager = new GameServicesManager(this);
        
        // Check sign-in status when the activity starts
        gameServicesManager.checkSignInStatus();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (gameServicesManager != null) {
            gameServicesManager.onActivityResult(requestCode, resultCode, data);
        }
    }

    /**
     * Get the current content view resource ID
     */
    public int getCurrentContentView() {
        View currentView = findViewById(android.R.id.content);
        if (currentView != null) {
            // Check if we're showing the game view or placeholder layout
            if (currentView instanceof GLGameView) {
                return -1; // Game view is active
            } else {
                return R.layout.activity_main; // Placeholder layout
            }
        }
        return R.layout.activity_main;
    }

    /**
     * JNI method called from C++ to submit score to Play Games
     */
    public void submitScoreJNI(long score) {
        if (gameServicesManager != null) {
            gameServicesManager.submitScore(score);
        }
    }

    /**
     * JNI method called from C++ to show leaderboard
     */
    public void showLeaderboardJNI() {
        if (gameServicesManager != null) {
            gameServicesManager.showLeaderboard();
        }
    }
    
    /**
     * JNI method called from C++ to refresh Google Play Games connection
     * Can be called periodically during long gaming sessions
     */
    public void refreshConnectionJNI() {
        if (gameServicesManager != null) {
            gameServicesManager.refreshConnection();
        }
    }

    /**
     * JNI method called from C++ to test leaderboard access
     * Use this to validate leaderboard configuration
     */
    public void testLeaderboardAccessJNI() {
        if (gameServicesManager != null) {
            gameServicesManager.validateLeaderboardAccess();
        }
    }

    /**
     * JNI method called from C++ to test score submission
     * Use this to validate score submission is working
     */
    public void testScoreSubmissionJNI() {
        if (gameServicesManager != null) {
            gameServicesManager.testScoreSubmission();
        }
    }
    
    /**
     * JNI method called from C++ to force refresh game state
     * Use this when there are issues with game view restoration
     */
    public void forceRefreshGameStateJNI() {
        if (gameServicesManager != null) {
            gameServicesManager.forceRefreshGameState();
        }
    }

    /**
     * Called by {@link GameServicesManager} once the Google Play Games sign-in succeeds.
     * Replaces the current layout with an OpenGL surface backed by the native engine.
     */
    public void startGame() {
        if (glGameView == null) {
            glGameView = new GLGameView(this);
        }
        setContentView(glGameView);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (glGameView != null) {
            glGameView.onPause();
        }
        nativeOnPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (glGameView != null) {
            glGameView.onResume();
        }
        nativeOnResume();
        // Re-enable immersive mode when returning to the game
        enableImmersiveMode();
        
        // Always start sign-in flow when resuming the app
        if (gameServicesManager != null) {
            gameServicesManager.startSignInIntent();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Clean up GameServicesManager
        if (gameServicesManager != null) {
            gameServicesManager = null;
        }
        // Clean up GLGameView
        if (glGameView != null) {
            glGameView = null;
        }
        // Native cleanup is handled by nativeOnDestroy() which is called by GLSurfaceView
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // Re-enable immersive mode when window regains focus
            enableImmersiveMode();
        }
    }

    /**
     * Enables immersive full-screen mode to hide system UI (status bar, navigation bar)
     * for a distraction-free gaming experience.
     */
    private void enableImmersiveMode() {
        View decorView = getWindow().getDecorView();
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // Use immersive sticky mode for Android 4.4+
            decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
            );
        } else {
            // Fallback for older Android versions
            decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            );
        }
        
        // Also set window flags for extra compatibility
        getWindow().setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        );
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

    /**
     * A native method that is implemented by the 'invaders' native library,
     * which is packaged with this application.
     */
    public native String stringFromJNI();

    /**
     * JNI method invoked from native code to trigger a short vibration.
     * @param durationMs duration in milliseconds
     */
    public void vibrateJNI(int durationMs) {
        android.os.Vibrator vib = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib == null) return;

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            vib.vibrate(android.os.VibrationEffect.createOneShot(durationMs,
                    android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            //noinspection deprecation
            vib.vibrate(durationMs);
        }
    }

    /**
     * Forcefully exit the app process. Call from native code after finish() to ensure clean state.
     */
    public void forceExit() {
        finish();
        System.exit(0);
    }

    // ---------------------------------------------------------------------
    // Disable the system BACK gesture / button while the GL game view is
    // on screen so accidental edge-swipes do not minimise the game.
    // ---------------------------------------------------------------------
    @Override
    public void onBackPressed() {
        // If the OpenGL game is active, swallow the back action.
        if (glGameView != null) {
            // Optionally show an in-game pause menu instead. For now we simply
            // ignore the back gesture to prevent unintended minimising.
            return;
        }
        super.onBackPressed();
    }
}