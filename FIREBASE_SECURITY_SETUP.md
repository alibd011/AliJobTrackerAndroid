# Firebase setup for Ali Jobmate

## Android configuration

The Firebase Android configuration file is already present at
`app/google-services.json`. Its Android package must match
`com.ali.jobmate`. Never paste service-account private keys, Admin SDK keys,
or signing secrets into source code or this file.

## Enable Authentication

1. Open https://console.firebase.google.com/ and select the Firebase project
   used by Ali Jobmate.
2. Open **Authentication → Sign-in method**.
3. Enable **Email/Password** and save.
4. Enable **Google** and save.
5. In **Project settings → Your apps → Android app**, add the SHA-1 and
   SHA-256 fingerprints for every signing certificate used for testing and
   release. The repository's CI debug certificate SHA-1 is already represented
   in `google-services.json`; add your own local/release fingerprints if they
   differ.
6. Email verification and password reset links are sent by Firebase Auth.
7. Google sign-in still needs an end-to-end test on a real device with a Google
   account after the Google provider is enabled.

The app's supported sign-in methods for this release are **Email/Password and
Google**. Firebase phone authentication is OTP-based; phone-number-plus-password
is not supported and must not be simulated or stored in Firestore.

## Publish Firestore rules

1. Open **Firestore Database → Rules** in Firebase Console.
2. Replace the rules with the repository's `firestore.rules`.
3. Click **Publish**.
4. Test profile save/read, application save/read, fee and reminder sync, and
   photo/signature sync using two devices signed into the same account.
5. Confirm that a signed-in user cannot read or write another user's private
   documents, and unauthenticated private access is denied.
6. Photo/signature media documents must accept the five fields written by the app:
   `imageBase64`, `width`, `height`, `sizeBytes`, and `updatedAt`. The rules enforce
   300×300 / under 100 KB for photos and 300×80 / under 50 KB for signatures.

The app stores local profile/application data in Android Keystore-backed
EncryptedSharedPreferences. NID, passport, birth-registration identifiers,
passwords, OTPs and Teletalk credential-like fields are excluded from profile
and application cloud payloads. Sanitized profile/application data and the
profile photo/signature may sync to the signed-in account. Applications include
their fee and reminder fields so they can be restored on another device.

Firestore rules are committed but do not become active until published in the
Firebase Console. Do not use permissive test rules.


## Shared circular catalogue access

The `public_job_circulars` collection is readable by signed-in users. **Any signed-in user can contribute a new circular** when the app collects it from an approved official government, autonomous/semi-government, or bank source. Firestore rules validate the allowed categories, required fields, HTTPS URL and approved source domains. The Android client uses a transaction to check whether the URL-derived document already exists; ordinary users can create a missing record but cannot overwrite or delete an existing record. Only trusted administrators may update or delete catalogue entries.

The app subscribes to the shared collection as soon as an authenticated session opens it. New records contributed by one user are delivered to other signed-in users through Firestore's live snapshot updates. Website collection still runs on user devices; Firebase is the shared catalogue, not a central website crawler.

## Government and bank circular catalogue (200 items)

The Android app publishes only non-private circulars (government, autonomous/semi-government and bank categories) to the `public_job_circulars` collection. Private-sector circulars remain local to each device. Signed-in users read the shared Firebase catalogue; the local cache is retained as an offline fallback. Records are deduplicated by official URL and capped at 200 active circulars.

To automatically remove expired records and enforce the 200-document cap even when contributor phones are offline, configure these GitHub Actions repository secrets:

- FIREBASE_SERVICE_ACCOUNT_JSON: the full Firebase Admin service-account JSON contents (store only as a GitHub Actions secret; never commit it).
- FIREBASE_PROJECT_ID: the Firebase project ID.

The scheduled workflow at .github/workflows/cleanup-firebase-circulars.yml runs every six hours and can also be started manually. It deletes circulars whose application deadline has passed and then retains only the newest 200 active records. It uses the Admin SDK from GitHub Actions; it does not require Firebase Blaze Cloud Functions. Keep the service-account key private and rotate it if it is ever exposed.
