"""Guard Eye organisation portal.

A paid web portal for banks and other organisations. Registration is open; everything under
/portal and /api is locked until a payment is confirmed (Paystack card payment, or manual
activation by Newsoft for invoice and bank-transfer customers).

Public, unpaid routes are limited to: the landing page, the privacy policy, sign-in and
registration, billing, and the signed risk list that the phone app downloads.

Run locally:   GUARDEYE_SECRET_KEY=dev flask --app app run
Production:    see README.md (gunicorn behind nginx, HTTPS only)
"""
import calendar
import datetime as dt
import hashlib
import json
import os
import re
import secrets
import sqlite3
import time
from functools import wraps
from pathlib import Path

import click
from flask import (Flask, abort, flash, g, jsonify, redirect, render_template, request,
                   send_from_directory, session, url_for)
from werkzeug.security import check_password_hash, generate_password_hash

import paystack

HERE = Path(__file__).resolve().parent
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")
HEX64_RE = re.compile(r"^[0-9A-F]{64}$")

SCHEMA = """
CREATE TABLE IF NOT EXISTS orgs (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    plan TEXT,
    paid_until TEXT,
    created TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS payments (
    id INTEGER PRIMARY KEY,
    org_id INTEGER NOT NULL REFERENCES orgs(id),
    reference TEXT NOT NULL UNIQUE,
    plan TEXT NOT NULL,
    months INTEGER NOT NULL,
    amount_minor INTEGER NOT NULL,
    currency TEXT NOT NULL,
    status TEXT NOT NULL,
    channel TEXT NOT NULL,
    note TEXT,
    created TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS api_keys (
    id INTEGER PRIMARY KEY,
    org_id INTEGER NOT NULL REFERENCES orgs(id),
    key_hash TEXT NOT NULL UNIQUE,
    prefix TEXT NOT NULL,
    label TEXT NOT NULL,
    created TEXT NOT NULL,
    revoked TEXT
);
CREATE TABLE IF NOT EXISTS login_attempts (
    key TEXT PRIMARY KEY,
    count INTEGER NOT NULL,
    window_start REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS invoice_requests (
    id INTEGER PRIMARY KEY,
    org_id INTEGER NOT NULL REFERENCES orgs(id),
    plan TEXT NOT NULL,
    created TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS password_resets (
    token_hash TEXT PRIMARY KEY,
    org_id INTEGER NOT NULL REFERENCES orgs(id),
    expires TEXT NOT NULL,
    used TEXT
);
CREATE TABLE IF NOT EXISTS scam_reports (
    number_hash TEXT PRIMARY KEY,
    reports INTEGER NOT NULL,
    first_seen TEXT NOT NULL,
    last_seen TEXT NOT NULL,
    countries TEXT
);
CREATE TABLE IF NOT EXISTS members (
    id INTEGER PRIMARY KEY,
    org_id INTEGER NOT NULL REFERENCES orgs(id),
    email TEXT NOT NULL,
    join_hash TEXT NOT NULL UNIQUE,
    prefix TEXT NOT NULL,
    invited_at TEXT NOT NULL,
    sent_at TEXT,
    joined_at TEXT,
    revoked_at TEXT,
    UNIQUE (org_id, email)
);
CREATE TABLE IF NOT EXISTS access_codes (
    id INTEGER PRIMARY KEY,
    code_hash TEXT NOT NULL UNIQUE,
    prefix TEXT NOT NULL,
    plan TEXT NOT NULL,
    months INTEGER NOT NULL,
    note TEXT,
    created TEXT NOT NULL,
    redeemed_by INTEGER REFERENCES orgs(id),
    redeemed_at TEXT,
    issued_to TEXT,
    issued_by TEXT,
    sent_at TEXT,
    batch TEXT
);
"""

# Access codes: GFD-XXXX-XXXX-XXXX from an alphabet without 0/O/1/I, so a code read over the phone is unambiguous.
CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"


def new_access_code() -> str:
    body = "".join(secrets.choice(CODE_ALPHABET) for _ in range(12))
    return f"GFD-{body[:4]}-{body[4:8]}-{body[8:]}"


def normalise_code(text: str) -> str:
    """Accepts the code however it was typed: lower case, spaces, missing dashes or prefix."""
    cleaned = re.sub(r"[^A-Z0-9]", "", text.upper())
    if cleaned.startswith(("GFD", "GFJ")):
        cleaned = cleaned[3:]
    return cleaned


def code_hash(text: str) -> str:
    return hashlib.sha256(normalise_code(text).encode()).hexdigest()

HASH_RE = re.compile(r"^[0-9a-f]{64}$")
SCAM_WARN_AT = 3  # community reports before a caller's hash is published in the shared warning list
MAX_LOGIN_FAILURES = 5
LOGIN_WINDOW_SECONDS = 15 * 60
MAX_ACTIVE_KEYS = 5



def now_utc() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def add_months(start: dt.datetime, months: int) -> dt.datetime:
    month_index = start.month - 1 + months
    year = start.year + month_index // 12
    month = month_index % 12 + 1
    day = min(start.day, calendar.monthrange(year, month)[1])
    return start.replace(year=year, month=month, day=day)


