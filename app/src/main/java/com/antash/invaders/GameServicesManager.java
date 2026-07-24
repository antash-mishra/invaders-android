package com.antash.invaders;

import android.app.Activity;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.gms.games.GamesSignInClient;
import com.google.android.gms.games.LeaderboardsClient;
import com.google.android.gms.games.PlayGames;
import com.google.android.gms.games.PlayGamesSdk;
import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.common.api.ApiException;

/**
 * Helper class for Google Play Games Services v2 integration
 */
public class GameServicesManager {
    private static final String TAG = "GameServicesManager";
    private static final String LEADERBOARD_ID = "CgkIp7qi7ZUKEAIQAw";
    private static final int RC_SIGN_IN = 9001;
    
    private Activity activity;
    private boolean isSignedIn = false;
    
    public GameServicesManager(Activity activity) {
        this.activity = activity;
        // Initialize Play Games SDK
        PlayGamesSdk.initialize(activity);
    }
    
    /**
     * Check if user is authenticated and update sign-in status
     */
    public void checkSignInStatus() {
        GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
        
        Log.d(TAG, "Checking sign-in status...");
        
        gamesSignInClient.isAuthenticated().addOnCompleteListener(new OnCompleteListener<com.google.android.gms.games.AuthenticationResult>() {
            @Override
            public void onComplete(@NonNull Task<com.google.android.gms.games.AuthenticationResult> task) {
                if (task.isSuccessful()) {
                    boolean wasSignedIn = isSignedIn;
                    isSignedIn = task.getResult().isAuthenticated();
                    
                    if (isSignedIn) {
                        Log.d(TAG, "User is signed in to Play Games Services");
                        if (!wasSignedIn) {
                            // First time sign-in
                            onSignInSucceeded();
                        } else {
                            // User was already signed in (e.g., reopening the app)
                            onSignInRestored();
                        }
                    } else {
                        Log.d(TAG, "User is not signed in to Play Games Services – starting sign-in flow");
                        startSignInIntent();
                    }
                } else {
                    Exception exception = task.getException();
                    Log.e(TAG, "Failed to check authentication status", exception);
                    
                    // Handle specific authentication errors
                    if (exception instanceof com.google.android.gms.common.api.ApiException) {
                        int statusCode = ((com.google.android.gms.common.api.ApiException) exception).getStatusCode();
                        Log.e(TAG, "Authentication check failed with status code: " + statusCode);
                        
                        switch (statusCode) {
                            case 1: // CANCELED
                                Log.w(TAG, "Authentication check was canceled by user");
                                break;
                            case 2: // INTERNAL_ERROR
                                Log.e(TAG, "Internal error during authentication check");
                                break;
                            case 3: // INVALID_ACCOUNT
                                Log.e(TAG, "Invalid account - user needs to sign in again");
                                break;
                            case 4: // SIGN_IN_REQUIRED
                                Log.w(TAG, "Sign-in required - starting sign-in flow");
                                startSignInIntent();
                                return;
                            case 7: // NETWORK_ERROR
                                Log.e(TAG, "Network error during authentication check");
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Network error - check connection", Toast.LENGTH_LONG).show()
                                    );
                                }
                                break;
                            case 8: // TIMEOUT
                                Log.e(TAG, "Authentication check timed out");
                                break;
                            default:
                                Log.e(TAG, "Unknown authentication error: " + statusCode);
                                break;
                        }
                    }
                    
                    isSignedIn = false;
                    // Only attempt sign-in for certain error types
                    if (exception instanceof com.google.android.gms.common.api.ApiException) {
                        int statusCode = ((com.google.android.gms.common.api.ApiException) exception).getStatusCode();
                        if (statusCode == 4 || statusCode == 3) { // SIGN_IN_REQUIRED or INVALID_ACCOUNT
                            startSignInIntent();
                        }
                    }
                }
            }
        });
    }
    
    /**
     * Initiates the Play Games sign-in flow (v2 API). This will display the Google
     * Play Games sign-in UI if required and delivers the result via the returned
     * Task – not through onActivityResult.
     */
    public void startSignInIntent() {
        if (!isSignedIn) {
            GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
            gamesSignInClient.signIn().addOnCompleteListener(new OnCompleteListener<com.google.android.gms.games.AuthenticationResult>() {
                @Override
                public void onComplete(@NonNull Task<com.google.android.gms.games.AuthenticationResult> task) {
                    if (task.isSuccessful() && task.getResult().isAuthenticated()) {
                        isSignedIn = true;
                        onSignInSucceeded();
                    } else {
                        isSignedIn = false;
                        Exception e = task.getException();
                        Log.e(TAG, "Interactive sign-in failed", e);
                        onSignInFailed();
                    }
                }
            });
        }
    }
    
    /**
     * Handle the result of sign-in intent
     */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == RC_SIGN_IN) {
            // Re-check authentication status after sign-in attempt
            checkSignInStatus();
        }
    }
    
    /**
     * Submit a score and log the exact Play Games status code.
     * This helps diagnose why scores are missing in release builds.
     * Now includes authentication verification and retry logic.
     */
    public void submitScore(long score) {
        // Always verify authentication status before attempting score submission
        verifyAuthenticationAndSubmitScore(score);
    }
    
    /**
     * Verify authentication status and submit score, with retry on auth failure
     */
    private void verifyAuthenticationAndSubmitScore(long score) {
        GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
        
        gamesSignInClient.isAuthenticated().addOnCompleteListener(task -> {
            if (task.isSuccessful() && task.getResult().isAuthenticated()) {
                // User is authenticated, proceed with score submission
                isSignedIn = true;
                submitScoreImmediate(score);
            } else {
                // User is not authenticated, attempt silent sign-in first
                Log.w(TAG, "User not authenticated for score submission, attempting silent sign-in");
                isSignedIn = false;
                attemptSilentSignInAndSubmitScore(score);
            }
        });
    }
    
    /**
     * Attempt silent sign-in and then submit score
     */
    private void attemptSilentSignInAndSubmitScore(long score) {
        GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
        
        gamesSignInClient.signIn().addOnCompleteListener(task -> {
            if (task.isSuccessful() && task.getResult().isAuthenticated()) {
                isSignedIn = true;
                Log.i(TAG, "Silent sign-in successful, now submitting score");
                submitScoreImmediate(score);
            } else {
                isSignedIn = false;
                Log.e(TAG, "Silent sign-in failed, cannot submit score: " + score);
                // Optionally show a message to user about needing to sign in manually
                if (activity != null) {
                    activity.runOnUiThread(() -> 
                        Toast.makeText(activity, "Please sign in to submit scores", Toast.LENGTH_SHORT).show()
                    );
                }
            }
        });
    }
    
    /**
     * Actually submit the score after authentication is verified
     */
      void submitScoreImmediate(long score) {
        LeaderboardsClient leaderboardsClient = PlayGames.getLeaderboardsClient(activity);

        // Log the attempt for debugging
        Log.i(TAG, "Attempting to submit score: " + score + " for user");

        // submitScoreImmediate returns a Task whose status we can inspect
        leaderboardsClient.submitScoreImmediate(LEADERBOARD_ID, score)
            .addOnCompleteListener(task -> {
                if (task.isSuccessful()) {
                    Log.i(TAG, "✔ Score accepted by server: " + score);
                    // Show success feedback to user
                    // if (activity != null) {
                    //     activity.runOnUiThread(() -> 
                    //         Toast.makeText(activity, "Score submitted: " + score, Toast.LENGTH_SHORT).show()
                    //     );
                    // }
                } else {
                    Exception e = task.getException();
                    if (e instanceof ApiException) {
                        int status = ((ApiException) e).getStatusCode();
                        Log.e(TAG, "✖ Score rejected – status code: " + status + " for score: " + score, e);
                        
                        // Handle specific error codes
                        switch (status) {
                            case 26502: // CLIENT_RECONNECT_REQUIRED
                                Log.i(TAG, "Client reconnect required, attempting reconnection");
                                // Don't mark as signed out, just retry with fresh connection
                                attemptSilentSignInAndSubmitScore(score);
                                break;
                            case 26506: // NETWORK_ERROR_OPERATION_FAILED
                                Log.e(TAG, "Authentication expired, attempting re-authentication");
                                isSignedIn = false; // Mark as signed out
                                // Try one more time with re-authentication
                                attemptSilentSignInAndSubmitScore(score);
                                break;
                            case 4: // SIGN_IN_REQUIRED
                                Log.e(TAG, "Sign-in required for score submission");
                                isSignedIn = false;
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Please sign in to submit scores", Toast.LENGTH_LONG).show()
                                    );
                                }
                                break;
                            case 26501: // DEVELOPER_ERROR
                                Log.e(TAG, "Developer error - check leaderboard ID and app configuration");
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Leaderboard configuration error", Toast.LENGTH_LONG).show()
                                    );
                                }
                                break;
                            case 26503: // NETWORK_ERROR_NO_DATA
                                Log.e(TAG, "Network error - no data connection");
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Network error - check connection", Toast.LENGTH_LONG).show()
                                    );
                                }
                                break;
                            case 26504: // NETWORK_ERROR_STALE_DATA
                                Log.e(TAG, "Network error - stale data");
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Network error - retrying...", Toast.LENGTH_SHORT).show()
                                    );
                                }
                                // Retry after a short delay
                                new android.os.Handler().postDelayed(() -> {
                                    attemptSilentSignInAndSubmitScore(score);
                                }, 2000);
                                break;
                            default:
                                Log.e(TAG, "Score submission failed with unknown status: " + status);
                                if (activity != null) {
                                    activity.runOnUiThread(() -> 
                                        Toast.makeText(activity, "Score submission failed (code: " + status + ")", Toast.LENGTH_LONG).show()
                                    );
                                }
                                break;
                        }
                    } else {
                        Log.e(TAG, "✖ Score rejected – unknown error for score: " + score, e);
                        if (activity != null) {
                            activity.runOnUiThread(() -> 
                                Toast.makeText(activity, "Score submission failed", Toast.LENGTH_LONG).show()
                            );
                        }
                    }
                }
            });
    }
    
    /**
     * Show the leaderboard UI
     */
    public void showLeaderboard() {
        if (isSignedIn) {
            LeaderboardsClient leaderboardsClient = PlayGames.getLeaderboardsClient(activity);
            leaderboardsClient.getLeaderboardIntent(LEADERBOARD_ID)
                .addOnCompleteListener(new OnCompleteListener<Intent>() {
                    @Override
                    public void onComplete(@NonNull Task<Intent> task) {
                        if (task.isSuccessful()) {
                            Intent intent = task.getResult();
                            activity.startActivityForResult(intent, 5001);
                        } else {
                            Log.e(TAG, "Failed to get leaderboard intent", task.getException());
                        }
                    }
                });
        } else {
            Log.w(TAG, "Cannot show leaderboard - user not signed in");
        }
    }
    
    /**
     * Check if user is currently signed in
     */
    public boolean isSignedIn() {
        return isSignedIn;
    }
    
    /**
     * Refresh authentication status - call this periodically or when resuming the app
     */
    public void refreshAuthenticationStatus() {
        GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
        
        gamesSignInClient.isAuthenticated().addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                boolean wasSignedIn = isSignedIn;
                isSignedIn = task.getResult().isAuthenticated();
                
                if (wasSignedIn && !isSignedIn) {
                    Log.w(TAG, "User authentication status changed from signed-in to signed-out");
                    // User was signed out, show appropriate message
                    if (activity != null) {
                        activity.runOnUiThread(() -> 
                            Toast.makeText(activity, "Signed out from Google Play Games", Toast.LENGTH_SHORT).show()
                        );
                    }
                } else if (!wasSignedIn && isSignedIn) {
                    Log.i(TAG, "User authentication status changed from signed-out to signed-in");
                    // User signed in, restore game view
                    onSignInSucceeded();
                } else if (wasSignedIn && isSignedIn) {
                    Log.d(TAG, "User authentication status maintained as signed-in");
                    // User is still signed in, ensure game view is shown
                    if (activity instanceof MainActivity) {
                        activity.runOnUiThread(() -> {
                            MainActivity mainActivity = (MainActivity) activity;
                            if (mainActivity.getCurrentContentView() == R.layout.activity_main) {
                                // Still showing placeholder layout, restore game view
                                mainActivity.startGame();
                            }
                        });
                    }
                }
            } else {
                Log.e(TAG, "Failed to refresh authentication status", task.getException());
                isSignedIn = false;
            }
        });
    }
    
    /**
     * Proactively refresh the Google Play Games connection to prevent CLIENT_RECONNECT_REQUIRED errors
     * Call this when the app resumes or before important operations
     */
    public void refreshConnection() {
        if (isSignedIn) {
            GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
            // Performing a lightweight operation to refresh the connection
            gamesSignInClient.isAuthenticated().addOnCompleteListener(task -> {
                if (task.isSuccessful() && task.getResult().isAuthenticated()) {
                    Log.d(TAG, "Connection refreshed successfully");
                } else {
                    Log.w(TAG, "Connection refresh failed, may need re-authentication");
                    isSignedIn = false;
                }
            });
        }
    }
    
    /**
     * Sign out the user from Google Play Games
     */
    // public void signOut() {
    //     if (isSignedIn) {
    //         GamesSignInClient gamesSignInClient = PlayGames.getGamesSignInClient(activity);
    //         gamesSignInClient.signOut().addOnCompleteListener(new OnCompleteListener<Void>() {
    //             @Override
    //             public void onComplete(@NonNull Task<Void> task) {
    //                 isSignedIn = false;
    //                 Log.d(TAG, "User signed out from Play Games Services");
    //                 Toast.makeText(activity, "Signed out from Google Play Games", Toast.LENGTH_SHORT).show();
    //             }
    //         });
    //     }
    // }
    
    /**
     * Called when sign-in succeeds
     */
    private void onSignInSucceeded() {
        Log.d(TAG, "Sign-in succeeded");
        // Let Google Play Games show its default welcome toast
        // Notify the activity so it can show the game view
        if (activity instanceof MainActivity) {
            activity.runOnUiThread(() -> ((MainActivity) activity).startGame());
        }
    }
    
    /**
     * Called when sign-in is restored (e.g., app re-opened and user was already signed in)
     */
    private void onSignInRestored() {
        Log.d(TAG, "Sign-in restored (app re-opened and user was already signed in)");
        // Let Google Play Games show its default welcome toast
        // Notify the activity so it can show the game view
        if (activity instanceof MainActivity) {
            Log.d(TAG, "Calling startGame() to restore game view");
            activity.runOnUiThread(() -> {
                Log.d(TAG, "Executing startGame() on UI thread");
                ((MainActivity) activity).startGame();
            });
        } else {
            Log.e(TAG, "Activity is not MainActivity, cannot restore game view");
        }
    }
    
    /**
     * Called when sign-in fails
     */
    private void onSignInFailed() {
        Log.d(TAG, "Sign-in failed or user not signed in");
        Toast.makeText(activity, "Playing as Guest", Toast.LENGTH_SHORT).show();
        // Start the game anyhow so the user isn't stuck on the placeholder layout
        if (activity instanceof MainActivity) {
            activity.runOnUiThread(() -> ((MainActivity) activity).startGame());
        }
    }

    /**
     * Force refresh the game state - call this when there are issues with game view restoration
     */
    public void forceRefreshGameState() {
        if (isSignedIn) {
            Log.i(TAG, "Force refreshing game state for signed-in user");
            if (activity instanceof MainActivity) {
                activity.runOnUiThread(() -> {
                    MainActivity mainActivity = (MainActivity) activity;
                    mainActivity.startGame();
                });
            }
        } else {
            Log.w(TAG, "Cannot force refresh game state - user not signed in");
        }
    }
    
    /**
     * Validate that the leaderboard is accessible and score submission is working
     * Call this method to test the leaderboard configuration
     */
    public void validateLeaderboardAccess() {
        if (!isSignedIn) {
            Log.w(TAG, "Cannot validate leaderboard - user not signed in");
            return;
        }
        
        LeaderboardsClient leaderboardsClient = PlayGames.getLeaderboardsClient(activity);
        
        // Test leaderboard access
        leaderboardsClient.getLeaderboardIntent(LEADERBOARD_ID)
            .addOnCompleteListener(task -> {
                if (task.isSuccessful()) {
                    Log.i(TAG, "✅ Leaderboard access validated successfully");
                    if (activity != null) {
                        activity.runOnUiThread(() -> 
                            Toast.makeText(activity, "Leaderboard access OK", Toast.LENGTH_SHORT).show()
                        );
                    }
                } else {
                    Log.e(TAG, "❌ Leaderboard access failed", task.getException());
                    if (activity != null) {
                        activity.runOnUiThread(() -> 
                            Toast.makeText(activity, "Leaderboard access failed", Toast.LENGTH_LONG).show()
                        );
                    }
                }
            });
    }
    
    /**
     * Test score submission with a dummy score to validate the system
     * Call this method to test if score submission is working
     */
    public void testScoreSubmission() {
        if (!isSignedIn) {
            Log.w(TAG, "Cannot test score submission - user not signed in");
            return;
        }
        
        Log.i(TAG, "Testing score submission with dummy score");
        submitScore(999); // Submit a test score
    }
} 