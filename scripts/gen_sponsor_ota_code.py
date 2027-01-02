#!/usr/bin/env python3
"""Unified cross-platform RFC 8032 Ed25519 sponsor OTA mirror passcode CLI
and password-encrypted mobile HTML keygen exporter for Marco Movie.

Canonical token format (shared across Android Mobile, Android TV, iOS, Desktop, and Cloudflare Worker):
  MMSPON1.<payload_b64url_nopad>.<sig_b64url_nopad>
  Signing message: b"marco-sponsor-ota-v1:" + decoded_payload_bytes

Payload claims (compact sorted-key UTF-8 JSON):
  {
    "exp": 0,                       # 0 = permanent, or UTC epoch seconds
    "iat": 1798716000,              # UTC epoch seconds
    "id": "sp_20261231_a1b2c3d4",   # Globally unique card ID for D1 device binding & revocation
    "max_dev": 2,                   # Max bound devices enforced online by Cloudflare D1 (default: 2)
    "plat": "all",                  # "all", "android", "android-mobile", "android-tv", "ios", "windows", "macos"
    "tag": "wechat_zhangsan",       # Sponsor note / order label (<= 48 chars)
    "v": 1
  }

Zero external dependencies (pure Python 3 standard library).
Private key stays strictly local under private/ai-lab-ed25519.key (gitignored) and is domain-separated
via `b"marco-sponsor-ota-v1:"` so `MMAILAB1.` and `MMSPON1.` tokens can never cross-impersonate.
"""

from __future__ import annotations

import argparse
import base64
import getpass
import json
import re
import secrets
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Dict, List, Optional, Tuple

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT_DIR = SCRIPT_DIR.parent
sys.path.insert(0, str(SCRIPT_DIR))
import gen_ai_beta_code as base_keygen
import sign_manifest as ed

TOKEN_PREFIX = "MMSPON1."
SIGN_DOMAIN = b"marco-sponsor-ota-v1:"
DEFAULT_PUBKEY_HEX = base_keygen.DEFAULT_PUBKEY_HEX
ED25519_SIG_B64URL_LEN = 86

DEFAULT_MAX_DEVICES = 2
MIN_MAX_DEVICES = 1
MAX_MAX_DEVICES = 10
MAX_DAYS = 3650
MAX_COUNT = 50
MAX_TAG_LEN = 48

VALID_PLATFORMS = (
    "all",
    "android",
    "android-mobile",
    "android-tv",
    "android-lite",
    "ios",
    "windows",
    "macos",
    "appletv",
    "harmonyos",
)

CARD_ID_RE = re.compile(r"^[A-Za-z0-9_-]{6,48}$")
_TOKEN_EXTRACT_RE = re.compile(r"MMSPON1\.([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)")
_B64URL_CHARS = set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")
TEMPLATE_HTML_PATH = SCRIPT_DIR / "sponsor_ota_phone_keygen.html"


def _b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64url_decode(text: str) -> bytes:
    clean = (text or "").strip().rstrip("=").replace("+", "-").replace("/", "_")
    if not clean or (len(clean) % 4) == 1:
        raise ValueError("Invalid base64url length")
    padded = clean + ("=" * ((4 - len(clean) % 4) % 4))
    return base64.urlsafe_b64decode(padded.encode("ascii"))


def _scan_wrapped_token(text: str, start: int) -> str:
    pos = start + len(TOKEN_PREFIX)
    n = len(text)
    payload: List[str] = []
    saw_dot = False
    while pos < n:
        ch = text[pos]
        if ch.isspace():
            pos += 1
            continue
        if ch == ".":
            pos += 1
            saw_dot = True
            break
        if ch in _B64URL_CHARS:
            payload.append(ch)
            pos += 1
            continue
        return ""
    if not saw_dot or not payload:
        return ""
    sig: List[str] = []
    while pos < n:
        ch = text[pos]
        if ch.isspace():
            if len(sig) >= ED25519_SIG_B64URL_LEN:
                break
            pos += 1
            continue
        if ch in _B64URL_CHARS:
            sig.append(ch)
            pos += 1
            continue
        break
    return f"{TOKEN_PREFIX}{''.join(payload)}.{''.join(sig)}" if sig else ""


