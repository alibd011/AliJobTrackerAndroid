# Firebase Firestore security setup

ALI JOBMATE stores only the signed-in user's profile/education document and the
profile-photo/signature image documents in Firestore. Applications, saved jobs,
notice history and reminder state remain on the device.

## Publish the rules

1. Open Firebase Console and select the Firebase project used by this Android app.
2. Open **Firestore Database → Rules**.
3. Replace the current rules with the contents of `firestore.rules`.
4. Click **Publish**.
5. In a signed-in test account, verify profile save/read and photo/signature save/read.
6. Verify that a signed-in user cannot read another user's `users/{uid}/private/*`
   documents, and that unauthenticated reads/writes are denied.

The rules intentionally allow only these private document IDs:
- `data`: `profiles`, `updatedAt`
- `media_photo` and `media_signature`: `imageBase64`, `updatedAt`

Do not deploy permissive test rules. These rules are committed to the repository,
but they do not become active in Firebase until published in the Console or deployed
through an authorized Firebase CLI workflow.
