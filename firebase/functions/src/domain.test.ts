import assert from "node:assert/strict";
import test from "node:test";

import {
  DomainError,
  isoWeekId,
  normalizePlayerName,
  selectStrongerEntry,
  shouldReplaceBest,
  validatePageSize,
  validatePeriod,
  validateScoreSubmission,
} from "./domain.js";

test("normalizes valid player names", () => {
  assert.equal(normalizePlayerName("  Nova  99 "), "Nova 99");
  assert.equal(normalizePlayerName("Pixel_Pilot"), "Pixel_Pilot");
  assert.equal(normalizePlayerName("宇宙 Pilot"), "宇宙 Pilot");
});

test("rejects malformed and reserved player names", () => {
  assert.throws(() => normalizePlayerName("x"), DomainError);
  assert.throws(() => normalizePlayerName("admin"), DomainError);
  assert.throws(() => normalizePlayerName("shitpilot"), DomainError);
  assert.throws(() => normalizePlayerName("name\u0000"), DomainError);
});

test("accepts a complete valid score submission", () => {
  assert.deepEqual(validateScoreSubmission({
    runId: "c6c540bc-9c5b-4f08-a761-164495979ee8",
    score: 98_240,
    level: 10,
    durationMs: 442_000,
    appVersion: "1.1.0-debug",
  }), {
    runId: "c6c540bc-9c5b-4f08-a761-164495979ee8",
    score: 98_240,
    level: 10,
    durationMs: 442_000,
    appVersion: "1.1.0-debug",
  });
});

test("rejects malformed, negative, fractional, and implausible run fields", () => {
  const valid = {
    runId: "c6c540bc-9c5b-4f08-a761-164495979ee8",
    score: 100,
    level: 1,
    durationMs: 10_000,
    appVersion: "1.0",
  };

  assert.throws(
    () => validateScoreSubmission({...valid, runId: "short"}),
    DomainError,
  );
  assert.throws(
    () => validateScoreSubmission({...valid, score: -1}),
    DomainError,
  );
  assert.throws(
    () => validateScoreSubmission({...valid, score: 1.5}),
    DomainError,
  );
  assert.throws(
    () => validateScoreSubmission({...valid, level: 0}),
    DomainError,
  );
  assert.throws(
    () => validateScoreSubmission({...valid, durationMs: 500}),
    DomainError,
  );
});

test("uses ISO week-year boundaries in UTC", () => {
  assert.equal(isoWeekId(new Date("2025-12-29T12:00:00Z")), "2026-W01");
  assert.equal(isoWeekId(new Date("2026-01-04T23:59:59Z")), "2026-W01");
  assert.equal(isoWeekId(new Date("2026-01-05T00:00:00Z")), "2026-W02");
});

test("replaces only improved scores or a higher level on a tie", () => {
  assert.equal(shouldReplaceBest(undefined, undefined, 10, 1), true);
  assert.equal(shouldReplaceBest(100, 3, 101, 1), true);
  assert.equal(shouldReplaceBest(100, 3, 100, 4), true);
  assert.equal(shouldReplaceBest(100, 3, 100, 2), false);
  assert.equal(shouldReplaceBest(100, 3, 99, 9), false);
});

test("selects the stronger migration entry and keeps target on a full tie", () => {
  const target = {bestScore: 100, highestLevel: 3, runId: "target"};
  const higherScore = {bestScore: 101, highestLevel: 1, runId: "source-score"};
  const higherLevel = {bestScore: 100, highestLevel: 4, runId: "source-level"};
  const tie = {bestScore: 100, highestLevel: 3, runId: "source-tie"};

  assert.equal(selectStrongerEntry(target, higherScore), higherScore);
  assert.equal(selectStrongerEntry(target, higherLevel), higherLevel);
  assert.equal(selectStrongerEntry(target, tie), target);
  assert.equal(selectStrongerEntry(undefined, higherScore), higherScore);
  assert.equal(selectStrongerEntry(target, undefined), target);
});

test("validates leaderboard period and bounded page size", () => {
  assert.equal(validatePeriod("all_time"), "all_time");
  assert.equal(validatePeriod("this_week"), "this_week");
  assert.equal(validatePageSize(undefined), 25);
  assert.equal(validatePageSize(50), 50);
  assert.throws(() => validatePeriod("friends"), DomainError);
  assert.throws(() => validatePageSize(51), DomainError);
});
