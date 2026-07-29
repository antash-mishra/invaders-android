export const RUN_ID_PATTERN = /^[A-Za-z0-9_-]{16,64}$/;
export const MAX_SCORE = 1_000_000_000;
export const MAX_LEVEL = 999;
export const MAX_RUN_DURATION_MS = 24 * 60 * 60 * 1000;
export const MAX_PAGE_SIZE = 50;

const RESERVED_PLAYER_NAMES = new Set([
  "ADMIN",
  "DEVELOPER",
  "INVADERS",
  "MODERATOR",
  "OFFICIAL",
  "SUPPORT",
  "SYSTEM",
]);

const PROHIBITED_PLAYER_NAME_FRAGMENTS = [
  "BITCH",
  "FUCK",
  "NAZI",
  "SHIT",
];

export class DomainError extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message);
    this.name = "DomainError";
  }
}

export interface ValidScoreSubmission {
  runId: string;
  score: number;
  level: number;
  durationMs: number;
  appVersion: string;
}

export interface ScoreEntryCandidate {
  bestScore: number;
  highestLevel: number;
}

export function normalizePlayerName(value: unknown): string {
  if (typeof value !== "string") {
    throw new DomainError("INVALID_PLAYER_NAME", "Player name must be text.");
  }

  const playerName = value.trim().replace(/\s+/gu, " ");
  const characterCount = Array.from(playerName).length;
  if (characterCount < 3 || characterCount > 24 || /[\p{Cc}\p{Cf}]/u.test(playerName)) {
    throw new DomainError(
      "INVALID_PLAYER_NAME",
      "Player name must contain 3-24 visible characters.",
    );
  }
  const comparableName = playerName.toLocaleUpperCase("en-US");
  if (RESERVED_PLAYER_NAMES.has(comparableName)) {
    throw new DomainError(
      "RESERVED_PLAYER_NAME",
      "That player name is reserved.",
    );
  }
  if (PROHIBITED_PLAYER_NAME_FRAGMENTS.some(
    (word) => comparableName.includes(word),
  )) {
    throw new DomainError(
      "PROHIBITED_PLAYER_NAME",
      "That player name is not allowed.",
    );
  }
  return playerName;
}

export function validateScoreSubmission(
  value: unknown,
): ValidScoreSubmission {
  if (!isRecord(value)) {
    throw new DomainError("INVALID_RUN", "Run data must be an object.");
  }

  const runId = requireString(value.runId, "runId");
  const appVersion = requireString(value.appVersion, "appVersion");
  const score = requireInteger(value.score, "score");
  const level = requireInteger(value.level, "level");
  const durationMs = requireInteger(value.durationMs, "durationMs");

  if (!RUN_ID_PATTERN.test(runId)) {
    throw new DomainError("INVALID_RUN_ID", "Run ID is malformed.");
  }
  if (score < 0 || score > MAX_SCORE) {
    throw new DomainError("INVALID_SCORE", "Score is outside the allowed range.");
  }
  if (level < 1 || level > MAX_LEVEL) {
    throw new DomainError("INVALID_LEVEL", "Level is outside the allowed range.");
  }
  if (durationMs < 1_000 || durationMs > MAX_RUN_DURATION_MS) {
    throw new DomainError(
      "INVALID_DURATION",
      "Run duration is outside the allowed range.",
    );
  }
  if (appVersion.length > 32 || !/^[A-Za-z0-9._+-]+$/.test(appVersion)) {
    throw new DomainError("INVALID_APP_VERSION", "App version is malformed.");
  }

  return {runId, score, level, durationMs, appVersion};
}

export function validatePeriod(value: unknown): "all_time" | "this_week" {
  if (value === "all_time" || value === "this_week") {
    return value;
  }
  throw new DomainError(
    "INVALID_PERIOD",
    "Period must be all_time or this_week.",
  );
}

export function validatePageSize(value: unknown): number {
  if (value === undefined) {
    return 25;
  }
  const limit = requireInteger(value, "limit");
  if (limit < 1 || limit > MAX_PAGE_SIZE) {
    throw new DomainError(
      "INVALID_LIMIT",
      `Limit must be between 1 and ${MAX_PAGE_SIZE}.`,
    );
  }
  return limit;
}

export function isoWeekId(date: Date): string {
  const utc = new Date(Date.UTC(
    date.getUTCFullYear(),
    date.getUTCMonth(),
    date.getUTCDate(),
  ));
  const day = utc.getUTCDay() || 7;
  utc.setUTCDate(utc.getUTCDate() + 4 - day);
  const yearStart = new Date(Date.UTC(utc.getUTCFullYear(), 0, 1));
  const week = Math.ceil(
    ((utc.getTime() - yearStart.getTime()) / 86_400_000 + 1) / 7,
  );
  return `${utc.getUTCFullYear()}-W${String(week).padStart(2, "0")}`;
}

export function shouldReplaceBest(
  currentScore: number | undefined,
  currentLevel: number | undefined,
  nextScore: number,
  nextLevel: number,
): boolean {
  if (currentScore === undefined || nextScore > currentScore) {
    return true;
  }
  return nextScore === currentScore &&
    nextLevel > (currentLevel ?? 0);
}

export function selectStrongerEntry<T extends ScoreEntryCandidate>(
  target: T | undefined,
  source: T | undefined,
): T | undefined {
  if (target === undefined) {
    return source;
  }
  if (source === undefined) {
    return target;
  }
  return shouldReplaceBest(
    target.bestScore,
    target.highestLevel,
    source.bestScore,
    source.highestLevel,
  ) ? source : target;
}

function requireString(value: unknown, field: string): string {
  if (typeof value !== "string" || value.length === 0) {
    throw new DomainError("INVALID_FIELD", `${field} must be text.`);
  }
  return value;
}

function requireInteger(value: unknown, field: string): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value)) {
    throw new DomainError("INVALID_FIELD", `${field} must be an integer.`);
  }
  return value;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
