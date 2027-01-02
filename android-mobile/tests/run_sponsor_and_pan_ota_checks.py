"""End-to-end verification suite for MMSPON1 sponsor OTA keygen, Cloudflare Worker + D1
online countermeasures, CI ZIP_STORED feed publisher, and Android Mobile 3-lane OTA downloader.

Security hygiene:
- Uses only ephemeral test Ed25519 seeds in memory; NEVER reads private/ai-lab-ed25519.key.
"""

from pathlib import Path
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))

from android_compile_support import SUFFIX, compile_real_android_sources, resolve_jdk_bin
import gen_ai_beta_code as ai_keygen
import gen_sponsor_ota_code as sp_keygen
import publish_ota_channels as ota_pub

ROOT = Path(__file__).resolve().parents[2]
JDK = resolve_jdk_bin()


def test_python_keygen_and_publisher(work_dir: Path, seed: bytes, pub: bytes, now_sec: int) -> dict:
    # 1. Default max_devices == 2, permanent & expiring issuance
    tok_perm = sp_keygen.mint_sponsor_token(
        seed,
        tag="wechat_sponsor_01",
        now_sec=now_sec,
    )
    assert tok_perm["claims"]["max_dev"] == 2
    assert tok_perm["claims"]["exp"] == 0
    ver = sp_keygen.verify_sponsor_token(
        tok_perm["token"],
        pub,
        target_platform="android-mobile",
        now_sec=now_sec + 10,
    )
    assert ver["valid"] and ver["max_devices"] == 2 and ver["tag"] == "wechat_sponsor_01"

    tok_ios = sp_keygen.mint_sponsor_token(
        seed,
        tag="ios_sponsor",
        platform="ios",
        now_sec=now_sec,
    )["token"]
    assert not sp_keygen.verify_sponsor_token(
        tok_ios, pub, target_platform="android-mobile", now_sec=now_sec + 10
    )["valid"]
    assert sp_keygen.verify_sponsor_token(
        tok_ios, pub, target_platform="ios", now_sec=now_sec + 10
    )["valid"]

    tok_exp = sp_keygen.mint_sponsor_token(
        seed,
        tag="temp_1d",
        days=1,
        never_expire=False,
        now_sec=now_sec,
    )["token"]
    assert not sp_keygen.verify_sponsor_token(
        tok_exp, pub, now_sec=now_sec + 3 * 86400
    )["valid"]

    # Domain-separation check: MMAILAB1 token rejected by MMSPON1 verifier
    ai_tok = ai_keygen.encode_passcode(
        seed, tag="ai-user", never_expire=True, platforms="all", now_epoch=now_sec
    )
    try:
        sp_keygen.verify_sponsor_token(ai_tok, pub, now_sec=now_sec + 10)
        raise AssertionError("MMAILAB1 should fail MMSPON1 format check")
    except ValueError:
        pass

    # 2. CI Publisher ZIP_STORED packaging + SigV4 + schema-1 feed check
    fake_apk = work_dir / "MarcoMovie-0.8.0-android-mobile.apk"
    fake_apk.write_bytes(b"PK\x03\x04marco-official-signed-apk-payload" * 64)
    size, sha_hex = ota_pub.sha256_file(fake_apk)
    out_zip = work_dir / "MarcoMovie-0.8.0-android-mobile-ota.zip"
    ota_pub.build_ota_zip(fake_apk, out_zip, "0.8.0", sha_hex)
    with zipfile.ZipFile(out_zip, "r") as zf:
        infos = {i.filename: i for i in zf.infolist()}
        assert fake_apk.name in infos
        assert infos[fake_apk.name].compress_type == zipfile.ZIP_STORED
        extracted = zf.read(fake_apk.name)
        assert len(extracted) == size and hashlib.sha256(extracted).hexdigest() == sha_hex

    feed = ota_pub.build_ota_feed(
        platform="android-mobile",
        version="0.8.0",
        version_code=180,
        min_sdk=23,
        binary_name=fake_apk.name,
        binary_size=size,
        binary_sha256=sha_hex,
        notes="- 极速网盘转存更新与赞助者直连支持",
        quark_share_url="https://pan.quark.cn/s/qk080share",
        baidu_share_url="https://pan.baidu.com/s/1bd080share?pwd=k9m2",
    )
    assert feed["schema"] == 1
    assert feed["url"] == feed["githubUrl"]
    assert "platform=android-mobile" in feed["sponsorUrl"]
    assert len(feed["panShares"]) == 2
    assert feed["panShares"][1]["passcode"] == "k9m2"

    sig_headers = ota_pub._s3_sigv4_headers(
        "PUT",
        "acc123.r2.cloudflarestorage.com",
        "/marcomovie-ota-private/ota/android-mobile/0.8.0/MarcoMovie-0.8.0-android-mobile.apk",
        "",
        sha_hex,
        "AKIDTEST",
        "SECRETTEST",
    )
    assert sig_headers["Authorization"].startswith("AWS4-HMAC-SHA256 Credential=AKIDTEST/")
    print("PASS Python MMSPON1 keygen + ZIP_STORED packager + SigV4 + feed schema checks")
    return {
        "py_valid": tok_perm["token"],
        "ios_only": tok_ios,
        "expired": tok_exp,
        "ai_cross": ai_tok,
    }


