import assert from "node:assert/strict";
import test from "node:test";

const PROJECT_ID = "demo-invaders";
const AUTH_HOST =
  process.env.FIREBASE_AUTH_EMULATOR_HOST ?? "127.0.0.1:9099";
const FUNCTIONS_HOST =
  process.env.FUNCTIONS_EMULATOR_HOST ?? "127.0.0.1:5001";
const FIRESTORE_HOST =
  process.env.FIRESTORE_EMULATOR_HOST ?? "127.0.0.1:8080";
const AUTH_URL =
  `http://${AUTH_HOST}/identitytoolkit.googleapis.com/v1`;
const FUNCTIONS_URL =
  `http://${FUNCTIONS_HOST}/${PROJECT_ID}/asia-south1`;
const FIRESTORE_URL =
  `http://${FIRESTORE_HOST}/v1/projects/${PROJECT_ID}` +
  "/databases/(default)/documents";

interface CallableResponse<T> {
  result?: T;
  error?: {
    status: string;
    message: string;
    details?: Record<string, unknown>;
  };
}

test("Firebase emulators enforce the complete leaderboard contract", async () => {
  const pilotOne = await registerAnonymous();
  const pilotTwo = await registerAnonymous();
  const scorePilot = await registerPlayGames("score-player-001");

  const unauthenticated = await callFunction<unknown>(
    "getLeaderboard",
    {period: "all_time"},
  );
  assert.equal(unauthenticated.error?.status, "UNAUTHENTICATED");

  assert.deepEqual(
    await callResult<{playerName: string}>(
      "setPlayerName",
      {playerName: " Nova  99 "},
      pilotOne,
    ),
    {playerName: "Nova 99"},
  );

  assert.deepEqual(
    await callResult<{playerName: string}>(
      "setPlayerName",
      {playerName: "Nova 99"},
      scorePilot,
    ),
    {playerName: "Nova 99"},
  );

  const migrationGrant = await callResult<{
    grantId: string;
    expiresAt: number;
  }>(
    "beginAnonymousAccountMigration",
    {},
    pilotOne,
  );
  assert.match(
    migrationGrant.grantId,
    /^[0-9a-f]{8}-[0-9a-f-]{27}$/i,
  );
  assert.ok(migrationGrant.expiresAt > Date.now());

  const unverifiedMigration = await callFunction(
    "completeAnonymousAccountMigration",
    {grantId: migrationGrant.grantId},
    pilotTwo,
  );
  assert.equal(unverifiedMigration.error?.status, "PERMISSION_DENIED");

  await callResult(
    "setPlayerName",
    {playerName: "Astra X"},
    pilotTwo,
  );

  const run = {
    runId: "run-one-000000000001",
    score: 98_240,
    level: 10,
    durationMs: 442_000,
    appVersion: "1.0-test",
  };
  const anonymousSubmission = await callFunction<ScoreResult>(
    "submitScore",
    run,
    pilotOne,
  );
  assert.equal(anonymousSubmission.error?.status, "PERMISSION_DENIED");

  const accepted = await callResult<ScoreResult>(
    "submitScore",
    run,
    scorePilot,
  );
  assert.equal(accepted.duplicate, false);
  assert.equal(accepted.improved, true);
  assert.equal(accepted.acceptedBestScore, 98_240);

  const duplicate = await callResult<ScoreResult>(
    "submitScore",
    run,
    scorePilot,
  );
  assert.equal(duplicate.duplicate, true);
  assert.equal(duplicate.acceptedBestScore, 98_240);

  const lowerScore = await callResult<ScoreResult>(
    "submitScore",
    {
      ...run,
      runId: "run-one-000000000002",
      score: 1_000,
      level: 2,
    },
    scorePilot,
  );
  assert.equal(lowerScore.improved, false);
  assert.equal(lowerScore.acceptedBestScore, 98_240);

  const leaderboard = await callResult<LeaderboardResult>(
    "getLeaderboard",
    {period: "all_time", limit: 10},
    scorePilot,
  );
  assert.equal(leaderboard.entries.length, 1);
  assert.equal(leaderboard.entries[0]?.playerName, "Nova 99");
  assert.equal(leaderboard.entries[0]?.rank, 1);
  assert.equal(leaderboard.player?.playerName, "Nova 99");
  assert.equal(leaderboard.player?.rank, 1);

  const weekly = await callResult<LeaderboardResult>(
    "getLeaderboard",
    {period: "this_week"},
    scorePilot,
  );
  assert.match(weekly.weekId ?? "", /^\d{4}-W\d{2}$/);
  assert.equal(weekly.player?.bestScore, 98_240);

  const playerRank = await callResult<{
    rank: number;
    entry: LeaderboardEntryResult;
  }>(
    "getPlayerRank",
    {period: "all_time"},
    scorePilot,
  );
  assert.equal(playerRank.rank, 1);
  assert.equal(playerRank.entry.playerName, "Nova 99");

  for (let runNumber = 3; runNumber <= 6; runNumber++) {
    await callResult<ScoreResult>(
      "submitScore",
      {
        ...run,
        runId: `run-one-00000000000${runNumber}`,
        score: runNumber * 10,
        level: 1,
      },
      scorePilot,
    );
  }
  const rateLimited = await callFunction<ScoreResult>(
    "submitScore",
    {
      ...run,
      runId: "run-one-000000000007",
      score: 70,
      level: 1,
    },
    scorePilot,
  );
  assert.equal(rateLimited.error?.status, "RESOURCE_EXHAUSTED");

  const migrationSource = await registerAnonymous();
  const migrationTarget = await registerPlayGames("stable-player-001");
  await callResult(
    "setPlayerName",
    {playerName: "Guest Merge"},
    migrationSource,
  );
  await callResult(
    "setPlayerName",
    {playerName: "Stable Merge"},
    migrationTarget,
  );
  await seedLegacyScore(
    migrationSource,
    "Guest Merge",
    500_000,
    9,
    "migration-source-run-01",
  );
  await callResult<ScoreResult>(
    "submitScore",
    {
      ...run,
      runId: "migration-target-run-01",
      score: 400_000,
      level: 10,
    },
    migrationTarget,
  );

  const mergeGrant = await callResult<{grantId: string}>(
    "beginAnonymousAccountMigration",
    {},
    migrationSource,
  );
  const merged = await callResult<{
    migrated: boolean;
    duplicate: boolean;
    allTimeBestScore: number;
    weeklyBestScore: number;
  }>(
    "completeAnonymousAccountMigration",
    {grantId: mergeGrant.grantId},
    migrationTarget,
  );
  assert.equal(merged.migrated, true);
  assert.equal(merged.duplicate, false);
  assert.equal(merged.allTimeBestScore, 500_000);
  assert.equal(merged.weeklyBestScore, 500_000);

  const mergedAgain = await callResult<{
    migrated: boolean;
    duplicate: boolean;
  }>(
    "completeAnonymousAccountMigration",
    {grantId: mergeGrant.grantId},
    migrationTarget,
  );
  assert.equal(mergedAgain.migrated, false);
  assert.equal(mergedAgain.duplicate, true);

  const mergedLeaderboard = await callResult<LeaderboardResult>(
    "getLeaderboard",
    {period: "all_time", limit: 10},
    migrationTarget,
  );
  assert.equal(mergedLeaderboard.player?.playerName, "Stable Merge");
  assert.equal(mergedLeaderboard.player?.bestScore, 500_000);
  assert.equal(
    mergedLeaderboard.entries.filter(
      (entry) => entry.playerName === "Guest Merge",
    ).length,
    0,
  );

  const directWrite = await fetch(
    `${FIRESTORE_URL}/leaderboards_all_time/hacker`,
    {
      method: "PATCH",
      headers: {"content-type": "application/json"},
      body: JSON.stringify({
        fields: {
          playerName: {stringValue: "HACKER"},
          bestScore: {integerValue: "999999999"},
        },
      }),
    },
  );
  assert.equal(directWrite.status, 403);
});

