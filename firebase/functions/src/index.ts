import {initializeApp} from "firebase-admin/app";
import {randomUUID, timingSafeEqual} from "node:crypto";
import {
  DocumentData,
  DocumentReference,
  DocumentSnapshot,
  FieldValue,
  Firestore,
  Timestamp,
  Transaction,
  getFirestore,
} from "firebase-admin/firestore";
import {setGlobalOptions} from "firebase-functions/v2";
import {
  CallableRequest,
  HttpsError,
  onCall,
  onRequest,
} from "firebase-functions/v2/https";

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

initializeApp();
setGlobalOptions({
  region: "asia-south1",
  maxInstances: 20,
  timeoutSeconds: 30,
  memory: "256MiB",
});

const db = getFirestore();
const RATE_WINDOW_MS = 60_000;
const MAX_SUBMISSIONS_PER_WINDOW = 6;
const MIGRATION_GRANT_TTL_MS = 15 * 60_000;
const PLAY_GAMES_PROVIDER = "playgames.google.com";
const GRANT_ID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const CALLABLE_OPTIONS = {
  enforceAppCheck: process.env.FUNCTIONS_EMULATOR !== "true",
  // Gen 2 callable services must be reachable at the Cloud Run IAM layer.
  // Firebase Auth and App Check are validated by the callable runtime below.
  invoker: "public" as const,
};

interface LeaderboardEntry {
  rank: number;
  uid: string;
  playerName: string;
  bestScore: number;
  highestLevel: number;
  updatedAt: number;
}

export const setPlayerName = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const uid = requireUid(request);
    const data = asRecord(request.data);
    const playerName = mapDomainError(
      () => normalizePlayerName(data.playerName),
    );

    await db.runTransaction(async (transaction) => {
      const profileRef = db.collection("players").doc(uid);
      const allTimeRef = db.collection("leaderboards_all_time").doc(uid);
      const weeklyRef = db.collection("leaderboards_weekly")
        .doc(isoWeekId(new Date()))
        .collection("entries")
        .doc(uid);
      const [profile, allTime, weekly] = await Promise.all([
        transaction.get(profileRef),
        transaction.get(allTimeRef),
        transaction.get(weeklyRef),
      ]);

      transaction.set(profileRef, {
        playerName,
        createdAt: profile.exists ?
          profile.get("createdAt") :
          FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});

      if (allTime.exists) {
        transaction.update(allTimeRef, {playerName});
      }
      if (weekly.exists) {
        transaction.update(weeklyRef, {playerName});
      }
    });

    return {playerName};
  },
);

export const submitScore = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const uid = requireUid(request);
    requirePlayGamesIdentity(request);
    const run = mapDomainError(() => validateScoreSubmission(request.data));
    const weekId = isoWeekId(new Date());

    const result = await db.runTransaction(async (transaction) => {
      const runRef = db.collection("submitted_runs")
        .doc(uid)
        .collection("runs")
        .doc(run.runId);
      const existingRun = await transaction.get(runRef);
      if (existingRun.exists) {
        return {
          duplicate: true,
          acceptedBestScore:
            existingRun.get("acceptedBestScore") as number,
          improved: existingRun.get("improved") as boolean,
          weekId: existingRun.get("weekId") as string,
        };
      }

      const profileRef = db.collection("players").doc(uid);
      const allTimeRef = db.collection("leaderboards_all_time").doc(uid);
      const weeklyRef = db.collection("leaderboards_weekly")
        .doc(weekId)
        .collection("entries")
        .doc(uid);
      const rateRef = db.collection("rate_limits").doc(uid);
      const [profile, allTime, weekly, rate] = await Promise.all([
        transaction.get(profileRef),
        transaction.get(allTimeRef),
        transaction.get(weeklyRef),
        transaction.get(rateRef),
      ]);

      const playerName = profile.get("playerName") as string | undefined;
      if (!playerName) {
        throw new HttpsError(
          "failed-precondition",
          "Player identity must be connected before submitting a score.",
          {reason: "PLAYER_NAME_REQUIRED"},
        );
      }

      enforceRateLimit(transaction, rateRef.path, rate);

      const improvedAllTime = shouldReplaceBest(
        allTime.get("bestScore") as number | undefined,
        allTime.get("highestLevel") as number | undefined,
        run.score,
        run.level,
      );
      const improvedWeekly = shouldReplaceBest(
        weekly.get("bestScore") as number | undefined,
        weekly.get("highestLevel") as number | undefined,
        run.score,
        run.level,
      );

      if (improvedAllTime) {
        transaction.set(allTimeRef, entryWrite(uid, playerName, run));
      }
      if (improvedWeekly) {
        transaction.set(weeklyRef, entryWrite(uid, playerName, run));
      }

      const acceptedBestScore = improvedAllTime ?
        run.score :
        allTime.get("bestScore") as number;
      transaction.create(runRef, {
        ...run,
        uid,
        weekId,
        improved: improvedAllTime,
        acceptedBestScore,
        submittedAt: FieldValue.serverTimestamp(),
      });

      return {
        duplicate: false,
        acceptedBestScore,
        improved: improvedAllTime,
        weekId,
      };
    });

    return result;
  },
);

