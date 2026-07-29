# Leaderboard Improvement Plan

## Execution Status

Updated July 28, 2026:

- [x] Step 1: redesign the leaderboard over the native Mountain Dusk menu
  background.
- [x] Step 2: open the leaderboard automatically when a run ends.
- [ ] Step 3: link Firebase to a stable verified player identity.
- [ ] Step 4: merge legacy duplicate accounts using verified ownership evidence.
- [ ] Step 5: complete the full game-flow, identity, score, and presentation
  acceptance matrix.

## Recommended Product Decision

The leaderboard should keep one best score per stable player account for each
ranking period:

- one all-time best score;
- one weekly best score;
- a better score replaces the player's previous score;
- display names must not be used for deduplication because different players can
  legitimately use the same name.

The backend already stores one leaderboard document per Firebase UID. The
duplicate-looking rows are most likely created when Firebase Anonymous
Authentication assigns the same player a new UID after an app reinstall, app
data reset, or use on another device. Both UIDs can then receive the same Play
Games display name.

## 1. Redesign the Leaderboard — DONE

Update
`app/src/main/java/com/antash/invaders/LeaderboardMenuView.java`.

### Completion note

Completed and verified on a physical Samsung `SM-A566E`:

- replaced the opaque full-screen leaderboard overlay with
  `LeaderboardMenuView`;
- kept the native animated Mountain Dusk scene visible as the leaderboard
  background;
- suppressed the native menu labels while rankings are visible;
- used restrained transparent surfaces instead of a separate generated
  background;
- retained all-time and weekly controls, current-player treatment, loading,
  cached/offline, empty, and retry states;
- rebuilt, installed, and visually verified the Android app.

### Background

- Remove the leaderboard's opaque generated starfield.
- Keep the existing animated Mountain Dusk background visible beneath the
  Android overlay. The native menu and game-over screens already render the
  same parallax background.
- Place a dark translucent scrim over the native scene to preserve readability.
- Use translucent navy and purple panels instead of a fully opaque full-screen
  card.

### Information hierarchy

- Lead with the completed run's score, level, and ranking status when the
  leaderboard opens after a game.
- Retain a visually distinctive top-three section, but simplify its cards and
  spacing.
- Use compact, readable rows for the remaining rankings.
- Give the current player a strong but restrained highlight.
- Keep the current player's rank pinned when it is outside the visible results.
- Make all-time and weekly filters clear and easy to tap.

### Screen states

Design and verify:

- loading/ranking;
- online results;
- offline cached results;
- empty leaderboard;
- submission pending;
- recoverable error with retry.

Validate the layout on both Pixel 8 and Pixel Tablet profiles, including cutouts,
navigation insets, long names, small result sets, and scrollable result sets.

## 2. Open the Leaderboard When a Run Ends — DONE

### Completion note

Completed and verified with focused unit tests and a full multi-ABI debug APK
build:

- retained `g_scoreSubmittedForRun` as the one-shot terminal event guard;
- changed the JNI handoff into a completed-run event carrying score, level, and
  duration;
- opened the leaderboard before starting score submission, without triggering
  post-game Play Games authentication;
- added a persistent completed-run summary with submission-pending, verified
  ranking, queued, cached/offline, and recoverable error states;
- refreshed rankings automatically after successful submission;
- kept failed submissions in the existing durable local queue;
- preserved the manual leaderboard buttons on the main menu and game-over
  screen;
- added unit coverage for immediate-open ordering, successful refresh, and
  queued failure behavior.

Update:

- `app/src/main/cpp/native-lib.cpp`;
- `app/src/main/java/com/antash/invaders/MainActivity.java`;
- `app/src/main/java/com/antash/invaders/LeaderboardMenuView.java`.

### Terminal flow

1. Detect the terminal run exactly once using the existing
   `g_scoreSubmittedForRun` guard.
2. Pass the completed score, level, and duration to Android.
3. Queue the score submission.
4. Immediately open the leaderboard with a completed-run summary.
5. Show a ranking/submission-pending state without waiting for Firebase,
   Play Games, or network access.
6. Refresh the rankings automatically when submission finishes.
7. If submission fails or the device is offline, keep the score queued and show
   cached rankings with an offline status.

The existing leaderboard buttons on the main menu and game-over screen should
remain available as secondary entry points.

Opening the post-game leaderboard must not trigger an intrusive authentication
prompt. Identity resolution should happen silently or earlier in the app
lifecycle and must never block gameplay.

## 3. Use a Stable Player Identity — IMPLEMENTED, RELEASE QA PENDING

### Implementation progress

Implemented and production-deployed on July 28, 2026:

- requests a single-use Play Games server auth code through the v2
  `GamesSignInClient` API;
- links that verified credential to the current anonymous Firebase account;
- restores the established Firebase account on reinstall or a second device;
- falls back to a clearly labeled guest leaderboard when Play Games server
  authentication is unavailable;
