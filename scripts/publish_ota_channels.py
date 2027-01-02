#!/usr/bin/env python3
"""Automated multi-channel OTA publisher for Marco Movie releases.

Automates the three release distribution lanes from a verified official build artifact:
  1. Sponsor Direct-Mirror Lane: Uploads raw release binary to private Cloudflare R2 bucket
     at `ota/<platform>/<version>/<filename>` using pure-stdlib AWS Signature V4 (zero pip deps).
  2. Netdisk CPS/CPA Transfer Lane (Quark + Baidu): Wraps the official binary + anti-scam README
     into a zero-compression `ZIP_STORED` archive (`.zip` avoids `.apk`/`.exe` netdisk sharing blocks
     while keeping exact SHA-256 verification of the extracted binary), uploads to the maintainer's
     Quark & Baidu work accounts, and creates public share links automatically.
  3. Backward-Compatible OTA Feed Generation: Emits `updates/<platform>-ota[-preview].json` with
     `schema: 1` and `url` pointing to `githubUrl` (so legacy clients upgrade cleanly) alongside
     `sponsorUrl` and `panShares` for modern clients.
"""

from __future__ import annotations

import argparse
import base64
import datetime as dt
import hashlib
import hmac
import http.cookiejar
import json
import os
import secrets
import string
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

REPO = "Pilipala9919/MarcoMovie"
SPONSOR_DOWNLOAD_API = "https://marcotv.wlj9919.top/movie/api/ota-download"
QUARK_API_BASE = "https://drive-pc.quark.cn"
QUARK_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 "
    "Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch"
)
BAIDU_PAN_BASE = "https://pan.baidu.com"
BAIDU_PCS_HOST = "d.pcs.baidu.com"
BAIDU_WEB_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
)


def sha256_file(path: Path) -> Tuple[int, str]:
    h = hashlib.sha256()
    total = 0
    with path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            total += len(chunk)
            h.update(chunk)
    return total, h.hexdigest()


