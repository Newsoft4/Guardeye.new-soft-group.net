# Guard Eye website and organisation portal

_Final version 1.1 · 20 October 2026 · Newsoft International Ltd_

One Flask application serves both the public Guard Eye website at new-soft-group.net and the paid
web version for banks and other organisations.

- The public website (`/`, `/organisations`, `/access`, `/privacy`) presents the app, plays the demo
  video, links the Google Play listing (`GUARDEYE_PLAY_URL`) and takes paid access codes. Anyone can
  register and sign in.
- Everything under `/portal` and `/api` is locked until the organisation's payment is confirmed.
- The phone app downloads the signed risk list from `/v1/risklist.json`; that stays public.

## Public endpoints the phone app uses

| Endpoint | Purpose |
| --- | --- |
| `GET /v1/risklist.json` (+ `.sig`) | Signed risk list, genuine-app list and helplines for Recovery mode |
| `POST /v1/redeem`, `POST /v1/join` | Access code or organisation join code (see below) |
| `POST /v1/scam/report` | Community scam-call report: `{"number_hash": sha256, "country": "NG"}`. Counts per hash; one report per phone per hour per number |
| `GET /v1/scam/check?h=` | Reports for one hash |
| `GET /v1/scamlist.json` | Hashes with 3 or more reports; the app downloads it daily and checks calls offline |

The server never receives a phone number, only SHA-256 hashes made on the phone.

## What a paying organisation gets

| Page | Purpose |
| --- | --- |
| `/portal` | Subscription status and risk-list summary |
| `/portal/risklist` | Browse and search the listed apps |
| `/portal/keys` | Create and revoke API keys (up to 5 active) |
| `/portal/docs` | API guide |
| `/portal/demo` | The interactive Guard Eye simulation |
| `GET /api/v1/check` | Is this Android package risky, and does its certificate match the genuine publisher? |
| `GET /api/v1/risklist` | The whole signed list |

## How payment opens the portal

1. **Card, through Paystack.** The portal creates the payment, sends the customer to Paystack, and on return
   asks Paystack directly whether that payment succeeded for the right amount and currency. A Paystack
   webhook does the same in case the customer closes the browser. Card details never touch this server.
2. **Invoice or bank transfer.** The customer presses "Request an invoice". When the money arrives, staff run:

       flask --app app activate customer@bank.example --months 12 --plan standard --note "INV-0042"

   `flask --app app orgs` lists organisations and recent invoice requests.
3. **Paid access code.** The usual route for invoice and bank-transfer customers. When the money
   arrives, staff issue a code and send it to the customer:

       flask --app app codes new --plan standard --months 12 --note "INV-0042, Sample Bank"

   The code looks like `GFD-K7MP-3QXW-9RTD`. The customer enters it at `/access` on the website (or at
   `/redeem` once signed in); it opens the portal for the plan and months it was issued for, and works
   once only. Codes are stored as SHA-256 hashes, so a copy of the database does not reveal them; the
   plain code is printed once, when issued. Wrong guesses are limited to five per 15 minutes per
   address. `flask --app app codes list` shows issued codes by their first block and whether each has
   been used. `--count 10` issues several at once, for a reseller or a group of branches.
Employee seats: when issuing a code the administrator sets how many employees the organisation may invite.
There is no fixed limit; Newsoft decides per organisation (10, 1,000, 100,000 or more). The organisation
invites staff from **Members** (`/portal/members`) by pasting email addresses; each person receives a
personal join code `GFJ-XXXX-XXXX-XXXX` by email (or the organisation downloads the codes once and sends
them itself). The employee enters it in the app under Settings, Your access; the app calls `POST /v1/join`,
which marks the code used and returns the organisation's name and expiry. A freed seat cancels its code.
The administrator page shows the pool: organisations with seats, seats ordered, invited and joined, and a
table per organisation.

4. **Administrator page (the usual way).** The Newsoft administrator signs in with the address in
   `GUARDEYE_ADMIN_EMAIL` (default `info.ntt@proton.me`; register that address once like any
   organisation) and opens **Administrator** in the menu. The private panel issues a code for
   **1 month, 3 months, 1 year or 2 years**, with the customer's email and a payment note, and either
   emails it (through the SMTP settings below) or shows it once for copying. The page lists every code
   issued, who it was for, whether it was emailed and whether it has been used, and every registered
   organisation. No other account can open the page (HTTP 403).
5. **Batches for banks and organisations.** The same panel issues up to **50,000 codes at once** for
   **1, 2 or 3 years**. The codes go to one email address as a CSV file (or are downloaded once, after
   which the file is deleted from the server). The organisation shares one code with each person or
   branch; each person registers with their own email, enters their code, and can change their password
   at any time by email (`/forgot`, link valid 2 hours, one use) or from the **Password** menu.
   **API sharing** for a bank's own systems is the same panel with one code for 1, 2 or 3 years: the bank
   enters it on its portal account and then creates up to 5 API keys for the app-check and risk-list APIs.

