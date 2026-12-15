# Release signing setup

The normal CI build produces a debug-signed APK for device testing. The release
workflow intentionally does not publish a debug APK as a production release.

To enable signed release publishing:

1. Generate a private Android release keystore on a trusted computer. Keep the
   `.jks` file and passwords private and backed up securely.
2. Convert the keystore file to Base64. On Windows PowerShell:
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes(".\\ali-jobmate-release.jks")) | Set-Clipboard
   ```
3. In GitHub, open the repository **Settings → Secrets and variables → Actions**
   and add these repository secrets:
   - `ALI_RELEASE_KEYSTORE_BASE64`
   - `ALI_RELEASE_STORE_PASSWORD`
   - `ALI_RELEASE_KEY_ALIAS`
   - `ALI_RELEASE_KEY_PASSWORD`
4. Run **Actions → Publish signed Ali Jobmate release**, provide a release tag
   such as `v2.2`, and confirm the workflow verifies the APK signature.

Never commit the keystore, its passwords, or Base64 keystore content to the repo.
The release signing workflow is configured but cannot run until these private
GitHub secrets are supplied by the repository owner.
