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

The app stores local profile/application data in Android Keystore-backed
EncryptedSharedPreferences. NID, passport, birth-registration identifiers,
passwords, OTPs and Teletalk credential-like fields are excluded from profile
and application cloud payloads. Sanitized profile/application data and the
profile photo/signature may sync to the signed-in account. Applications include
their fee and reminder fields so they can be restored on another device.

Firestore rules are committed but do not become active until published in the
Firebase Console. Do not use permissive test rules.


## Shared circular catalogue write access

The `public_job_circulars` collection is readable by signed-in users, but create/update/delete are restricted to Firebase Authentication users with the custom claim `admin: true`. The Android client checks this claim before attempting to publish. Ordinary users can continue to read the shared catalogue and keep their locally collected circular cache; their devices cannot overwrite or delete shared catalogue entries. Set the custom claim only from a trusted Admin SDK environment (never from the Android app). If no trusted publisher is configured, shared catalogue writes remain disabled until an administrator publishes records.