def build_ota_zip(binary_path: Path, out_zip_path: Path, version: str, sha256_hex: str) -> Path:
    """Packs the signed binary into a deterministic ZIP_STORED archive to bypass .apk/.exe share blocks."""
    out_zip_path.parent.mkdir(parents=True, exist_ok=True)
    fixed_dt = (2026, 1, 1, 0, 0, 0)
    readme_text = (
        f"Marco Movie 官方发布包 ({binary_path.name})\n"
        f"版本号：{version}\n"
        f"原始安装包 SHA-256：{sha256_hex}\n\n"
        "【官方防伪声明】\n"
        "1. Marco Movie 永久免费开源无广告，谨防任何第三方收费包或假冒群组。\n"
        "2. 唯一官网与交流/赞助地址：https://marcotv.wlj9919.top/movie/\n"
        "3. 应用内 OTA 更新会自动解压并核验上述 SHA-256 与官方签名证书；手动安装请先解压本压缩包。\n"
    ).encode("utf-8")

    with zipfile.ZipFile(out_zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
        bin_info = zipfile.ZipInfo(filename=binary_path.name, date_time=fixed_dt)
        bin_info.compress_type = zipfile.ZIP_STORED
        bin_info.external_attr = 0o644 << 16
        with binary_path.open("rb") as src, zf.open(bin_info, "w") as dst:
            while True:
                buf = src.read(1024 * 1024)
                if not buf:
                    break
                dst.write(buf)

        txt_info = zipfile.ZipInfo(filename="MarcoMovie-官方防伪与安装说明.txt", date_time=fixed_dt)
        txt_info.compress_type = zipfile.ZIP_STORED
        txt_info.external_attr = 0o644 << 16
        zf.writestr(txt_info, readme_text)
    return out_zip_path


# ---------------------------------------------------------------------------
# 1. Pure-Stdlib AWS Signature V4 Uploader for Private Cloudflare R2 Bucket
# ---------------------------------------------------------------------------

def _hmac_sha256(key: bytes, msg: str) -> bytes:
    return hmac.new(key, msg.encode("utf-8"), hashlib.sha256).digest()


def _s3_sigv4_headers(
    method: str,
    host: str,
    canonical_uri: str,
    canonical_query: str,
    payload_sha256: str,
    access_key: str,
    secret_key: str,
    region: str = "auto",
    extra_headers: Optional[Dict[str, str]] = None,
    now_utc: Optional[dt.datetime] = None,
) -> Dict[str, str]:
    t = now_utc or dt.datetime.now(dt.timezone.utc)
    amz_date = t.strftime("%Y%m%dT%H%M%SZ")
    date_stamp = t.strftime("%Y%m%d")

    headers_to_sign = {
        "host": host,
        "x-amz-content-sha256": payload_sha256,
        "x-amz-date": amz_date,
    }
    if extra_headers:
        for k, v in extra_headers.items():
            headers_to_sign[k.lower()] = v.strip()

    sorted_keys = sorted(headers_to_sign.keys())
    canonical_headers = "".join(f"{k}:{headers_to_sign[k]}\n" for k in sorted_keys)
    signed_headers = ";".join(sorted_keys)

    canonical_request = "\n".join([
        method.upper(),
        canonical_uri,
        canonical_query,
        canonical_headers,
        signed_headers,
        payload_sha256,
    ])
    credential_scope = f"{date_stamp}/{region}/s3/aws4_request"
    string_to_sign = "\n".join([
        "AWS4-HMAC-SHA256",
        amz_date,
        credential_scope,
        hashlib.sha256(canonical_request.encode("utf-8")).hexdigest(),
    ])
    k_date = _hmac_sha256(("AWS4" + secret_key).encode("utf-8"), date_stamp)
    k_region = _hmac_sha256(k_date, region)
    k_service = _hmac_sha256(k_region, "s3")
    k_signing = _hmac_sha256(k_service, "aws4_request")
    signature = hmac.new(k_signing, string_to_sign.encode("utf-8"), hashlib.sha256).hexdigest()

    out = {
        "x-amz-content-sha256": payload_sha256,
        "x-amz-date": amz_date,
        "Authorization": (
            f"AWS4-HMAC-SHA256 Credential={access_key}/{credential_scope}, "
            f"SignedHeaders={signed_headers}, Signature={signature}"
        ),
    }
    if extra_headers:
        out.update(extra_headers)
    return out


def upload_to_r2_private(
    file_path: Path,
    *,
    account_id: str,
    bucket: str,
    object_key: str,
    access_key: str,
    secret_key: str,
) -> str:
    data = file_path.read_bytes()
    payload_hash = hashlib.sha256(data).hexdigest()
    host = account_id.strip() + "." + "r2.cloudflarestorage.com"
    encoded_key = "/".join(urllib.parse.quote(seg, safe="") for seg in object_key.strip("/").split("/"))
    canonical_uri = f"/{urllib.parse.quote(bucket.strip(), safe='')}/{encoded_key}"
    content_type = (
        "application/vnd.android.package-archive"
        if file_path.suffix.lower() == ".apk"
        else "application/octet-stream"
    )
    headers = _s3_sigv4_headers(
        "PUT",
        host,
        canonical_uri,
        "",
        payload_hash,
        access_key.strip(),
        secret_key.strip(),
        extra_headers={"Content-Type": content_type},
    )
    headers["Content-Length"] = str(len(data))
    url = urllib.parse.urlunsplit(("https", host, canonical_uri, "", ""))
    req = urllib.request.Request(url, data=data, headers=headers, method="PUT")
    with urllib.request.urlopen(req, timeout=300) as resp:
        if resp.status not in (200, 201, 204):
            raise RuntimeError(f"R2 upload failed with HTTP {resp.status}")
    return object_key


# ---------------------------------------------------------------------------
# 2. Quark Work-Account Uploader & Public Share Creator
# ---------------------------------------------------------------------------

def _quark_req(method: str, path_and_query: str, cookie: str, payload: Optional[dict] = None) -> dict:
    url = QUARK_API_BASE + path_and_query
    body = json.dumps(payload, separators=(",", ":")).encode("utf-8") if payload is not None else None
    headers = {
        "Cookie": cookie.strip(),
        "User-Agent": QUARK_UA,
        "Referer": "https://pan.quark.cn/",
        "Accept": "application/json",
    }
    if body is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=60) as resp:
        res = json.loads(resp.read().decode("utf-8"))
    if res.get("code", 0) != 0 or res.get("status", 200) not in (200, None):
        raise RuntimeError(f"Quark API {path_and_query} error: {res.get('message') or res}")
    return res


