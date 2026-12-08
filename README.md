# Ali Job Tracker — Android V1 (mobile cloud-build ready)

## Build APK using GitHub from an Android phone
1. Extract this ZIP on your phone (for example with your file manager or ZArchiver).
2. Create a GitHub account and a **private** repository named `AliJobTrackerAndroid`.
3. In the repository, choose **Add file → Upload files** and upload the contents of the extracted `AliJobTrackerAndroid` folder (including the hidden `.github` folder; if your mobile browser hides it, create `.github/workflows/android-apk.yml` manually and paste the workflow from this project).
4. Commit the files to the `main` branch.
5. Open the repository's **Actions** tab. Select **Build Ali Job Tracker APK** and press **Run workflow** if it has not started automatically.
6. Wait for the workflow to finish with a green check.
7. Open the completed workflow run, scroll to **Artifacts**, and download `Ali-Job-Tracker-debug-apk`.
8. Extract the artifact ZIP, tap the APK, and allow installation from that source if Android asks.

## What's included
- Multiple applicant profiles (basic personal and SSC/HSC fields)
- Local application records (organization, post, URL, roll, User ID, exam date, status)
- Teletalk-only HTTPS WebView
- Basic heuristic form-field autofill
- Local storage on the phone
- GitHub Actions workflow to build a debug APK in the cloud

## Important limitations
- This is a starter MVP, not the full feature set in the master prompt.
- Teletalk forms vary; autofill is heuristic and may miss or misidentify fields. Always verify every field.
- Photo/signature upload assistance, automatic notice monitoring, PDF result parsing, Telegram/email/push notifications, cloud sync and backend are not implemented yet.
- CAPTCHA, OTP, payment and final submission remain manual and user-controlled.
- The APK produced by this workflow is a debug/test APK, not a Play Store release-signed APK.
- Keep your GitHub repository private because source code may contain implementation details. Do not commit real NID, passwords, OTPs, or personal applicant documents.
