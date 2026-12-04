# Guard Eye: hosting new-soft-group.net at Infomaniak (Switzerland)

_Final version 1.1 · 20 October 2026 · Newsoft International Ltd_

Step-by-step, in the order the work must be done. Infomaniak changes its Manager screens and prices from time to time; the names below were checked on 14 October 2026.

## What is being hosted

| Part | What it is | Needs |
| --- | --- | --- |
| Public website | home, /organisations, /access, /privacy, style, logo and the demo video | Any web server |
| Risk list | `https://new-soft-group.net/v1/risklist.json` (+ `.sig`), downloaded by the app; also carries the Recovery-mode helplines | Static file over HTTPS |
| App endpoints | `/v1/redeem`, `/v1/join`, `/v1/scam/report`, `/v1/scam/check`, `/v1/scamlist.json` | The portal process |
| Portal | Flask application: organisation sign-in, Members (employee invitations), Paystack billing, access codes (GFD-…), join codes (GFJ-…), API keys, administrator panel for info.ntt@proton.me | Python 3, gunicorn, SQLite, nginx, a process that runs all the time |
| Mail | enquiry@new-soft-group.net and privacy@new-soft-group.net; access codes go out from info.ntt@proton.me | Infomaniak Mail Service; Proton Mail for the sending address |

**Which Infomaniak product.** The portal is a Python process that must run continuously. Infomaniak's shared Web Hosting runs PHP and Node.js sites but not a Python/gunicorn service, and Infomaniak's own guide points Python frameworks to its VPS range. Order a **VPS Cloud** (Linux, Debian 12, the smallest size with 2 vCPU and 4 GB RAM is enough for launch). VPS Lite is cheaper but has no snapshots; VPS Cloud is the safer choice for a security product.

Everything runs on that one server. Staff need: a Newsoft Infomaniak login, an SSH key, the portal source (`web/portal` folder from the Guard Eye source bundle), and the signed `risklist.json`.

## Step 1: Open the Infomaniak account

1. Go to infomaniak.com and choose Sign up / Create an account.
2. Account type: **Organisation**. Name: Newsoft International Ltd. Address: Winstre Road, Borehamwood, London, United Kingdom. The developer company holds the hosting account; Newsoft Plc, Nigeria, markets the app. Use a company email that will outlive any one employee.
3. Switch on **two-factor authentication** straight away (Manager > profile > Security). The server holds the access-code database; the account must not depend on a password alone.
4. Add a payment card. Infomaniak bills in CHF or EUR; a UK company card works directly. If a Nigerian card is used instead it must allow foreign-currency online payment.
5. Add a second staff member as a user of the Organisation (Manager > Organisation > Users) so the account is not held by one person.

## Step 2: The domain new-soft-group.net

If the domain is **not yet registered**: Manager > Domains > Order, search `new-soft-group.net`, buy it for 2 or more years, and leave "Starter hosting" switched off (it is not used). Registering at Infomaniak keeps domain and server in one account and keeps the registrant record in Switzerland.

If the domain **was registered elsewhere**: either transfer it to Infomaniak (Manager > Domains > Transfer, using the authorisation code from the old registrar; it takes up to 5 days) or keep it there and only change its DNS records in Step 4. Transfer is simpler long term.

Switch on **WHOIS privacy** (Infomaniak calls it domain privacy) so the registrant's personal details are hidden.

## Step 3: Order the server

1. Manager > Cloud > **VPS Cloud** > Order.
2. Choose: Linux, **Debian 12**, location Switzerland (Geneva datacentre), the entry size (2 vCPU / 4 GB / 40+ GB SSD). Add a monthly backup/snapshot option if offered.
3. Paste Newsoft's **SSH public key** when asked (generate one on a staff laptop with `ssh-keygen -t ed25519 -C "newsoft-guardfraud247"`; keep the private key off shared computers). Do not choose password-only access.
4. After delivery, note the server's **IPv4 address** from the VPS dashboard. Call it `SERVER_IP` below.
5. In the VPS dashboard, set the hostname to `srv1.new-soft-group.net` and enable the firewall rules the dashboard offers for ports 22, 80 and 443 only.

## Step 4: Point the domain at the server

In Manager > Domains > new-soft-group.net > **DNS zone**, set:

| Type | Name | Value | Purpose |
| --- | --- | --- | --- |
| A | @ | SERVER_IP | new-soft-group.net |
| A | www | SERVER_IP | www.new-soft-group.net |
| A | srv1 | SERVER_IP | server hostname |
| CAA | @ | `0 issue "letsencrypt.org"` | only Let's Encrypt may issue certificates |

