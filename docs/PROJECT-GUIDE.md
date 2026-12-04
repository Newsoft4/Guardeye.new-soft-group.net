# Guard Eye

_Final version 1.1 · 20 October 2026 · Newsoft International Ltd_

Phone security for the general public. Guard Eye is developed by Newsoft International Ltd, Winstre Road, Borehamwood, London, United Kingdom (company number 11564121), and marketed by Newsoft Plc, Suite 409, Adamawa Plaza, Central Business District, Abuja, Nigeria. Guard Eye blocks known remote-control apps,
alerts the owner when anything else gains the power to see or control the phone, and keeps a vault
that cannot be screenshotted. Product specification: "Guard Eye Mobile Security App: Product Specification v1.1".

| Part | Folder | State on 11 October 2026 |
| --- | --- | --- |
| Android app (the one to release) | `android/` | Source complete for version 1. Core logic compiled and tested. **The app module has not been compiled yet** (see below). |
| iPhone app (not released) | `ios/` | SwiftUI source: device health, vault, scam guide. Not compiled; needs a Mac with Xcode. |
| Public website and organisation portal (paid web version) | `web/portal/` | Working and tested: 23 automated tests pass. |
| Signed risk list | `web/risklist/` | Starter list of 13 apps, signed with the development key. |
| Tools | `tools/` | Risk-list signing, text generation, location-table builder, core checks. |

## What has and has not been verified

Verified by running it:

- `android/core` (risk-list parsing and signature check, app matching, fake app detection, packet and
  DNS-name parsing, location lookup, safety score, anti-scam delay): 10 checks pass with the Kotlin compiler.
- The app verifies the same signature the Python signing tool produces (checked end to end).
- `web/portal`: 23 tests pass, covering the paywall, card payment, forged webhooks, double payment,
  paid access codes, the administrator page, batches of codes, password reset, expiry, sign-in limits, API keys and the API.

Not yet verified:

- **The Android app module was written without access to the Android SDK or Maven**, which were blocked
  where it was built. It passed a syntax check and an independent line-by-line review, but its first real
  compile is the CI run in `.github/workflows/build.yml`. Expect a small number of compile fixes.
- Nothing has run on a real phone. The Shield firewall must be proved on the test devices in the
  specification (section 9) before anything else; that is Phase 0 of the roadmap.
- The iPhone source has not been compiled.

## Build the Android app

Needs JDK 17 and the Android SDK (Android Studio installs both).

    cd android
    ./gradlew :core:test :app:assembleDebug
    # APK: android/app/build/outputs/apk/debug/app-debug.apk

Or push this repository to GitHub: the workflow builds the debug APK on every push and attaches it to the run.

Release build and Google Play submission: `docs/RELEASE.md`.

## Run the core checks without Gradle

    KOTLINC=/path/to/kotlinc/bin/kotlinc tools/run_core_checks.sh

## Run the portal

    cd web/portal
    pip install -r requirements.txt
    GUARDEYE_SECRET_KEY=dev GUARDEYE_COOKIE_SECURE=0 flask --app app run
    python3 -m unittest discover -s tests -v

Deployment, payment set-up and manual activation: `web/portal/README.md`.

## Where the code differs from specification v1

