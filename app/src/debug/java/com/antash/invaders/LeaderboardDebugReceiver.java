package com.antash.invaders;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Debug-only hook for restoring a score captured during device testing.
 * Release builds never contain this receiver.
 */
public final class LeaderboardDebugReceiver extends BroadcastReceiver {
    private static final String ACTION_SET_LOCAL_SCORE =
            "com.antash.invaders.debug.SET_LOCAL_SCORE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION_SET_LOCAL_SCORE.equals(intent.getAction())) {
            return;
        }

        long score = intent.getLongExtra("score", -1L);
        int level = intent.getIntExtra("level", -1);
        if (score < 0L || level < 1) {
            return;
        }

        SharedPreferences preferences = context.getSharedPreferences(
                MockLeaderboardRepository.PREFS,
                Context.MODE_PRIVATE);
        preferences.edit()
                .putLong(MockLeaderboardRepository.KEY_BEST_SCORE, score)
                .putInt(MockLeaderboardRepository.KEY_BEST_LEVEL, level)
                .apply();
    }
}
