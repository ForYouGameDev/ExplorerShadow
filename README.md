# Shadow GitHub Uploader

Native Android app (Kotlin, Jetpack Compose, Material 3) that browses your phone's storage,
lets you multi-select files and whole folders, and uploads them to a GitHub repository/branch
as **one commit** using the Git Data API (blobs → tree → commit → fast-forward ref update).

## Build the APK on GitHub (no PC needed)
1. Create a new repository on GitHub and upload the **contents** of this project
   (so `settings.gradle.kts` and `.github/` are at the repo root).
2. Open **Actions → Build debug APK → Run workflow** (it also runs on every push).
3. When it finishes, open the run and download the artifact **shadow-github-uploader-debug** → unzip → install the APK.

## Register the GitHub OAuth App (once)
1. GitHub → Settings → Developer settings → OAuth Apps → **New OAuth App**.
2. Any name; Homepage URL and Callback URL can be `https://github.com` (the device flow does not use the callback).
3. After creating it, tick **Enable Device Flow** and save.
4. Copy the **Client ID** (public, not a secret). Do **not** generate or embed a client secret.
5. Either type the Client ID on the app's login screen, or bake it in: in the GitHub repo go to
   Settings → Secrets and variables → Actions → **Variables** and add `OAUTH_CLIENT_ID`.

The app requests the `repo` scope (needed to write to private repositories).

## Using the app
- **Files tab → Add…** grants access to a folder through Android's Storage Access Framework
  (no broad storage permission is requested). Android 11+ does not let apps be granted the storage root
  or the Download folder itself — choose a sub-folder, or use *Pick individual files*.
- Tap files to select, tap folders to open, long-press a folder to select it whole (recursive).
- Choose repository and branch (or create a branch), then **Upload**. Pick the destination folder, commit message, optional new branch.
- Existing files are never replaced silently: you get a conflict screen. Nothing is deleted, nothing is force-pushed.
- Uploads run in WorkManager, survive app/process death and resume where they stopped.

## Release APK
```
keytool -genkeypair -v -keystore release.jks -alias shadow -keyalg RSA -keysize 4096 -validity 10000
SHADOW_KEYSTORE=release.jks SHADOW_KEYSTORE_PASSWORD=... SHADOW_KEY_ALIAS=shadow SHADOW_KEY_PASSWORD=... ./gradlew assembleRelease
```
Output: `app/build/outputs/apk/release/`. Never commit the keystore.

## Limits
GitHub rejects files over 100 MB (rejected before upload; >50 MB warns). Max 20,000 files per upload.

## Revoking access
Log out in Settings (deletes the stored token), then revoke at https://github.com/settings/applications.

## Tests
`./gradlew testDebugUnitTest` – path validation, git hashing, streaming body, device-flow polling.
See `TESTING.md` for the manual device checklist.
