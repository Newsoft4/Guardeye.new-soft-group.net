# Android source goes here

This folder receives the Android project (`app/`, `core/`, `gradle/`, `gradlew`, `build.gradle.kts`,
`settings.gradle.kts`, `gradle.properties`) from the GuardFraud247 source tree held by Newsoft's developer.

Steps for the developer, once:

1. Unpack the last `guardfraud247-source.zip` on your machine.
2. Run the rename tool from this repository against it:

       python3 tools/rename_to_guardeye.py /path/to/guardfraud247

   It renames the app to **Guard Eye** in every string, document and build file, changes the access-code
   prefixes (GEY-, GEJ-, gey_), the settings prefix (GUARDEYE_), copies the new launcher icon in, and leaves
   the package name `com.newsoftplc.guardfraud247` alone so existing test installs still upgrade.
   Add `--package` to also rename the package to `com.newsoftplc.guardeye` (new app identity; do this only
   before the first Play release).
3. Copy the renamed `android/` folder into this folder and push to `main`. GitHub builds a debug APK as a check.
4. Add the five secrets listed at the top of `.github/workflows/build-apk.yml`. Make the keystore with
   `tools/build_release.sh` (in the source tree) or:

       keytool -genkeypair -v -keystore upload.jks -alias guardeye -keyalg RSA -keysize 4096 -validity 9125

5. Tag a release: `git tag v1.0.0 && git push origin v1.0.0`. GitHub signs and publishes `guardeye.apk`
   and `guardeye.aab` under Releases; the website's download button points at the latest release.

The rest of the source tree (`web/`, `tools/`, `docs/`, `ios/`) can live beside `android/` in this repository
too, or in a private repository; only `android/` is needed for the APK build.
