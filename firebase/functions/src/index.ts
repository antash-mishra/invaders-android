import {initializeApp} from "firebase-admin/app";
import {
  DocumentData,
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
} from "firebase-functions/v2/https";

import {
  DomainError,
  isoWeekId,
  normalizePlayerName,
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
const CALLABLE_OPTIONS = {
  enforceAppCheck: process.env.FUNCTIONS_EMULATOR !== "true",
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
