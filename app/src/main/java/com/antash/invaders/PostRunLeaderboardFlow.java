package com.antash.invaders;

/**
 * Orders the terminal-run leaderboard flow independently of Android UI classes
 * so the immediate-open and submission-result behavior can be unit tested.
 */
final class PostRunLeaderboardFlow {

    interface Display {
        void showSubmissionPending(ScoreSubmission submission);

        void showSubmissionComplete(
                ScoreSubmission submission,
                long acceptedBestScore);

        void showSubmissionQueued(
                ScoreSubmission submission,
                String message);
    }

    private final LeaderboardRepository repository;
    private final Display display;

    PostRunLeaderboardFlow(
            LeaderboardRepository repository,
            Display display) {
        this.repository = repository;
        this.display = display;
    }

    void onRunCompleted(long score, int level, long durationMs) {
        ScoreSubmission submission =
                ScoreSubmission.finishedRun(score, level, durationMs);

        // Opening first guarantees that Firebase, authentication, and network
        // latency can never delay the completed-run screen.
        display.showSubmissionPending(submission);
        repository.submitScore(
                submission,
                new LeaderboardRepository.SubmitCallback() {
                    @Override
                    public void onSubmitted(long acceptedBestScore) {
                        display.showSubmissionComplete(
                                submission,
                                acceptedBestScore);
                    }

                    @Override
                    public void onError(String message) {
                        display.showSubmissionQueued(submission, message);
                    }
                });
    }
}
