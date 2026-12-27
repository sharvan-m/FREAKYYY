# Releasing Freaky

## GitHub

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. `./gradlew assembleRelease` (needs `keystore.properties`, never committed).
3. Attach the APK to the GitHub Release as `Freaky.apk`, next to `update.json` (version, link, SHA-256, notes).
   Freaky reads that file to update itself. Update `README.md` and add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
4. Commit, tag, push, and create the GitHub Release.

## F-Droid

F-Droid builds apps from source itself; you don't upload an APK.

1. Make the repository public and tag each release (`git tag v2.8 && git push --tags`).
2. Store text is in `fastlane/metadata/android/` (already in this repo).
3. Open a "Request For Packaging" issue at https://gitlab.com/fdroid/rfp/-/issues with the repo
   URL, or submit a metadata merge request to https://gitlab.com/fdroid/fdroiddata.
4. Expect the anti-feature **NonFreeNet** (the app relies on the Gemini API). Accessibility
   automation is allowed on F-Droid.
