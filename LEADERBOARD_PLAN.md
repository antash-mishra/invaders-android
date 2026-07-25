# Custom Leaderboard Implementation Plan

## Objective

Replace the incorrectly configured Google Play Games leaderboard with a custom,
secure, visually integrated leaderboard for Invaders 1999.

The finished system should:

- Let the game start without requiring Google Play Games sign-in.
- Use the player's Google Play Games display name, with an automatic guest pilot
  name when Play Games is unavailable.
- Submit each completed run exactly once.
- Display all-time and weekly rankings inside the game.
- Continue behaving sensibly while offline.
- Match the game's pixel-art, neon space aesthetic.
- Work well on both phone and tablet layouts.

## Execution Progress

Updated July 25, 2026:

- [x] Phase 0: repository initialized, baseline committed, and GitHub origin set.
- [x] Phase 1: current startup, sign-in, score submission, phone, and tablet
  behavior captured in the emulators.
- [x] Phase 2: custom all-time/weekly leaderboard designed and reviewed with
  realistic mock rankings on Pixel 8 and Pixel Tablet.
- [x] Phase 3: game startup decoupled from Play Games and duplicate terminal
  score submissions guarded.
- [x] Phase 4: in-game leaderboard overlay, podium, ranking list, player card,
  filters, and mock repository implemented.
- [x] Phase 5: Firebase backend and security controls implemented and verified
  with the local emulator suite; cloud deployment remains.
- [x] Phase 6: Android Firebase repository and Play Games display-name identity
  integration implemented; production console configuration remains.
- [x] Phase 7: persistent offline submission queue, cache, and retry behavior
  implemented and verified locally.
- [ ] Phase 8: full production verification matrix.
- [ ] Phase 9: deployment documentation and staged rollout.

## Current Implementation Findings

### Game startup is coupled to Play Games

`MainActivity` initially loads an empty black layout and relies on
`GameServicesManager` sign-in callbacks to call `startGame()`. Some authentication
error paths set `isSignedIn` to false without starting the game, which can leave
the player on the placeholder screen.

Relevant files:

- `app/src/main/java/com/antash/invaders/MainActivity.java`
- `app/src/main/java/com/antash/invaders/GameServicesManager.java`
- `app/src/main/res/layout/activity_main.xml`

### Authentication lifecycle is fragile

- Play Games is initialized by both `MainActivity` and `GameServicesManager`.
- `MainActivity.onResume()` requests sign-in whenever the user is not signed in.
- Game view restoration depends on an in-memory authentication flag.
- The current content-view check does not reliably identify whether the
  `GLGameView` is active.

### The existing leaderboard is tightly bound to Play Games

- The leaderboard ID is hardcoded in `GameServicesManager`.
- The Google Play Games application ID is stored separately in `strings.xml`.
- Opening the leaderboard does nothing visible when the player is signed out.
- The native menu and game-over screens call Java through JNI to launch Google's
  external leaderboard activity.

### A game-over score can be submitted twice

When the final enemy bullet removes the player's last life, the score is submitted
inside `updateEnemyBullets()`. The main update loop can then detect the same
game-over condition and submit it again during the same frame.

Relevant file:

- `app/src/main/cpp/native-lib.cpp`

The custom implementation must use a single terminal run event and an idempotent
run ID.

### Existing visual system

- Portrait-only OpenGL ES 3 game.
- Native C++ renderer with a responsive 1080 x 1920 virtual UI canvas.
- Pixel-art space imagery and parallax backgrounds.
- Primary visual palette:
  - deep navy and purple;
  - orange and yellow explosions;
  - cyan thrusters and interface accents;
  - magenta atmospheric highlights.

The custom leaderboard should look like part of this game rather than a generic
Android list or external web page.

### Local development environment

- Available emulator profiles:
  - `Pixel_8_Phone`
  - `Pixel_Tablet`
- A release APK is available at `app/release/app-release.apk`.
- The Gradle cache needs to be redirected to a writable location such as `/tmp`
  when building in the current environment.
