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

    interface CallsignCallback {
        void onSaved(String callsign);
        void onError(String message);
    }

    void load(Period period, LoadCallback callback);

    void submitScore(long score, SubmitCallback callback);

    String getCallsign();

    void updateCallsign(String callsign, CallsignCallback callback);
}
