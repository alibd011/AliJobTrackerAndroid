"use strict";

const { applicationDefault, initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");

const uid = process.env.FIREBASE_UID;
if (!uid || !uid.trim()) {
  console.error("Missing FIREBASE_UID. Copy the account UID from Firebase Authentication.");
  process.exit(1);
}
if (!process.env.GOOGLE_APPLICATION_CREDENTIALS) {
  console.error("Missing GOOGLE_APPLICATION_CREDENTIALS. Point it to a service-account JSON stored OUTSIDE this repository.");
  process.exit(1);
}

initializeApp({ credential: applicationDefault() });

async function main() {
  const auth = getAuth();
  const user = await auth.getUser(uid.trim());
  const existingClaims = user.customClaims || {};
  await auth.setCustomUserClaims(user.uid, { ...existingClaims, admin: true });
  console.log("Publisher claim enabled for Firebase UID:", user.uid);
  console.log("No credential contents were printed. Sign out and back in to refresh the app's ID token.");
}

main().catch((error) => {
  console.error("Could not set publisher claim:", error.message || error);
  process.exitCode = 1;
});
