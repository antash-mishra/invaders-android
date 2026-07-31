# Invaders Leaderboard Backend

This directory contains the trusted leaderboard service for:

- stable Firebase identities linked to verified Play Games credentials;
- non-blocking guest play with local-only scores;
- server-enforced Play Games identity for published rankings;
- trusted, idempotent anonymous-to-established account migration;
- idempotent score submissions;
- all-time and ISO-week rankings;
- server-owned Firestore writes;
- per-player submission rate limiting;
- Firebase App Check enforcement outside the emulator.

No Firebase credentials or generated Android configuration files belong in
source control.

## Data layout

```text
account_migration_grants/{grantId}
account_migrations/{grantId}
players/{uid}
submitted_runs/{uid}/runs/{runId}
rate_limits/{uid}
leaderboards_all_time/{uid}
leaderboards_weekly/{isoWeek}/entries/{uid}
```

Direct client reads and writes are denied. Android calls `setPlayerName`,
`submitScore`, `getLeaderboard`, `getPlayerRank`,
`beginAnonymousAccountMigration`, and `completeAnonymousAccountMigration`;
Cloud Functions use the Admin SDK to access Firestore.

## Local setup

Requirements:

- Node.js 22;
- Java for the Firestore emulator;
- Firebase CLI.

From the repository root:

```bash
cp .firebaserc.example .firebaserc
cd firebase/functions
npm install
npm test
cd ../..
npx firebase-tools@15.24.0 emulators:start --project demo-invaders
```

The `demo-` project ID prevents accidental access to production resources.
App Check enforcement is disabled automatically by the Functions emulator and
enabled in deployed functions.

Run the complete callable-function and security-rules contract with:

```bash
npm --prefix firebase/functions run build
npx firebase-tools@15.24.0 emulators:exec \
  --only auth,firestore,functions \
  --project demo-invaders \
  "npm --prefix firebase/functions run test:integration"
```

## Production setup

1. Create or select the Firebase project.
2. Register Android package `com.antash.invaders`.
3. Enable Anonymous and Play Games Authentication.
4. Create the default Firestore database.
5. Add debug and release SHA-256 fingerprints.
6. Configure App Check with the debug provider for development and Play
   Integrity for release.
7. Copy the generated `google-services.json` into `app/` locally.
8. Copy `.firebaserc.example` to `.firebaserc` and replace the project ID.
9. In Play Console, register package `com.antash.invaders`, its signing
   fingerprints, Play Games Services app ID `349463682343`, and a Game Server
   credential using the Firebase Web OAuth client; add development accounts as
   Play Games testers.
10. Deploy with:

```bash
npx firebase-tools@15.24.0 deploy --only firestore,functions
```

Before enforcing App Check for all production traffic, verify valid requests in
the Firebase App Check metrics dashboard.