def _ensure_quark_dir(cookie: str, parent_fid: str, name: str) -> str:
    listing = _quark_req(
        "GET",
        f"/1/clouddrive/file/sort?pr=ucpro&fr=pc&pdir_fid={parent_fid}&_page=1&_size=100&_fetch_total=1&_sort=file_type:asc,updated_at:desc",
        cookie,
    )
    for row in (listing.get("data") or {}).get("list") or []:
        if (row.get("dir") or row.get("file_type") == 0) and row.get("file_name") == name:
            return str(row["fid"])
    created = _quark_req(
        "POST",
        "/1/clouddrive/file?pr=ucpro&fr=pc",
        cookie,
        {"pdir_fid": parent_fid, "file_name": name, "dir_path": "", "dir_init_lock": False},
    )
    return str(created["data"]["fid"])


def publish_quark_share(zip_path: Path, platform: str, cookie: str) -> str:
    """Uploads OTA zip to Quark `/MarcoMovie正式发布/<platform>/` and creates a public share URL."""
    root_fid = _ensure_quark_dir(cookie, "0", "MarcoMovie正式发布")
    plat_fid = _ensure_quark_dir(cookie, root_fid, platform)

    raw = zip_path.read_bytes()
    md5_hex = hashlib.md5(raw).hexdigest()
    sha1_hex = hashlib.sha1(raw).hexdigest()
    now_ms = int(time.time() * 1000)

    pre = _quark_req(
        "POST",
        "/1/clouddrive/file/upload/pre?pr=ucpro&fr=pc",
        cookie,
        {
            "ccp_hash_update": True,
            "dir_name": "",
            "file_name": zip_path.name,
            "format_type": "application/zip",
            "l_created_at": now_ms,
            "l_updated_at": now_ms,
            "pdir_fid": plat_fid,
            "parallel_upload": False,
            "size": len(raw),
        },
    )
    pre_data = pre["data"]
    task_id = pre_data["task_id"]

    hash_res = _quark_req(
        "POST",
        "/1/clouddrive/file/update/hash?pr=ucpro&fr=pc",
        cookie,
        {"md5": md5_hex, "sha1": sha1_hex, "task_id": task_id},
    )
    hash_data = hash_res.get("data") or {}
    fid = str(hash_data.get("fid") or pre_data.get("fid") or "")

    if not hash_data.get("finish"):
        part_size = int((pre.get("metadata") or {}).get("part_size") or (4 * 1024 * 1024))
        upload_id = pre_data["upload_id"]
        obj_key = pre_data["obj_key"]
        bucket = pre_data["bucket"]
        upload_url = str(pre_data["upload_url"]).replace("https://", "").replace("http://", "").strip("/")
        auth_info = pre_data["auth_info"]
        callback = pre_data.get("callback")
        etags: List[Tuple[int, str]] = []

        offset = 0
        part_num = 1
        while offset < len(raw):
            chunk = raw[offset : offset + part_size]
            utc_str = dt.datetime.now(dt.timezone.utc).strftime("%a, %d %b %Y %H:%M:%S GMT")
            auth_meta = (
                f"PUT\n\napplication/zip\n{utc_str}\n"
                f"x-oss-date:{utc_str}\nx-oss-user-agent:aliyun-sdk-js/6.6.1 Chrome 100.0.4896.160 on Windows 10 64-bit\n"
                f"/{bucket}/{obj_key}?partNumber={part_num}&uploadId={upload_id}"
            )
            auth_res = _quark_req(
                "POST",
                "/1/clouddrive/file/upload/auth?pr=ucpro&fr=pc",
                cookie,
                {"auth_info": auth_info, "auth_meta": auth_meta, "task_id": task_id},
            )
            auth_key = auth_res["data"]["auth_key"]
            oss_url = urllib.parse.urlunsplit(
                (
                    "https",
                    f"{bucket}.{upload_url}",
                    f"/{urllib.parse.quote(obj_key)}",
                    f"partNumber={part_num}&uploadId={urllib.parse.quote(upload_id)}",
                    "",
                )
            )
            oss_req = urllib.request.Request(
                oss_url,
                data=chunk,
                method="PUT",
                headers={
                    "Authorization": auth_key,
                    "Content-Type": "application/zip",
                    "x-oss-date": utc_str,
                    "x-oss-user-agent": "aliyun-sdk-js/6.6.1 Chrome 100.0.4896.160 on Windows 10 64-bit",
                    "Referer": "https://pan.quark.cn/",
                    "User-Agent": QUARK_UA,
                },
            )
            with urllib.request.urlopen(oss_req, timeout=180) as oss_resp:
                etag = oss_resp.headers.get("ETag") or ""
            etags.append((part_num, etag))
            offset += len(chunk)
            part_num += 1

        xml_parts = "".join(f"<Part><PartNumber>{n}</PartNumber><ETag>{e}</ETag></Part>" for n, e in etags)
        xml_body = f'<?xml version="1.0" encoding="UTF-8"?>\n<CompleteMultipartUpload>\n{xml_parts}\n</CompleteMultipartUpload>'.encode("utf-8")
        xml_md5 = base64.b64encode(hashlib.md5(xml_body).digest()).decode("ascii")
        utc_str = dt.datetime.now(dt.timezone.utc).strftime("%a, %d %b %Y %H:%M:%S GMT")
        cb_b64 = base64.b64encode(json.dumps(callback, separators=(",", ":")).encode("utf-8")).decode("ascii") if callback else ""
        cb_line = f"x-oss-callback:{cb_b64}\n" if cb_b64 else ""
        auth_meta = (
            f"POST\n{xml_md5}\napplication/xml\n{utc_str}\n"
            f"{cb_line}x-oss-date:{utc_str}\nx-oss-user-agent:aliyun-sdk-js/6.6.1 Chrome 100.0.4896.160 on Windows 10 64-bit\n"
            f"/{bucket}/{obj_key}?uploadId={upload_id}"
        )
        auth_res = _quark_req(
            "POST",
            "/1/clouddrive/file/upload/auth?pr=ucpro&fr=pc",
            cookie,
            {"auth_info": auth_info, "auth_meta": auth_meta, "task_id": task_id},
        )
        comp_headers = {
            "Authorization": auth_res["data"]["auth_key"],
            "Content-MD5": xml_md5,
            "Content-Type": "application/xml",
            "x-oss-date": utc_str,
            "x-oss-user-agent": "aliyun-sdk-js/6.6.1 Chrome 100.0.4896.160 on Windows 10 64-bit",
            "Referer": "https://pan.quark.cn/",
            "User-Agent": QUARK_UA,
        }
        if cb_b64:
            comp_headers["x-oss-callback"] = cb_b64
        comp_url = urllib.parse.urlunsplit(
            (
                "https",
                f"{bucket}.{upload_url}",
                f"/{urllib.parse.quote(obj_key)}",
                f"uploadId={urllib.parse.quote(upload_id)}",
                "",
            )
        )
        with urllib.request.urlopen(urllib.request.Request(comp_url, data=xml_body, method="POST", headers=comp_headers), timeout=120):
            pass

        fin = _quark_req(
            "POST",
            "/1/clouddrive/file/upload/finish?pr=ucpro&fr=pc",
            cookie,
            {"obj_key": obj_key, "task_id": task_id},
        )
        fid = str((fin.get("data") or {}).get("fid") or fid)

    if not fid:
        raise RuntimeError("Quark upload did not return a valid fid")

    share_res = _quark_req(
        "POST",
        "/1/clouddrive/share?pr=ucpro&fr=pc",
        cookie,
        {"fid_list": [fid], "title": zip_path.stem, "url_type": 1, "expired_type": 1},
    )
    s_data = share_res.get("data") or {}
    share_id = str(s_data.get("share_id") or "")
    s_task = str(s_data.get("task_id") or "")
    if not share_id and s_task:
        for i in range(15):
            t_res = _quark_req("GET", f"/1/clouddrive/task?pr=ucpro&fr=pc&task_id={urllib.parse.quote(s_task)}&retry_index={i}", cookie)
            td = t_res.get("data") or {}
            if td.get("share_id"):
                share_id = str(td["share_id"])
                break
            time.sleep(0.4)
    if not share_id:
        raise RuntimeError("Quark share task did not yield share_id")

    pwd_res = _quark_req("POST", "/1/clouddrive/share/password?pr=ucpro&fr=pc", cookie, {"share_id": share_id})
    share_url = str((pwd_res.get("data") or {}).get("share_url") or "").strip()
    if not share_url.startswith("https://pan.quark.cn/s/"):
        raise RuntimeError(f"Unexpected Quark share_url: {share_url}")
    return share_url


