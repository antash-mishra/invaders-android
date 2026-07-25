# Firebase and Play Games Production Setup

The Android and backend code is complete, but real Google Play player names and
cloud rankings require console configuration. Do not commit
`app/google-services.json`, service-account keys, or OAuth client secrets.

## 1. Firebase

1. Create or select the Google Cloud project already linked to the game's Play
   Games Services configuration.
2. Add Android app `com.antash.invaders`.
3. Add the signing fingerprints listed below.
4. Download `google-services.json` to `app/google-services.json`.
5. Enable Firebase Authentication's Anonymous provider.
6. Create the default Firestore database in a nearby region.
7. Register the Android app with Firebase App Check:
   - use the debug provider only for development;
   - use Play Integrity for release builds.
8. Copy `firebase/.firebaserc.example` to `firebase/.firebaserc` and replace the
   demo project ID.

## 2. Play Games Services

The existing Play Games Services app ID is `349463682343`. The custom
leaderboard does not use Google's leaderboard product; the SDK is retained only
to obtain the signed-in player's public display name.

In Play Console:

1. Open **Grow > Play Games Services > Setup and management > Configuration**.
2. Confirm package `com.antash.invaders`.
3. Add an Android credential for every signing SHA-1 used below.
4. Add development Google accounts on the **Testers** page.
5. Publish the Play Games Services configuration before production testing.
6. Also add the Play App Signing SHA-1 and SHA-256 shown in Play Console. These
   normally differ from a locally signed release APK.

The game starts without Play Games. Authentication is requested only when the
leaderboard is opened. If authentication is unavailable or cancelled, the game
labels the local row `YOU` and hides the header identity. The real Play Games
display name replaces it only after authentication succeeds.

For certificate testing over ADB, build the debuggable variant signed with the
local release certificate:

```bash
./gradlew assembleDeviceTest
adb install app/build/outputs/apk/deviceTest/app-deviceTest.apk
```

Play Games status `10002 (DEVELOPER_ERROR)` means the package/app ID/signing
credential combination is not accepted. Register the relevant SHA-1 below or
install an internal-test build signed by Play App Signing.

## 3. Current signing fingerprints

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

## 4. Deploy and verify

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

- the game reaches its menu without a sign-in prompt;
- opening the leaderboard authenticates Play Games;
- the header and ranking row use the Play Games display name;
- one completed run creates one score submission;
- all-time and weekly rankings refresh;
- cached rankings and pending-score retry work offline;
- App Check reports valid production requests before enforcement is expanded.
