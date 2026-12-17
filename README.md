# CRUSIRE

CRUSIRE is an Android chat app built with Kotlin, Jetpack Compose, Firebase Authentication, and Realtime Database.

## Build

Use JDK 17 and run `./gradlew assembleDebug`. GitHub Actions builds the debug APK on pushes to `main`, pull requests, or manual dispatch.

## Signed production APK

After the workflow is merged to `main`, **Build signed Android APK** builds a signed release APK when manually run from the Actions tab. It uses a persistent Android upload keystore supplied through repository Actions secrets; no keystore or credential is stored in this repository. If you need a new upload key, create it locally with `keytool -genkeypair -v -keystore crusire-release.jks -alias crusire -keyalg RSA -keysize 2048 -validity 10000`.

Create or use your release keystore, then add these repository secrets under **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded keystore file (`base64 -w 0 your-release-key.jks`)
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

In GitHub, open **Actions → Build signed Android APK → Run workflow**. After a successful run, open the run summary, download the `CRUSIRE-production-apk` artifact ZIP, and extract `app-release.apk`. Do not lose or replace the keystore: future updates must be signed with the same key. This repository is a native Android app, so EAS and `EXPO_TOKEN` are not used.

## Firebase setup

The existing `app/google-services.json` configures Firebase project `causeire-943c5`; do not replace it with invented credentials. Enable Email/Password in Firebase Authentication and deploy `database.rules.json` to the Realtime Database before testing accounts or chats.

New accounts use a unique username, recovery email, and password. Email/password sign-in and Firebase email recovery work directly. Username/password sign-in calls the `signInWithUsername` callable in `asia-southeast1`; implement and deploy the backend described in `functions/README.md` for this option to work. Until deployed, use email sign-in.

## Owner and admin authorization

Authorization comes only from Firebase Authentication custom claims, never from user-editable profile data. The owner account must be provisioned by a trusted Firebase Admin SDK process with `{ "owner": true }`; assign this claim to exactly one UID. Admin claims use an `adminPermissions` object with the five keys `user_management`, `chat_moderation`, `reports`, `analytics`, and `app_settings`. Do not grant claims from the Android client. Realtime Database rules enforce chat membership, message ownership, and admin moderation claims.