interface ScoreResult {
  duplicate: boolean;
  acceptedBestScore: number;
  improved: boolean;
  weekId: string;
}

interface LeaderboardEntryResult {
  rank: number;
  playerName: string;
  bestScore: number;
}

interface LeaderboardResult {
  weekId: string | null;
  entries: LeaderboardEntryResult[];
  player: LeaderboardEntryResult | null;
}

async function registerAnonymous(): Promise<string> {
  const response = await fetch(`${AUTH_URL}/accounts:signUp?key=fake-key`, {
    method: "POST",
    headers: {"content-type": "application/json"},
    body: JSON.stringify({returnSecureToken: true}),
  });
  const body = await response.json() as {idToken?: string; error?: unknown};
  assert.equal(response.ok, true, JSON.stringify(body));
  assert.ok(body.idToken);
  return body.idToken;
}

async function registerPlayGames(playerId: string): Promise<string> {
  const postBody = new URLSearchParams({
    providerId: "playgames.google.com",
    id_token: JSON.stringify({
      sub: playerId,
      name: "Verified Pilot",
    }),
  }).toString();
  const response = await fetch(
    `${AUTH_URL}/accounts:signInWithIdp?key=fake-key`,
    {
      method: "POST",
      headers: {"content-type": "application/json"},
      body: JSON.stringify({
        requestUri: "http://localhost",
        postBody,
        returnIdpCredential: true,
        returnSecureToken: true,
      }),
    },
  );
  const body = await response.json() as {idToken?: string; error?: unknown};
  assert.equal(response.ok, true, JSON.stringify(body));
  assert.ok(body.idToken);
  return body.idToken;
}