# ---------------------------------------------------------------------------
# 3. Baidu Netdisk Work-Account Uploader & Public Share Creator
# ---------------------------------------------------------------------------

def _baidu_json(url: str, cookie: str, data: Optional[bytes] = None, content_type: str = "application/x-www-form-urlencoded") -> dict:
    headers = {
        "Cookie": cookie.strip(),
        "User-Agent": BAIDU_WEB_UA,
        "Referer": BAIDU_PAN_BASE + "/disk/main",
        "Accept": "application/json",
    }
    if data is not None:
        headers["Content-Type"] = content_type
    req = urllib.request.Request(url, data=data, headers=headers, method="POST" if data is not None else "GET")
    with urllib.request.urlopen(req, timeout=120) as resp:
        res = json.loads(resp.read().decode("utf-8"))
    if int(res.get("errno", 0)) != 0:
        raise RuntimeError(f"Baidu API error ({url}): errno={res.get('errno')} {res}")
    return res


def publish_baidu_share(zip_path: Path, platform: str, cookie: str) -> Tuple[str, str]:
    """Uploads OTA zip to Baidu `/MarcoMovie正式发布/<platform>/` and creates a 4-char pwd public share."""
    tpl = _baidu_json(
        BAIDU_PAN_BASE + "/api/gettemplatevariable?fields=%5B%22bdstoken%22%5D&channel=chunlei&web=1&app_id=250528&clienttype=0",
        cookie,
    )
    bdstoken = str((tpl.get("result") or {}).get("bdstoken") or "").strip()
    if not bdstoken:
        raise RuntimeError("Baidu publish cookie did not yield bdstoken")

    remote_path = f"/MarcoMovie正式发布/{platform}/{zip_path.name}"
    raw = zip_path.read_bytes()
    slice_size = 4 * 1024 * 1024
    block_md5s = [
        hashlib.md5(raw[i : i + slice_size]).hexdigest()
        for i in range(0, max(1, len(raw)), slice_size)
    ]
    pre_form = urllib.parse.urlencode({
        "path": remote_path,
        "size": str(len(raw)),
        "isdir": "0",
        "autoinit": "1",
        "rtype": "3",
        "block_list": json.dumps(block_md5s),
    }).encode("utf-8")
    pre = _baidu_json(
        f"{BAIDU_PAN_BASE}/rest/2.0/xpan/file?method=precreate&bdstoken={urllib.parse.quote(bdstoken)}",
        cookie,
        pre_form,
    )
    upload_id = str(pre.get("uploadid") or "")

    if int(pre.get("return_type", 1)) != 2:
        for idx in range(len(block_md5s)):
            chunk = raw[idx * slice_size : (idx + 1) * slice_size]
            boundary = "----MarcoBaiduBoundary" + secrets.token_hex(8)
            body = (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="file"; filename="part{idx}"\r\n'
                f"Content-Type: application/octet-stream\r\n\r\n"
            ).encode("utf-8") + chunk + f"\r\n--{boundary}--\r\n".encode("utf-8")
            q = urllib.parse.urlencode({
                "method": "upload",
                "app_id": "250528",
                "channel": "chunlei",
                "clienttype": "0",
                "web": "1",
                "path": remote_path,
                "uploadid": upload_id,
                "partseq": str(idx),
            })
            pcs_url = urllib.parse.urlunsplit(("https", BAIDU_PCS_HOST, "/rest/2.0/pcs/superfile2", q, ""))
            _baidu_json(pcs_url, cookie, body, content_type=f"multipart/form-data; boundary={boundary}")

        create_form = urllib.parse.urlencode({
            "path": remote_path,
            "size": str(len(raw)),
            "isdir": "0",
            "rtype": "3",
            "uploadid": upload_id,
            "block_list": json.dumps(block_md5s),
        }).encode("utf-8")
        created = _baidu_json(
            f"{BAIDU_PAN_BASE}/rest/2.0/xpan/file?method=create&bdstoken={urllib.parse.quote(bdstoken)}",
            cookie,
            create_form,
        )
        fs_id = int(created["fs_id"])
    else:
        fs_id = int((pre.get("info") or {}).get("fs_id") or pre["fs_id"])

    pwd = "".join(secrets.choice(string.ascii_lowercase + string.digits) for _ in range(4))
    share_form = urllib.parse.urlencode({
        "channel_list": "[]",
        "period": "0",
        "pwd": pwd,
        "schannel": "4",
        "fid_list": json.dumps([fs_id]),
    }).encode("utf-8")
    shared = _baidu_json(
        f"{BAIDU_PAN_BASE}/share/set?channel=chunlei&clienttype=0&web=1&app_id=250528&bdstoken={urllib.parse.quote(bdstoken)}",
        cookie,
        share_form,
    )
    link = str(shared.get("link") or "").strip()
    if not link.startswith("https://pan.baidu.com/s/"):
        raise RuntimeError(f"Unexpected Baidu share link: {link}")
    sep = "&" if "?" in link else "?"
    return f"{link}{sep}pwd={pwd}", pwd