def extract_sponsor_token(raw: str) -> str:
    """Extracts MMSPON1.<payload>.<sig> even when pasted inside prose or wrapped across lines."""
    trimmed = (raw or "").strip()
    if not trimmed:
        return ""
    for m in _TOKEN_EXTRACT_RE.finditer(trimmed):
        try:
            if len(_b64url_decode(m.group(2))) == 64:
                return m.group(0)
        except Exception:
            pass
    idx = trimmed.find(TOKEN_PREFIX)
    if idx >= 0:
        scanned = _scan_wrapped_token(trimmed, idx)
        if scanned:
            return scanned
    collapsed = "".join(trimmed.split())
    cidx = collapsed.find(TOKEN_PREFIX)
    if cidx >= 0:
        scanned = _scan_wrapped_token(collapsed, cidx)
        if scanned:
            return scanned
    m2 = _TOKEN_EXTRACT_RE.search(collapsed)
    return m2.group(0) if m2 else collapsed


def normalize_platform(raw: str) -> str:
    s = (raw or "all").strip().lower()
    if s in ("", "*"):
        return "all"
    if s == "mobile":
        return "android-mobile"
    if s == "tv":
        return "android-tv"
    if s in ("iphone", "ipad"):
        return "ios"
    if s in ("win", "pc"):
        return "windows"
    if s not in VALID_PLATFORMS:
        raise ValueError(f"Unsupported platform '{raw}' (allowed: {', '.join(VALID_PLATFORMS)})")
    return s


def platform_matches(token_plat: str, target_plat: str) -> bool:
    tp = normalize_platform(token_plat)
    target = normalize_platform(target_plat)
    if tp == "all" or target == "all":
        return True
    if tp == target:
        return True
    if tp == "android" and target in ("android", "android-mobile", "android-tv", "android-lite"):
        return True
    return False


def generate_card_id(now_sec: Optional[int] = None) -> str:
    ts = int(now_sec if now_sec is not None else time.time())
    day = datetime.fromtimestamp(ts, tz=timezone.utc).strftime("%Y%m%d")
    return f"sp_{day}_{secrets.token_hex(5)}"


