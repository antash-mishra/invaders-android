package com.antash.invaders;

import java.util.Collections;
import java.util.List;

final class LeaderboardSnapshot {
    final List<LeaderboardEntry> leaders;
    final LeaderboardEntry currentPlayer;
    final String status;
    final boolean cached;

    LeaderboardSnapshot(
            List<LeaderboardEntry> leaders,
            LeaderboardEntry currentPlayer,
            String status,
            boolean cached) {
        this.leaders = Collections.unmodifiableList(leaders);
        this.currentPlayer = currentPlayer;
        this.status = status;
        this.cached = cached;
    }
}
