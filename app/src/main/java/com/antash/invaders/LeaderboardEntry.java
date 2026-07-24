package com.antash.invaders;

final class LeaderboardEntry {
    final int rank;
    final String callsign;
    final int level;
    final long score;
    final boolean currentPlayer;

    LeaderboardEntry(int rank, String callsign, int level, long score, boolean currentPlayer) {
        this.rank = rank;
        this.callsign = callsign;
        this.level = level;
        this.score = score;
        this.currentPlayer = currentPlayer;
    }
}
