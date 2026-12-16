"use strict";

const { cert, initializeApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");

const rawCredentials = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
if (!rawCredentials) {
  console.error("Missing FIREBASE_SERVICE_ACCOUNT_JSON GitHub Actions secret.");
  process.exit(1);
}

function normalizeDigits(value) {
  return value.replace(/[০-৯]/g, digit => String("০১২৩৪৫৬৭৮৯".indexOf(digit)));
}

function parseDeadline(rawValue) {
  if (!rawValue || typeof rawValue !== "string") return null;
  let value = normalizeDigits(rawValue.trim());
  const iso = value.match(/^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})$/);
  let year, month, day;
  if (iso) {
    [, year, month, day] = iso;
  } else {
    const numeric = value.match(/^(\d{1,2})[-/. ](\d{1,2})[-/. ](\d{4})$/);
    if (numeric) {
      [, day, month, year] = numeric;
    } else {
      const monthNames = {
        "জানুয়ারি":"January", "জানুয়ারি":"January", "ফেব্রুয়ারি":"February", "ফেব্রুয়ারি":"February",
        "মার্চ":"March", "এপ্রিল":"April", "মে":"May", "জুন":"June", "জুলাই":"July",
        "আগস্ট":"August", "সেপ্টেম্বর":"September", "অক্টোবর":"October", "নভেম্বর":"November", "ডিসেম্বর":"December"
      };
      for (const [bn, en] of Object.entries(monthNames)) value = value.replaceAll(bn, en);
      const parsed = Date.parse(value);
      if (!Number.isFinite(parsed)) return null;
      const d = new Date(parsed);
      year = d.getUTCFullYear(); month = d.getUTCMonth() + 1; day = d.getUTCDate();
    }
  }
  const y = Number(year), m = Number(month), d = Number(day);
  if (!y || m < 1 || m > 12 || d < 1 || d > 31) return null;
  const result = Date.UTC(y, m - 1, d, 17, 59, 59); // end of day in Bangladesh (UTC+6)
  const check = new Date(result);
  if (check.getUTCFullYear() !== y || check.getUTCMonth() + 1 !== m || check.getUTCDate() !== d) return null;
  return result;
}

async function main() {
  const credentials = JSON.parse(rawCredentials);
  initializeApp({
    credential: cert(credentials),
    projectId: process.env.FIREBASE_PROJECT_ID || credentials.project_id
  });
  const db = getFirestore();
  const snapshot = await db.collection("public_job_circulars")
    .orderBy("collectedAt", "desc")
    .get();

  const now = Date.now();
  const keep = [];
  const remove = [];
  for (const doc of snapshot.docs) {
    const deadline = parseDeadline(doc.get("applyDeadline"));
    if (deadline === null || deadline < now || keep.length >= 200) {
      remove.push(doc.ref);
    } else {
      keep.push(doc.ref);
    }
  }

  for (let i = 0; i < remove.length; i += 450) {
    const batch = db.batch();
    remove.slice(i, i + 450).forEach(ref => batch.delete(ref));
    await batch.commit();
  }
  console.log(`Checked ${snapshot.size} circulars; kept ${keep.length} active records and deleted ${remove.length} expired/overflow records.`);
}

main().catch(error => {
  console.error("Circular cleanup failed:", error.message || error);
  process.exit(1);
});
