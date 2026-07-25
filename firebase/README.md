# Invaders Leaderboard Backend

This directory contains the trusted leaderboard service for:

- anonymous Firebase Authentication identities;
- unique player callsigns;
- idempotent score submissions;
- all-time and ISO-week rankings;
- server-owned Firestore writes;
- per-player submission rate limiting;
- Firebase App Check enforcement outside the emulator.

No Firebase credentials or generated Android configuration files belong in
source control.

## Data layout

```text
players/{uid}
callsigns/{normalizedCallsign}
submitted_runs/{uid}/runs/{runId}
rate_limits/{uid}
leaderboards_all_time/{uid}
leaderboards_weekly/{isoWeek}/entries/{uid}
```

Direct client reads and writes are denied. Android calls `setCallsign`,
`submitScore`, `getLeaderboard`, and `getPlayerRank`; Cloud Functions use the
Admin SDK to access Firestore.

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
3. Enable Anonymous Authentication.
4. Create the default Firestore database.
5. Add debug and release SHA-256 fingerprints.
6. Configure App Check with the debug provider for development and Play
   Integrity for release.
7. Copy the generated `google-services.json` into `app/` locally.
8. Copy `.firebaserc.example` to `.firebaserc` and replace the project ID.
9. Deploy with:

```bash
npx firebase-tools@15.24.0 deploy --only firestore,functions
```

Before enforcing App Check for all production traffic, verify valid requests in
the Firebase App Check metrics dashboard.