A plan whose `amount_minor` is 0 in `plans.json` shows "Price on request" and offers the invoice route only.
**Both shipped plans are set to 0. Put real prices in before launch** (amounts are in kobo for NGN).

## Settings (environment variables)

| Variable | Meaning |
| --- | --- |
| `GUARDEYE_SECRET_KEY` | Required. Long random string that signs session cookies: `python3 -c "import secrets; print(secrets.token_hex(32))"` |
| `PAYSTACK_SECRET_KEY` | Paystack secret key. Without it, card payment is switched off. |
| `GUARDEYE_ADMIN_EMAIL` | The one sign-in allowed to open the administrator page. Default `info.ntt@proton.me`. |
| `GUARDEYE_SMTP_HOST`, `GUARDEYE_SMTP_PORT`, `GUARDEYE_SMTP_USER`, `GUARDEYE_SMTP_PASSWORD`, `GUARDEYE_SMTP_FROM` | Outgoing email for access codes. Codes are sent only from `info.ntt@proton.me` (the default `GUARDEYE_SMTP_FROM`), so the SMTP settings must be those of that mailbox (Proton Mail Bridge or Proton's SMTP submission for business accounts). Without a host the administrator can still issue and copy codes. |
| `GUARDEYE_PRIVACY_APPROVED` | Approved on 21 October 2026, so the default is `1`. Set to `0` only to show the draft banner on `/privacy` again while a revision is reviewed. |
| `GUARDEYE_PLAY_URL` | The Google Play listing address, once the app is published. Until it is set the website shows "Coming to Google Play". |
| `GUARDEYE_BASE_URL` | Public address, for example `https://new-soft-group.net`. Used for the Paystack return link. |
| `GUARDEYE_DB` | Path of the SQLite database file. Back it up. |
| `GUARDEYE_RISKLIST_DIR` | Folder holding `risklist.json` and `risklist.json.sig` (default `../risklist`). |
| `GUARDEYE_PLANS` | Path of `plans.json`. |
| `GUARDEYE_COOKIE_SECURE` | Leave unset in production. Set to `0` only for local testing over http. |

In the Paystack dashboard set the webhook URL to `<base url>/webhooks/paystack`.

## Where it is hosted

Guard Eye's servers (this portal and the risk list the phone app downloads) are hosted with
**Infomaniak in Switzerland**, chosen for privacy and to protect the journalists and environmental
defenders who use Guard Eye (Chairman's decision, 13 October 2026). The public address is
**new-soft-group.net**: the portal at `https://new-soft-group.net`, the risk list at
`https://new-soft-group.net/v1/risklist.json` and the privacy policy at `https://guardeye.new-soft-group.net/privacy`.

- Use an Infomaniak cloud server or VPS in a Swiss data centre. The steps below apply unchanged.
- Serve the risk list directly. Do not put a third-party content delivery network in front of it:
  it would see the address of every phone that downloads the list.
- Keep web server access logs for no more than 7 days.
- The servers hold no data about phone owners. The only personal data is the name and work email of
  each organisation account on this portal. The controller is Newsoft International Ltd (UK); Switzerland is an
  adequate destination under UK data protection law, so no further transfer basis is needed.

## Deploying (Linux server, nginx, HTTPS)

    python3 -m venv /opt/guardfraud247/venv
    /opt/guardfraud247/venv/bin/pip install -r requirements.txt
    # /etc/guardfraud247.env holds the variables above, readable by the service user only
    /opt/guardfraud247/venv/bin/gunicorn --workers 3 --bind 127.0.0.1:8077 app:app

Put nginx in front with a TLS certificate, proxying to `127.0.0.1:8077` and passing
`X-Forwarded-For` and `X-Forwarded-Proto`. Run gunicorn under systemd with `EnvironmentFile=/etc/guardfraud247.env`.
If the portal sits behind a proxy, add werkzeug's `ProxyFix` so sign-in limits see the real client address.

## Limits of this version

- No email verification at registration yet (password reset by email exists). Add verification before
  opening registration to the public.
- Batch files wait in `GUARDEYE_BATCH_DIR`, in plain text, until downloaded once (then deleted). Clear the folder if a download is abandoned.
- API rate limits are counted per server process. With several gunicorn workers the effective limit is
  higher than the plan's figure; move the counter to Redis when that matters.
- SQLite suits one server. Move to PostgreSQL before running more than one.
- The privacy policy was approved on 21 October 2026. It links the Swiss Federal Act on Data Protection, the
  UK GDPR and Data Protection Act 2018 (for Newsoft International Ltd, the developer), the Nigeria Data
  Protection Act 2023 (for Newsoft Plc, which markets the app in Nigeria) and the GDPR.
- Contact addresses are `enquiry@new-soft-group.net` and `privacy@new-soft-group.net` (set in `app.py`);
  create both mailboxes at Infomaniak before launch.

## Tests

    python3 -m unittest discover -s tests -v
