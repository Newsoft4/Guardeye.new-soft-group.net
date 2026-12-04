"""Portal tests. Run from web/portal:  python3 -m unittest discover -s tests -v"""
import hashlib
import hmac
import json
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
os.environ.pop("GUARDEYE_SECRET_KEY", None)

import app as portal  # noqa: E402
import paystack  # noqa: E402

SECRET = "sk_test_example"
PAID_PLANS = {
    "currency": "NGN",
    "plans": [
        {"id": "standard", "name": "Standard", "months": 12, "amount_minor": 5000000, "summary": "s", "api_calls_per_minute": 3},
        {"id": "free_quote", "name": "Quote", "months": 12, "amount_minor": 0, "summary": "q", "api_calls_per_minute": 3},
    ],
}


class PortalTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        plans = Path(self.tmp.name) / "plans.json"
        plans.write_text(json.dumps(PAID_PLANS))
        self.app = portal.create_app({
            "SECRET_KEY": "test-secret", "TESTING": True, "DATABASE": str(Path(self.tmp.name) / "t.sqlite3"),
            "PAYSTACK_SECRET_KEY": SECRET, "PLANS_FILE": str(plans), "SESSION_COOKIE_SECURE": False,
            "BASE_URL": "https://portal.example",
        })
        self.c = self.app.test_client()
        self.started = {}
        self.verify_result = {"status": "success", "amount": 5000000, "currency": "NGN"}
        self._init, self._verify = paystack.initialize, paystack.verify

        def fake_init(secret, **kw):
            self.started = kw
            return "https://checkout.paystack.com/abc123"

        paystack.initialize = fake_init
        paystack.verify = lambda secret, reference: self.verify_result

    def tearDown(self):
        paystack.initialize, paystack.verify = self._init, self._verify
        self.tmp.cleanup()

    def csrf(self, path="/login", client=None):
        html = (client or self.c).get(path).get_data(as_text=True)
        return re.search(r'name="csrf" value="([^"]+)"', html).group(1)

    def register(self, email="fraud@bank.example", client=None):
        c = client or self.c
        return c.post("/register", data={"csrf": self.csrf("/register", c), "name": "Sample Bank",
                                          "email": email, "password": "correct horse battery"})

    def pay(self):
        self.c.post("/billing/checkout", data={"csrf": self.csrf("/billing"), "plan": "standard"})
        return self.c.get("/billing/callback?reference=" + self.started["reference"])

    def new_key(self):
        html = self.c.post("/portal/keys", data={"csrf": self.csrf("/portal/keys"), "label": "test"}).get_data(as_text=True)
        return re.search(r"gf247_[A-Za-z0-9_\-]+", html).group(0)

    # --- the paywall ---

    def test_public_pages_open_and_portal_is_locked_when_signed_out(self):
        for path in ("/", "/privacy", "/login", "/register", "/forgot", "/organisations", "/access", "/healthz", "/v1/risklist.json", "/v1/risklist.json.sig"):
            self.assertEqual(self.c.get(path).status_code, 200, path)
        for path in ("/portal", "/portal/risklist", "/portal/keys", "/portal/docs", "/portal/demo", "/billing"):
            r = self.c.get(path)
            self.assertEqual(r.status_code, 302, path)
            self.assertIn("/login", r.headers["Location"], path)

    def test_registered_but_unpaid_org_cannot_enter_portal(self):
        self.assertEqual(self.register().headers["Location"], "/billing")
        for path in ("/portal", "/portal/risklist", "/portal/keys", "/portal/docs", "/portal/demo"):
            r = self.c.get(path)
            self.assertEqual(r.status_code, 302, path)
            self.assertEqual(r.headers["Location"], "/billing", path)
        self.assertEqual(self.c.get("/billing").status_code, 200)

    def test_card_payment_opens_the_portal(self):
        self.register()
        r = self.c.post("/billing/checkout", data={"csrf": self.csrf("/billing"), "plan": "standard"})
        self.assertEqual(r.headers["Location"], "https://checkout.paystack.com/abc123")
        self.assertEqual(self.started["amount_minor"], 5000000)
        self.assertEqual(self.started["callback_url"], "https://portal.example/billing/callback")
        self.assertEqual(self.c.get("/portal").status_code, 302, "still locked before confirmation")
        r = self.c.get("/billing/callback?reference=" + self.started["reference"])
        self.assertEqual(r.headers["Location"], "/portal")
        for path in ("/portal", "/portal/risklist", "/portal/keys", "/portal/docs", "/portal/demo"):
            self.assertEqual(self.c.get(path).status_code, 200, path)

    def test_failed_or_wrong_amount_payment_does_not_open_the_portal(self):
        self.register()
        for bad in ({"status": "failed", "amount": 5000000, "currency": "NGN"},
                    {"status": "success", "amount": 100, "currency": "NGN"},
                    {"status": "success", "amount": 5000000, "currency": "USD"}):
            self.verify_result = bad
            self.assertEqual(self.pay().headers["Location"], "/billing", bad)
            self.assertEqual(self.c.get("/portal").status_code, 302, bad)
        self.assertEqual(self.c.get("/billing/callback?reference=GFD-made-up").headers["Location"], "/billing")

    def test_price_on_request_plan_has_no_card_checkout(self):
        self.register()
        r = self.c.post("/billing/checkout", data={"csrf": self.csrf("/billing"), "plan": "free_quote"})
        self.assertEqual(r.headers["Location"], "/billing")
        self.assertEqual(self.started, {})
        r = self.c.post("/billing/invoice", data={"csrf": self.csrf("/billing"), "plan": "free_quote"}, follow_redirects=True)
        self.assertIn("Invoice requested", r.get_data(as_text=True))
        self.assertEqual(self.c.get("/portal").status_code, 302, "an invoice request alone does not open the portal")

    def test_webhook_needs_valid_signature_and_activates_once(self):
        self.register()
        self.c.post("/billing/checkout", data={"csrf": self.csrf("/billing"), "plan": "standard"})
        body = json.dumps({"event": "charge.success", "data": {"reference": self.started["reference"]}}).encode()
        self.assertEqual(self.c.post("/webhooks/paystack", data=body, headers={"x-paystack-signature": "forged"}).status_code, 401)
        self.assertEqual(self.c.post("/webhooks/paystack", data=body).status_code, 401)
        self.assertEqual(self.c.get("/portal").status_code, 302)
        sig = hmac.new(SECRET.encode(), body, hashlib.sha512).hexdigest()
        self.assertEqual(self.c.post("/webhooks/paystack", data=body, headers={"x-paystack-signature": sig}).status_code, 200)
        self.assertEqual(self.c.get("/portal").status_code, 200)
        # The browser callback arriving afterwards must not add a second year.
        self.c.get("/billing/callback?reference=" + self.started["reference"])
        self.c.post("/webhooks/paystack", data=body, headers={"x-paystack-signature": sig})
        with self.app.app_context():
            import sqlite3
            con = sqlite3.connect(self.app.config["DATABASE"])
            until = con.execute("SELECT paid_until FROM orgs").fetchone()[0]
            con.close()
        months_ahead = (int(until[:4]) - portal.now_utc().year) * 12 + int(until[5:7]) - portal.now_utc().month
        self.assertEqual(months_ahead, 12)

    def test_access_code_opens_the_portal_once(self):
        runner = self.app.test_cli_runner()
        out = runner.invoke(args=["codes", "new", "--months", "6", "--count", "2", "--note", "INV-002"])
        self.assertEqual(out.exit_code, 0, out.output)
        codes = re.findall(r"GFD-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", out.output)
        self.assertEqual(len(codes), 2)
        # A visitor enters the code on the public site before signing in; it is kept and applied after registration.
        r = self.c.post("/access", data={"csrf": self.csrf("/access"), "code": codes[0].lower().replace("-", " ")})
        self.assertIn("/login", r.headers["Location"])
        r = self.register()
        self.assertIn("/redeem", r.headers["Location"])
        html = self.c.get("/redeem").get_data(as_text=True)
        self.assertIn("GFD", html.upper())
        r = self.c.post("/redeem", data={"csrf": self.csrf("/redeem"), "code": codes[0]})
        self.assertEqual(r.status_code, 302)
        self.assertEqual(self.c.get("/portal").status_code, 200)
        # The same code cannot be used by a second organisation.
        other = self.app.test_client()
        self.register("ops@otherbank.example", client=other)
        r = other.post("/redeem", data={"csrf": self.csrf("/redeem", other), "code": codes[0]})
        self.assertEqual(r.status_code, 400)
        self.assertIn("already been used", r.get_data(as_text=True))
        self.assertEqual(other.get("/portal").status_code, 302)
        # Wrong codes are refused and rate-limited; only hashes are stored.
        for _ in range(5):
            other.post("/redeem", data={"csrf": self.csrf("/redeem", other), "code": "GFD-AAAA-BBBB-CCCC"})
        r = other.post("/redeem", data={"csrf": self.csrf("/redeem", other), "code": codes[1]})
        self.assertIn("Too many attempts", r.get_data(as_text=True))
        listing = runner.invoke(args=["codes", "list"]).output
        self.assertIn("used", listing)
        self.assertNotIn(codes[1], listing)
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        self.assertNotIn(codes[1][4:], "".join(str(r) for r in con.execute("SELECT * FROM access_codes")))

    def test_only_the_administrator_can_issue_codes_from_the_dashboard(self):
        # An ordinary organisation cannot reach the administrator page.
        self.register()
        self.assertEqual(self.c.get("/admin").status_code, 403)
        self.assertEqual(self.c.post("/admin/codes", data={"csrf": self.csrf("/billing")}).status_code, 403)
        # The administrator signs in with the configured address and issues a 2-year code to copy.
        admin = self.app.test_client()
        self.register(self.app.config["ADMIN_EMAIL"], client=admin)
        page = admin.get("/admin")
        self.assertEqual(page.status_code, 200)
        self.assertIn("Administrator", admin.get("/").get_data(as_text=True))
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "24",
                                             "email": "ops@bank.example", "note": "INV-9", "send": "copy"}, follow_redirects=True)
        html = r.get_data(as_text=True)
        code = re.search(r"GFD-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", html).group(0)
        self.assertIn("2 years", html)
        self.assertIn("ops@bank.example", html)
        # Emailing without an SMTP server fails gracefully and still issues the code.
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "1",
                                             "email": "ops@bank.example", "send": "email"}, follow_redirects=True)
        self.assertIn("Email is not set up", r.get_data(as_text=True))
        # The customer redeems the 2-year code and the subscription runs about 24 months.
        r = self.c.post("/redeem", data={"csrf": self.csrf("/redeem"), "code": code})
        self.assertEqual(r.status_code, 302)
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        until = con.execute("SELECT paid_until FROM orgs WHERE email = 'fraud@bank.example'").fetchone()[0]
        self.assertEqual(int(until[:4]), portal.now_utc().year + 2)
        self.assertIn("used", admin.get("/admin").get_data(as_text=True))

    def test_batch_of_codes_for_a_bank_and_password_reset_by_email(self):
        admin = self.app.test_client()
        self.register(self.app.config["ADMIN_EMAIL"], client=admin)
        self.app.config["BATCH_DIR"] = str(Path(self.tmp.name) / "batches")
        # Too many codes is refused; 2,000 codes for 3 years are issued in one batch and downloaded once.
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "36",
                                             "count": "50001", "send": "copy"}, follow_redirects=True)
        self.assertIn("between 1 and 50,000", r.get_data(as_text=True))
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "36",
                                             "count": "2000", "email": "it@bank.example", "note": "INV-77", "send": "copy"},
                       follow_redirects=True)
        html = r.get_data(as_text=True)
        self.assertIn("2,000 codes issued", html)
        link = re.search(r'href="(/admin/batches/[^"]+)"', html).group(1)
        csv = admin.get(link)
        self.assertEqual(csv.status_code, 200)
        codes = re.findall(r"GFD-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", csv.get_data(as_text=True))
        self.assertEqual(len(codes), 2000)
        self.assertEqual(len(set(codes)), 2000)
        self.assertEqual(admin.get(link).status_code, 404)  # once only
        self.assertIn("3 years", admin.get("/admin").get_data(as_text=True))
        # A member of staff registers with their own email and uses one code; it runs three years.
        self.register("teller@bank.example")
        r = self.c.post("/redeem", data={"csrf": self.csrf("/redeem"), "code": codes[7]})
        self.assertEqual(r.status_code, 302)
        self.assertEqual(self.c.get("/portal").status_code, 200)
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        until = con.execute("SELECT paid_until FROM orgs WHERE email = 'teller@bank.example'").fetchone()[0]
        self.assertEqual(int(until[:4]), portal.now_utc().year + 3)
        # They change their password by email: the reset link is generated even when email is not set up.
        self.c.post("/logout", data={"csrf": self.csrf("/billing")})
        r = self.c.post("/forgot", data={"csrf": self.csrf("/forgot"), "email": "teller@bank.example"})
        self.assertEqual(r.status_code, 302)
        row = con.execute("SELECT token_hash FROM password_resets").fetchone()
        self.assertIsNotNone(row)
        # Reset tokens are stored hashed, so place one in the database the way the emailed link would.
        import hashlib, secrets
        token = secrets.token_urlsafe(32)
        con.execute("DELETE FROM password_resets")
        con.execute("INSERT INTO password_resets (token_hash, org_id, expires) VALUES (?, (SELECT id FROM orgs WHERE email='teller@bank.example'), ?)",
                    (hashlib.sha256(token.encode()).hexdigest(), (portal.now_utc() + portal.dt.timedelta(hours=1)).isoformat()))
        con.commit()
        r = self.c.post(f"/reset/{token}", data={"csrf": self.csrf(f"/reset/{token}"), "password": "a brand new password"})
        self.assertEqual(r.status_code, 302)
        self.assertEqual(self.c.get(f"/reset/{token}").status_code, 302)  # used once
        r = self.c.post("/login", data={"csrf": self.csrf("/login"), "email": "teller@bank.example", "password": "a brand new password"})
        self.assertEqual(r.status_code, 302)
        self.assertEqual(self.c.get("/portal").status_code, 200)
        # Signed-in change of password with the wrong current password is refused.
        r = self.c.post("/account/password", data={"csrf": self.csrf("/account/password"), "current": "wrong", "password": "another long password"})
        self.assertEqual(r.status_code, 400)

    def test_phone_app_redeems_a_code_once(self):
        runner = self.app.test_cli_runner()
        code = re.search(r"GFD-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", runner.invoke(args=["codes", "new", "--months", "12"]).output).group(0)
        r = self.c.post("/v1/redeem", json={"code": code.lower()})
        self.assertEqual(r.status_code, 200, r.get_data(as_text=True))
        self.assertEqual(r.get_json()["months"], 12)
        self.assertEqual(int(r.get_json()["expires"][:4]), portal.now_utc().year + 1)
        self.assertEqual(self.c.post("/v1/redeem", json={"code": code}).status_code, 409)
        self.assertEqual(self.c.post("/v1/redeem", json={"code": "GFD-AAAA-BBBB-CCCC"}).status_code, 404)
        self.assertEqual(self.c.post("/v1/redeem", json={"code": "x"}).status_code, 400)

    def test_organisation_invites_employees_within_its_seats(self):
        # Newsoft issues one code with 3 employee seats; the bank redeems it and invites staff.
        admin = self.app.test_client()
        self.register(self.app.config["ADMIN_EMAIL"], client=admin)
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "12",
                                             "seats": "3", "send": "copy"}, follow_redirects=True)
        code = re.search(r"GFD-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", r.get_data(as_text=True)).group(0)
        self.register()
        self.assertEqual(self.c.post("/redeem", data={"csrf": self.csrf("/redeem"), "code": code}).status_code, 302)
        page = self.c.get("/portal/members").get_data(as_text=True)
        self.assertIn("3 of 3 seats free", page)
        # Four addresses exceed the seats; three are accepted and (without SMTP) offered as a file.
        r = self.c.post("/portal/members", data={"csrf": self.csrf("/portal/members"),
                                                 "emails": "a@bank.example, b@bank.example\nc@bank.example d@bank.example"}, follow_redirects=True)
        self.assertIn("3 invitation(s) left", r.get_data(as_text=True))
        r = self.c.post("/portal/members", data={"csrf": self.csrf("/portal/members"),
                                                 "emails": "a@bank.example, b@bank.example\nc@bank.example"}, follow_redirects=True)
        self.assertIn("3 invitation(s) created", r.get_data(as_text=True))
        csv = self.c.get("/portal/members/invitations.csv").get_data(as_text=True)
        codes = re.findall(r"GFJ-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}", csv)
        self.assertEqual(len(codes), 3)
        self.assertEqual(self.c.get("/portal/members/invitations.csv").status_code, 404)  # shown once
        # An employee joins from the app; the same code cannot be used twice.
        r = self.c.post("/v1/join", json={"code": codes[0].lower()})
        self.assertEqual(r.status_code, 200, r.get_data(as_text=True))
        self.assertEqual(r.get_json()["organisation"], "Sample Bank")
        self.assertEqual(self.c.post("/v1/join", json={"code": codes[0]}).status_code, 409)
        self.assertIn("joined", self.c.get("/portal/members").get_data(as_text=True))
        # The administrator's pool shows one organisation with 3 seats ordered, 3 invited, 1 joined.
        pool = admin.get("/admin").get_data(as_text=True)
        self.assertIn("Seats ordered", pool)
        self.assertIn("Sample Bank", pool)
        # Seats are whatever Newsoft decides: a 100,000-seat code is accepted.
        r = admin.post("/admin/codes", data={"csrf": self.csrf("/admin", admin), "plan": "standard", "months": "12",
                                             "seats": "100000", "send": "copy"}, follow_redirects=True)
        self.assertIn("100,000 employee seats", r.get_data(as_text=True))
        # Freeing a seat cancels the code and allows a new invitation.
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        mid = con.execute("SELECT id FROM members WHERE email = 'b@bank.example'").fetchone()[0]
        self.c.post(f"/portal/members/{mid}/revoke", data={"csrf": self.csrf("/portal/members")})
        self.assertEqual(self.c.post("/v1/join", json={"code": codes[1]}).status_code, 404)
        r = self.c.post("/portal/members", data={"csrf": self.csrf("/portal/members"), "emails": "e@bank.example"}, follow_redirects=True)
        self.assertIn("1 invitation(s) created", r.get_data(as_text=True))
        # Another organisation cannot see or revoke these members.
        other = self.app.test_client()
        self.register("ops@otherbank.example", client=other)
        self.assertEqual(other.get("/portal/members").status_code, 302)

    def test_community_scam_reports_count_hashes_only(self):
        import hashlib
        h = hashlib.sha256(b"+2348031234567").hexdigest()
        self.assertEqual(self.c.get(f"/v1/scam/check?h={h}").get_json()["reports"], 0)
        self.assertEqual(self.c.post("/v1/scam/report", json={"number_hash": "0803", "country": "NG"}).status_code, 400)
        r = self.c.post("/v1/scam/report", json={"number_hash": h, "country": "NG"})
        self.assertEqual(r.get_json(), {"ok": True, "counted": True, "reports": 1})
        # The same phone cannot inflate the count within the hour; other reporters can.
        for _ in range(6):
            self.c.post("/v1/scam/report", json={"number_hash": h, "country": "ng"})
        self.assertLessEqual(self.c.get(f"/v1/scam/check?h={h}").get_json()["reports"], 5)
        self.assertEqual(self.c.get("/v1/scamlist.json").get_json()["threshold"], 3)
        self.assertTrue(any(e["h"] == h for e in self.c.get("/v1/scamlist.json").get_json()["entries"]))
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        self.assertNotIn("0803", "".join(str(r) for r in con.execute("SELECT * FROM scam_reports")))
        admin = self.app.test_client()
        self.register(self.app.config["ADMIN_EMAIL"], client=admin)
        self.assertIn("Scam callers reported", admin.get("/admin").get_data(as_text=True))

    def test_manual_activation_for_invoice_customers(self):
        self.register()
        runner = self.app.test_cli_runner()
        self.assertNotEqual(runner.invoke(args=["activate", "nobody@example.com"]).exit_code, 0)
        out = runner.invoke(args=["activate", "fraud@bank.example", "--months", "6", "--note", "INV-001"])
        self.assertEqual(out.exit_code, 0, out.output)
        self.assertIn("active until", out.output)
        self.assertEqual(self.c.get("/portal").status_code, 200)
        self.assertIn("fraud@bank.example", runner.invoke(args=["orgs"]).output)

    def test_expired_subscription_locks_the_portal_and_api_again(self):
        self.register()
        self.pay()
        key = self.new_key()
        import sqlite3
        con = sqlite3.connect(self.app.config["DATABASE"])
        con.execute("UPDATE orgs SET paid_until = '2020-01-01T00:00:00+00:00'")
        con.commit()
        con.close()
        self.assertEqual(self.c.get("/portal").headers["Location"], "/billing")
        self.assertEqual(self.c.get("/api/v1/risklist", headers={"Authorization": "Bearer " + key}).status_code, 402)

    # --- accounts ---

    def test_login_logout_and_wrong_password(self):
        self.register()
        self.c.post("/logout", data={"csrf": self.csrf("/billing")})
        self.assertEqual(self.c.get("/billing").status_code, 302)
        r = self.c.post("/login", data={"csrf": self.csrf(), "email": "fraud@bank.example", "password": "wrong"})
        self.assertEqual(r.status_code, 401)
        r = self.c.post("/login?next=//evil.example", data={"csrf": self.csrf(), "email": "FRAUD@bank.example", "password": "correct horse battery"})
        self.assertEqual(r.headers["Location"], "/portal", "open redirects are refused")

    def test_login_is_rate_limited(self):
        self.register()
        self.c.post("/logout", data={"csrf": self.csrf("/billing")})
        for _ in range(5):
            self.c.post("/login", data={"csrf": self.csrf(), "email": "fraud@bank.example", "password": "wrong"})
        r = self.c.post("/login", data={"csrf": self.csrf(), "email": "fraud@bank.example", "password": "correct horse battery"})
        self.assertEqual(r.status_code, 429)

    def test_registration_rules_and_csrf(self):
        token = self.csrf("/register")
        short = self.c.post("/register", data={"csrf": token, "name": "Bank", "email": "a@b.example", "password": "short"})
        self.assertIn("at least 12 characters", short.get_data(as_text=True))
        self.assertEqual(self.c.post("/register", data={"name": "Bank", "email": "a@b.example", "password": "x" * 12}).status_code, 400)
        self.register()
        other = self.app.test_client()
        dup = self.register(client=other)
        self.assertIn("already exists", dup.get_data(as_text=True))

    def test_passwords_and_keys_are_not_stored_in_clear(self):
        self.register()
        self.pay()
        key = self.new_key()
        raw = Path(self.app.config["DATABASE"]).read_bytes()
        self.assertNotIn(b"correct horse battery", raw)
        self.assertNotIn(key.encode(), raw)

    # --- API ---

    def test_api_requires_key_and_answers_checks(self):
        self.assertEqual(self.c.get("/api/v1/check?package=com.a.b").status_code, 401)
        self.assertEqual(self.c.get("/api/v1/check?package=com.a.b", headers={"Authorization": "Bearer gf247_nope"}).status_code, 401)
        self.register()
        self.pay()
        h = {"Authorization": "Bearer " + self.new_key()}
        r = self.c.get("/api/v1/check?package=com.anydesk.anydeskandroid", headers=h).get_json()
        self.assertTrue(r["risky"]["listed"])
        self.assertTrue(r["risky"]["block"])
        self.assertIsNone(r["genuine"]["signature_match"])
        self.assertFalse(self.c.get("/api/v1/check?package=com.whatsapp", headers=h).get_json()["risky"]["listed"])
        self.assertEqual(self.c.get("/api/v1/check?package=not a package", headers=h).status_code, 400)
        self.assertEqual(self.c.get("/api/v1/check?package=com.a.b", headers=h).status_code, 429, "plan limit of 3 a minute")

    def test_api_risklist_matches_signed_file_and_revoked_key_stops(self):
        self.register()
        self.pay()
        key = self.new_key()
        h = {"Authorization": "Bearer " + key}
        r = self.c.get("/api/v1/risklist", headers=h).get_json()
        signed = (Path(self.app.config["RISKLIST_DIR"]) / "risklist.json").read_text(encoding="utf-8")
        self.assertEqual(r["signed_document"], signed)
        self.assertEqual(r["version"], json.loads(signed)["version"])
        html = self.c.get("/portal/keys").get_data(as_text=True)
        key_id = re.search(r"/portal/keys/(\d+)/revoke", html).group(1)
        self.c.post(f"/portal/keys/{key_id}/revoke", data={"csrf": self.csrf("/portal/keys")})
        self.assertEqual(self.c.get("/api/v1/risklist", headers=h).status_code, 401)

    def test_security_headers(self):
        r = self.c.get("/")
        self.assertIn("default-src 'self'", r.headers["Content-Security-Policy"])
        self.assertEqual(r.headers["X-Frame-Options"], "DENY")

    def test_webhook_signature_helper(self):
        body = b'{"event":"charge.success"}'
        good = hmac.new(b"k", body, hashlib.sha512).hexdigest()
        self.assertTrue(paystack.valid_webhook("k", body, good))
        self.assertFalse(paystack.valid_webhook("k", body + b" ", good))
        self.assertFalse(paystack.valid_webhook("k", body, None))


class StartupTest(unittest.TestCase):
    def test_refuses_to_start_without_a_secret_key(self):
        with self.assertRaises(RuntimeError):
            portal.create_app({"DATABASE": ":memory:"})


if __name__ == "__main__":
    unittest.main()