Mail records are added in Step 8. If the domain stays at another registrar, enter the same records there. DNS takes a few minutes to a few hours to spread; `nslookup new-soft-group.net` should return SERVER_IP before Step 7.

## Step 5: Harden the server (first login)

From a staff laptop:

```
ssh root@SERVER_IP
apt update && apt full-upgrade -y
apt install -y ufw fail2ban unattended-upgrades nginx python3-venv python3-pip certbot python3-certbot-nginx sqlite3
adduser guardfraud247 --disabled-password --gecos ""
mkdir -p /home/guardfraud247/.ssh && cp /root/.ssh/authorized_keys /home/guardfraud247/.ssh/ && chown -R guardfraud247:guardfraud247 /home/guardfraud247/.ssh
ufw allow OpenSSH && ufw allow 80 && ufw allow 443 && ufw --force enable
dpkg-reconfigure -plow unattended-upgrades
```

Then in `/etc/ssh/sshd_config` set `PasswordAuthentication no` and `PermitRootLogin prohibit-password`, and run `systemctl restart ssh`. Test that `ssh guardfraud247@SERVER_IP` works before closing the root session.

## Step 6: Install the portal

1. Copy the portal source to the server (from the laptop):
   `scp -r web/portal guardfraud247@SERVER_IP:/opt/guardfraud247/portal` (create `/opt/guardfraud247` first, owned by `guardfraud247`).
2. On the server, build the Python environment:

```
cd /opt/guardfraud247
python3 -m venv venv
venv/bin/pip install --upgrade pip
venv/bin/pip install -r portal/requirements.txt gunicorn
mkdir -p data risklist batches
```

3. Create `/etc/guardfraud247.env` (owner root, group guardfraud247, mode 640) with the settings the portal guide lists:

```
GUARDEYE_SECRET_KEY=<64 hex characters from: python3 -c "import secrets;print(secrets.token_hex(32))">
PAYSTACK_SECRET_KEY=<live key from the Paystack dashboard>
GUARDEYE_BASE_URL=https://new-soft-group.net
GUARDEYE_DB=/opt/guardfraud247/data/portal.sqlite3
GUARDEYE_RISKLIST_DIR=/opt/guardfraud247/risklist
GUARDEYE_PLANS=/opt/guardfraud247/portal/plans.json
GUARDEYE_BATCH_DIR=/opt/guardfraud247/batches
GUARDEYE_ADMIN_EMAIL=info.ntt@proton.me
GUARDEYE_SMTP_HOST=<SMTP host of the info.ntt@proton.me mailbox>
GUARDEYE_SMTP_PORT=587
GUARDEYE_SMTP_USER=info.ntt@proton.me
GUARDEYE_SMTP_PASSWORD=<its SMTP password or token>
GUARDEYE_SMTP_FROM=info.ntt@proton.me
GUARDEYE_PRIVACY_APPROVED=1
```

   Access codes, join codes and password links are sent only from info.ntt@proton.me. Proton Mail offers SMTP submission for business plans and Proton Mail Bridge otherwise; until it is configured the administrator can still issue codes and copy them, and batches and invitations are offered as files.

4. Put the signed `risklist.json` and `risklist.json.sig` in `/opt/guardfraud247/risklist/`. Before release, fill in `helplines.banks` with each bank's published fraud line and sign the list again (`tools/risklist_tool.py sign`).
5. Put real prices in `plans.json` (amounts in kobo). Both plans ship at 0, which shows "Price on request".
6. Create `/etc/systemd/system/guardfraud247.service`:

```
[Unit]
Description=Guard Eye portal
After=network.target

[Service]
User=guardfraud247
Group=guardfraud247
WorkingDirectory=/opt/guardfraud247/portal
EnvironmentFile=/etc/guardfraud247.env
ExecStart=/opt/guardfraud247/venv/bin/gunicorn --workers 3 --bind 127.0.0.1:8077 app:app
Restart=always

[Install]
WantedBy=multi-user.target
```

Then `systemctl daemon-reload && systemctl enable --now guardfraud247 && systemctl status guardfraud247`. The portal must say "active (running)" before the next step.

## Step 7: nginx and HTTPS

1. Create `/etc/nginx/sites-available/new-soft-group.net`:

```
server {
    listen 80;
    server_name new-soft-group.net www.new-soft-group.net;

    location = /v1/risklist.json     { alias /opt/guardfraud247/risklist/risklist.json;     add_header Cache-Control "public, max-age=3600"; }
    location = /v1/risklist.json.sig { alias /opt/guardfraud247/risklist/risklist.json.sig; add_header Cache-Control "public, max-age=3600"; }

    location / {
        proxy_pass http://127.0.0.1:8077;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        client_max_body_size 1m;
    }
}
```

The Flask application serves the public pages and the other `/v1/` endpoints itself; the risk list is served as a plain file so the app can fetch it even if the portal is restarting.

2. Enable it: `ln -s /etc/nginx/sites-available/new-soft-group.net /etc/nginx/sites-enabled/ && rm -f /etc/nginx/sites-enabled/default && nginx -t && systemctl reload nginx`.
3. Get the certificate (DNS from Step 4 must already resolve):
   `certbot --nginx -d new-soft-group.net -d www.new-soft-group.net --redirect -m enquiry@new-soft-group.net --agree-tos`
   Certbot rewrites the nginx file for HTTPS and installs a renewal timer; `certbot renew --dry-run` confirms renewal works.
4. Add to the HTTPS server block: `add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;` then `nginx -t && systemctl reload nginx`.

## Step 8: Mailboxes

1. Manager > **Mail Service** > Order, attach it to new-soft-group.net.
2. Create `enquiry@new-soft-group.net` and `privacy@new-soft-group.net`. Give each a long password stored in the company password manager, and forward both to the staff who answer them.
3. In the DNS zone, Infomaniak adds the MX, SPF (`v=spf1 include:spf.infomaniak.ch -all`), DKIM and DMARC records automatically when Mail Service is attached to a domain held at Infomaniak. If the domain is elsewhere, copy the records Manager shows into the other registrar's zone.
4. Send a test mail from each address to a Gmail account and check it arrives in the inbox, not spam.
5. The portal's outgoing mail (codes, invitations, password links) uses the info.ntt@proton.me mailbox, set in Step 6, not the Infomaniak mailboxes.

## Step 9: Go-live checks

Run from a laptop, not the server:

| Check | Expected |
| --- | --- |
| `curl -I https://new-soft-group.net` | 200, HTTPS, no certificate warning |
| `curl -I https://guardeye.new-soft-group.net/privacy` | 200 |
| `curl -s https://new-soft-group.net/v1/risklist.json \| head` | the signed JSON |
| `curl -s https://new-soft-group.net/v1/scamlist.json` | `{"entries": [], ...}` |
| `curl -I http://new-soft-group.net` | 301 to https |
| https://www.ssllabs.com/ssltest/ | grade A |
| Register and sign in as info.ntt@proton.me | Administrator page opens; a test code with seats can be issued and emailed |
| Register a test organisation, enter the code, invite one employee | The invitation email arrives from info.ntt@proton.me |
| Paystack dashboard > Settings > Webhooks | `https://new-soft-group.net/webhooks/paystack` saved; a test card payment opens the portal |

Only after all of these pass is the privacy policy address live enough to enter in Google Play Console.

## Step 10: Backups, updates and records

- **Snapshots:** take a VPS snapshot in the Manager before every change to the server.
- **Database:** nightly copy of `portal.sqlite3`, kept off the server. As user guardfraud247: `crontab -e` and add
  `15 2 * * * sqlite3 /opt/guardfraud247/data/portal.sqlite3 ".backup /opt/guardfraud247/data/backup-$(date +\%F).sqlite3"`; then copy the backup folder to Infomaniak **Swiss Backup** or kDrive weekly, and delete copies older than 30 days.
- **Updates:** `apt update && apt upgrade` monthly; `venv/bin/pip install -U -r requirements.txt` when the portal changes; `systemctl restart guardfraud247` after each.
- **Logs:** `journalctl -u guardfraud247 -n 200` for the portal, `/var/log/nginx/` for the web server. Keep web logs no longer than 7 days (specification section 7).
- **Records for the data protection officer:** keep a one-page note of what the server stores (organisation account emails, hashed passwords, hashed access and join codes, invited employees' email addresses, API keys, Paystack references, scrambled scam-caller hashes with counts; no phone-owner data), that it is in Geneva, and who holds the SSH key and Manager login.

## Costs to confirm on the day

Infomaniak's published ranges on 14 October 2026: VPS Cloud entry size roughly CHF 10–20 a month, domain .net about CHF 15 a year, Mail Service from a few CHF per address a month. Check the order pages; prices and exchange rates change.