# ---------------------------------------------------------------------------
# 4. Backward-Compatible OTA Feed Builder (`schema: 1` + `sponsorUrl` + `panShares`)
# ---------------------------------------------------------------------------

def build_ota_feed(
    *,
    platform: str,
    version: str,
    version_code: int,
    min_sdk: int,
    binary_name: str,
    binary_size: int,
    binary_sha256: str,
    notes: str,
    prerelease: bool = False,
    release_tag: str = "",
    quark_share_url: str = "",
    baidu_share_url: str = "",
    baidu_passcode: str = "",
) -> Dict[str, object]:
    tag = release_tag or f"{platform}-v{version}"
    github_url = f"https://github.com/{REPO}/releases/download/{tag}/{binary_name}"
    sponsor_query = urllib.parse.urlencode({
        "platform": platform,
        "version": version,
        "file": binary_name,
    })
    sponsor_url = f"{SPONSOR_DOWNLOAD_API}?{sponsor_query}"

    pan_shares: List[Dict[str, str]] = []
    if quark_share_url.strip():
        pan_shares.append({
            "provider": "quark",
            "shareUrl": quark_share_url.strip(),
            "passcode": "",
            "archive": "zip",
            "entry": binary_name,
        })
    if baidu_share_url.strip():
        clean_baidu = baidu_share_url.strip()
        pwd = baidu_passcode.strip()
        if not pwd:
            q = urllib.parse.parse_qs(urllib.parse.urlsplit(clean_baidu).query)
            pwd = (q.get("pwd") or [""])[0]
        pan_shares.append({
            "provider": "baidu",
            "shareUrl": clean_baidu,
            "passcode": pwd,
            "archive": "zip",
            "entry": binary_name,
        })

    feed: Dict[str, object] = {
        "schema": 1,
        "platform": platform,
        "versionName": version,
        "versionCode": int(version_code),
        "minSdk": int(min_sdk),
        "prerelease": bool(prerelease),
        "notes": notes,
        "size": int(binary_size),
        "sha256": binary_sha256.lower(),
        # Keep `url` pointing at `githubUrl` so legacy schema-1 clients pass strict `apkUrl`
        # validation and upgrade seamlessly, while raw mirror files are no longer exposed publicly.
        "url": github_url,
        "githubUrl": github_url,
        "sponsorUrl": sponsor_url,
        "panShares": pan_shares,
        "release_url": f"https://github.com/{REPO}/releases/tag/{tag}",
    }
    return feed