| Specification | Code | Reason |
| --- | --- | --- |
| Risk list signed with Ed25519 | ECDSA P-256 with SHA-256 | Built into every Android version from 8.0; Ed25519 is not, and would need an extra cryptography library. |
| Vault has its own PIN | Vault opens with fingerprint, face or the phone's own screen lock | One less secret to forget; no separate PIN to brute-force. |
| Vault relocks after 30 seconds in the background | Relocks immediately | Simpler and stricter. |
| Play Integrity as a second opinion on root | Not yet built | Needs Newsoft's Google Cloud project. |
| Screen-share prompt alert (accessibility service) | Not built | Recommended for version 1.1 in the specification. |
| Private browser in the vault | Not built | A "Should" item. |
| Web version | Public website at new-soft-group.net plus the paid portal for organisations, opened by card payment or a paid access code issued by the Newsoft administrator (info.ntt@proton.me) for 1 month, 3 months, 1 year, 2 years or 3 years, singly or in batches of up to 50,000 for banks and organisations | Chairman's instructions, 11, 13 and 14 October 2026. |
| Languages | English at launch; French, Arabic, Portuguese, Spanish, Swahili, Kanuri and Hausa next. All app text is in `tools/strings_en.py`; each language is one more file run through `tools/gen_strings.py` | Chairman's decision, 14 October 2026. |
| Call-recording guard | Alert when any app starts recording during a call, naming the apps able to record calls; known call recorders on the risk list, alert only | Chairman's instruction, 14 October 2026; code in `MonitorService` and `PermissionAudit.callRecorderCapable`, unverified on devices. |
| Pricing | The app is paid, and High-risk mode is a paid feature unlocked with an access code. Prices still to be set | Chairman's instruction, 14 October 2026. |
| Community scam reports and Recovery mode | Added 16 October 2026 (specification 3.12 and 3.13): "Report this caller" sends only a hash; the app warns before answering calls from reported numbers (call-screening role, no call-log permission); "I think I have been scammed" runs lockdown, lists apps installed in 48 hours, writes the report and dials the helplines carried in the signed risk list | Chairman's choice, 16 October 2026. |
| Quiet hours | Added 20 October 2026 (specification 3.14): incoming calls declined in a chosen window and on chosen days; internet, SMS and outgoing calls unaffected; always-through list of up to 20 numbers, repeat caller within 3 minutes let through; decided on the phone in `core/QuietHours.kt` (checked by "quiet hours"), applied in `community/CallScreener.kt`, set in Settings | Chairman's request, 20 October 2026. |
| Incident report notes | Corrected 25 October 2026 after the first export from a test phone: notes now match the alert type (`footprint/IncidentReport.kt`, `Footprint.notesFor`), and casting alerts carry display kind, size and call state (`monitor/MonitorService.kt`) | Chairman's review of a test report, 25 October 2026. |
| Organisations | Newsoft gives a bank or organisation one access code or API key with a number of employee seats Newsoft decides (10, 1,000, 100,000…); the organisation invites its employees from its portal and each gets a personal join code for the app. The administrator sees the pool: organisations, seats ordered, invited, joined | Chairman's instruction, 16 October 2026. |

## Known gaps to close before release

1. Compile the app in CI or Android Studio and fix what the compiler finds.
2. Phase 0 device proof of the Shield, especially: does blocking hold after reboot, what the footprint
   records on each brand, battery use, and behaviour beside another VPN.
3. Replace the development signing key (see `docs/RELEASE.md`). A release build refuses to compile with it.
4. Fill the genuine-app list. The fake app detector checks nothing until real certificate fingerprints are added.
5. Replace the sample location table (`tools/build_geo_table.py`). The shipped table covers test addresses only.
6. Confirm every starter risk-list entry on a real device.
7. The launcher icon is a natural-looking red eagle eye with the name Guard Eye embossed in red inside the icon (`docs/brand/`); the website uses the animated
   version, which blinks and looks around. Google Play requires a static icon, so the store icon is the open eye.
8. Guard Eye is hosted with Infomaniak in Switzerland at `new-soft-group.net` (decisions of 13 October 2026). The app reads the risk list from `https://new-soft-group.net/v1/risklist.json` and links to the privacy policy at `guardeye.new-soft-group.net/privacy`. Before release, point the domain at the Infomaniak server and confirm both addresses answer over HTTPS. Use `-Pguardfraud247ListUrl` if the list moves.
9. Independent penetration test (specification section 9). The privacy policy was approved after legal review on 21 October 2026.
10. Portal: set real plan prices in `plans.json`; add email verification before opening registration (password reset by email is done).
11. Confirm on real phones that Android's audio-recording callback reports other apps' recordings during a call (call-recording guard).
12. Android app: new screens not yet compiled: "Your access", Recovery mode (`recovery/`), "Report this caller", the call screener and Quiet hours (`community/`, Settings). Bank fraud lines in `web/risklist/risklist.json` (`helplines.banks`) are empty until Newsoft verifies each bank's published number. The Settings screen now has "Your access" where the owner enters an access code (GFD) or an organisation's join code (GFJ); `data/Licence.kt` calls `POST /v1/redeem` or `POST /v1/join` and stores the expiry. Not yet compiled; gate High-risk mode and the Shield on `Prefs.licensed` once the build runs.

## Layout

    android/core   Pure Kotlin logic, no Android types. Unit-tested.
    android/app    The app: scan, shield (VPN firewall), monitor (alerts), vault, footprint (PDF), ui (Compose).
    ios/Guard Eye   SwiftUI app. Generate the project with XcodeGen (ios/project.yml).
    web/portal     Flask portal: accounts, Paystack billing, paywall, API.
    web/risklist   risklist.json and its signature, served to the phone app at /v1/risklist.json.
    tools/         risklist_tool.py, gen_strings.py + strings_en.py, build_geo_table.py, run_core_checks.sh
