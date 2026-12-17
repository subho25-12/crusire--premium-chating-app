# Username sign-in callable contract

The Android client calls the `signInWithUsername` Firebase callable in `asia-southeast1` with `{ username, password }`. This project does not include or deploy the callable; username sign-in stays unavailable until a trusted backend implements it.

The callable must normalize and validate the username, apply abuse/rate limits, resolve `usernames/{lowercaseUsername}` to a UID with Admin SDK access, and verify the submitted password against that UID's Firebase Email/Password account through the Identity Toolkit `accounts:signInWithPassword` API. Confirm the returned UID matches the username index, then mint and return `{ customToken }` for that same UID. Never mint a token from username alone, log passwords, or return the account's recovery email. Keep email/password sign-in and `sendPasswordResetEmail` available for account recovery.

Username registration writes the unique username index only after Firebase Authentication creates the account. The callable must treat that index and the corresponding profile as server-side lookup data, not trust client-supplied UIDs or email addresses.
