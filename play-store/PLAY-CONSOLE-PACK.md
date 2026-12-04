# Guard Eye: Google Play Console submission pack

_Final version 1.1 · 20 October 2026 · Newsoft International Ltd_

Everything to type or upload in Play Console, in the order the Console asks for it.
Prepared 13 October 2026. Google changes its forms and limits; check each screen on the day.

## What is ready and what is not

| Item | State | Where |
| --- | --- | --- |
| Store listing text | Ready, below | Section 2 |
| App icon, 512 x 512 | Ready | `graphics/icon-512.png` |
| Feature graphic, 1024 x 500 | Ready | `graphics/feature-graphic-1024x500.png` |
| Declaration answers | Ready, below | Sections 4 and 5 |
| Release notes | Ready, below | Section 7 |
| Phone screenshots (at least 2) | Ready: five taken from the running app, 21 October 2026 | `graphics/screenshots/` |
| Signed app bundle (`app-release.aab`) | App compiled and running on a phone (21 October 2026); build the signed bundle as in `docs/RELEASE.md` | Section 6 |
| Privacy policy web page | Approved after legal review, 21 October 2026; goes live with the website at guardeye.new-soft-group.net/privacy | Section 2 |
| Play developer account for Newsoft | **For the Chairman to open** | Section 1 |

Nothing can be uploaded to Play Console until the first three "Not ready" items are done.

## 1. Developer account

| Field | Value |
| --- | --- |
| Account type | Organization |
| Organization name | Newsoft International Ltd |
| Address | Winstre Road, Borehamwood, London, United Kingdom (company number 11564121) |
| Website | https://guardeye.new-soft-group.net |
| Developer name shown on Google Play | Newsoft International Ltd |
| Contact email shown on Google Play | enquiry@new-soft-group.net |
| Contact phone | |
| Fee | US$25, one time, by card |

Use a Google account owned by the company. Google may ask for a D-U-N-S number for an organization account; confirm during sign-up.

## 2. Store listing (Grow > Store presence > Main store listing)

| Field | Limit | Text |
| --- | --- | --- |
| Default language | | English (United Kingdom), en-GB. Add listings for French, Arabic, Portuguese, Spanish, Swahili, Kanuri and Hausa when those app translations ship; Google Play has no Kanuri listing language, so Kanuri appears inside the app only. |
| App name | 30 characters | Guard Eye Mobile Security App |
| Short description | 80 characters | Blocks remote-control apps and warns you when your phone is being watched. |
| App category | | Tools |
| Tags | | Security |
| Email | | enquiry@new-soft-group.net |
| Website | | https://new-soft-group.net |
| Privacy policy | | https://guardeye.new-soft-group.net/privacy (must be live before submission) |

The name Guard Eye was chosen by the Chairman on 13 October 2026. Check trademark and Play Store availability before submission (specification, section 11).

**Full description (limit 4,000 characters):**

```
Guard Eye protects your phone from people who try to see or control it from far away.

Many scams start with a phone call. Someone claiming to be from your bank asks you to install an app "to fix a problem". That app lets them watch your screen and read your codes. Guard Eye is built to stop this.

WHAT Guard Eye BLOCKS
• Known remote-control apps. While the Shield is on, these apps cannot connect to the internet, so nobody can use them to see or control your phone.
• Screenshots and screen recording of anything you keep in the Guard Eye vault.
• All app internet access, with one Panic lockdown button, if you think someone is inside your phone right now. Calls and SMS keep working.
• Incoming calls during your quiet hours. Choose the times and days; the phone does not ring, while internet, SMS and your own calls carry on. Numbers you list, and anyone who rings twice in three minutes, still get through.

WHAT Guard Eye WARNS YOU ABOUT
• A remote-control app being installed, with a stronger warning if you are on a call.
• An app starting to record while you are on a call, naming the apps on your phone that can record calls.
• An app gaining the power to read your screen, read your notifications or control your phone.
• USB or wireless debugging being switched on.
• Your screen being shown on another display.
• A banking app that is not the genuine one.

BUILT TO RESIST PRESSURE
A scammer will tell you to switch your protection off. Guard Eye makes you wait 10 minutes first, and tells you plainly: if someone on a call asked you to do this, it is a scam.

EVIDENCE YOU CAN USE
Guard Eye records each blocked attempt and where the app tried to connect. You can export it as a PDF for your bank or the police.

YOUR PRIVACY
• Guard Eye has no account and asks for no phone number or email.
• Scan results, alerts and your vault stay on your phone.
• Guard Eye collects no personal data.

WHAT Guard Eye CANNOT DO
We would rather tell you now.
• It cannot stop screenshots inside other apps, such as chat or banking apps.
• It cannot guarantee that it will find advanced spyware.
• It cannot stop someone photographing your screen with another device.
• It reduces remote-access fraud. It cannot stop a scam where you read a code out to a caller.

PERMISSIONS, IN PLAIN WORDS
• List of installed apps: to find remote-control and fake apps. The list never leaves your phone.
• VPN: Guard Eye uses Android's VPN feature as a firewall on your phone. It drops traffic from blocked apps. It does not send your traffic anywhere and does not read it.
• Notifications: to warn you.
• Runs in the background: to keep watch and keep the Shield on.

Guard Eye is developed by Newsoft International Ltd, United Kingdom, and marketed by Newsoft Plc, Nigeria.
Questions: enquiry@new-soft-group.net
```