export const beginAnonymousAccountMigration = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const sourceUid = requireUid(request);
    requireAnonymousIdentity(request);

    const grantId = randomUUID();
    const expiresAt = Timestamp.fromMillis(Date.now() + MIGRATION_GRANT_TTL_MS);
    await db.collection("account_migration_grants").doc(grantId).create({
      sourceUid,
      status: "pending",
      createdAt: FieldValue.serverTimestamp(),
      expiresAt,
    });

    return {
      grantId,
      expiresAt: expiresAt.toMillis(),
    };
  },
);

export const completeAnonymousAccountMigration = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const targetUid = requireUid(request);
    requirePlayGamesIdentity(request);
    const data = asRecord(request.data);
    const grantId = data.grantId;
    if (typeof grantId !== "string" || !GRANT_ID_PATTERN.test(grantId)) {
      throw new HttpsError(
        "invalid-argument",
        "Migration grant ID is malformed.",
      );
    }

    const weekId = isoWeekId(new Date());
    return await db.runTransaction(async (transaction) => {
      const grantRef = db.collection("account_migration_grants").doc(grantId);
      const grant = await transaction.get(grantRef);
      if (!grant.exists) {
        throw new HttpsError("not-found", "Migration grant was not found.");
      }

      if (grant.get("status") === "completed") {
        if (grant.get("targetUid") !== targetUid) {
          throw new HttpsError(
            "permission-denied",
            "Migration grant belongs to another account.",
          );
        }
        return {
          migrated: false,
          duplicate: true,
          sourceUid: grant.get("sourceUid") as string,
          targetUid,
          weekId: grant.get("weekId") as string,
        };
      }

      const expiresAt = grant.get("expiresAt") as Timestamp | undefined;
      if (!expiresAt || expiresAt.toMillis() < Date.now()) {
        throw new HttpsError(
          "failed-precondition",
          "Migration grant has expired.",
        );
      }

      const sourceUid = grant.get("sourceUid") as string | undefined;
      if (!sourceUid || sourceUid === targetUid) {
        throw new HttpsError(
          "failed-precondition",
          "Migration source and target must be different accounts.",
        );
      }

      const sourceProfileRef = db.collection("players").doc(sourceUid);
      const targetProfileRef = db.collection("players").doc(targetUid);
      const sourceAllTimeRef =
        db.collection("leaderboards_all_time").doc(sourceUid);
      const targetAllTimeRef =
        db.collection("leaderboards_all_time").doc(targetUid);
      const sourceWeeklyRef = db.collection("leaderboards_weekly")
        .doc(weekId)
        .collection("entries")
        .doc(sourceUid);
      const targetWeeklyRef = db.collection("leaderboards_weekly")
        .doc(weekId)
        .collection("entries")
        .doc(targetUid);

      const [
        sourceProfile,
        targetProfile,
        sourceAllTime,
        targetAllTime,
        sourceWeekly,
        targetWeekly,
      ] = await Promise.all([
        transaction.get(sourceProfileRef),
        transaction.get(targetProfileRef),
        transaction.get(sourceAllTimeRef),
        transaction.get(targetAllTimeRef),
        transaction.get(sourceWeeklyRef),
        transaction.get(targetWeeklyRef),
      ]);

      const playerName =
        (targetProfile.get("playerName") as string | undefined) ??
        (sourceProfile.get("playerName") as string | undefined) ??
        "PILOT";
      const allTimeWinner = selectStrongerEntry(
        scoreEntryData(targetAllTime),
        scoreEntryData(sourceAllTime),
      );
      const weeklyWinner = selectStrongerEntry(
        scoreEntryData(targetWeekly),
        scoreEntryData(sourceWeekly),
      );

      transaction.set(targetProfileRef, {
        playerName,
        identityType: "play_games",
        createdAt: targetProfile.exists ?
          targetProfile.get("createdAt") :
          sourceProfile.get("createdAt") ?? FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});

      writeMigratedEntry(
        transaction,
        targetAllTimeRef,
        sourceAllTimeRef,
        allTimeWinner,
        targetUid,
        playerName,
        grantId,
      );
      writeMigratedEntry(
        transaction,
        targetWeeklyRef,
        sourceWeeklyRef,
        weeklyWinner,
        targetUid,
        playerName,
        grantId,
      );

      transaction.delete(sourceProfileRef);
      const result = {
        migrated: true,
        duplicate: false,
        sourceUid,
        targetUid,
        weekId,
        allTimeBestScore: allTimeWinner?.bestScore ?? null,
        weeklyBestScore: weeklyWinner?.bestScore ?? null,
      };
      transaction.update(grantRef, {
        status: "completed",
        targetUid,
        weekId,
        result,
        completedAt: FieldValue.serverTimestamp(),
      });
      transaction.set(
        db.collection("account_migrations").doc(grantId),
        {
          ...result,
          type: "anonymous_to_play_games",
          completedAt: FieldValue.serverTimestamp(),
        },
      );
      return result;
    });
  },
);