def main() -> int:
    p = argparse.ArgumentParser(description="Publish Marco Movie OTA release to R2 + Quark + Baidu + feed JSON")
    p.add_argument("--platform", required=True, help="e.g. android-mobile, android-tv, ios, windows")
    p.add_argument("--version", required=True, help="e.g. 0.8.0")
    p.add_argument("--version-code", type=int, required=True, help="Numeric build/versionCode")
    p.add_argument("--min-sdk", type=int, default=23, help="Minimum Android SDK (default: 23)")
    p.add_argument("--binary", required=True, help="Path to signed official binary")
    p.add_argument("--notes-file", required=True, help="Path to release notes markdown/text")
    p.add_argument("--feed-out", required=True, help="Output path for updates/<platform>-ota.json")
    p.add_argument("--zip-out", default="", help="Optional output path for generated OTA .zip")
    p.add_argument("--release-tag", default="", help="GitHub Release tag (defaults to <platform>-v<version>)")
    p.add_argument("--prerelease", action="store_true", help="Mark feed as preview/prerelease")
    p.add_argument("--quark-share-url", default="", help="Explicit Quark share URL (skips Quark upload if set)")
    p.add_argument("--baidu-share-url", default="", help="Explicit Baidu share URL (skips Baidu upload if set)")
    p.add_argument("--skip-r2", action="store_true", help="Skip Cloudflare R2 upload")
    args = p.parse_args()

    bin_path = Path(args.binary)
    if not bin_path.is_file():
        print(f"ERROR: Binary not found: {bin_path}", file=sys.stderr)
        return 1
    notes = Path(args.notes_file).read_text(encoding="utf-8").strip()
    size, sha256_hex = sha256_file(bin_path)

    zip_path = Path(args.zip_out) if args.zip_out else bin_path.with_name(f"{bin_path.stem}-ota.zip")
    build_ota_zip(bin_path, zip_path, args.version, sha256_hex)
    print(f"Packed ZIP_STORED OTA archive -> {zip_path} ({zip_path.stat().st_size} bytes)")

    if not args.skip_r2 and os.environ.get("R2_ACCOUNT_ID"):
        r2_key = f"ota/{args.platform}/{args.version}/{bin_path.name}"
        upload_to_r2_private(
            bin_path,
            account_id=os.environ["R2_ACCOUNT_ID"],
            bucket=os.environ["R2_BUCKET_NAME"],
            object_key=r2_key,
            access_key=os.environ["R2_ACCESS_KEY_ID"],
            secret_key=os.environ["R2_SECRET_ACCESS_KEY"],
        )
        print(f"Uploaded raw binary to private R2 -> {r2_key}")

    quark_url = args.quark_share_url.strip()
    if not quark_url and os.environ.get("QUARK_PUBLISH_COOKIE"):
        quark_url = publish_quark_share(zip_path, args.platform, os.environ["QUARK_PUBLISH_COOKIE"])
        print(f"Published Quark OTA share -> {quark_url}")

    baidu_url = args.baidu_share_url.strip()
    baidu_pwd = ""
    if not baidu_url and os.environ.get("BAIDU_PUBLISH_COOKIE"):
        baidu_url, baidu_pwd = publish_baidu_share(zip_path, args.platform, os.environ["BAIDU_PUBLISH_COOKIE"])
        print(f"Published Baidu OTA share -> {baidu_url}")

    feed = build_ota_feed(
        platform=args.platform,
        version=args.version,
        version_code=args.version_code,
        min_sdk=args.min_sdk,
        binary_name=bin_path.name,
        binary_size=size,
        binary_sha256=sha256_hex,
        notes=notes,
        prerelease=args.prerelease,
        release_tag=args.release_tag,
        quark_share_url=quark_url,
        baidu_share_url=baidu_url,
        baidu_passcode=baidu_pwd,
    )
    out_path = Path(args.feed_out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(feed, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote OTA feed -> {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
