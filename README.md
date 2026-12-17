# CRUSIRE

## Sign-in providers

Enable **Email/Password**, **Google**, **Apple**, and **Phone** in Firebase
Authentication. Add the Android app's SHA-1/SHA-256 fingerprints for Google and
phone verification. Apple sign-in also requires the Apple Developer credentials
and OAuth settings configured in Firebase. Download the updated
`google-services.json` after changing Firebase app configuration and replace
`app/google-services.json`.

The app's online visibility and read-receipt settings default to enabled. Users
can turn them off from their profile. Online status is published under
`users/{uid}/online`; private settings, including the block list, belong under
`user_private/{uid}`. Realtime Database rules should allow a signed-in user to
read/write only their own `user_private` and `device_tokens` data. Do not expose
those paths to other clients. The rules must also allow chat participants to
update only their own `readBy/{uid}` receipt and allow the signed-in user to
query online users ordered by `online` (indexed on that child). Apply these
changes to the project's existing rules rather than replacing them wholesale.

## Push notifications

Android registers FCM device tokens at `device_tokens/{uid}/{token}`. The
`notifyOnMessage` Cloud Function sends pushes for new direct and group messages.
Deploy it to the Firebase project after installing the Firebase CLI and signing
in with a project administrator account:

```sh
firebase deploy --only functions:notifyOnMessage --project causeire-943c5
```

The function uses Node.js 22 and the Realtime Database in `asia-southeast1`.
Firebase Cloud Functions deployment may require the project to use the Blaze
plan. The app requests Android notification permission at sign-in; users can
also disable notifications in Android settings.

## Build

```sh
./gradlew assembleDebug
```

The GitHub Actions workflow `Build CRUSIRE APK` builds and uploads the debug APK
as the `crusire-debug-apk` artifact.