export const getLeaderboard = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const uid = requireUid(request);
    const data = asRecord(request.data);
    const period = mapDomainError(() => validatePeriod(data.period));
    const pageSize = mapDomainError(() => validatePageSize(data.limit));
    const weekId = isoWeekId(new Date());
    const collection = leaderboardCollection(db, period, weekId);

    const [leaders, current] = await Promise.all([
      collection
        .orderBy("bestScore", "desc")
        .orderBy("highestLevel", "desc")
        .orderBy("updatedAt", "asc")
        .limit(pageSize)
        .get(),
      collection.doc(uid).get(),
    ]);

    let previousScore: number | undefined;
    let currentRank = 0;
    const entries = leaders.docs.map((document, index) => {
      const documentData = document.data();
      const score = documentData.bestScore as number;
      if (score !== previousScore) {
        currentRank = index + 1;
        previousScore = score;
      }
      return serializeEntry(documentData, currentRank);
    });
    let player: LeaderboardEntry | null = null;

    if (current.exists) {
      const bestScore = current.get("bestScore") as number;
      const higherScores = await collection
        .where("bestScore", ">", bestScore)
        .count()
        .get();
      player = serializeEntry(
        current.data() as DocumentData,
        higherScores.data().count + 1,
      );
    }

    return {
      period,
      weekId: period === "this_week" ? weekId : null,
      entries,
      player,
      generatedAt: Date.now(),
    };
  },
);

export const getPlayerRank = onCall(
  CALLABLE_OPTIONS,
  async (request: CallableRequest<unknown>) => {
    const uid = requireUid(request);
    const data = asRecord(request.data);
    const period = mapDomainError(() => validatePeriod(data.period));
    const weekId = isoWeekId(new Date());
    const collection = leaderboardCollection(db, period, weekId);
    const current = await collection.doc(uid).get();

    if (!current.exists) {
      return {period, rank: null, entry: null};
    }

    const higherScores = await collection
      .where("bestScore", ">", current.get("bestScore") as number)
      .count()
      .get();
    const rank = higherScores.data().count + 1;
    return {
      period,
      rank,
      entry: serializeEntry(current.data() as DocumentData, rank),
    };
  },
);

function requireUid(request: CallableRequest<unknown>): string {
  if (!request.auth?.uid) {
    throw new HttpsError(
      "unauthenticated",
      "A Firebase identity is required.",
    );
  }
  return request.auth.uid;
}

function requireAnonymousIdentity(request: CallableRequest<unknown>): void {
  if (firebaseSignInProvider(request) !== "anonymous") {
    throw new HttpsError(
      "permission-denied",
      "Only an anonymous account can create a migration grant.",
    );
  }
}

function requirePlayGamesIdentity(request: CallableRequest<unknown>): void {
  const provider = firebaseSignInProvider(request);
  const identities = firebaseIdentities(request);
  if (provider !== PLAY_GAMES_PROVIDER &&
      !Object.prototype.hasOwnProperty.call(
        identities,
        PLAY_GAMES_PROVIDER,
      )) {
    throw new HttpsError(
      "permission-denied",
      "A verified Play Games Firebase identity is required.",
    );
  }
}

