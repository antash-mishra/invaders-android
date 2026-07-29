package com.antash.invaders;

interface LeaderboardRepository {

    enum Period {
        ALL_TIME,
        THIS_WEEK
    }

    interface LoadCallback {
        void onLoaded(LeaderboardSnapshot snapshot);
        void onError(String message);
    }

    interface SubmitCallback {
        void onSubmitted(long acceptedBestScore);
        void onError(String message);
    }

    interface PlayerNameCallback {
        void onSaved(String playerName);
        void onError(String message);
    }

    void load(Period period, LoadCallback callback);

    void submitScore(ScoreSubmission submission, SubmitCallback callback);

    String getPlayerName();

    boolean hasStableIdentity();

    void updatePlayerName(String playerName, PlayerNameCallback callback);
}
