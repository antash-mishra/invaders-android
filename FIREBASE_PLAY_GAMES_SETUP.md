# Firebase and Play Games Production Setup

The Android and backend code supports stable Play Games-linked Firebase
accounts, but production identity linking requires the console configuration
below. Do not commit
`app/google-services.json`, service-account keys, or OAuth client secrets.

## 1. Firebase

1. Select Firebase project `invaders-1999-d2737`.
2. Add Android app `com.antash.invaders`.
3. Add the signing fingerprints listed below.
4. Download `google-services.json` to `app/google-services.json`.
5. Enable Firebase Authentication's Anonymous provider.
6. Enable Firebase Authentication's **Play Games** provider:
   - use the Game Server Web OAuth client from the existing Play Games Cloud
     project;
   - enter that client's ID and secret;
   - never put the client secret in the Android project.
7. Keep `google-services.json` refreshed for the Firebase Android app. Because
   Firebase and Play Games use different Cloud projects, this file can omit
   `default_web_client_id`; Android uses the explicit public
   `play_games_web_client_id` resource instead.
8. Create the default Firestore database in a nearby region.
9. Register the Android app with Firebase App Check:
   - use the debug provider only for development;
   - use Play Integrity for release builds.
10. Copy `.firebaserc.example` to `.firebaserc` and replace the
   demo project ID.

For a debug APK, copy its App Check debug token without committing it:

```bash
adb shell run-as com.antash.invaders sh -c \
  'cat shared_prefs/com.google.firebase.appcheck.debug.store.*.xml'
```

Add that token under **Firebase Console > App Check > Apps > Manage debug
tokens**. A missing token causes `getAppCheckToken(true)` to return HTTP 403
`App attestation failed`, even when Firebase Anonymous Auth already has a UID.

## 2. Play Games Services

The existing Play Games Services app ID is `349463682343`. The custom
leaderboard does not use Google's leaderboard product. The SDK now obtains both
the public display name and a single-use server auth code that Firebase verifies
before linking a stable account.

In Play Console:

1. Open **Grow > Play Games Services > Setup and management > Configuration**.
2. Confirm package `com.antash.invaders`.
3. Add an Android credential for every signing SHA-1 used below.
4. Add development Google accounts on the **Testers** page.
5. Add a **Game Server** credential using the exact Web OAuth client configured
   for the Firebase Play Games Authentication provider.
6. Publish the Play Games Services configuration before production testing.
7. Also add the Play App Signing SHA-1 and SHA-256 shown in Play Console. These
   normally differ from a locally signed release APK.

The current Play Games project and Firebase backend use different Google Cloud
projects. Android therefore declares the public Game Server OAuth client as
`play_games_web_client_id`; `default_web_client_id` remains a fallback for a
future consolidated configuration. The OAuth client secret remains only in
Firebase Authentication. If neither client ID is available, the app
continues as a guest but keeps scores local; only a server-verified Play Games
identity can publish to the leaderboard. It never treats a client-side display
name or Player ID as identity proof.

The app now initializes Play Games at launch and keeps the player on the
pre-flight authentication screen until Firebase Auth, App Check/callable
access, and Play Games all succeed. A failed check is named on that screen and
can be retried without restarting the app.

For certificate testing over ADB, build the debuggable variant signed with the
local release certificate:

```bash
./gradlew assembleDeviceTest
adb install app/build/outputs/apk/deviceTest/app-deviceTest.apk
```

Play Games status `10002 (DEVELOPER_ERROR)` means the package/app ID/signing
credential combination is not accepted. Register the relevant SHA-1 below or
install an internal-test build signed by Play App Signing.

An ADB debug build cannot be updated in-place to `deviceTest`, because the two
variants have different signing certificates. Registering the debug SHA-1 is
the non-destructive way to test the already-installed build; uninstalling it
also removes its anonymous Firebase identity.

## 3. Live device diagnosis (July 28, 2026)

On the connected `SM-A566E`, the installed debug build reported:

- Firebase Anonymous Auth: successful; the existing Firebase UID was restored.
- Firebase App Check: verified after registering this install's debug token.
- Google Play Games: verified as `LargeHammer36` after registering the debug
  SHA-1 and tester configuration.
- Gen 2 callable IAM: `getPlayerRank` alone was missing
  `roles/run.invoker` for `allUsers`, so Cloud Run rejected the request before
  Firebase Auth and App Check could be validated. The binding was restored and
  callable source now declares `invoker: "public"` explicitly.
- Firebase Play Games linking: the Game Server Web client from the separate
  Play Games Cloud project was configured in Firebase Authentication and
  declared explicitly in Android. The updated debug build linked successfully,
  the leaderboard reported `ONLINE` rather than `GUEST`, and production
  callable logs reported both Auth and App Check as `VALID`.
- Account migration: both migration callables were deployed to
  `invaders-1999-d2737` in `asia-south1`. This device did not need collision
  recovery because its anonymous account linked directly; the collision path
  remains covered by the Firebase emulator integration test.

## 4. Current signing fingerprints

### Debug keystore

```text
SHA-1
39:D0:FD:7C:E7:D9:97:6B:9B:01:25:B9:47:2F:0F:71:6A:3D:61:D9

SHA-256
2E:89:2C:7A:6F:F2:F2:40:C1:87:1A:05:AC:71:8D:52:3D:84:24:16:E6:7F:EE:B4:99:EE:C3:62:84:89:39:C7
```

### Current locally signed release APK

```text
SHA-1
AF:76:10:65:CB:75:7A:67:A9:CC:31:83:6F:BF:64:F6:16:9A:A4:70

SHA-256
AA:F8:31:A3:57:84:0B:66:4D:BA:FD:11:91:8D:75:5C:0B:92:E1:8D:B4:10:13:E4:80:B2:E4:A7:0C:E0:5D:86
```

## 5. Deploy and verify

```bash
npm --prefix firebase/functions ci
npm --prefix firebase/functions test
npx firebase-tools@15.24.0 deploy \
  --config firebase/firebase.json \
  --project YOUR_PROJECT_ID \
  --only firestore,functions
```

Build a release candidate with `app/google-services.json` present, install it
from a Play internal-testing track, and verify:

- the splash marks Firebase, Play Games, and the secure leaderboard as verified;
- the game reaches its menu after those checks pass;
- the ranking row uses the Play Games display name;
- the leaderboard status does not show `GUEST` after verified linking;
- one completed run creates one score submission;
- all-time and weekly rankings refresh;
- clearing app data and reconnecting the same Play Games account restores the
  same Firebase UID and leaderboard row;
- a guest-to-existing-account collision retains the stronger all-time and
  weekly score;
- cached rankings and pending-score retry work offline;
- App Check reports valid production requests before enforcement is expanded.