async function seedLegacyScore(
  token: string,
  playerName: string,
  bestScore: number,
  highestLevel: number,
  runId: string,
): Promise<void> {
  const uid = tokenUid(token);
  const fields = {
    uid: {stringValue: uid},
    playerName: {stringValue: playerName},
    bestScore: {integerValue: String(bestScore)},
    highestLevel: {integerValue: String(highestLevel)},
    runId: {stringValue: runId},
    appVersion: {stringValue: "legacy-test"},
    updatedAt: {timestampValue: new Date().toISOString()},
  };
  await adminWrite(`leaderboards_all_time/${uid}`, fields);
  await adminWrite(
    `leaderboards_weekly/${currentIsoWeekId()}/entries/${uid}`,
    fields,
  );
}

async function adminWrite(
  documentPath: string,
  fields: Record<string, unknown>,
): Promise<void> {
  const response = await fetch(`${FIRESTORE_URL}/${documentPath}`, {
    method: "PATCH",
    headers: {
      authorization: "Bearer owner",
      "content-type": "application/json",
    },
    body: JSON.stringify({fields}),
  });
  const body = await response.text();
  assert.equal(response.ok, true, body);
}

function tokenUid(token: string): string {
  const payload = token.split(".")[1];
  assert.ok(payload);
  const claims = JSON.parse(
    Buffer.from(payload, "base64url").toString("utf8"),
  ) as {sub?: string};
  assert.ok(claims.sub);
  return claims.sub;
}

function currentIsoWeekId(): string {
  const utc = new Date();
  utc.setUTCHours(0, 0, 0, 0);
  const day = utc.getUTCDay() || 7;
  utc.setUTCDate(utc.getUTCDate() + 4 - day);
  const yearStart = new Date(Date.UTC(utc.getUTCFullYear(), 0, 1));
  const week = Math.ceil(
    ((utc.getTime() - yearStart.getTime()) / 86_400_000 + 1) / 7,
  );
  return `${utc.getUTCFullYear()}-W${String(week).padStart(2, "0")}`;
}

async function callResult<T>(
  name: string,
  data: Record<string, unknown>,
  token: string,
): Promise<T> {
  const response = await callFunction<T>(name, data, token);
  assert.equal(response.error, undefined, JSON.stringify(response.error));
  assert.notEqual(response.result, undefined);
  return response.result as T;
}

async function callFunction<T>(
  name: string,
  data: Record<string, unknown>,
  token?: string,
): Promise<CallableResponse<T>> {
  const headers: Record<string, string> = {
    "content-type": "application/json",
  };
  if (token) {
    headers.authorization = `Bearer ${token}`;
  }

  const response = await fetch(`${FUNCTIONS_URL}/${name}`, {
    method: "POST",
    headers,
    body: JSON.stringify({data}),
  });
  return await response.json() as CallableResponse<T>;
}