function firebaseSignInProvider(
  request: CallableRequest<unknown>,
): string | undefined {
  const firebase = firebaseClaims(request);
  return typeof firebase.sign_in_provider === "string" ?
    firebase.sign_in_provider :
    undefined;
}

function firebaseIdentities(
  request: CallableRequest<unknown>,
): Record<string, unknown> {
  const identities = firebaseClaims(request).identities;
  return typeof identities === "object" &&
    identities !== null &&
    !Array.isArray(identities) ?
    identities as Record<string, unknown> :
    {};
}

function firebaseClaims(
  request: CallableRequest<unknown>,
): Record<string, unknown> {
  const firebase = request.auth?.token.firebase;
  return typeof firebase === "object" &&
    firebase !== null &&
    !Array.isArray(firebase) ?
    firebase as Record<string, unknown> :
    {};
}

function asRecord(value: unknown): Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new HttpsError("invalid-argument", "Request data must be an object.");
  }
  return value as Record<string, unknown>;
}

function mapDomainError<T>(operation: () => T): T {
  try {
    return operation();
  } catch (error) {
    if (error instanceof DomainError) {
      throw new HttpsError("invalid-argument", error.message, {
        reason: error.code,
      });
    }
    throw error;
  }
}

function leaderboardCollection(
  firestore: Firestore,
  period: "all_time" | "this_week",
  weekId: string,
) {
  if (period === "all_time") {
    return firestore.collection("leaderboards_all_time");
  }
  return firestore.collection("leaderboards_weekly")
    .doc(weekId)
    .collection("entries");
}

function entryWrite(
  uid: string,
  playerName: string,
  run: ReturnType<typeof validateScoreSubmission>,
): DocumentData {
  return {
    uid,
    playerName,
    bestScore: run.score,
    highestLevel: run.level,
    runId: run.runId,
    appVersion: run.appVersion,
    updatedAt: FieldValue.serverTimestamp(),
  };
}

interface MigratableScoreEntry extends DocumentData {
  bestScore: number;
  highestLevel: number;
}

function scoreEntryData(
  snapshot: DocumentSnapshot,
): MigratableScoreEntry | undefined {
  if (!snapshot.exists) {
    return undefined;
  }
  const data = snapshot.data() as DocumentData;
  if (typeof data.bestScore !== "number" ||
      typeof data.highestLevel !== "number") {
    return undefined;
  }
  return data as MigratableScoreEntry;
}

function writeMigratedEntry(
  transaction: Transaction,
  targetRef: DocumentReference,
  sourceRef: DocumentReference,
  winner: MigratableScoreEntry | undefined,
  targetUid: string,
  playerName: string,
  grantId: string,
): void {
  if (winner !== undefined) {
    transaction.set(targetRef, {
      ...winner,
      uid: targetUid,
      playerName,
      migratedWithGrant: grantId,
      updatedAt: FieldValue.serverTimestamp(),
    });
  }
  transaction.delete(sourceRef);
}

function enforceRateLimit(
  transaction: Transaction,
  ratePath: string,
  rate: DocumentSnapshot,
): void {
  const now = Date.now();
  const windowStartedAt =
    (rate.get("windowStartedAt") as Timestamp | undefined)?.toMillis() ?? now;
  const currentCount = rate.get("count") as number | undefined ?? 0;
  const sameWindow = now - windowStartedAt < RATE_WINDOW_MS;
  const nextCount = sameWindow ? currentCount + 1 : 1;

  if (sameWindow && nextCount > MAX_SUBMISSIONS_PER_WINDOW) {
    throw new HttpsError(
      "resource-exhausted",
      "Too many score submissions. Try again shortly.",
      {retryAfterMs: RATE_WINDOW_MS - (now - windowStartedAt)},
    );
  }

  transaction.set(db.doc(ratePath), {
    count: nextCount,
    windowStartedAt: sameWindow ?
      Timestamp.fromMillis(windowStartedAt) :
      Timestamp.fromMillis(now),
    updatedAt: FieldValue.serverTimestamp(),
  });
}