def mint_sponsor_token(
    seed: bytes,
    *,
    tag: str,
    max_devices: int = DEFAULT_MAX_DEVICES,
    days: Optional[int] = None,
    never_expire: bool = True,
    platform: str = "all",
    card_id: str = "",
    now_sec: Optional[int] = None,
) -> Dict[str, object]:
    if len(seed) != 32:
        raise ValueError("Ed25519 seed must be 32 bytes")
    clean_tag = (tag or "").strip()
    if not clean_tag:
        raise ValueError("Sponsor tag cannot be empty")
    if len(clean_tag) > MAX_TAG_LEN:
        raise ValueError(f"Sponsor tag exceeds {MAX_TAG_LEN} characters")
    if not isinstance(max_devices, int) or not (MIN_MAX_DEVICES <= max_devices <= MAX_MAX_DEVICES):
        raise ValueError(f"max_devices must be between {MIN_MAX_DEVICES} and {MAX_MAX_DEVICES}")
    norm_plat = normalize_platform(platform)
    iat = int(now_sec if now_sec is not None else time.time())
    if never_expire:
        exp = 0
    else:
        if days is None or not (1 <= int(days) <= MAX_DAYS):
            raise ValueError(f"days must be 1..{MAX_DAYS} unless --never-expire is set")
        exp = iat + int(days) * 86400

    cid = (card_id or "").strip() or generate_card_id(iat)
    if not CARD_ID_RE.fullmatch(cid):
        raise ValueError("card_id must match ^[A-Za-z0-9_-]{6,48}$")

    claims = {
        "exp": exp,
        "iat": iat,
        "id": cid,
        "max_dev": max_devices,
        "plat": norm_plat,
        "tag": clean_tag,
        "v": 1,
    }
    payload_bytes = json.dumps(claims, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8")
    sig_bytes = ed.sign(seed, SIGN_DOMAIN + payload_bytes)
    token = f"{TOKEN_PREFIX}{_b64url_encode(payload_bytes)}.{_b64url_encode(sig_bytes)}"
    return {
        "token": token,
        "claims": claims,
    }


def verify_sponsor_token(
    raw_code: str,
    pub_key: bytes,
    *,
    target_platform: Optional[str] = None,
    now_sec: Optional[int] = None,
) -> Dict[str, object]:
    if len(pub_key) != 32:
        raise ValueError("Ed25519 public key must be 32 bytes")
    cleaned = extract_sponsor_token(raw_code)
    m = re.fullmatch(r"MMSPON1\.([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)", cleaned)
    if not m:
        raise ValueError("Invalid token format (expected MMSPON1.<payload>.<sig>)")
    payload_b64, sig_b64 = m.group(1), m.group(2)
    payload_bytes = _b64url_decode(payload_b64)
    sig_bytes = _b64url_decode(sig_b64)
    if not payload_bytes or len(sig_bytes) != 64:
        raise ValueError("Malformed payload or signature length")

    if not ed.verify(pub_key, SIGN_DOMAIN + payload_bytes, sig_bytes):
        return {
            "valid_signature": False,
            "valid": False,
            "error": "Ed25519 signature verification failed",
        }

    claims = json.loads(payload_bytes.decode("utf-8"))
    if not isinstance(claims, dict) or claims.get("v") != 1:
        return {
            "valid_signature": True,
            "valid": False,
            "error": f"Unsupported token schema version: {claims.get('v') if isinstance(claims, dict) else None}",
        }

    cid = str(claims.get("id") or "").strip()
    if not CARD_ID_RE.fullmatch(cid):
        return {
            "valid_signature": True,
            "valid": False,
            "error": "Invalid or missing card id",
        }

    max_dev = int(claims.get("max_dev", DEFAULT_MAX_DEVICES))
    if not (MIN_MAX_DEVICES <= max_dev <= MAX_MAX_DEVICES):
        return {
            "valid_signature": True,
            "valid": False,
            "error": f"max_dev out of range: {max_dev}",
        }

    plat = normalize_platform(str(claims.get("plat") or "all"))
    iat = max(0, int(claims.get("iat") or 0))
    exp = max(0, int(claims.get("exp") or 0))
    tag = str(claims.get("tag") or "").strip()
    now = int(now_sec if now_sec is not None else time.time())

    if exp > 0 and now > exp:
        return {
            "valid_signature": True,
            "valid": False,
            "expired": True,
            "error": "Token expired",
            "claims": claims,
            "canonical_token": f"{TOKEN_PREFIX}{payload_b64}.{sig_b64}",
        }

    plat_ok = True
    if target_platform:
        plat_ok = platform_matches(plat, target_platform)

    return {
        "valid_signature": True,
        "valid": plat_ok,
        "expired": False,
        "platform_ok": plat_ok,
        "card_id": cid,
        "tag": tag,
        "max_devices": max_dev,
        "platform": plat,
        "issued_at": iat,
        "expires_at": exp,
        "canonical_token": f"{TOKEN_PREFIX}{payload_b64}.{sig_b64}",
        "error": "" if plat_ok else f"Platform '{plat}' does not match '{target_platform}'",
    }


def cmd_issue(args: argparse.Namespace) -> int:
    key_path = Path(args.key_file)
    if not key_path.exists():
        print(f"ERROR: Ed25519 key not found at {key_path}", file=sys.stderr)
        return 1
    seed, pub = base_keygen.read_ed25519_seed(key_path)
    is_official = pub.hex().lower() == DEFAULT_PUBKEY_HEX.lower()
    if not is_official and not args.allow_test_key:
        print(
            f"ERROR: Key public hex {pub.hex()} does not match pinned official public key "
            f"{DEFAULT_PUBKEY_HEX}. Pass --allow-test-key for local test issuance.",
            file=sys.stderr,
        )
        return 1

    count = int(args.count)
    if not (1 <= count <= MAX_COUNT):
        print(f"ERROR: --count must be 1..{MAX_COUNT}", file=sys.stderr)
        return 1
    if count > 1 and args.card_id:
        print("ERROR: --card-id cannot be combined with --count > 1", file=sys.stderr)
        return 1

    never_expire = not args.days or args.days <= 0
    try:
        minted = [
            mint_sponsor_token(
                seed,
                tag=args.tag,
                max_devices=args.max_devices,
                days=args.days if not never_expire else None,
                never_expire=never_expire,
                platform=args.platform,
                card_id=args.card_id if count == 1 else "",
            )
            for _ in range(count)
        ]
    except ValueError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1

    mode_label = "OFFICIAL" if is_official else "TEST-KEY"
    exp_label = "永久有效" if never_expire else f"{args.days} 天有效"
    print(
        f"# [{mode_label}] MMSPON1 | tag={args.tag} | max_dev={args.max_devices} | "
        f"plat={args.platform} | {exp_label} | pub={pub.hex()[:12]}..."
    )
    for idx, item in enumerate(minted, 1):
        cid = item["claims"]["id"]
        if count > 1:
            print(f"{idx}. [{cid}] {item['token']}")
        else:
            print(item["token"])
    return 0


def cmd_export_mobile_keygen(args: argparse.Namespace) -> int:
    key_path = Path(args.key_file)
    if not key_path.exists():
        print(f"ERROR: Ed25519 key not found at {key_path}", file=sys.stderr)
        return 1
    seed, pub = base_keygen.read_ed25519_seed(key_path)
    password = args.password
    if not password:
        p1 = getpass.getpass("设置手机赞助发码器主密码（至少 6 位）：")
        p2 = getpass.getpass("再次输入主密码确认：")
        if p1 != p2:
            print("ERROR: 两次输入的密码不一致", file=sys.stderr)
            return 1
        password = p1
    vault = base_keygen.encrypt_mobile_vault(seed, pub, password)
    dec_seed, dec_pub = base_keygen.decrypt_mobile_vault(vault, password)
    assert dec_seed == seed and dec_pub == pub

    vault_out = Path(args.vault_out)
    vault_out.parent.mkdir(parents=True, exist_ok=True)
    vault_out.write_text(json.dumps(vault, indent=2) + "\n", encoding="utf-8")
    print(f"Encrypted Ed25519 sponsor vault written -> {vault_out}")

    if TEMPLATE_HTML_PATH.exists():
        template = TEMPLATE_HTML_PATH.read_text(encoding="utf-8")
        marker = "/*__PRELOADED_ENCRYPTED_VAULT__*/null"
        if marker in template:
            ready_html = template.replace(marker, json.dumps(vault, separators=(",", ":")), 1)
            html_out = Path(args.html_out)
            html_out.parent.mkdir(parents=True, exist_ok=True)
            html_out.write_text(ready_html, encoding="utf-8")
            print(f"Ready-to-transfer phone sponsor keygen HTML written -> {html_out}")
    return 0


def cmd_verify(args: argparse.Namespace) -> int:
    pub = bytes.fromhex(args.pub_hex.strip() if args.pub_hex else DEFAULT_PUBKEY_HEX)
    try:
        info = verify_sponsor_token(
            args.code,
            pub,
            target_platform=args.target_platform or None,
        )
    except Exception as exc:
        print(json.dumps({"valid_signature": False, "valid": False, "error": str(exc)}, ensure_ascii=False, indent=2))
        return 2
    print(json.dumps(info, ensure_ascii=False, indent=2))
    return 0 if info.get("valid") else 2


def main() -> int:
    priv_dir = base_keygen._default_private_dir()
    parser = argparse.ArgumentParser(
        description="Marco Movie MMSPON1 Ed25519 sponsor OTA mirror key generator"
    )
    parser.add_argument(
        "--key-file",
        default=str(base_keygen._default_key_path()),
        help="Path to 32-byte Ed25519 private seed file (default: private/ai-lab-ed25519.key)",
    )
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_issue = sub.add_parser("issue", help="Mint one or more signed MMSPON1 sponsor keys")
    p_issue.add_argument("--tag", required=True, help="Sponsor nickname / order note (<= 48 chars)")
    p_issue.add_argument(
        "--max-devices",
        type=int,
        default=DEFAULT_MAX_DEVICES,
        help=f"Max bound devices enforced by Cloudflare D1 (default: {DEFAULT_MAX_DEVICES}, range 1..10)",
    )
    p_issue.add_argument(
        "--days",
        type=int,
        default=0,
        help="Valid days from now (0 = permanent sponsor key, or 1..3650)",
    )
    p_issue.add_argument(
        "--platform",
        default="all",
        help="Target platform scope: all (default), android, android-mobile, android-tv, ios, windows, macos",
    )
    p_issue.add_argument("--card-id", default="", help="Optional explicit unique card ID")
    p_issue.add_argument("--count", type=int, default=1, help="Number of keys to mint (1..50)")
    p_issue.add_argument("--allow-test-key", action="store_true", help="Allow local test Ed25519 seed")
    p_issue.set_defaults(func=cmd_issue)

    p_exp = sub.add_parser(
        "export-mobile-vault",
        help="Export password-encrypted Ed25519 vault + ready phone sponsor HTML keygen into private/",
    )
    p_exp.add_argument("--password", default="", help="Master password (prompted if omitted)")
    p_exp.add_argument(
        "--vault-out",
        default=str(priv_dir / "sponsor_ota_mobile_vault.json"),
        help="Output encrypted vault JSON path",
    )
    p_exp.add_argument(
        "--html-out",
        default=str(priv_dir / "marco_sponsor_phone_keygen_ready.html"),
        help="Output ready phone HTML path",
    )
    p_exp.set_defaults(func=cmd_export_mobile_keygen)

    p_verify = sub.add_parser("verify", help="Verify and inspect any MMSPON1 sponsor key offline")
    p_verify.add_argument("code", help="Sponsor token string (MMSPON1....)")
    p_verify.add_argument("--pub-hex", default="", help="Optional 32-byte Ed25519 public key hex")
    p_verify.add_argument("--target-platform", default="", help="Optional target platform check")
    p_verify.set_defaults(func=cmd_verify)

    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