- ADB requires elevated sandbox permission to start its local server.
- The workspace currently has no usable Git metadata because `.git` is empty.
  A recoverable source snapshot should be established before implementation.

## Recommended Architecture

```text
Native C++ game
  |-- final run event --> JNI
  `-- leaderboard tap --> JNI
                             |
                             v
Android leaderboard layer
  |-- pixel-art overlay
  |-- cached rankings
  |-- pending score queue
  `-- LeaderboardRepository
                             |
                             v
Firebase callable functions
  |-- authentication and App Check
  |-- validation and rate limiting
  |-- idempotent score updates
  `-- server-only leaderboard writes
                             |
                             v
Firestore leaderboard data
```

### Android presentation layer

Use a root `FrameLayout` that contains:

1. The existing `GLGameView`.
2. A full-screen Android leaderboard overlay above the game.

This approach allows a polished scrollable interface, loading and error states,
accessible touch targets, and cached network data without implementing complex
lists and text input in OpenGL.

While the overlay is visible:

- gameplay input should be disabled;
- the game should enter a safe paused/menu state;
- immersive full-screen mode should remain active;
- closing the overlay should restore the previous game screen.

### Identity

Start immediately with Firebase Anonymous Authentication and an automatically
generated guest pilot name. Initialize Play Games Services only when the player
opens the leaderboard, then replace the guest label with
`Player.getDisplayName()` after authentication. Players do not edit their public
name inside the game.

### Backend

Use Firebase callable Cloud Functions and Firestore:

- Callable functions receive Firebase Authentication and App Check credentials.
- Clients can read allowed leaderboard results but cannot directly write ranks.
- All score changes happen in a trusted server function.
- Firestore stores one best entry per player for each supported ranking period.

Suggested callable operations:

- `setPlayerName`
- `startRun` if server-issued run tokens are adopted
- `submitScore`
- `getLeaderboard`
- `getPlayerRank`

Suggested player entry fields:

```text
uid
playerName
bestScore
highestLevel
updatedAt
runId
appVersion
```

Suggested submitted-run fields:

```text
runId
score
level
durationMs
clientCompletedAt
appVersion
```

### Security and abuse protection

- Require an authenticated Firebase user for submissions.
- Require App Check for production callable functions.
- Use the App Check debug provider on emulators.
- Use Play Integrity for production Android builds.
- Reject invalid, negative, malformed, or implausible scores.
- Apply per-user rate limiting.
- Use server timestamps for ranking periods.
- Make `runId` idempotent so retries cannot create duplicate submissions.
- Accept only a player's improved best score for an all-time entry.
- Filter prohibited, impersonating, and offensive player names.
- Deny direct client writes through Firestore security rules.

Client-side scoring can never be completely cheat-proof. App attestation,
plausibility checks, rate limits, and server-owned writes provide a practical
first release. Stronger run verification can be added later if abuse becomes a
real problem.

## Visual Direction

Working concept: **Galactic Command Rankings**

### Screen composition

- Dim or blur the current game/parallax background.
- Pixel-art framed panel with navy and purple translucent surfaces.
- Orange title treatment inspired by the Invaders 1999 cover.
- Cyan active controls and row highlights.
- Top-three commander podium near the top.
- Scrollable ranking rows below the podium.
- Pinned `YOUR RANK` card at the bottom when the player is outside the visible
  top ranks.
- Large close/back control that remains inside safe touch areas.

### Ranking row content

- Rank number or medal.
- Player name.
- Highest level reached.
- Best score.
- Highlight for the local player.

### Filters

Initial release:

- `ALL TIME`
- `THIS WEEK`

Do not add a friends filter until there is an account/social model that can
support it correctly.

### Required screen states

- Loading skeleton.
- Successful ranking list.
- Empty leaderboard.
- Offline cached leaderboard.
- Network/server error with retry.
- Pending score upload.
- Play Games identity unavailable with guest-name fallback.
- Player-name validation error.
- Player not present in the visible top results.

## Implementation Phases

### Phase 0: Safeguard the source

1. Restore or initialize usable version-control metadata, or create an explicit
   recoverable project snapshot.
2. Confirm that signing secrets and generated Firebase configuration files will
   not be committed accidentally.
3. Record the current release version and APK checksum.

Completion criteria:

- Existing source can be restored after any implementation experiment.

### Phase 1: Emulator baseline and visual audit

1. Start `Pixel_8_Phone`.
2. Install the existing `app/release/app-release.apk`.
3. Capture:
   - startup/sign-in behavior;
   - main menu;
   - gameplay HUD;
   - game-over screen;
   - win screen if practical;
   - current leaderboard launch;
   - offline and signed-out behavior.
4. Capture logcat around authentication and score submission.
5. Repeat the important layouts on `Pixel_Tablet`.
6. Document:
   - clipping;
   - text sizing;
   - color/contrast;
   - touch-target problems;
   - pause/resume behavior;
   - current leaderboard failures.

Completion criteria:

- Phone and tablet screenshots are available.
- Existing leaderboard and startup failures are reproducible and documented.

### Phase 2: Define leaderboard UX with mock data

1. Create realistic ranking fixtures, including long player names and tied scores.
2. Define phone and tablet layouts.
3. Specify:
   - top-three presentation;
   - row styling;
   - `YOUR RANK` behavior;
   - Play Games and guest identity states;
   - filter controls;
   - loading, offline, empty, pending, and error states.
4. Review the design in the emulator before connecting a backend.

Completion criteria:

- Every required UI state has an approved visual treatment.
- The design fits both emulator form factors.

### Phase 3: Decouple game startup and score handling

1. Start `GLGameView` independently of any leaderboard authentication.
2. Replace the empty placeholder/startup sequence with a stable root container.
3. Remove automatic Play Games sign-in from startup and `onResume()`.
4. Add a leaderboard service boundary, such as:

```text
LeaderboardRepository
ScoreSubmissionCoordinator
PendingScoreStore
PlayerIdentityStore
```

5. Replace scattered score-submission calls with one native terminal event:

```text
onRunFinished(runId, score, level, durationMs)
```

6. Prevent multiple terminal events for the same run.
7. Add explicit JNI calls for opening and closing the Android overlay.

Completion criteria:

- The game starts and plays without Play Games.
- Each finished run emits exactly one submission event.
- Existing gameplay behavior remains unchanged.

### Phase 4: Implement the leaderboard overlay

1. Add the root `FrameLayout`.
2. Keep the OpenGL game as the base layer.
3. Add the full-screen leaderboard overlay.
4. Implement:
   - podium;
   - rankings list;
   - filters;
   - local-player highlight;
   - compact current-player identity;
   - close/back behavior;
   - all required data states.
5. Add mock repository support so design work remains independent of cloud
   credentials.
6. Keep immersive mode active and correctly pause/resume game input.

Completion criteria:

- The complete leaderboard experience works with fixture data.
- It matches the game's art direction on phone and tablet.
- Opening and closing it does not recreate or corrupt the game.

### Phase 5: Build the custom backend

1. Create/configure the Firebase project.
2. Add the Android app registration and Firebase configuration.
3. Enable anonymous authentication.
4. Create Firestore collections and indexes.
5. Implement callable functions.
6. Implement Firestore rules that prevent direct score writes.
7. Add score validation, rate limits, player-name filtering, and idempotency.
8. Configure App Check:
   - debug provider for emulator/development;
   - Play Integrity for production.
9. Seed development ranking data.

Completion criteria:

- Valid users can submit and retrieve rankings.
- Direct and unauthenticated writes are rejected.
- Repeating the same `runId` does not duplicate or incorrectly update a score.

### Phase 6: Connect the Android client

1. Implement the production `LeaderboardRepository`.
2. Authenticate a guest in the background without delaying game startup.
3. Connect automatic Play Games display-name synchronization.
4. Connect all-time and weekly ranking queries.
5. Connect score submission from the single terminal JNI event.
6. Show server success, rejection, pending, and error states appropriately.

Completion criteria:

- A completed game updates the correct player's best score.
- Rankings refresh without leaving the game.
- Authentication failure never prevents gameplay.

### Phase 7: Offline reliability

1. Cache the last successful rankings.
2. Keep the highest unsent score in a local pending queue.
3. Retry pending submissions on a safe lifecycle/network event.
4. Preserve the `runId` across retries.
5. Clearly label cached rankings and pending scores.
6. Define behavior for reinstalling the app while using an anonymous identity.

Completion criteria:

- The leaderboard remains understandable offline.
- A network retry cannot duplicate a run.
- Pending scores survive an ordinary app restart.

### Phase 8: Verification

Run the following checks:

- Debug and release builds compile.
- Native C++ and JNI interfaces compile for configured ABIs.
- Fresh install starts the game without Play Games.
- Existing install resumes correctly.
- Valid score submission.
- Improved score submission.
- Lower score submission.
- Duplicate `runId`.
- Invalid and implausible score rejection.
- Offline submission and later retry.
- Player-name validation.
- Ranking ties.
- Weekly rollover.
- Loading, empty, cached, pending, and error states.
- Repeated leaderboard open/close.
- App background/resume while the overlay is open.
- Pixel 8 phone layout.
- Pixel Tablet layout.
- Touch targets and system-gesture behavior.
- Relevant Java, native, and backend logs contain no unexpected errors.

Completion criteria:

- Automated tests pass where practical.
- Manual emulator checklist passes.
- Final phone and tablet screenshots are approved.

### Phase 9: Migration and staged rollout

1. Keep the old Google leaderboard behind a temporary build flag only if it is
   needed as a rollback option.
2. Document Firebase, Play Console, signing fingerprint, App Check, deployment,
   and operational setup.
3. Review privacy policy and Google Play data disclosures.
4. Publish to internal testing.
5. Monitor:
   - authentication failures;
   - callable-function errors;
   - rejected scores;
   - App Check metrics;
   - suspicious score patterns.
6. Enable strict App Check enforcement after legitimate traffic is verified.
7. Remove Google Play Games dependencies and configuration after the custom
   leaderboard is stable.

Completion criteria:

- Internal testing is stable.
- Production monitoring and rollback procedures are documented.
- The old leaderboard integration can be removed safely.

## Overall Definition of Done

The project is complete when:

- The game always starts without Play Games.
- Players receive their Play Games display name or an automatic guest name
  without typing an identity into the leaderboard.
- A finished run produces exactly one idempotent score submission.
- Score writes are controlled by the backend.
- The custom all-time and weekly leaderboard is usable inside the game.
- The player's own rank is easy to find.
- Offline, loading, empty, pending, and error states are handled.
- Phone and tablet layouts match the Invaders 1999 visual identity.
- Debug and release builds pass the agreed validation checklist.
- Backend deployment, security, monitoring, and rollback are documented.

## External Setup Needed During Implementation

The UI and mock repository can be implemented before these items are available.
The production backend will eventually require:

- Access to a Firebase/Google Cloud project.
- An Android Firebase registration for `com.antash.invaders`.
- The correct debug and release SHA-256 signing fingerprints.
- A generated `google-services.json`.
- Permission to configure Firebase Authentication, Firestore, Cloud Functions,
  and App Check.
- A decision on whether anonymous users may optionally link a Google account for
  recovery.

## Technical References

- [Firebase Anonymous Authentication for Android](https://firebase.google.com/docs/auth/android/anonymous-auth)
- [Firebase callable functions](https://firebase.google.com/docs/functions/callable)
- [Firebase App Check with Play Integrity](https://firebase.google.com/docs/app-check/android/play-integrity-provider)
- [Firestore ordering and limiting queries](https://firebase.google.com/docs/firestore/query-data/order-limit-data)