def create_app(config: dict | None = None) -> Flask:
    app = Flask(__name__)
    app.config.update(
        SECRET_KEY=os.environ.get("GUARDEYE_SECRET_KEY"),
        DATABASE=os.environ.get("GUARDEYE_DB", str(HERE / "portal.sqlite3")),
        PAYSTACK_SECRET_KEY=os.environ.get("PAYSTACK_SECRET_KEY", ""),
        BASE_URL=os.environ.get("GUARDEYE_BASE_URL", "").rstrip("/"),
        RISKLIST_DIR=os.environ.get("GUARDEYE_RISKLIST_DIR", str(HERE.parent / "risklist")),
        PLANS_FILE=os.environ.get("GUARDEYE_PLANS", str(HERE / "plans.json")),
        CONTACT_EMAIL="enquiry@new-soft-group.net",
        PRIVACY_EMAIL="privacy@new-soft-group.net",
        PLAY_URL=os.environ.get("GUARDEYE_PLAY_URL", ""),  # Google Play listing, once published
        ADMIN_EMAIL=os.environ.get("GUARDEYE_ADMIN_EMAIL", "info.ntt@proton.me"),
        PRIVACY_APPROVED=os.environ.get("GUARDEYE_PRIVACY_APPROVED", "1") == "1",
        SMTP_HOST=os.environ.get("GUARDEYE_SMTP_HOST", ""),
        SMTP_PORT=int(os.environ.get("GUARDEYE_SMTP_PORT", "587")),
        SMTP_USER=os.environ.get("GUARDEYE_SMTP_USER", ""),
        SMTP_PASSWORD=os.environ.get("GUARDEYE_SMTP_PASSWORD", ""),
        SMTP_FROM=os.environ.get("GUARDEYE_SMTP_FROM", "info.ntt@proton.me"),  # access codes are sent only from this address
        BATCH_DIR=os.environ.get("GUARDEYE_BATCH_DIR", str(HERE / "batches")),
        MAX_BATCH=50000,
        MAX_SEATS=1_000_000,  # technical ceiling; the number per organisation is decided by Newsoft when issuing the code
        SESSION_COOKIE_HTTPONLY=True,
        SESSION_COOKIE_SAMESITE="Lax",
        SESSION_COOKIE_SECURE=os.environ.get("GUARDEYE_COOKIE_SECURE", "1") != "0",
        PERMANENT_SESSION_LIFETIME=dt.timedelta(hours=8),
        MAX_CONTENT_LENGTH=256 * 1024,
    )
    if config:
        app.config.update(config)
    if not app.config["SECRET_KEY"]:
        raise RuntimeError("Set GUARDEYE_SECRET_KEY to a long random value before starting the portal.")

    con = sqlite3.connect(app.config["DATABASE"])
    try:
        con.executescript(SCHEMA)
        have = {r[1] for r in con.execute("PRAGMA table_info(access_codes)")}
        for col in ("issued_to", "issued_by", "sent_at", "batch"):
            if col not in have:
                con.execute(f"ALTER TABLE access_codes ADD COLUMN {col} TEXT")
        if "seats" not in have:
            con.execute("ALTER TABLE access_codes ADD COLUMN seats INTEGER NOT NULL DEFAULT 0")
        if "seats" not in {r[1] for r in con.execute("PRAGMA table_info(orgs)")}:
            con.execute("ALTER TABLE orgs ADD COLUMN seats INTEGER NOT NULL DEFAULT 0")
        con.commit()
    finally:
        con.close()

    api_hits: dict[tuple[int, int], int] = {}  # (key id, minute) -> calls; per process

    # ---------- helpers ----------

    def db() -> sqlite3.Connection:
        if "db" not in g:
            g.db = sqlite3.connect(app.config["DATABASE"])
            g.db.row_factory = sqlite3.Row
            g.db.execute("PRAGMA foreign_keys = ON")
        return g.db

    @app.teardown_appcontext
    def close_db(_exc):
        con = g.pop("db", None)
        if con is not None:
            con.close()

    def plans() -> dict:
        data = json.loads(Path(app.config["PLANS_FILE"]).read_text(encoding="utf-8"))
        return {"currency": data["currency"], "plans": {p["id"]: p for p in data["plans"]}}

    def risk_list() -> tuple[dict, str, bytes]:
        """The signed list as (parsed, signature, raw bytes). Re-read when the file changes."""
        path = Path(app.config["RISKLIST_DIR"]) / "risklist.json"
        mtime = path.stat().st_mtime
        cache = app.extensions.setdefault("risklist_cache", {})
        if cache.get("mtime") != mtime:
            raw = path.read_bytes()
            cache.update(mtime=mtime, raw=raw, parsed=json.loads(raw), sig=(path.parent / "risklist.json.sig").read_text().strip())
        return cache["parsed"], cache["sig"], cache["raw"]

    def current_org():
        if "org" not in g:
            oid = session.get("org_id")
            g.org = db().execute("SELECT * FROM orgs WHERE id = ?", (oid,)).fetchone() if oid else None
        return g.org

    def is_active(org) -> bool:
        return bool(org and org["paid_until"] and org["paid_until"] >= now_utc().isoformat())

    def is_admin(org) -> bool:
        return bool(org and org["email"] == app.config["ADMIN_EMAIL"].strip().lower())

    def admin_required(view):
        @wraps(view)
        def wrapped(*args, **kwargs):
            org = current_org()
            if org is None:
                return redirect(url_for("login", next=request.path))
            if not is_admin(org):
                abort(403, "This page is for the Newsoft administrator only.")
            return view(*args, **kwargs)
        return wrapped

    def issue_code(plan: str, months: int, issued_to: str, issued_by: str, note: str, seats: int = 0) -> str:
        code = new_access_code()
        db().execute(
            "INSERT INTO access_codes (code_hash, prefix, plan, months, note, created, issued_to, issued_by, seats) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (code_hash(code), code[4:8], plan, months, note, now_utc().isoformat(), issued_to or None, issued_by, seats),
        )
        db().commit()
        return code

    def send_mail(to: str, subject: str, body: str, attachment: tuple[str, bytes] | None = None) -> tuple[bool, str]:
        """Sends one email through the SMTP server in the settings. Returns (sent, message)."""
        if not app.config["SMTP_HOST"]:
            return False, "Email is not set up on this server (GUARDEYE_SMTP_HOST)."
        import smtplib
        from email.message import EmailMessage
        msg = EmailMessage()
        msg["Subject"] = subject
        msg["From"] = app.config["SMTP_FROM"]
        msg["To"] = to
        msg.set_content(body + f"\n\nNewsoft\n{app.config['CONTACT_EMAIL']}\n")
        if attachment:
            msg.add_attachment(attachment[1], maintype="text", subtype="csv", filename=attachment[0])
        try:
            with smtplib.SMTP(app.config["SMTP_HOST"], app.config["SMTP_PORT"], timeout=30) as smtp:
                smtp.starttls()
                if app.config["SMTP_USER"]:
                    smtp.login(app.config["SMTP_USER"], app.config["SMTP_PASSWORD"])
                smtp.send_message(msg)
        except (OSError, smtplib.SMTPException) as e:
            return False, f"The email could not be sent ({e.__class__.__name__})."
        return True, f"Sent to {to}."

    def send_code_email(to: str, code: str, months: int, plan_name: str) -> tuple[bool, str]:
        base = app.config["BASE_URL"] or request.url_root.rstrip("/")
        ok, msg = send_mail(to, "Your Guard Eye access code",
            f"Your Guard Eye access code is:\n\n    {code}\n\n"
            f"It opens the {plan_name} plan for {months} month(s) from the day you enter it.\n"
            f"Enter it at {base}/access after signing in or registering your organisation.\n"
            f"The code works once. Keep it private.")
        return ok, (f"Access code sent to {to}." if ok else msg + " Copy the code and send it yourself.")

    def send_batch_email(to: str, filename: str, data: bytes, count: int, label: str, plan_name: str) -> tuple[bool, str]:
        base = app.config["BASE_URL"] or request.url_root.rstrip("/")
        ok, msg = send_mail(to, f"Guard Eye: {count} access codes",
            f"Attached are {count} Guard Eye access codes for the {plan_name} plan, each valid for {label} from the day it is entered.\n\n"
            f"Share one code with each person or branch. Each person registers at {base}/register with their own email, "
            f"enters the code at {base}/access, and can change their password at any time from {base}/forgot.\n"
            f"Each code works once. Keep the file private.", (filename, data))
        return ok, (f"{count} codes sent to {to}." if ok else msg + " Download the file and send it yourself.")

    def issue_batch(plan: str, months: int, count: int, issued_to: str, issued_by: str, note: str) -> tuple[str, bytes]:
        """Creates `count` codes in one batch. Returns (batch id, CSV bytes). Only hashes are stored."""
        batch = "B" + now_utc().strftime("%Y%m%d") + "-" + secrets.token_hex(3).upper()
        rows, lines = [], ["code,plan,months,batch"]
        created = now_utc().isoformat()
        for _ in range(count):
            code = new_access_code()
            rows.append((code_hash(code), code[4:8], plan, months, note, created, issued_to or None, issued_by, batch))
            lines.append(f"{code},{plan},{months},{batch}")
        con = db()
        con.executemany(
            "INSERT INTO access_codes (code_hash, prefix, plan, months, note, created, issued_to, issued_by, batch) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", rows)
        con.commit()
        return batch, ("\n".join(lines) + "\n").encode()

    def password_reset_token(org_id: int) -> str:
        token = secrets.token_urlsafe(32)
        con = db()
        con.execute("DELETE FROM password_resets WHERE org_id = ?", (org_id,))
        con.execute("INSERT INTO password_resets (token_hash, org_id, expires) VALUES (?, ?, ?)",
                    (hashlib.sha256(token.encode()).hexdigest(), org_id, (now_utc() + dt.timedelta(hours=2)).isoformat()))
        con.commit()
        return token

    def activate(org_id: int, reference: str, months: int) -> None:
        """Marks the payment successful and extends the subscription. Safe to call twice for one payment."""
        con = db()
        cur = con.execute(
            "UPDATE payments SET status = 'success' WHERE reference = ? AND org_id = ? AND status != 'success'",
            (reference, org_id),
        )
        if cur.rowcount == 0:
            con.commit()
            return  # already counted (callback and webhook both arrive), or unknown reference
        org = con.execute("SELECT * FROM orgs WHERE id = ?", (org_id,)).fetchone()
        start = now_utc()
        if org["paid_until"] and org["paid_until"] > start.isoformat():
            start = dt.datetime.fromisoformat(org["paid_until"])
        plan = con.execute("SELECT plan FROM payments WHERE reference = ?", (reference,)).fetchone()["plan"]
        con.execute("UPDATE orgs SET paid_until = ?, plan = ? WHERE id = ?", (add_months(start, months).isoformat(), plan, org_id))
        con.commit()

    def redeem_code(org, text: str) -> tuple[bool, str]:
        """Applies an access code to the signed-in organisation. Each code opens the portal once."""
        if len(normalise_code(text)) != 12:
            return False, "That does not look like an access code. It has 12 letters and digits, like GFD-XXXX-XXXX-XXXX."
        limiter = f"code|{request.remote_addr}"
        if too_many_failures(limiter):
            return False, "Too many attempts. Wait 15 minutes and try again."
        con = db()
        row = con.execute("SELECT * FROM access_codes WHERE code_hash = ?", (code_hash(text),)).fetchone()
        if row is None:
            record_failure(limiter)
            return False, "This access code is not recognised. Check it against the one Newsoft sent you."
        if row["redeemed_at"]:
            return False, "This access code has already been used."
        reference = "CODE-" + row["prefix"] + "-" + secrets.token_hex(4)
        con.execute(
            "INSERT INTO payments (org_id, reference, plan, months, amount_minor, currency, status, channel, note, created) "
            "VALUES (?, ?, ?, ?, 0, ?, 'pending', 'code', ?, ?)",
            (org["id"], reference, row["plan"], row["months"], plans()["currency"], row["note"], now_utc().isoformat()),
        )
        con.execute("UPDATE access_codes SET redeemed_by = ?, redeemed_at = ? WHERE id = ? AND redeemed_at IS NULL",
                    (org["id"], now_utc().isoformat(), row["id"]))
        seats = min(app.config["MAX_SEATS"], (org["seats"] or 0) + (row["seats"] or 0))
        con.execute("UPDATE orgs SET seats = ? WHERE id = ?", (seats, org["id"]))
        con.commit()
        activate(org["id"], reference, row["months"])
        extra = f" You can invite up to {seats:,} employees from the Members page." if seats else ""
        return True, f"Access code accepted. Your {row['plan']} plan is open for {row['months']} months.{extra}"

    def login_required(view):
        @wraps(view)
        def wrapped(*args, **kwargs):
            if current_org() is None:
                return redirect(url_for("login", next=request.path))
            return view(*args, **kwargs)
        return wrapped

    def subscription_required(view):
        @wraps(view)
        def wrapped(*args, **kwargs):
            org = current_org()
            if org is None:
                return redirect(url_for("login", next=request.path))
            if not is_active(org) and not is_admin(org):
                flash("This area opens once your subscription payment is confirmed.")
                return redirect(url_for("billing"))
            return view(*args, **kwargs)
        return wrapped

    def csrf_token() -> str:
        if "csrf" not in session:
            session["csrf"] = secrets.token_urlsafe(32)
        return session["csrf"]

    app.jinja_env.globals.update(csrf_token=csrf_token, current_org=current_org, is_active=is_active, is_admin=is_admin, now_iso=lambda: now_utc().isoformat())

    @app.before_request
    def check_csrf():
        if request.method != "POST":
            return
        if request.path.startswith(("/webhooks/", "/api/", "/v1/")):
            return  # authenticated by signature or API key, or a public JSON endpoint that takes no session
        sent = request.form.get("csrf", "")
        if not sent or not secrets.compare_digest(sent, session.get("csrf", "")):
            abort(400, "This form has expired. Go back, reload the page and try again.")

    @app.after_request
    def security_headers(resp):
        resp.headers.setdefault("X-Content-Type-Options", "nosniff")
        resp.headers.setdefault("X-Frame-Options", "DENY")
        resp.headers.setdefault("Referrer-Policy", "same-origin")
        resp.headers.setdefault(
            "Content-Security-Policy",
            "default-src 'self'; style-src 'self' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; "
            "img-src 'self' data:; media-src 'self'; frame-ancestors 'none'; base-uri 'self'; "
            "form-action 'self' https://checkout.paystack.com",
        )
        if app.config["SESSION_COOKIE_SECURE"]:
            resp.headers.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        if request.path.startswith(("/portal", "/billing", "/api/")):
            resp.headers.setdefault("Cache-Control", "no-store")
        return resp

    def too_many_failures(key: str) -> bool:
        row = db().execute("SELECT count, window_start FROM login_attempts WHERE key = ?", (key,)).fetchone()
        return bool(row and time.time() - row["window_start"] < LOGIN_WINDOW_SECONDS and row["count"] >= MAX_LOGIN_FAILURES)

    def record_failure(key: str) -> None:
        con = db()
        row = con.execute("SELECT count, window_start FROM login_attempts WHERE key = ?", (key,)).fetchone()
        if row and time.time() - row["window_start"] < LOGIN_WINDOW_SECONDS:
            con.execute("UPDATE login_attempts SET count = count + 1 WHERE key = ?", (key,))
        else:
            con.execute("REPLACE INTO login_attempts (key, count, window_start) VALUES (?, 1, ?)", (key, time.time()))
        con.commit()

    def safe_next(target: str | None) -> str:
        # Only local paths, so a sign-in link cannot bounce the user to another site.
        if target and target.startswith("/") and not target.startswith("//") and "\\" not in target:
            return target
        return url_for("portal_home")

    # ---------- public pages ----------

    @app.get("/")
    def landing():
        parsed, _, _ = risk_list()
        return render_template("home.html", plans=plans(), risk=parsed)

    @app.get("/organisations")
    def organisations():
        return render_template("organisations.html", plans=plans())

    @app.route("/access", methods=["GET", "POST"])
    def access():
        """Public entry point for a paid access code. Signed-out visitors are taken through sign-in first."""
        if request.method == "POST":
            code = request.form.get("code", "")
            org = current_org()
            if org is None:
                session["pending_code"] = code[:40]
                flash("Sign in, or register your organisation, and the code will be applied.")
                return redirect(url_for("login", next=url_for("redeem")))
            ok, message = redeem_code(org, code)
            flash(message)
            return redirect(url_for("portal_home") if ok else url_for("redeem"))
        return render_template("access.html")

    @app.route("/redeem", methods=["GET", "POST"])
    @login_required
    def redeem():
        org = current_org()
        if request.method == "POST":
            ok, message = redeem_code(org, request.form.get("code", ""))
            flash(message)
            if ok:
                return redirect(url_for("portal_home"))
            return render_template("redeem.html", code=""), 400
        return render_template("redeem.html", code=session.pop("pending_code", ""))

    @app.get("/privacy")
    def privacy():
        return render_template("privacy.html")

    @app.get("/healthz")
    def healthz():
        return {"ok": True}

    @app.post("/v1/redeem")
    def app_redeem():
        """The phone app redeems an access code to unlock its paid features. Body: {"code": "GFD-..."}.
        The code is marked used and the app receives the expiry date. No account and no device identifier."""
        data = request.get_json(silent=True) or {}
        text = str(data.get("code", ""))[:40]
        limiter = f"app|{request.remote_addr}"
        if too_many_failures(limiter):
            return jsonify(ok=False, error="too_many_attempts"), 429
        if len(normalise_code(text)) != 12:
            record_failure(limiter)
            return jsonify(ok=False, error="bad_format"), 400
        con = db()
        row = con.execute("SELECT * FROM access_codes WHERE code_hash = ?", (code_hash(text),)).fetchone()
        if row is None:
            record_failure(limiter)
            return jsonify(ok=False, error="unknown_code"), 404
        if row["redeemed_at"]:
            return jsonify(ok=False, error="already_used"), 409
        expires = add_months(now_utc(), row["months"]).date().isoformat()
        con.execute("UPDATE access_codes SET redeemed_at = ?, note = ? WHERE id = ? AND redeemed_at IS NULL",
                    (now_utc().isoformat(), ((row["note"] or "") + " | redeemed in app").strip(" |"), row["id"]))
        con.commit()
        return jsonify(ok=True, plan=row["plan"], months=row["months"], expires=expires)

    @app.get("/v1/risklist.json")
    def public_risklist():
        """The phone app downloads this. It needs no account and carries no user data in either direction."""
        return send_from_directory(app.config["RISKLIST_DIR"], "risklist.json", mimetype="application/json", max_age=3600)

    @app.get("/v1/risklist.json.sig")
    def public_risklist_sig():
        return send_from_directory(app.config["RISKLIST_DIR"], "risklist.json.sig", mimetype="text/plain", max_age=3600)

    @app.route("/register", methods=["GET", "POST"])
    def register():
        if request.method == "POST":
            name = request.form.get("name", "").strip()
            email = request.form.get("email", "").strip().lower()
            password = request.form.get("password", "")
            error = None
            if not 2 <= len(name) <= 120:
                error = "Enter your organisation's name."
            elif not EMAIL_RE.match(email) or len(email) > 254:
                error = "Enter a valid work email address."
            elif len(password) < 12:
                error = "Choose a password of at least 12 characters."
            if error is None:
                try:
                    cur = db().execute(
                        "INSERT INTO orgs (name, email, password_hash, created) VALUES (?, ?, ?, ?)",
                        (name, email, generate_password_hash(password), now_utc().isoformat()),
                    )
                    db().commit()
                except sqlite3.IntegrityError:
                    error = "An account with that email already exists. Sign in instead."
                else:
                    pending = session.get("pending_code")
                    session.clear()
                    session["org_id"] = cur.lastrowid
                    session.permanent = True
                    if pending:
                        session["pending_code"] = pending
                        return redirect(url_for("redeem"))
                    return redirect(url_for("billing"))
            flash(error)
        return render_template("register.html")

    @app.route("/login", methods=["GET", "POST"])
    def login():
        if request.method == "POST":
            email = request.form.get("email", "").strip().lower()
            key = f"{email}|{request.remote_addr}"
            if too_many_failures(key):
                flash("Too many attempts. Wait 15 minutes and try again.")
                return render_template("login.html"), 429
            org = db().execute("SELECT * FROM orgs WHERE email = ?", (email,)).fetchone()
            if org is None or not check_password_hash(org["password_hash"], request.form.get("password", "")):
                record_failure(key)
                flash("The email or password is not correct.")
                return render_template("login.html"), 401
            pending = session.get("pending_code")
            session.clear()
            session["org_id"] = org["id"]
            session.permanent = True
            if pending:
                session["pending_code"] = pending
            return redirect(safe_next(request.args.get("next")))
        return render_template("login.html")

    @app.route("/forgot", methods=["GET", "POST"])
    def forgot():
        """Sends a password-reset link to the account's email. Always answers the same, so addresses cannot be probed."""
        if request.method == "POST":
            email = request.form.get("email", "").strip().lower()
            key = f"forgot|{request.remote_addr}"
            if too_many_failures(key):
                flash("Too many requests. Wait 15 minutes and try again.")
                return render_template("forgot.html"), 429
            record_failure(key)
            org = db().execute("SELECT * FROM orgs WHERE email = ?", (email,)).fetchone()
            if org is not None:
                token = password_reset_token(org["id"])
                base = app.config["BASE_URL"] or request.url_root.rstrip("/")
                send_mail(email, "Reset your Guard Eye password",
                          f"Someone asked to reset the password for {email}.\n\nOpen this link within 2 hours to choose a new password:\n"
                          f"{base}{url_for('reset_password', token=token)}\n\nIf that was not you, ignore this email; nothing changes.")
            flash("If that email is registered, a reset link has been sent to it. The link works for 2 hours.")
            return redirect(url_for("login"))
        return render_template("forgot.html")

    @app.route("/reset/<token>", methods=["GET", "POST"])
    def reset_password(token):
        row = db().execute("SELECT * FROM password_resets WHERE token_hash = ?",
                           (hashlib.sha256(token.encode()).hexdigest(),)).fetchone()
        if row is None or row["used"] or row["expires"] < now_utc().isoformat():
            flash("This reset link is not valid any more. Ask for a new one.")
            return redirect(url_for("forgot"))
        if request.method == "POST":
            password = request.form.get("password", "")
            if len(password) < 12:
                flash("Choose a password of at least 12 characters.")
                return render_template("reset.html", token=token), 400
            con = db()
            con.execute("UPDATE orgs SET password_hash = ? WHERE id = ?", (generate_password_hash(password), row["org_id"]))
            con.execute("UPDATE password_resets SET used = ? WHERE token_hash = ?", (now_utc().isoformat(), row["token_hash"]))
            con.commit()
            session.clear()
            flash("Password changed. Sign in with the new password.")
            return redirect(url_for("login"))
        return render_template("reset.html", token=token)

    @app.route("/account/password", methods=["GET", "POST"])
    @login_required
    def change_password():
        org = current_org()
        if request.method == "POST":
            if not check_password_hash(org["password_hash"], request.form.get("current", "")):
                flash("The current password is not correct.")
                return render_template("password.html"), 400
            password = request.form.get("password", "")
            if len(password) < 12:
                flash("Choose a password of at least 12 characters.")
                return render_template("password.html"), 400
            db().execute("UPDATE orgs SET password_hash = ? WHERE id = ?", (generate_password_hash(password), org["id"]))
            db().commit()
            flash("Password changed.")
            return redirect(url_for("billing"))
        return render_template("password.html")

    @app.post("/logout")
    def logout():
        session.clear()
        return redirect(url_for("landing"))

    # ---------- billing (signed in, not yet paid) ----------

    @app.get("/billing")
    @login_required
    def billing():
        org = current_org()
        history = db().execute(
            "SELECT * FROM payments WHERE org_id = ? AND status = 'success' ORDER BY id DESC", (org["id"],)
        ).fetchall()
        return render_template("billing.html", plans=plans(), history=history,
                               card_ready=bool(app.config["PAYSTACK_SECRET_KEY"]))

    @app.post("/billing/checkout")
    @login_required
    def checkout():
        org = current_org()
        catalogue = plans()
        plan = catalogue["plans"].get(request.form.get("plan", ""))
        if plan is None:
            abort(400, "Unknown plan.")
        if plan["amount_minor"] <= 0 or not app.config["PAYSTACK_SECRET_KEY"]:
            flash("Card payment is not available for this plan. Request an invoice instead.")
            return redirect(url_for("billing"))
        reference = "GFD-" + secrets.token_hex(12)
        db().execute(
            "INSERT INTO payments (org_id, reference, plan, months, amount_minor, currency, status, channel, created) "
            "VALUES (?, ?, ?, ?, ?, ?, 'pending', 'paystack', ?)",
            (org["id"], reference, plan["id"], plan["months"], plan["amount_minor"], catalogue["currency"], now_utc().isoformat()),
        )
        db().commit()
        base = app.config["BASE_URL"] or request.url_root.rstrip("/")
        try:
            url = paystack.initialize(
                app.config["PAYSTACK_SECRET_KEY"], email=org["email"], amount_minor=plan["amount_minor"],
                currency=catalogue["currency"], reference=reference, callback_url=base + url_for("billing_callback"),
                metadata={"org_id": org["id"], "plan": plan["id"]},
            )
        except paystack.PaystackError:
            flash("The payment page could not be opened. Try again, or request an invoice.")
            return redirect(url_for("billing"))
        return redirect(url)

    def confirm_with_paystack(reference: str) -> bool:
        """Asks Paystack directly whether this payment succeeded, and checks the amount and currency."""
        pay = db().execute("SELECT * FROM payments WHERE reference = ? AND channel = 'paystack'", (reference,)).fetchone()
        if pay is None:
            return False
        if pay["status"] == "success":
            return True
        try:
            data = paystack.verify(app.config["PAYSTACK_SECRET_KEY"], reference)
        except paystack.PaystackError:
            return False
        if data.get("status") != "success" or data.get("amount") != pay["amount_minor"] or data.get("currency") != pay["currency"]:
            return False
        activate(pay["org_id"], reference, pay["months"])
        return True

    @app.get("/billing/callback")
    def billing_callback():
        reference = request.args.get("reference", "")
        if confirm_with_paystack(reference):
            flash("Payment confirmed. Your portal is open.")
            return redirect(url_for("portal_home"))
        flash("That payment is not confirmed yet. If you were charged, it will be applied within a few minutes.")
        return redirect(url_for("billing"))

    @app.post("/webhooks/paystack")
    def paystack_webhook():
        raw = request.get_data()
        if not app.config["PAYSTACK_SECRET_KEY"] or not paystack.valid_webhook(
            app.config["PAYSTACK_SECRET_KEY"], raw, request.headers.get("x-paystack-signature")
        ):
            abort(401)
        event = json.loads(raw)
        if event.get("event") == "charge.success":
            # The webhook only tells us which payment to look at; the decision comes from asking Paystack.
            confirm_with_paystack(str(event.get("data", {}).get("reference", "")))
        return {"received": True}

    @app.post("/billing/invoice")
    @login_required
    def request_invoice():
        org = current_org()
        plan = plans()["plans"].get(request.form.get("plan", ""))
        if plan is None:
            abort(400, "Unknown plan.")
        db().execute("INSERT INTO invoice_requests (org_id, plan, created) VALUES (?, ?, ?)",
                     (org["id"], plan["id"], now_utc().isoformat()))
        db().commit()
        flash(f"Invoice requested for the {plan['name']} plan. Newsoft will email {org['email']}. "
              "Your portal opens when the payment is received.")
        return redirect(url_for("billing"))

    # ---------- paid portal ----------

    @app.get("/portal")
    @subscription_required
    def portal_home():
        parsed, _, _ = risk_list()
        keys = db().execute("SELECT COUNT(*) AS n FROM api_keys WHERE org_id = ? AND revoked IS NULL", (current_org()["id"],)).fetchone()["n"]
        categories: dict[str, int] = {}
        for e in parsed["risky"]:
            categories[e["category"]] = categories.get(e["category"], 0) + 1
        return render_template("portal_home.html", risk=parsed, categories=categories, active_keys=keys)

    @app.get("/portal/risklist")
    @subscription_required
    def portal_risklist():
        parsed, _, _ = risk_list()
        q = request.args.get("q", "").strip().lower()
        rows = [e for e in parsed["risky"] if not q or q in e["package"].lower() or q in e["name"].lower()]
        return render_template("risklist.html", rows=rows, q=q, risk=parsed)

    @app.route("/portal/keys", methods=["GET", "POST"])
    @subscription_required
    def portal_keys():
        org = current_org()
        new_key = None
        if request.method == "POST":
            label = request.form.get("label", "").strip()[:60] or "API key"
            active = db().execute("SELECT COUNT(*) AS n FROM api_keys WHERE org_id = ? AND revoked IS NULL", (org["id"],)).fetchone()["n"]
            if active >= MAX_ACTIVE_KEYS:
                flash(f"You already have {MAX_ACTIVE_KEYS} active keys. Revoke one first.")
            else:
                new_key = "gf247_" + secrets.token_urlsafe(32)
                db().execute(
                    "INSERT INTO api_keys (org_id, key_hash, prefix, label, created) VALUES (?, ?, ?, ?, ?)",
                    (org["id"], hashlib.sha256(new_key.encode()).hexdigest(), new_key[:10], label, now_utc().isoformat()),
                )
                db().commit()
        keys = db().execute("SELECT * FROM api_keys WHERE org_id = ? ORDER BY id DESC", (org["id"],)).fetchall()
        return render_template("keys.html", keys=keys, new_key=new_key)

    @app.post("/portal/keys/<int:key_id>/revoke")
    @subscription_required
    def revoke_key(key_id: int):
        db().execute("UPDATE api_keys SET revoked = ? WHERE id = ? AND org_id = ? AND revoked IS NULL",
                     (now_utc().isoformat(), key_id, current_org()["id"]))
        db().commit()
        flash("Key revoked. It stopped working immediately.")
        return redirect(url_for("portal_keys"))

    @app.get("/portal/docs")
    @subscription_required
    def portal_docs():
        base = app.config["BASE_URL"] or request.url_root.rstrip("/")
        return render_template("docs.html", base=base)

    @app.get("/portal/demo")
    @subscription_required
    def portal_demo():
        resp = send_from_directory(app.static_folder, "demo.html", max_age=0)
        # The demo is one self-contained page with its own styles and script; it takes no input.
        resp.headers["Content-Security-Policy"] = (
            "default-src 'self'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; "
            "font-src https://fonts.gstatic.com; script-src 'unsafe-inline'; frame-ancestors 'none'"
        )
        return resp

    # ---------- administrator (Newsoft only) ----------

    DURATIONS = {"1": (1, "1 month"), "3": (3, "3 months"), "12": (12, "1 year"), "24": (24, "2 years"), "36": (36, "3 years")}

    @app.get("/admin")
    @admin_required
    def admin_home():
        con = db()
        codes = con.execute(
            "SELECT c.*, o.email AS used_by FROM access_codes c LEFT JOIN orgs o ON o.id = c.redeemed_by ORDER BY c.id DESC LIMIT 100"
        ).fetchall()
        orgs = con.execute("SELECT * FROM orgs ORDER BY id DESC LIMIT 200").fetchall()
        pool = con.execute(
            "SELECT COUNT(*) AS organisations, COALESCE(SUM(seats), 0) AS ordered FROM orgs WHERE seats > 0").fetchone()
        members = con.execute(
            "SELECT COUNT(*) AS invited, COALESCE(SUM(joined_at IS NOT NULL), 0) AS joined FROM members WHERE revoked_at IS NULL").fetchone()
        scam = con.execute("SELECT COUNT(*) AS numbers, COALESCE(SUM(reports), 0) AS reports, "
                           "COALESCE(SUM(reports >= ?), 0) AS warned FROM scam_reports", (SCAM_WARN_AT,)).fetchone()
        pool = {"organisations": pool["organisations"], "ordered": pool["ordered"], "invited": members["invited"], "joined": members["joined"],
                "scam_numbers": scam["numbers"], "scam_reports": scam["reports"], "scam_warned": scam["warned"]}
        seat_orgs = con.execute(
            "SELECT o.name, o.email, o.seats, o.paid_until, "
            "(SELECT COUNT(*) FROM members m WHERE m.org_id = o.id AND m.revoked_at IS NULL) AS invited, "
            "(SELECT COUNT(*) FROM members m WHERE m.org_id = o.id AND m.revoked_at IS NULL AND m.joined_at IS NOT NULL) AS joined "
            "FROM orgs o WHERE o.seats > 0 ORDER BY o.seats DESC LIMIT 200").fetchall()
        issued = session.pop("issued_code", None)
        batches = con.execute(
            "SELECT batch, plan, months, issued_to, MIN(created) AS created, COUNT(*) AS n, SUM(redeemed_at IS NOT NULL) AS used, "
            "MAX(sent_at) AS sent_at, MAX(note) AS note FROM access_codes WHERE batch IS NOT NULL GROUP BY batch ORDER BY created DESC LIMIT 50"
        ).fetchall()
        return render_template("admin.html", codes=codes, orgs=orgs, plans=plans(), durations=DURATIONS, batches=batches,
                               issued=issued, email_ready=bool(app.config["SMTP_HOST"]), max_batch=app.config["MAX_BATCH"],
                               max_seats=app.config["MAX_SEATS"], pool=pool, seat_orgs=seat_orgs)

    @app.post("/admin/codes")
    @admin_required
    def admin_issue_code():
        catalogue = plans()
        plan = catalogue["plans"].get(request.form.get("plan", ""))
        duration = DURATIONS.get(request.form.get("months", ""))
        to = request.form.get("email", "").strip().lower()
        note = request.form.get("note", "").strip()[:200]
        if plan is None or duration is None:
            abort(400, "Choose a plan and a duration.")
        if to and (not EMAIL_RE.match(to) or len(to) > 254):
            flash("Enter a valid email address, or leave it empty to copy the code.")
            return redirect(url_for("admin_home"))
        months, label = duration
        try:
            seats = int(request.form.get("seats", "0") or 0)
        except ValueError:
            seats = -1
        if not 0 <= seats <= app.config["MAX_SEATS"]:
            flash(f"Employee seats must be between 0 and {app.config['MAX_SEATS']:,}.")
            return redirect(url_for("admin_home"))
        try:
            count = int(request.form.get("count", "1"))
        except ValueError:
            count = 0
        if not 1 <= count <= app.config["MAX_BATCH"]:
            flash(f"Number of codes must be between 1 and {app.config['MAX_BATCH']:,}.")
            return redirect(url_for("admin_home"))
        expires = add_months(now_utc(), months).date().isoformat()
        if count > 1:
            batch, data = issue_batch(plan["id"], months, count, to, current_org()["email"], note)
            filename = f"guardfraud247-codes-{batch}.csv"
            sent, message = (False, "")
            if to and request.form.get("send") == "email":
                sent, message = send_batch_email(to, filename, data, count, label, plan["name"])
                if sent:
                    db().execute("UPDATE access_codes SET sent_at = ? WHERE batch = ?", (now_utc().isoformat(), batch))
                    db().commit()
                flash(message)
            if not sent:
                bdir = Path(app.config["BATCH_DIR"]); bdir.mkdir(parents=True, exist_ok=True)
                (bdir / filename).write_bytes(data)
            session["issued_code"] = {"batch": batch, "count": count, "plan": plan["name"], "label": label, "to": to,
                                      "sent": sent, "expires": expires, "filename": None if sent else filename}
            return redirect(url_for("admin_home"))
        code = issue_code(plan["id"], months, to, current_org()["email"], note, seats)
        sent, message = (False, "")
        if to and request.form.get("send") == "email":
            sent, message = send_code_email(to, code, months, plan["name"])
            if sent:
                db().execute("UPDATE access_codes SET sent_at = ? WHERE code_hash = ?", (now_utc().isoformat(), code_hash(code)))
                db().commit()
            flash(message)
        session["issued_code"] = {"code": code, "plan": plan["name"], "label": label, "to": to, "sent": sent,
                                  "expires": expires, "seats": seats}
        return redirect(url_for("admin_home"))

    @app.get("/admin/batches/<name>")
    @admin_required
    def admin_batch_download(name):
        """One-time download of a batch file. The file is deleted once it has been fetched."""
        if not re.fullmatch(r"guardfraud247-codes-B\d{8}-[0-9A-F]{6}\.csv", name):
            abort(404)
        path = Path(app.config["BATCH_DIR"]) / name
        if not path.exists():
            abort(404, "This file has already been downloaded, or was emailed. Codes are shown only once.")
        data = path.read_bytes()
        path.unlink()
        resp = app.response_class(data, mimetype="text/csv")
        resp.headers["Content-Disposition"] = f"attachment; filename={name}"
        resp.headers["Cache-Control"] = "no-store"
        return resp

    # ---------- community scam-call reports (hashes only; the server never sees a phone number) ----------

    @app.post("/v1/scam/report")
    def scam_report():
        """Body: {"number_hash": sha256 hex of the normalised number, "country": "NG"}. One report per sender per hour."""
        data = request.get_json(silent=True) or {}
        h = str(data.get("number_hash", "")).lower()
        country = re.sub(r"[^A-Z]", "", str(data.get("country", ""))[:2].upper())
        if not HASH_RE.match(h):
            return jsonify(ok=False, error="bad_hash"), 400
        limiter = f"scam|{request.remote_addr}|{h[:16]}"
        if too_many_failures(limiter):
            return jsonify(ok=True, counted=False, reports=scam_count(h))
        record_failure(limiter)  # counts the report so one phone cannot inflate a number
        con = db()
        row = con.execute("SELECT * FROM scam_reports WHERE number_hash = ?", (h,)).fetchone()
        now = now_utc().isoformat()
        if row is None:
            con.execute("INSERT INTO scam_reports (number_hash, reports, first_seen, last_seen, countries) VALUES (?, 1, ?, ?, ?)",
                        (h, now, now, country))
        else:
            countries = set((row["countries"] or "").split(",")) - {""}
            if country:
                countries.add(country)
            con.execute("UPDATE scam_reports SET reports = reports + 1, last_seen = ?, countries = ? WHERE number_hash = ?",
                        (now, ",".join(sorted(countries)), h))
        con.commit()
        return jsonify(ok=True, counted=True, reports=scam_count(h))

    def scam_count(h: str) -> int:
        row = db().execute("SELECT reports FROM scam_reports WHERE number_hash = ?", (h,)).fetchone()
        return row["reports"] if row else 0

    @app.get("/v1/scam/check")
    def scam_check():
        """?h=<hash>. Answers how many community reports a caller has. The hash is not stored by this request."""
        h = request.args.get("h", "").lower()
        if not HASH_RE.match(h):
            return jsonify(ok=False, error="bad_hash"), 400
        resp = jsonify(ok=True, reports=scam_count(h))
        resp.headers["Cache-Control"] = "no-store"
        return resp

    @app.get("/v1/scamlist.json")
    def scam_list():
        """Hashes reported SCAM_WARN_AT times or more, for the app to warn before the call is even answered."""
        rows = db().execute("SELECT number_hash, reports FROM scam_reports WHERE reports >= ? ORDER BY reports DESC LIMIT 50000",
                            (SCAM_WARN_AT,)).fetchall()
        return jsonify(generated=now_utc().isoformat(), threshold=SCAM_WARN_AT,
                       entries=[{"h": r["number_hash"], "n": r["reports"]} for r in rows])

    # ---------- members: an organisation invites its employees ----------

    def new_join_code() -> str:
        body = "".join(secrets.choice(CODE_ALPHABET) for _ in range(12))
        return f"GFJ-{body[:4]}-{body[4:8]}-{body[8:]}"

    def member_counts(org_id: int) -> dict:
        row = db().execute(
            "SELECT COUNT(*) AS invited, COALESCE(SUM(joined_at IS NOT NULL), 0) AS joined FROM members WHERE org_id = ? AND revoked_at IS NULL",
            (org_id,)).fetchone()
        return {"invited": row["invited"] or 0, "joined": row["joined"] or 0}

    @app.route("/portal/members", methods=["GET", "POST"])
    @subscription_required
    def portal_members():
        org = current_org()
        seats = org["seats"] or 0
        if request.method == "POST":
            raw = request.form.get("emails", "")
            emails: list[str] = []
            for part in re.split(r"[\s,;]+", raw):
                e = part.strip().lower()
                if e and EMAIL_RE.match(e) and len(e) <= 254 and e not in emails:
                    emails.append(e)
            counts = member_counts(org["id"])
            room = seats - counts["invited"]
            if not emails:
                flash("Enter at least one valid email address.")
                return redirect(url_for("portal_members"))
            if len(emails) > room:
                flash(f"You have {max(room, 0):,} invitation(s) left of {seats:,}. Remove {len(emails) - max(room, 0):,} address(es) or ask Newsoft for more seats.")
                return redirect(url_for("portal_members"))
            issued, sent_n, skipped = [], 0, 0
            for e in emails:
                if db().execute("SELECT 1 FROM members WHERE org_id = ? AND email = ?", (org["id"], e)).fetchone():
                    skipped += 1
                    continue
                code = new_join_code()
                db().execute("INSERT INTO members (org_id, email, join_hash, prefix, invited_at) VALUES (?, ?, ?, ?, ?)",
                             (org["id"], e, code_hash(code), code[4:8], now_utc().isoformat()))
                ok, _ = send_mail(e, f"{org['name']} invites you to Guard Eye",
                    f"{org['name']} has given you a Guard Eye seat.\n\nYour personal join code is:\n\n    {code}\n\n"
                    "Install Guard Eye from Google Play, open Settings, choose 'Join my organisation' and enter the code. "
                    f"It works once and is yours alone.\n\nQuestions: {app.config['CONTACT_EMAIL']}")
                if ok:
                    db().execute("UPDATE members SET sent_at = ? WHERE join_hash = ?", (now_utc().isoformat(), code_hash(code)))
                    sent_n += 1
                issued.append((e, code))
            db().commit()
            if sent_n < len(issued):
                lines = ["email,join_code"] + [f"{e},{c}" for e, c in issued]
                app.config.setdefault("_INVITE_FILES", {})[org["id"]] = ("\n".join(lines) + "\n").encode()
                flash(f"{len(issued):,} invitation(s) created; {sent_n:,} emailed. Download the file below and send the rest yourself.")
            else:
                flash(f"{len(issued):,} invitation(s) emailed." + (f" {skipped} already invited." if skipped else ""))
            return redirect(url_for("portal_members"))
        q = request.args.get("q", "").strip().lower()
        rows = db().execute(
            "SELECT * FROM members WHERE org_id = ? AND revoked_at IS NULL AND (? = '' OR email LIKE ?) ORDER BY id DESC LIMIT 500",
            (org["id"], q, f"%{q}%")).fetchall()
        counts = member_counts(org["id"])
        return render_template("members.html", rows=rows, q=q, seats=seats, counts=counts,
                               room=max(0, seats - counts["invited"]),
                               pending_file=org["id"] in app.config.get("_INVITE_FILES", {}),
                               email_ready=bool(app.config["SMTP_HOST"]), max_seats=app.config["MAX_SEATS"])

    @app.get("/portal/members/invitations.csv")
    @subscription_required
    def portal_members_download():
        data = app.config.get("_INVITE_FILES", {}).pop(current_org()["id"], None)
        if data is None:
            abort(404, "No invitation file is waiting. Codes are shown once; invite again if they were lost.")
        from flask import Response
        return Response(data, mimetype="text/csv",
                        headers={"Content-Disposition": "attachment; filename=guardfraud247-invitations.csv", "Cache-Control": "no-store"})

    @app.post("/portal/members/<int:member_id>/revoke")
    @subscription_required
    def portal_member_revoke(member_id: int):
        db().execute("UPDATE members SET revoked_at = ? WHERE id = ? AND org_id = ? AND revoked_at IS NULL",
                     (now_utc().isoformat(), member_id, current_org()["id"]))
        db().commit()
        flash("Seat freed. That join code no longer works.")
        return redirect(url_for("portal_members"))

    @app.post("/v1/join")
    def member_join():
        """The phone app redeems an employee's personal join code. Body: {"code": "GFJ-..."}. No account, no device id."""
        data = request.get_json(silent=True) or {}
        text = str(data.get("code", ""))[:40]
        limiter = f"join|{request.remote_addr}"
        if too_many_failures(limiter):
            return jsonify(ok=False, error="too_many_attempts"), 429
        if len(normalise_code(text)) != 12:
            record_failure(limiter)
            return jsonify(ok=False, error="bad_format"), 400
        row = db().execute("SELECT m.*, o.name AS org_name, o.paid_until FROM members m JOIN orgs o ON o.id = m.org_id WHERE m.join_hash = ?",
                           (code_hash(text),)).fetchone()
        if row is None or row["revoked_at"]:
            record_failure(limiter)
            return jsonify(ok=False, error="unknown_code"), 404
        if row["joined_at"]:
            return jsonify(ok=False, error="already_used"), 409
        if not row["paid_until"] or row["paid_until"] < now_utc().isoformat():
            return jsonify(ok=False, error="organisation_not_active"), 402
        db().execute("UPDATE members SET joined_at = ? WHERE id = ?", (now_utc().isoformat(), row["id"]))
        db().commit()
        return jsonify(ok=True, organisation=row["org_name"], expires=row["paid_until"][:10])

    # ---------- API (API key + active subscription) ----------

    def api_auth():
        header = request.headers.get("Authorization", "")
        if not header.startswith("Bearer "):
            return None, (jsonify(error="Send your API key as: Authorization: Bearer <key>"), 401)
        digest = hashlib.sha256(header[7:].strip().encode()).hexdigest()
        row = db().execute(
            "SELECT k.id AS key_id, o.* FROM api_keys k JOIN orgs o ON o.id = k.org_id WHERE k.key_hash = ? AND k.revoked IS NULL",
            (digest,),
        ).fetchone()
        if row is None:
            return None, (jsonify(error="Unknown or revoked API key"), 401)
        if not is_active(row):
            return None, (jsonify(error="Subscription is not active. Renew at /billing."), 402)
        limit = plans()["plans"].get(row["plan"] or "", {}).get("api_calls_per_minute", 60)
        minute = int(time.time() // 60)
        for stale in [k for k in api_hits if k[1] < minute]:
            del api_hits[stale]
        api_hits[(row["key_id"], minute)] = api_hits.get((row["key_id"], minute), 0) + 1
        if api_hits[(row["key_id"], minute)] > limit:
            return None, (jsonify(error=f"Rate limit of {limit} calls per minute reached"), 429)
        return row, None

    @app.get("/api/v1/risklist")
    def api_risklist():
        _, err = api_auth()
        if err:
            return err
        parsed, sig, raw = risk_list()
        return jsonify(version=parsed["version"], issued=parsed.get("issued"), signature=sig,
                       signed_document=raw.decode("utf-8"), risky=parsed["risky"], genuine=parsed["genuine"])

    @app.get("/api/v1/check")
    def api_check():
        """Is this app package on the risk list, and does its certificate match the genuine publisher?"""
        _, err = api_auth()
        if err:
            return err
        package = request.args.get("package", "").strip()
        cert = re.sub(r"[^0-9A-Fa-f]", "", request.args.get("cert", "")).upper()
        if not PACKAGE_RE.match(package):
            return jsonify(error="package must be an Android package name, for example com.example.app"), 400
        if cert and not HEX64_RE.match(cert):
            return jsonify(error="cert must be the SHA-256 fingerprint of the signing certificate (64 hex characters)"), 400
        parsed, _, _ = risk_list()
        risky = next((e for e in parsed["risky"] if e["package"] == package or (cert and e.get("cert_sha256") == cert)), None)
        genuine = next((e for e in parsed["genuine"] if e["package"] == package), None)
        return jsonify(
            package=package,
            list_version=parsed["version"],
            risky={"listed": risky is not None, **({k: risky[k] for k in ("name", "category", "severity", "block")} if risky else {})},
            genuine={
                "listed": genuine is not None,
                # null when no certificate was sent or the app is not on the genuine-app list
                "signature_match": (cert in genuine["cert_sha256"]) if (genuine and cert) else None,
            },
        )

    @app.errorhandler(400)
    @app.errorhandler(401)
    @app.errorhandler(403)
    @app.errorhandler(404)
    def friendly_error(e):
        if request.path.startswith(("/api/", "/webhooks/")):
            return jsonify(error=e.description), e.code
        return render_template("error.html", code=e.code, message=e.description), e.code

    # ---------- command line (run by Newsoft staff on the server) ----------

    @app.cli.command("activate")
    @click.argument("email")
    @click.option("--months", default=12, show_default=True)
    @click.option("--plan", default="standard", show_default=True)
    @click.option("--note", default="", help="Invoice or bank-transfer reference")
    def activate_cmd(email, months, plan, note):
        """Open the portal for an organisation that paid by invoice or bank transfer."""
        catalogue = plans()
        if plan not in catalogue["plans"]:
            raise click.ClickException(f"Unknown plan {plan!r}")
        org = db().execute("SELECT * FROM orgs WHERE email = ?", (email.strip().lower(),)).fetchone()
        if org is None:
            raise click.ClickException("No organisation is registered with that email")
        reference = "MAN-" + secrets.token_hex(8)
        db().execute(
            "INSERT INTO payments (org_id, reference, plan, months, amount_minor, currency, status, channel, note, created) "
            "VALUES (?, ?, ?, ?, 0, ?, 'pending', 'manual', ?, ?)",
            (org["id"], reference, plan, months, catalogue["currency"], note, now_utc().isoformat()),
        )
        db().commit()
        activate(org["id"], reference, months)
        until = db().execute("SELECT paid_until FROM orgs WHERE id = ?", (org["id"],)).fetchone()["paid_until"]
        click.echo(f"{org['name']} is active until {until[:10]} (reference {reference})")

    @app.cli.group("codes")
    def codes_group():
        """Issue and list paid access codes."""

    @codes_group.command("new")
    @click.option("--plan", default="standard", show_default=True)
    @click.option("--months", default=12, show_default=True)
    @click.option("--count", default=1, show_default=True)
    @click.option("--note", default="", help="Who paid, and the invoice or transfer reference")
    def codes_new(plan, months, count, note):
        """Create access codes after a payment is received. Each code is shown once; only its hash is stored."""
        if plan not in plans()["plans"]:
            raise click.ClickException(f"Unknown plan {plan!r}")
        if not 1 <= count <= 100 or not 1 <= months <= 60:
            raise click.ClickException("count must be 1-100 (batches of up to 50,000 are issued from the administrator page) and months 1-60")
        con = db()
        for _ in range(count):
            code = new_access_code()
            con.execute(
                "INSERT INTO access_codes (code_hash, prefix, plan, months, note, created) VALUES (?, ?, ?, ?, ?, ?)",
                (code_hash(code), code[4:8], plan, months, note, now_utc().isoformat()),
            )
            click.echo(code)
        con.commit()
        click.echo(f"\n{count} code(s) for the {plan} plan, {months} months each. Send them to the customer; they are not shown again.")

    @codes_group.command("list")
    def codes_list():
        """Show issued codes (by prefix) and whether they have been used."""
        rows = db().execute(
            "SELECT c.*, o.email FROM access_codes c LEFT JOIN orgs o ON o.id = c.redeemed_by ORDER BY c.id DESC LIMIT 200"
        ).fetchall()
        for r in rows:
            state = f"used {r['redeemed_at'][:10]} by {r['email']}" if r["redeemed_at"] else "unused"
            click.echo(f"{r['created'][:10]}  GFD-{r['prefix']}-····-····  {r['plan']:<10} {r['months']:>3} mo  {state}  {r['note'] or ''}")

    @app.cli.command("orgs")
    def orgs_cmd():
        """List registered organisations and their subscription status."""
        for o in db().execute("SELECT * FROM orgs ORDER BY id"):
            status = f"active until {o['paid_until'][:10]}" if is_active(o) else "not active"
            click.echo(f"{o['id']:>4}  {o['email']:<40} {o['name']:<30} {status}")
        pending = db().execute(
            "SELECT o.email, r.plan, r.created FROM invoice_requests r JOIN orgs o ON o.id = r.org_id ORDER BY r.id DESC LIMIT 20"
        ).fetchall()
        if pending:
            click.echo("\nRecent invoice requests:")
            for r in pending:
                click.echo(f"      {r['created'][:10]}  {r['email']:<40} {r['plan']}")

    return app


if os.environ.get("GUARDEYE_SECRET_KEY"):
    app = create_app()
