"""Minimal Paystack client: start a payment, verify it, and check webhook signatures.

Only the three calls the portal needs, using the standard library so there is nothing extra to install.
API reference: https://paystack.com/docs/api/transaction/
"""
import hashlib
import hmac
import json
import urllib.error
import urllib.request

API = "https://api.paystack.co"


class PaystackError(Exception):
    pass


def _call(secret_key: str, method: str, path: str, body: dict | None = None) -> dict:
    req = urllib.request.Request(
        API + path,
        data=json.dumps(body).encode() if body is not None else None,
        method=method,
        headers={"Authorization": f"Bearer {secret_key}", "Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            payload = json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        raise PaystackError(f"Paystack answered HTTP {e.code}") from e
    except (urllib.error.URLError, TimeoutError, ValueError) as e:
        raise PaystackError("Paystack could not be reached") from e
    if not payload.get("status"):
        raise PaystackError(payload.get("message", "Paystack refused the request"))
    return payload["data"]


def initialize(secret_key: str, *, email: str, amount_minor: int, currency: str, reference: str, callback_url: str, metadata: dict) -> str:
    """Starts a payment and returns the Paystack checkout URL to send the customer to."""
    data = _call(secret_key, "POST", "/transaction/initialize", {
        "email": email, "amount": amount_minor, "currency": currency,
        "reference": reference, "callback_url": callback_url, "metadata": metadata,
    })
    return data["authorization_url"]


def verify(secret_key: str, reference: str) -> dict:
    """Returns Paystack's record of the transaction: status, amount (minor units), currency, channel."""
    return _call(secret_key, "GET", f"/transaction/verify/{reference}")


def valid_webhook(secret_key: str, raw_body: bytes, signature: str | None) -> bool:
    """Paystack signs each webhook body with HMAC-SHA512 using the secret key (header x-paystack-signature)."""
    if not signature:
        return False
    expected = hmac.new(secret_key.encode(), raw_body, hashlib.sha512).hexdigest()
    return hmac.compare_digest(expected, signature)