function serializeEntry(data: DocumentData, rank: number): LeaderboardEntry {
  const updatedAt = data.updatedAt as Timestamp | undefined;
  return {
    rank,
    uid: data.uid as string,
    playerName: data.playerName as string,
    bestScore: data.bestScore as number,
    highestLevel: data.highestLevel as number,
    updatedAt: updatedAt?.toMillis() ?? 0,
  };
}

function bearerMatches(authHeader: string | undefined, expected: string): boolean {
  if (!authHeader || !expected) return false;
  const match = authHeader.match(/^Bearer\s+(\S+)$/i);
  if (!match || !match[1]) return false;
  const left = Buffer.from(match[1]);
  const right = Buffer.from(expected);
  if (left.length !== right.length) return false;
  return timingSafeEqual(left, right);
}

/**
 * Read-only operational metrics endpoint for Corroded Ops (Phase 2).
 * Authenticated by `OPS_METRICS_TOKEN` secret; returns aggregate counts only (zero PII).
 */
export const opsMetrics = onRequest(
  {
    invoker: "public",
    secrets: ["OPS_METRICS_TOKEN"],
  },
  async (req, res) => {
    if (req.method !== "GET") {
      res.status(405).json({error: "Method not allowed"});
      return;
    }

    const expected = (process.env.OPS_METRICS_TOKEN ?? "").trim();
    if (!bearerMatches(req.header("authorization"), expected)) {
      res.status(401).json({error: "Unauthorized"});
      return;
    }

    const nowMs = Date.now();
    const since24h = Timestamp.fromMillis(nowMs - 24 * 60 * 60 * 1000);
    const since7d = Timestamp.fromMillis(nowMs - 7 * 24 * 60 * 60 * 1000);
    const since30d = Timestamp.fromMillis(nowMs - 30 * 24 * 60 * 60 * 1000);
    const weekId = isoWeekId(new Date(nowMs));

    const [
      totalPlayersAgg,
      newPlayers24hAgg,
      active24hAgg,
      active7dAgg,
      active30dAgg,
      allTimeCountAgg,
      weeklySnap,
    ] = await Promise.all([
      db.collection("players").count().get(),
      db.collection("players").where("createdAt", ">=", since24h).count().get(),
      db.collection("leaderboards_all_time").where("updatedAt", ">=", since24h).count().get(),
      db.collection("leaderboards_all_time").where("updatedAt", ">=", since7d).count().get(),
      db.collection("leaderboards_all_time").where("updatedAt", ">=", since30d).count().get(),
      db.collection("leaderboards_all_time").count().get(),
      db.collection("leaderboards_weekly")
        .doc(weekId)
        .collection("entries")
        .orderBy("bestScore", "desc")
        .limit(50)
        .get(),
    ]);

    let weeklyTopScore: number | null = null;
    let weeklyHighestLevel: number | null = null;
    let weeklyActive24h = 0;

    for (const doc of weeklySnap.docs) {
      const score = doc.get("bestScore") as number | undefined;
      const level = doc.get("highestLevel") as number | undefined;
      const updatedAt = doc.get("updatedAt") as Timestamp | undefined;
      if (typeof score === "number" && (weeklyTopScore === null || score > weeklyTopScore)) {
        weeklyTopScore = score;
      }
      if (typeof level === "number" && (weeklyHighestLevel === null || level > weeklyHighestLevel)) {
        weeklyHighestLevel = level;
      }
      if (updatedAt && updatedAt.toMillis() >= since24h.toMillis()) {
        weeklyActive24h++;
      }
    }

    const dau = Math.max(active24hAgg.data().count, weeklyActive24h);
    const wau = Math.max(active7dAgg.data().count, weeklySnap.size);

    res.status(200).json({
      appId: "invaders",
      generatedAt: new Date(nowMs).toISOString(),
      windowHours: 24,
      health: {
        ok: true,
        dbOk: true,
      },
      byPlatform: {
        android: {
          dau,
          wau,
          mau: active30dAgg.data().count,
          newUsers: newPlayers24hAgg.data().count,
          coreActions: weeklyActive24h,
          coreActionLabel: "leaderboard_runs_24h",
        },
      },
      issues: [],
      custom: {
        weekId,
        totalPlayers: totalPlayersAgg.data().count,
        allTimeRankedPlayers: allTimeCountAgg.data().count,
        weeklyRankedPlayers: weeklySnap.size,
        weeklyTopScore,
        weeklyHighestLevel,
      },
    });
  },
);