def test_node_phone_keygen_and_cloudflare_worker(
    work_dir: Path, seed: bytes, pub: bytes, py_token: str, now_sec: int
) -> str:
    node = shutil.which("node")
    if not node:
        raise RuntimeError("Node.js is required to test sponsor_ota_worker.js and phone HTML keygen")

    vault = ai_keygen.encrypt_mobile_vault(seed, pub, "MasterPwd#2026")
    html_path = ROOT / "scripts/sponsor_ota_phone_keygen.html"
    worker_path = ROOT / "scripts/sponsor_ota_worker.js"

    # Extract `<script>...</script>` from phone HTML keygen for Node execution
    html_text = html_path.read_text(encoding="utf-8")
    s_start = html_text.index("<script>") + len("<script>")
    s_end = html_text.rindex("</script>")
    extracted_js = work_dir / "phone_keygen_core.cjs"
    stub_dom = """
const _els = {};
global.document = {
  getElementById: (id) => (_els[id] || (_els[id] = {
    value: '', textContent: '', files: [],
    classList: { add(){}, remove(){} },
    addEventListener(){}
  }))
};
global.window = global;
"""
    extracted_js.write_text(stub_dom + html_text[s_start:s_end], encoding="utf-8")

    harness = work_dir / "test_worker_and_phone.mjs"
    harness.write_text(
        f"""
import assert from 'node:assert/strict';
import {{ createRequire }} from 'node:module';
import worker, {{ verifySponsorBearer }} from {json.dumps(worker_path.as_uri())};

const require = createRequire(import.meta.url);
const {{ SponsorEd25519 }} = require({json.dumps(str(extracted_js))});

const vault = {json.dumps(vault)};
const pubHex = {json.dumps(pub.hex())};
const pyToken = {json.dumps(py_token)};
const nowSec = {now_sec};

// 1. Phone offline HTML keygen decrypts vault, verifies Python token, and mints new default-2-device token
const dec = SponsorEd25519.decryptVault(vault, 'MasterPwd#2026');
const vPy = SponsorEd25519.verifyToken(pyToken, pubHex);
assert.equal(vPy.valid, true);
assert.equal(vPy.claims.max_dev, 2);

const jsMinted = SponsorEd25519.mintToken(dec.seed, {{
  tag: 'phone_minted_sponsor',
  maxDev: 2,
  days: 0,
  plat: 'all',
  nowSec,
}});
assert.equal(SponsorEd25519.verifyToken(jsMinted.token, pubHex).valid, true);

// 2. In-memory mock Cloudflare D1 + private R2 bucket to test all 4 Worker online countermeasures!
class MockD1 {{
  constructor() {{
    this.cards = new Map();
    this.devices = [];
    this.downloads = [];
  }}
  prepare(sql) {{
    const db = this;
    return {{
      _args: [],
      bind(...args) {{ this._args = args; return this; }},
      async run() {{
        const a = this._args;
        if (sql.includes('INSERT OR IGNORE INTO sponsor_cards')) {{
          if (!db.cards.has(a[0])) {{
            db.cards.set(a[0], {{ card_id: a[0], tag: a[1], max_devices: a[2], status: 'active', freeze_reason: '' }});
          }}
        }} else if (sql.includes('INSERT OR IGNORE INTO sponsor_devices')) {{
          if (!db.devices.some(d => d.card_id === a[0] && d.device_hash === a[1])) {{
            db.devices.push({{ card_id: a[0], device_hash: a[1], last_seen: a[2], last_city: a[3] }});
          }}
        }} else if (sql.includes('DELETE FROM sponsor_devices')) {{
          db.devices = db.devices.filter(d => !(d.card_id === a[0] && d.device_hash === a[1]));
        }} else if (sql.includes('UPDATE sponsor_devices')) {{
          const hit = db.devices.find(d => d.card_id === a[2] && d.device_hash === a[3]);
          if (hit) {{ hit.last_seen = a[0]; hit.last_city = a[1]; }}
        }} else if (sql.includes("SET status = 'frozen'")) {{
          const c = db.cards.get(a[1]);
          if (c) {{ c.status = 'frozen'; c.freeze_reason = 'auto_multi_city_24h'; }}
        }} else if (sql.includes('INSERT INTO sponsor_downloads')) {{
          db.downloads.push({{ card_id: a[0], version_key: a[1], device_hash: a[2], ip_prefix: a[3], city: a[4], created_at: a[5] }});
        }}
        return {{ success: true }};
      }},
      async first() {{
        const a = this._args;
        if (sql.includes('FROM sponsor_cards WHERE card_id')) {{
          return db.cards.get(a[0]) || null;
        }}
        if (sql.includes('SELECT device_hash FROM sponsor_devices')) {{
          return db.devices.find(d => d.card_id === a[0] && d.device_hash === a[1]) || null;
        }}
        if (sql.includes('SELECT COUNT(*) AS cnt FROM sponsor_devices')) {{
          return {{ cnt: db.devices.filter(d => d.card_id === a[0]).length }};
        }}
        if (sql.includes('SELECT COUNT(DISTINCT city) AS cities')) {{
          const s = new Set(
            db.downloads
              .filter(l => l.card_id === a[0] && l.created_at >= a[1] && l.city && l.city !== 'unknown')
              .map(l => l.city)
          );
          return {{ cities: s.size }};
        }}
        if (sql.includes('SELECT 1 AS hit FROM sponsor_downloads')) {{
          const hit = db.downloads.some(l => l.card_id === a[0] && l.created_at >= a[1] && l.city === a[2]);
          return hit ? {{ hit: 1 }} : null;
        }}
        if (sql.includes('SELECT COUNT(*) AS cnt FROM sponsor_downloads')) {{
          return {{ cnt: db.downloads.filter(l => l.card_id === a[0] && l.version_key === a[1]).length }};
        }}
        return null;
      }}
    }};
  }}
}}

const payloadBytes = new TextEncoder().encode('0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ');
const mockBucket = {{
  async head(key) {{
    return key === 'ota/android-mobile/0.8.0/MarcoMovie-0.8.0-android-mobile.apk'
      ? {{ size: payloadBytes.length, httpEtag: '"etag-080"' }}
      : null;
  }},
  async get(key, opts) {{
    if (key !== 'ota/android-mobile/0.8.0/MarcoMovie-0.8.0-android-mobile.apk') return null;
    if (opts && opts.range) {{
      const slice = payloadBytes.slice(opts.range.offset, opts.range.offset + opts.range.length);
      return {{ body: slice }};
    }}
    return {{ body: payloadBytes }};
  }}
}};

const d1 = new MockD1();
const env = {{ OTA_BUCKET: mockBucket, SPONSOR_DB: d1, SPONSOR_PUBKEY_HEX: pubHex }};
const url = 'https://marcotv.wlj9919.top/movie/api/ota-download?platform=android-mobile&version=0.8.0&file=MarcoMovie-0.8.0-android-mobile.apk';

const dev1 = 'a1'.repeat(32);
const dev2 = 'b2'.repeat(32);
const dev3 = 'c3'.repeat(32);

function makeReq(token, devHash, city, range = null) {{
  const headers = new Headers({{
    'Authorization': 'Bearer ' + token,
    'X-Device-Hash': devHash,
    'CF-Connecting-IP': '203.0.113.10',
  }});
  if (range) headers.set('Range', range);
  const req = new Request(url, {{ method: 'GET', headers }});
  Object.defineProperty(req, 'cf', {{ value: {{ city }} }});
  return req;
}}

// Device 1 & Device 2 succeed (200 + 206 resume)
let res1 = await worker.fetch(makeReq(pyToken, dev1, 'Shanghai'), env);
assert.equal(res1.status, 200);
assert.equal((await res1.arrayBuffer()).byteLength, payloadBytes.length);

let resResume = await worker.fetch(makeReq(pyToken, dev1, 'Shanghai', 'bytes=10-'), env);
assert.equal(resResume.status, 206);
assert.equal(resResume.headers.get('Content-Range'), `bytes 10-${{payloadBytes.length - 1}}/${{payloadBytes.length}}`);

let res2 = await worker.fetch(makeReq(pyToken, dev2, 'Shanghai'), env);
assert.equal(res2.status, 200);

// Countermeasure #1: Device 3 rejected (max_dev == 2)!
let res3 = await worker.fetch(makeReq(pyToken, dev3, 'Shanghai'), env);
assert.equal(res3.status, 403);
let err3 = await res3.json();
assert.equal(err3.error, 'device_limit_reached');

// Countermeasure #2: Cloned device hash spamming same version hits 6-download cap (206 resume did not count!)
for (let i = 0; i < 4; i++) {{
  let r = await worker.fetch(makeReq(pyToken, dev1, 'Shanghai'), env);
  assert.equal(r.status, 200);
}}
let resCap = await worker.fetch(makeReq(pyToken, dev1, 'Shanghai'), env);
assert.equal(resCap.status, 429);
assert.equal((await resCap.json()).error, 'version_quota_exceeded');

// Countermeasure #3: Multi-city anomaly auto-freeze (>= 3 distinct cities in 24h on a 2-device card)
let resCity1 = await worker.fetch(makeReq(jsMinted.token, dev1, 'Beijing'), env);
assert.equal(resCity1.status, 200);
let resCity2 = await worker.fetch(makeReq(jsMinted.token, dev2, 'Shenzhen'), env);
assert.equal(resCity2.status, 200);
let resCity3 = await worker.fetch(makeReq(jsMinted.token, dev1, 'Chengdu'), env);
assert.equal(resCity3.status, 403);
assert.equal((await resCity3.json()).error, 'card_frozen');

// Subsequent request even from Beijing is now blocked while frozen
let resAfterFreeze = await worker.fetch(makeReq(jsMinted.token, dev1, 'Beijing'), env);
assert.equal(resAfterFreeze.status, 403);

console.log(JSON.stringify({{ jsToken: jsMinted.token }}));
""",
        encoding="utf-8",
    )

    proc = subprocess.run([node, str(harness)], capture_output=True, text=True, check=True)
    out = json.loads(proc.stdout.strip().splitlines()[-1])
    print("PASS Node.js Phone HTML keygen + Cloudflare Worker D1/R2 4-layer countermeasures")
    return out["jsToken"]


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="sponsor-pan-ota-checks-") as tmp:
        work_dir = Path(tmp)
        classes_dir = work_dir / "classes"
        now_sec = 1798716000

        seed, pub = ai_keygen.generate_seed_keypair()
        py_tokens = test_python_keygen_and_publisher(work_dir, seed, pub, now_sec)
        js_token = test_node_phone_keygen_and_cloudflare_worker(
            work_dir, seed, pub, py_tokens["py_valid"], now_sec
        )

        runtime_cp = compile_real_android_sources(
            classes_dir=classes_dir,
            work_dir=work_dir,
            test_sources=[ROOT / "android-mobile/tests/SponsorAndPanOtaChecks.java"],
        )
        cmd = [
            str(JDK / ("java" + SUFFIX)),
            "-Dfile.encoding=UTF-8",
            "-cp",
            os.pathsep.join(str(p) for p in runtime_cp),
            "com.pilipala.marcomovie.SponsorAndPanOtaChecks",
            pub.hex(),
            py_tokens["py_valid"],
            js_token,
            py_tokens["ios_only"],
            py_tokens["expired"],
            py_tokens["ai_cross"],
            str(now_sec),
        ]
        subprocess.run(cmd, cwd=ROOT, check=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
