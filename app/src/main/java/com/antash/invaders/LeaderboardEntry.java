package com.antash.invaders;

final class LeaderboardEntry {
    final int rank;
    final String playerName;
    final int level;
    final long score;
    final boolean currentPlayer;

    LeaderboardEntry(int rank, String playerName, int level, long score, boolean currentPlayer) {
        this.rank = rank;
        this.playerName = playerName;
        this.level = level;
        this.score = score;
        this.currentPlayer = currentPlayer;
    }
}