- preserves pending local scores across account switches;
- handles `credential-already-in-use` with a short-lived, server-issued
  migration grant created while the guest identity is still authenticated;
- allows only a Firebase token containing the Play Games provider to redeem the
  grant;
- merges the stronger all-time and current-week entries transactionally and
  records auditable, idempotent migration metadata;
- passes Android unit compilation, backend domain tests, and the complete
  Firebase Auth/Firestore/Functions emulator contract, including a real
  guest-to-established collision simulation.

Production verification completed:

- configured the Firebase Authentication Play Games provider with the Game
  Server Web OAuth client owned by the existing Play Games Cloud project;
- declared that public client ID explicitly as `play_games_web_client_id`
  because Firebase and Play Games currently use separate Cloud projects;
- deployed `beginAnonymousAccountMigration` and
  `completeAnonymousAccountMigration` to Firebase project
  `invaders-1999-d2737` in `asia-south1`;
- installed the build on the connected `SM_A566E` without clearing data;
- verified the live leaderboard reports `ONLINE`, retains the Play Games name
  `LargeHammer36`, and reaches production callables with both Firebase Auth and
  App Check marked `VALID`.

Remaining release QA:

- clear app data or reinstall on a controlled test device and verify that the
  same Play Games account restores the same stable Firebase UID;
- exercise a real guest-to-established-account collision on a second physical
  test identity and confirm the stronger entries survive;
- verify a Play internal-testing build signed by Play App Signing.

Update:

- `app/src/main/java/com/antash/invaders/PlayGamesPlayerIdentity.java`;
- `app/src/main/java/com/antash/invaders/FirebaseLeaderboardRepository.java`;
- Firebase Authentication and Play Games console configuration;
- the Firebase callable backend where account migration requires trusted
  verification.

### Identity behavior

- Keep anonymous Firebase Authentication for immediate guest play.
- Connect or link the anonymous account to a verified Play Games identity when
  authentication succeeds.
- Use the stable authenticated account ID as the leaderboard document key.
- Never accept a display name or client-supplied Play Games Player ID as proof
  of identity.
- Preserve the same leaderboard entry across reinstalls and devices.
- Treat players who remain signed out as separate guest accounts and label that
  status clearly.

Firebase documents authentication with a Play Games credential:

<https://firebase.google.com/docs/auth/android/play-games>

Google recommends server-verifying the game identity rather than trusting a
client-provided Player ID:

<https://developer.android.com/games/pgs/android/server-access>

### Account collision handling

When a Play Games credential is already linked to an existing Firebase account:

1. Preserve the pending anonymous run locally.
2. Authenticate as the established account.
3. Send the anonymous account's eligible score through a trusted migration
   path.
4. Retain the stronger score and level for each ranking period.
5. Continue using the established stable account.

## 4. Merge Existing Duplicate Accounts

Update `firebase/functions/src/index.ts` and add backend tests.

Create a controlled migration for legacy leaderboard entries:

- merge records only when verified identity evidence proves they belong to the
  same account;
- retain the highest all-time score and its corresponding level;
- merge the current weekly score independently;
- preserve run IDs and submission idempotency;
- record migration metadata for auditing and safe retries;
- never merge two accounts merely because their display names match.

If legacy records cannot be linked with reliable identity evidence, leave them
separate. Optional administrative cleanup can be performed only with explicit
evidence.

## 5. Test and Acceptance Matrix

### Game flow

- Losing a run opens the leaderboard exactly once.
- Winning the final level opens the leaderboard exactly once.
- The overlay appears immediately, even offline.
- Restarting or returning to the menu after closing the overlay works normally.
- The manual leaderboard buttons continue to work.

### Score behavior

- Multiple runs by one account produce only one all-time row.
- A lower score does not replace the current best.
- A higher score replaces the current best.
- Weekly and all-time best scores update independently.
- Retrying the same run ID does not create or change a second entry.

### Identity behavior

- Reinstalling and reconnecting the same account returns to the same leaderboard
  entry.
- Signing in on a second device returns to the same leaderboard entry.
- Two different accounts with the same display name remain separate.
- A guest-to-established-account collision retains the strongest score.
- Existing legacy duplicates merge only when ownership is verified.

### Presentation

- The leaderboard uses the same animated background as the initial menu.
- Text remains readable over every part of the background animation.
- The completed run, current player, and top three are immediately
  understandable.
- Long names truncate safely without hiding score or rank.
- Loading, offline, empty, and error states match the game's visual language.
- Phone and tablet layouts respect safe areas and maintain usable touch targets.

## Suggested Execution Order

- [x] Implement the transparent visual redesign over the existing native
  background.
- [x] Add the immediate post-game opening and completed-run state.
- [x] Add automated tests for the terminal event and score refresh flow.
- [x] Implement stable authenticated identity and account linking.
- [ ] Add the trusted legacy migration path.
- [ ] Run the remaining Firebase emulator tests and Android device verification.
- [ ] Validate offline recovery and the complete production rollout matrix.
