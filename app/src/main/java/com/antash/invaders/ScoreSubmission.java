package com.antash.invaders;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class ScoreSubmission {
    final String runId;
    final long score;
    final int level;
    final long durationMs;
    final String appVersion;

    ScoreSubmission(
            String runId,
            long score,
            int level,
            long durationMs,
            String appVersion) {
        this.runId = runId;
        this.score = score;
        this.level = level;
        this.durationMs = durationMs;
        this.appVersion = appVersion;
    }

    static ScoreSubmission finishedRun(long score, int level, long durationMs) {
        return new ScoreSubmission(
                UUID.randomUUID().toString(),
                score,
                level,
                durationMs,
                BuildConfig.VERSION_NAME);
    }

    Map<String, Object> toCallableData() {
        Map<String, Object> data = new HashMap<>();
        data.put("runId", runId);
        data.put("score", score);
        data.put("level", level);
        data.put("durationMs", durationMs);
        data.put("appVersion", appVersion);
        return data;
    }
}
