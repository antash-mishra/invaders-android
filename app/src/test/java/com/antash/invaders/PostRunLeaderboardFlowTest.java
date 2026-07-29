package com.antash.invaders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PostRunLeaderboardFlowTest {

    @Test
    public void completedRunOpensPendingScreenBeforeSubmissionStarts() {
        RecordingDisplay display = new RecordingDisplay();
        FakeRepository repository = new FakeRepository(display.events);
        PostRunLeaderboardFlow flow =
                new PostRunLeaderboardFlow(repository, display);

        flow.onRunCompleted(4_250L, 7, 93_000L);

        assertEquals(Arrays.asList("pending", "submit"), display.events);
        assertSame(display.submission, repository.submission);
        assertEquals(4_250L, repository.submission.score);
        assertEquals(7, repository.submission.level);
        assertEquals(93_000L, repository.submission.durationMs);
    }

    @Test
    public void successfulSubmissionUpdatesTheSameCompletedRun() {
        RecordingDisplay display = new RecordingDisplay();
        FakeRepository repository = new FakeRepository(display.events);
        PostRunLeaderboardFlow flow =
                new PostRunLeaderboardFlow(repository, display);

        flow.onRunCompleted(4_250L, 7, 93_000L);
        repository.callback.onSubmitted(5_000L);

        assertEquals(
                Arrays.asList("pending", "submit", "complete"),
                display.events);
        assertSame(display.submission, display.completedSubmission);
        assertEquals(5_000L, display.acceptedBestScore);
    }

    @Test
    public void failedSubmissionLeavesTheSameRunQueued() {
        RecordingDisplay display = new RecordingDisplay();
        FakeRepository repository = new FakeRepository(display.events);
        PostRunLeaderboardFlow flow =
                new PostRunLeaderboardFlow(repository, display);

        flow.onRunCompleted(4_250L, 7, 93_000L);
        repository.callback.onError("UPLINK OFFLINE");

        assertEquals(
                Arrays.asList("pending", "submit", "queued"),
                display.events);
        assertSame(display.submission, display.queuedSubmission);
        assertEquals("UPLINK OFFLINE", display.errorMessage);
    }

    private static final class RecordingDisplay
            implements PostRunLeaderboardFlow.Display {
        final List<String> events = new ArrayList<>();
        ScoreSubmission submission;
        ScoreSubmission completedSubmission;
        ScoreSubmission queuedSubmission;
        long acceptedBestScore;
        String errorMessage;

        @Override
        public void showSubmissionPending(ScoreSubmission submission) {
            this.submission = submission;
            events.add("pending");
        }

        @Override
        public void showSubmissionComplete(
                ScoreSubmission submission,
                long acceptedBestScore) {
            completedSubmission = submission;
            this.acceptedBestScore = acceptedBestScore;
            events.add("complete");
        }

        @Override
        public void showSubmissionQueued(
                ScoreSubmission submission,
                String message) {
            queuedSubmission = submission;
            errorMessage = message;
            events.add("queued");
        }
    }

    private static final class FakeRepository
            implements LeaderboardRepository {
        private final List<String> events;
        ScoreSubmission submission;
        SubmitCallback callback;

        FakeRepository(List<String> events) {
            this.events = events;
        }

        @Override
        public void load(Period period, LoadCallback callback) {
            throw new AssertionError("load should not be called by the flow");
        }

        @Override
        public void submitScore(
                ScoreSubmission submission,
                SubmitCallback callback) {
            this.submission = submission;
            this.callback = callback;
            events.add("submit");
        }

        @Override
        public String getPlayerName() {
            return "TEST PILOT";
        }

        @Override
        public boolean hasStableIdentity() {
            return true;
        }

        @Override
        public void updatePlayerName(
                String playerName,
                PlayerNameCallback callback) {
            throw new AssertionError(
                    "identity should not be resolved after a completed run");
        }
    }
}
