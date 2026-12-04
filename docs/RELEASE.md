# Releasing Guard Eye for Android

_Final version 1.1 · 20 October 2026 · Newsoft International Ltd_

Only Newsoft can do these steps (Newsoft International Ltd, which develops the app, holds the accounts; Newsoft Plc markets it in Nigeria): they need Newsoft's Google Play developer account and keys that must
never leave Newsoft's hands.

## 1. One-time set-up

**Risk-list signing key (production)**

    python3 tools/risklist_tool.py keygen /secure/offline/guardfraud247-list-private.pem

Keep the private file offline, with two named custodians. Note the public key it prints.
Delete nothing from `tools/dev-keys`; it is for debug builds only and a release refuses to build with it.

**App upload key**

    keytool -genkeypair -v -keystore upload.jks -alias guardfraud247 -keyalg RSA -keysize 4096 -validity 9125

Enrol the app in Play App Signing so Google holds the app signing key and this key only uploads.

**Google Play developer account**: an organisation account in Newsoft's name.

## 2. For every release

**One command.** On the machine that compiles the app, run `sh tools/build_release.sh` from the repository root. The first run creates the upload keystore (`android/upload.jks`) and the production risk-list key (`secure/guardfraud247-list-private.pem`) and asks for the keystore password; every run signs the shipped list and builds `android/app/build/outputs/bundle/release/app-release.aab`. Back up both key files offline with two named custodians. The steps below are what the script does.

1. Raise `versionCode` and `versionName` in `android/app/build.gradle.kts`.
2. Raise `compileSdk` / `targetSdk` to the level Google Play requires on the submission date.
3. Sign the list that ships inside the app with the production key, and copy both files in:

       python3 tools/risklist_tool.py sign /secure/offline/guardfraud247-list-private.pem web/risklist/risklist.json
       cp web/risklist/risklist.json web/risklist/risklist.json.sig android/app/src/main/assets/

4. Build the bundle. Locally, with `android/keystore.properties` holding `storeFile`, `storePassword`,
   `keyAlias`, `keyPassword`:

       cd android && ./gradlew :app:bundleRelease -PguardeyeListKey=<production public key>

   Or in GitHub: run the "Build and test" workflow by hand with "release" ticked, after adding the
   repository secrets `GUARDEYE_KEYSTORE_BASE64`, `GUARDEYE_STOREPASSWORD`, `GUARDEYE_KEYALIAS`,
   `GUARDEYE_KEYPASSWORD` and `GUARDEYE_LIST_PUBLIC_KEY`.
5. Install the release build on the test devices and run the acceptance criteria (specification section 9).
6. Upload `app-release.aab` to an internal testing track first, then closed testing, then production.

## 3. Google Play declarations (first submission)

These are reviewed by Google and can take several rounds. Check each policy page on the day; they change.

| Declaration | What to say |
| --- | --- |
| `QUERY_ALL_PACKAGES` (Permissions Declaration Form) | Core purpose: device security scan of installed apps for remote-control tools and fake apps. Antivirus / device security is a permitted use. |
| VPN service | The VpnService is an on-device firewall that drops traffic from apps the owner chose to block. No traffic is forwarded, collected or sold. Confirm on the day that the VPN policy accepts a security firewall. |
| Foreground service (special use) | Two services: the firewall, and the background watch that alerts the owner. Record a short video of each. |
| Full-screen intent | Used only for the call-time scam warning. Google may limit this permission to calling and alarm apps; if refused, the warning still arrives as a high-priority notification. |
| Data safety form | No data collected, no data shared. |
| Privacy policy URL | `https://guardeye.new-soft-group.net/privacy`, after legal review. |

The store listing must describe the app as the specification's section 2 does: it blocks known
remote-control apps and alerts the owner to the rest. Do not claim it blocks all hacking.

## 4. Updating the risk list after release

1. Edit `web/risklist/risklist.json` and raise `version` by one. The app refuses a list whose version goes down.
2. Have a second person review the change.
3. `python3 tools/risklist_tool.py sign <private key> web/risklist/risklist.json`
4. Deploy both files to the server. Phones pick the list up within a day.