## 3. Graphics

| Asset | Requirement | File |
| --- | --- | --- |
| App icon | 512 x 512, 32-bit PNG, up to 1 MB | `graphics/icon-512.png` |
| Feature graphic | 1024 x 500, PNG or JPEG | `graphics/feature-graphic-1024x500.png` |
| Phone screenshots | At least 2, up to 8 | `graphics/screenshots/01-home.png`, `02-apps.png`, `03-vault.png`, `04-settings.png`, `05-alerts.png` (1170 x 2340, padded to the 2:1 limit Play allows) |

Five screenshots are ready: Home with the Shield on (safety score 85), Apps, the Vault lock screen, Settings and the Alerts log (casting, Panic lockdown and USB-debugging alerts). Optional additions: the scam warning; Panic lockdown; Quiet hours.
Screenshots must show the real app. Do not use the simulation from the demo page.

## 4. App content (Policy > App content)

| Form | Answer |
| --- | --- |
| Privacy policy | https://guardeye.new-soft-group.net/privacy |
| App access | All functionality is available without special access. No login |
| Ads | No, the app contains no ads |
| Content rating questionnaire | Category: Utility, productivity, communication or other. No violence, sexual content, gambling, drugs or user-to-user communication |
| Target audience | 18 and over |
| News app | No |
| Data safety | See the table below |
| Government app | No |
| Financial features | None. Guard Eye offers no financial service |
| Health | No health features |

**Data safety form**

| Question | Answer |
| --- | --- |
| Does your app collect or share any of the required user data types? | No |
| Is all user data encrypted in transit? | Not applicable; no user data is sent. Risk-list downloads use HTTPS |
| Do you provide a way for users to request that their data is deleted? | Not applicable; Newsoft holds no user data |

Google treats the list of installed apps as personal and sensitive data. It is processed on the phone only and never transmitted, which is why the answer above is "No". If a later version sends any of it off the phone, this form must change first.

## 5. Sensitive permission declarations

Google reviews these by hand. Each needs a short video of the feature in use.

**All installed apps (`QUERY_ALL_PACKAGES`)**

- Core purpose: device security. Guard Eye scans every installed app against a signed list of remote-control, screen-mirroring and stalkerware apps, and checks that listed banking apps carry their genuine publisher's signature.
- Why a narrower method will not do: the risky app is not known in advance; any installed app may be one.
- Disclosure: the first screen tells the user what is read and that it stays on the phone, and nothing is scanned before the user agrees.
- Category to select: antivirus / device security.

**VPN service (`VpnService`)**

- Purpose: an on-device firewall. Android routes only the apps the owner has chosen to block (or, in Panic lockdown, all apps) into a local tunnel, and Guard Eye drops the packets.
- No traffic is forwarded to any server, collected, stored beyond the destination address of blocked attempts on the phone, redirected, or used for advertising.
- The VPN is core to the app's stated function and is described in the store listing.

**Foreground services (special use)**

| Service | What it does | Why it must run continuously |
| --- | --- | --- |
| Shield | Keeps the firewall tunnel open | Blocking stops if the service stops |
| Monitor | Watches for new installs and risky permission changes and alerts the owner | An alert that arrives late does not prevent the fraud |

**Full-screen intent**

- Used only for the call-time scam warning, when a remote-control app is installed while the user is on a call.
- If Google refuses this permission, remove it from the manifest. The warning still arrives as a high-priority notification.

## 6. Upload order (Release)

1. Build `app-release.aab` as described in `docs/RELEASE.md`.
2. Testing > Internal testing: create a release, upload the bundle, add Newsoft staff as testers.
3. Enrol in Play App Signing when the Console offers it.
4. After internal testing on real phones: Closed testing, then Production.
5. Countries: start with Nigeria, then widen.

## 7. Release notes for version 1.0.0 (limit 500 characters)

```
First release of Guard Eye.
• Shield: blocks known remote-control apps
• Warnings when an app gains the power to see or control your phone
• Scam warning during phone calls
• Panic lockdown
• Fake banking app check
• Secure vault that cannot be screenshotted
```
