#!/usr/bin/env python3
"""Guard Eye risk-list tool: create the signing key, sign the list, verify it.

    python3 risklist_tool.py keygen  private.pem
    python3 risklist_tool.py sign    private.pem ../web/risklist/risklist.json
    python3 risklist_tool.py pubkey  private.pem
    python3 risklist_tool.py verify  PUBLIC_KEY_BASE64 ../web/risklist/risklist.json
    python3 risklist_tool.py check   ../web/risklist/risklist.json

The signature is ECDSA P-256 with SHA-256 (DER, base64) written next to the list as
<name>.sig. The app verifies it with the public key compiled into the build.

Keep the production private key offline. Never commit it.
Requires: pip install cryptography
"""
import base64
import json
import re
import sys
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

PKG = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
HEX64 = re.compile(r"^[0-9A-F]{64}$")
CATEGORIES = {"remote_control", "stalkerware", "screen_mirroring", "call_recorder"}
SEVERITIES = {"high", "medium", "low"}


def public_b64(private_key) -> str:
    der = private_key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    return base64.b64encode(der).decode()


def keygen(path: str) -> None:
    out = Path(path)
    if out.exists():
        sys.exit(f"{out} already exists; refusing to overwrite a key.")
    key = ec.generate_private_key(ec.SECP256R1())
    out.write_bytes(
        key.private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        )
    )
    out.chmod(0o600)
    print(f"Private key written to {out}. Store it offline.")
    print("Public key for the app build (guardeyeListKey):")
    print(public_b64(key))


def check(list_path: str) -> dict:
    """Validate the list's structure. Exits with a message on the first problem."""
    data = json.loads(Path(list_path).read_text(encoding="utf-8"))
    if not isinstance(data.get("version"), int) or data["version"] < 1:
        sys.exit("version must be a whole number, 1 or higher")
    seen = set()
    for e in data.get("risky", []):
        pkg = e.get("package", "")
        if not PKG.match(pkg):
            sys.exit(f"risky: bad package name {pkg!r}")
        if pkg in seen:
            sys.exit(f"risky: {pkg} listed twice")
        seen.add(pkg)
        if e.get("category") not in CATEGORIES:
            sys.exit(f"{pkg}: category must be one of {sorted(CATEGORIES)}")
        if e.get("severity") not in SEVERITIES:
            sys.exit(f"{pkg}: severity must be one of {sorted(SEVERITIES)}")
        if not isinstance(e.get("block"), bool):
            sys.exit(f"{pkg}: block must be true or false")
        cert = e.get("cert_sha256")
        if cert is not None and not HEX64.match(cert):
            sys.exit(f"{pkg}: cert_sha256 must be 64 upper-case hex characters or null")
        if not e.get("reason", {}).get("en"):
            sys.exit(f"{pkg}: an English reason is required")
    for g in data.get("genuine", []):
        pkg = g.get("package", "")
        if not PKG.match(pkg):
            sys.exit(f"genuine: bad package name {pkg!r}")
        certs = g.get("cert_sha256", [])
        if not certs or not all(HEX64.match(c) for c in certs):
            sys.exit(f"genuine {pkg}: needs at least one 64-character upper-case hex certificate fingerprint")
    print(f"OK: version {data['version']}, {len(data.get('risky', []))} risky, {len(data.get('genuine', []))} genuine")
    return data


def sign(key_path: str, list_path: str) -> None:
    check(list_path)
    key = serialization.load_pem_private_key(Path(key_path).read_bytes(), password=None)
    data = Path(list_path).read_bytes()
    sig = key.sign(data, ec.ECDSA(hashes.SHA256()))
    Path(list_path + ".sig").write_text(base64.b64encode(sig).decode() + "\n")
    print(f"Signed {list_path} -> {list_path}.sig")
    print("Public key:", public_b64(key))


def verify(pub_b64: str, list_path: str) -> None:
    pub = serialization.load_der_public_key(base64.b64decode(pub_b64))
    data = Path(list_path).read_bytes()
    sig = base64.b64decode(Path(list_path + ".sig").read_text().strip())
    try:
        pub.verify(sig, data, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        sys.exit("FAILED: signature does not match this list and key")
    print("Signature is valid")


if __name__ == "__main__":
    a = sys.argv[1:]
    if len(a) == 2 and a[0] == "keygen":
        keygen(a[1])
    elif len(a) == 3 and a[0] == "sign":
        sign(a[1], a[2])
    elif len(a) == 2 and a[0] == "pubkey":
        print(public_b64(serialization.load_pem_private_key(Path(a[1]).read_bytes(), None)))
    elif len(a) == 3 and a[0] == "verify":
        verify(a[1], a[2])
    elif len(a) == 2 and a[0] == "check":
        check(a[1])
    else:
        sys.exit(__doc__)
