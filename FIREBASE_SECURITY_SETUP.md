# Firebase setup for Ali Jobmate

## Android configuration

The Firebase Android configuration file is already present at
`app/google-services.json`. Its Android package must match
`com.ali.jobmate`. Never paste service-account private keys, Admin SDK keys,
or signing secrets into source code or this file.

## Enable Authentication

1. Open https://console.firebase.google.com/ and select the Ali Jobmate project.
2. Open **Authentication → Sign-in method**.
3. Enable **Email/Password** and save.
4. Email verification and password reset links are sent by Firebase Auth.
5. Google sign-in is intentionally hidden in the app until the provider and OAuth
   SHA fingerprints are verified end-to-end.
6. Phone sign-in requires enabling **Phone** and configuring the SMS region policy.
   Firebase phone authentication uses an SMS verification code (OTP), not a
   phone-number-plus-password credential. Do not implement a fake phone/password
   flow or store user passwords in Firestore.

## Publish Firestore rules

1. Open **Firestore Database → Rules** in Firebase Console.
2. Replace the rules with the repository's `firestore.rules`.
3. Click **Publish**.
4. Test profile save/read, application save/read, fee and reminder sync, and image
   sync using two test devices signed into the same account.
5. Confirm that a user cannot read or write another user's private documents.

The app stores its local profile/application data in Android Keystore-backed
EncryptedSharedPreferences. NID, passport, birth-registration identifiers,
passwords, OTPs and secret-like fields are excluded from profile and application
cloud payloads. Profile photo/signature and sanitized profile/application data
may sync to the signed-in account. Applications include their fee and reminder
fields so they can be restored on another device.

Firestore rules are committed but do not become active until published in the
Firebase Console. Do not use permissive test rules.
