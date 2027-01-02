// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.marcomovie;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native zero-plugin OTA transfer &amp; download engine for Quark ({@code quark}) and Baidu
 * Netdisk ({@code baidu}).
 *
 * <p>Key properties:
 *
 * <ul>
 *   <li>Executes a real share transfer into {@code /MarcoMovie更新包} using the device's local
 *       {@link NetdiskStore} cookie so official netdisk CPS/CPA transfer attribution settles
 *       reliably.
 *   <li>Follows a "keep-latest, prune-older" retention policy inside {@code /MarcoMovie更新包}:
 *       keeps the newly transferred release archive while deleting stale {@code MarcoMovie-*}
 *       packages from prior updates so user netdisk quota stays clean without triggering instant-
 *       delete anti-fraud penalties.
 *   <li>Streams {@code .zip} (anti-block {@code ZIP_STORED}) or raw {@code .apk} binaries directly
 *       from netdisk CDN with strict size caps (Zip-Bomb &amp; Zip-Slip immune) before handing off
 *       to {@link UpdateManager#verifyApk} for SHA-256 and signature verification.
 * </ul>
 */
final class PanOtaDownloader {
    static final String OTA_FOLDER_NAME = "MarcoMovie更新包";
    private static final long MAX_ZIP_OVERHEAD_BYTES = 8L * 1024L * 1024L;
    private static final int MAX_API_BYTES = 2 * 1024 * 1024;

    private static final String QUARK_UA = PersonalNetdiskLibrary.QUARK_UA_V3;
    private static final String QUARK_UA_V3 = PersonalNetdiskLibrary.QUARK_UA_V3;
    private static final String BAIDU_WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final String BAIDU_MEDIA_UA = "netdisk;P2SP;2.2.91.136;android-android";

    private static final Pattern QUARK_SHARE_RE =
            Pattern.compile("^https?://pan\\.quark\\.cn/s/([A-Za-z0-9_-]{4,64})(?:[/?#].*)?$");
    private static final Pattern BAIDU_SHARE_RE =
            Pattern.compile("^https?://pan\\.baidu\\.com/s/([A-Za-z0-9_-]{4,80})(?:[/?#].*)?$");
    private static final Pattern PWD_QUERY_RE =
            Pattern.compile("(?:[?&]|^)(?:pwd|passcode|password)=([A-Za-z0-9]{4,8})(?:[&#]|$)");

    interface ProgressSink {
        boolean isCancelled();

        void onConnection(HttpURLConnection active);

        void onProgress(int percent);
    }

    static final class Endpoints {
        String quarkApiBase = "https://drive-pc.quark.cn";
        String quarkReferer = "https://pan.quark.cn/";
        String baiduPanBase = "https://pan.baidu.com";
        String baiduPcsBase = "https://d.pcs.baidu.com";
        boolean allowInsecureTestLoopback = false;
    }

    private final NetdiskStore.KeyValueStore store;
    private final Endpoints endpoints;

    PanOtaDownloader(NetdiskStore.KeyValueStore store) {
        this(store, new Endpoints());
    }

    PanOtaDownloader(NetdiskStore.KeyValueStore store, Endpoints endpoints) {
        this.store = store;
        this.endpoints = endpoints == null ? new Endpoints() : endpoints;
    }

    boolean hasUsableCredential(String provider) {
        return NetdiskStore.isLoggedIn(store, provider);
    }

    void downloadAndUnpack(
            UpdateRelease.PanShare share,
            long expectedApkSize,
            File workDir,
            File targetApkPart,
            ProgressSink sink)
            throws Exception {
        if (share == null || expectedApkSize <= 0) throw new IOException("invalid pan share");
        checkCancel(sink);
        boolean isZip = "zip".equalsIgnoreCase(share.archive);
        File rawDownload =
                isZip ? new File(workDir, "release_pan.zip.part") : targetApkPart;
        if (isZip && rawDownload.exists() && !rawDownload.delete()) {
            throw new IOException("clean stale pan zip");
        }
        long maxTransferBytes =
                isZip ? (expectedApkSize + MAX_ZIP_OVERHEAD_BYTES) : expectedApkSize;
        try {
            if (NetdiskStore.DRIVE_QUARK.equals(share.provider)) {
                downloadViaQuark(share, rawDownload, maxTransferBytes, sink);
            } else if (NetdiskStore.DRIVE_BAIDU.equals(share.provider)) {
                downloadViaBaidu(share, rawDownload, maxTransferBytes, sink);
            } else {
                throw new IOException("unsupported pan provider: " + share.provider);
            }
            checkCancel(sink);
            if (isZip) {
                extractVerifiedEntryFromZip(
                        rawDownload, share.entry, expectedApkSize, targetApkPart, sink);
            } else if (targetApkPart.length() != expectedApkSize) {
                throw new IOException("pan apk size mismatch");
            }
        } finally {
            if (isZip && rawDownload.exists()) {
                rawDownload.delete();
            }
        }
    }

    // -------------------------------------------------------------------------
    // 1. QUARK SHARE TRANSFER -> PRUNE OLDER -> DIRECT CDN STREAM
    // -------------------------------------------------------------------------

    static String extractQuarkShareId(String url) {
        if (url == null) return "";
        Matcher m = QUARK_SHARE_RE.matcher(url.trim());
        return m.matches() ? m.group(1) : "";
    }

    static String extractPasscode(String shareUrl, String explicitPasscode) {
        if (explicitPasscode != null && !explicitPasscode.trim().isEmpty()) {
            return explicitPasscode.trim();
        }
        if (shareUrl == null) return "";
        Matcher m = PWD_QUERY_RE.matcher(shareUrl.trim());
        return m.find() ? m.group(1) : "";
    }

    private void downloadViaQuark(
            UpdateRelease.PanShare share, File dest, long maxBytes, ProgressSink sink)
            throws Exception {
        String rawCred = NetdiskStore.getCredential(store, NetdiskStore.DRIVE_QUARK);
        if (rawCred.isEmpty()) throw new IOException("quark not logged in");
        Map<String, String> initialCookies = NetdiskStore.parseCookieMap(rawCred);
        String initialPuus = NetdiskStore.cookieValueIgnoreCase(initialCookies, "__puus");
        Map<String, String> cookies = new LinkedHashMap<>(initialCookies);
        try {
            downloadViaQuarkWithCookies(share, dest, maxBytes, cookies, sink);
        } finally {
            persistRotatedQuarkCookiesIfCurrent(rawCred, initialPuus, cookies);
        }
    }

    private void persistRotatedQuarkCookiesIfCurrent(
            String initialRawCred, String initialPuus, Map<String, String> cookies) {
        try {
            if (store == null || cookies == null || cookies.isEmpty()) return;
            String latestPuus = NetdiskStore.cookieValueIgnoreCase(cookies, "__puus");
            if (latestPuus.isEmpty() || latestPuus.equals(initialPuus)) return;
            NetdiskStore.rotateQuarkCookieIfCurrent(store, initialRawCred, formatCookies(cookies));
        } catch (Throwable ignored) {
        }
    }

    private void downloadViaQuarkWithCookies(
            UpdateRelease.PanShare share,
            File dest,
            long maxBytes,
            Map<String, String> cookies,
            ProgressSink sink)
            throws Exception {
        String pwdId = extractQuarkShareId(share.shareUrl);
        if (pwdId.isEmpty()) throw new IOException("invalid quark share url");
        String passcode = extractPasscode(share.shareUrl, share.passcode);

        // Step 1: Resolve public share token
        JSONObject tokenReq = new JSONObject().put("pwd_id", pwdId).put("passcode", passcode);
        ApiResponse tokenRes =
                apiCall(
                        "POST",
                        endpoints.quarkApiBase
                                + "/1/clouddrive/share/sharepage/token?pr=ucpro&fr=pc",
                        quarkHeaders(cookies, true, QUARK_UA),
                        tokenReq.toString(),
                        null,
                        sink);
        JSONObject tokenData = quarkDataOrThrow(tokenRes, "quark share token");
        String stoken = tokenData.optString("stoken", "").trim();
        if (stoken.isEmpty()) throw new IOException("missing quark stoken");

        // Step 2: Locate OTA archive inside share (root or 1-level subfolder)
        JSONObject targetRow = findQuarkShareFile(pwdId, stoken, "0", share, cookies, sink, 0);
        if (targetRow == null) throw new IOException("quark share missing target package");
        String shareFid = targetRow.getString("fid");
        String shareFidToken = targetRow.getString("share_fid_token");
        String shareParentFid = targetRow.optString("_parent_fid", "0");

        // Step 3: Ensure `/MarcoMovie更新包` folder & snapshot existing files
        String otaDirFid = ensureQuarkOtaFolder(cookies, sink);
        if (otaDirFid.isEmpty()) throw new IOException("quark ota folder unavailable");
        List<JSONObject> beforeItems = listQuarkFolder(otaDirFid, cookies, sink);

        // Step 4: Transfer share file into `/MarcoMovie更新包` (triggers valid CPS save)
        String ownedFid =
                saveQuarkShareToFolder(
                        pwdId,
                        stoken,
                        shareFid,
                        shareFidToken,
                        shareParentFid,
                        otaDirFid,
                        cookies,
                        sink);
        List<JSONObject> afterItems = listQuarkFolder(otaDirFid, cookies, sink);
        if (ownedFid.isEmpty()) {
            String expectedName = targetRow.optString("file_name", "");
            for (JSONObject item : afterItems) {
                if (!isQuarkDir(item) && expectedName.equals(item.optString("file_name", ""))) {
                    ownedFid = item.optString("fid", "").trim();
                    if (!ownedFid.isEmpty()) break;
                }
            }
        }
        if (ownedFid.isEmpty()) throw new IOException("quark transfer produced no fid");

        // Step 5: Keep newly saved package, prune older `MarcoMovie-*` packages best-effort
        pruneOlderQuarkPackages(ownedFid, beforeItems, afterItems, cookies, sink);

        // Step 6: Request authenticated CDN download URL (with HTTP 412 __puus refresh fallback)
        String dlApi =
                endpoints.quarkApiBase
                        + "/1/clouddrive/file/download?pr=ucpro&fr=pc&uc_param_str=";
        String dlBody = new JSONObject().put("fids", new JSONArray().put(ownedFid)).toString();
        String activeUa = QUARK_UA;
        ApiResponse dlRes =
                apiCall("POST", dlApi, quarkHeaders(cookies, true, activeUa), dlBody, cookies, sink);
        if (dlRes.code == 412) {
            refreshQuarkSession(cookies, sink);
            activeUa = QUARK_UA_V3;
            dlRes =
                    apiCall(
                            "POST",
                            dlApi,
                            quarkHeaders(cookies, true, activeUa),
                            dlBody,
                            cookies,
                            sink);
        }
        JSONObject dlRoot = new JSONObject(dlRes.body);
        if (dlRes.code != 200 || dlRoot.optInt("code", -1) != 0) {
            throw new IOException("quark download api failed: " + dlRes.code);
        }
        JSONArray dlArr = dlRoot.optJSONArray("data");
        JSONObject dlFirst = dlArr != null && dlArr.length() > 0 ? dlArr.optJSONObject(0) : null;
        String cdnUrl = dlFirst == null ? "" : dlFirst.optString("download_url", "").trim();
        if (cdnUrl.isEmpty()) throw new IOException("empty quark download_url");

        Map<String, String> cdnHeaders = new LinkedHashMap<>();
        cdnHeaders.put("Cookie", formatCookies(cookies));
        cdnHeaders.put("Referer", endpoints.quarkReferer);
        cdnHeaders.put("User-Agent", activeUa);
        cdnHeaders.put("Accept-Encoding", "identity");
        streamBinaryToFile(cdnUrl, cdnHeaders, dest, maxBytes, sink);
    }

    private JSONObject findQuarkShareFile(
            String pwdId,
            String stoken,
            String parentFid,
            UpdateRelease.PanShare share,
            Map<String, String> cookies,
            ProgressSink sink,
            int depth)
            throws Exception {
        if (depth > 2) return null;
        String detailUrl =
                endpoints.quarkApiBase
                        + "/1/clouddrive/share/sharepage/detail?pr=ucpro&fr=pc&pwd_id="
                        + enc(pwdId)
                        + "&stoken="
                        + enc(stoken)
                        + "&pdir_fid="
                        + enc(parentFid)
                        + "&force=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=0&_fetch_total=1"
                        + "&_sort=file_type:asc,updated_at:desc";
        ApiResponse res =
                apiCall("GET", detailUrl, quarkHeaders(cookies, false, QUARK_UA), null, null, sink);
        JSONObject data = quarkDataOrThrow(res, "quark share detail");
        JSONArray list = data.optJSONArray("list");
        if (list == null) return null;
        List<String> subDirs = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject row = list.optJSONObject(i);
            if (row == null) continue;
            String fid = row.optString("fid", "").trim();
            String name = row.optString("file_name", "").trim();
            if (fid.isEmpty() || name.isEmpty()) continue;
            if (isQuarkDir(row)) {
                subDirs.add(fid);
            } else if (matchesShareTargetFile(name, share)) {
                row.put("_parent_fid", parentFid);
                return row;
            }
        }
        for (String subFid : subDirs) {
            JSONObject found =
                    findQuarkShareFile(pwdId, stoken, subFid, share, cookies, sink, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private String ensureQuarkOtaFolder(Map<String, String> cookies, ProgressSink sink)
            throws Exception {
        List<JSONObject> rootItems = listQuarkFolder("0", cookies, sink);
        for (JSONObject row : rootItems) {
            if (isQuarkDir(row) && OTA_FOLDER_NAME.equals(row.optString("file_name", ""))) {
                String fid = row.optString("fid", "").trim();
                if (!fid.isEmpty()) return fid;
            }
        }
        JSONObject createBody =
                new JSONObject()
                        .put("pdir_fid", "0")
                        .put("file_name", OTA_FOLDER_NAME)
                        .put("dir_path", "")
                        .put("dir_init_lock", false);
        ApiResponse created =
                apiCall(
                        "POST",
                        endpoints.quarkApiBase + "/1/clouddrive/file?pr=ucpro&fr=pc",
                        quarkHeaders(cookies, true, QUARK_UA),
                        createBody.toString(),
                        cookies,
                        sink);
        JSONObject data = quarkDataOrThrow(created, "quark create ota folder");
        return data.optString("fid", "").trim();
    }

    private List<JSONObject> listQuarkFolder(
            String folderFid, Map<String, String> cookies, ProgressSink sink) throws Exception {
        String url =
                endpoints.quarkApiBase
                        + "/1/clouddrive/file/sort?pr=ucpro&fr=pc&pdir_fid="
                        + enc(folderFid)
                        + "&_page=1&_size=100&_fetch_total=1&_fetch_sub_dirs=0"
                        + "&_sort=file_type:asc,updated_at:desc";
        ApiResponse res =
                apiCall("GET", url, quarkHeaders(cookies, false, QUARK_UA), null, cookies, sink);
        if (res.code == 412) {
            refreshQuarkSession(cookies, sink);
            res =
                    apiCall(
                            "GET",
                            url,
                            quarkHeaders(cookies, false, QUARK_UA_V3),
                            null,
                            cookies,
                            sink);
        }
        JSONObject data = quarkDataOrThrow(res, "quark list folder");
        JSONArray rows = data.optJSONArray("list");
        List<JSONObject> out = new ArrayList<>();
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                if (r != null) out.add(r);
            }
        }
        return out;
    }

    private String saveQuarkShareToFolder(
            String pwdId,
            String stoken,
            String fid,
            String fidToken,
            String pdirFid,
            String toDirFid,
            Map<String, String> cookies,
            ProgressSink sink)
            throws Exception {
        String saveUrl =
                endpoints.quarkApiBase + "/1/clouddrive/share/sharepage/save?pr=ucpro&fr=pc";
        JSONObject body =
                new JSONObject()
                        .put("fid_list", new JSONArray().put(fid))
                        .put("fid_token_list", new JSONArray().put(fidToken))
                        .put("to_pdir_fid", toDirFid)
                        .put("pwd_id", pwdId)
                        .put("stoken", stoken)
                        .put("pdir_fid", pdirFid == null || pdirFid.isEmpty() ? "0" : pdirFid)
                        .put("scene", "link");
        ApiResponse res =
                apiCall(
                        "POST",
                        saveUrl,
                        quarkHeaders(cookies, true, QUARK_UA),
                        body.toString(),
                        cookies,
                        sink);
        if (res.code == 412) {
            refreshQuarkSession(cookies, sink);
            res =
                    apiCall(
                            "POST",
                            saveUrl,
                            quarkHeaders(cookies, true, QUARK_UA_V3),
                            body.toString(),
                            cookies,
                            sink);
        }
        JSONObject data = quarkDataOrThrow(res, "quark save share");
        String saved = extractQuarkSavedFid(data);
        String taskId = data.optString("task_id", "").trim();
        if (saved.isEmpty() && !taskId.isEmpty()) {
            for (int i = 0; i < 15; i++) {
                checkCancel(sink);
                String taskUrl =
                        endpoints.quarkApiBase
                                + "/1/clouddrive/task?pr=ucpro&fr=pc&task_id="
                                + enc(taskId)
                                + "&retry_index="
                                + i;
                ApiResponse tr =
                        apiCall(
                                "GET",
                                taskUrl,
                                quarkHeaders(cookies, false, QUARK_UA),
                                null,
                                cookies,
                                sink);
                JSONObject td = quarkDataOrThrow(tr, "quark save task");
                saved = extractQuarkSavedFid(td);
                int st = td.optInt("status", -1);
                if (!saved.isEmpty() || st == 2 || (st != 0 && st != 1)) break;
                Thread.sleep(300L);
            }
        }
        return saved;
    }

    private static String extractQuarkSavedFid(JSONObject data) {
        if (data == null) return "";
        JSONObject saveAs = data.optJSONObject("save_as");
        JSONArray top = saveAs == null ? null : saveAs.optJSONArray("save_as_top_fids");
        if (top != null && top.length() > 0) {
            String f = top.optString(0, "").trim();
            if (!f.isEmpty()) return f;
        }
        JSONObject taskResp = data.optJSONObject("task_resp");
        return taskResp == null ? "" : extractQuarkSavedFid(taskResp.optJSONObject("data"));
    }

    private void pruneOlderQuarkPackages(
            String keepFid,
            List<JSONObject> beforeItems,
            List<JSONObject> afterItems,
            Map<String, String> cookies,
            ProgressSink sink) {
        try {
            JSONArray staleFids = new JSONArray();
            List<JSONObject> merged = new ArrayList<>(beforeItems);
            merged.addAll(afterItems);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (JSONObject row : merged) {
                if (isQuarkDir(row)) continue;
                String fid = row.optString("fid", "").trim();
                String name = row.optString("file_name", "").trim();
                if (fid.isEmpty() || fid.equals(keepFid) || !seen.add(fid)) continue;
                if (name.startsWith("MarcoMovie-")) {
                    staleFids.put(fid);
                }
            }
            if (staleFids.length() == 0) return;
            JSONObject delBody =
                    new JSONObject()
                            .put("action_type", 2)
                            .put("filelist", staleFids)
                            .put("exclude_fids", new JSONArray());
            apiCall(
                    "POST",
                    endpoints.quarkApiBase + "/1/clouddrive/file/delete?pr=ucpro&fr=pc",
                    quarkHeaders(cookies, true, QUARK_UA),
                    delBody.toString(),
                    cookies,
                    sink);
        } catch (Exception ignored) {
            // Best-effort cleanup never blocks an otherwise valid OTA update.
        }
    }

    private void refreshQuarkSession(Map<String, String> cookies, ProgressSink sink) {
        try {
            apiCall(
                    "GET",
                    endpoints.quarkApiBase + "/1/clouddrive/config?pr=ucpro&fr=pc",
                    quarkHeaders(cookies, false, QUARK_UA_V3),
                    null,
                    cookies,
                    sink);
        } catch (Exception ignored) {
        }
    }

    private static boolean isQuarkDir(JSONObject row) {
        return row != null && (row.optBoolean("dir", false) || row.optInt("file_type", 1) == 0);
    }

    private JSONObject quarkDataOrThrow(ApiResponse res, String op) throws Exception {
        JSONObject json = new JSONObject(res.body);
        if (res.code < 200
                || res.code >= 300
                || json.optInt("code", -1) != 0
                || json.optInt("status", 200) != 200) {
            throw new IOException(op + " failed (" + res.code + "): " + json.optString("message"));
        }
        JSONObject data = json.optJSONObject("data");
        return data != null ? data : new JSONObject();
    }

    private Map<String, String> quarkHeaders(
            Map<String, String> cookies, boolean jsonBody, String ua) {
        Map<String, String> h = new LinkedHashMap<>();
        if (cookies != null && !cookies.isEmpty()) h.put("Cookie", formatCookies(cookies));
        h.put("User-Agent", ua);
        h.put("Referer", endpoints.quarkReferer);
        h.put("Accept", "application/json");
        if (jsonBody) h.put("Content-Type", "application/json;charset=UTF-8");
        return h;
    }

    // -------------------------------------------------------------------------
    // 2. BAIDU SHARE TRANSFER -> PRUNE OLDER -> DIRECT CDN STREAM
    // -------------------------------------------------------------------------

    static String extractBaiduSurl(String url) {
        if (url == null) return "";
        Matcher m = BAIDU_SHARE_RE.matcher(url.trim());
        return m.matches() ? m.group(1) : "";
    }

    private void downloadViaBaidu(
            UpdateRelease.PanShare share, File dest, long maxBytes, ProgressSink sink)
            throws Exception {
        String rawCred = NetdiskStore.getCredential(store, NetdiskStore.DRIVE_BAIDU);
        if (rawCred.isEmpty()) throw new IOException("baidu not logged in");
        Map<String, String> cookies = new LinkedHashMap<>(NetdiskStore.parseCookieMap(rawCred));
        if (NetdiskStore.cookieValueIgnoreCase(cookies, "BDUSS").isEmpty()) {
            throw new IOException("baidu missing BDUSS");
        }
        String surl = extractBaiduSurl(share.shareUrl);
        if (surl.isEmpty()) throw new IOException("invalid baidu share url");
        String shortUrl = surl.startsWith("1") && surl.length() > 1 ? surl.substring(1) : surl;
        String passcode = extractPasscode(share.shareUrl, share.passcode);

        // Step 1: Initialize share session & verify passcode -> BDCLND
        String initUrl =
                endpoints.baiduPanBase
                        + "/s/"
                        + enc(surl)
                        + (passcode.isEmpty() ? "" : ("?pwd=" + enc(passcode)));
        apiCall("GET", initUrl, baiduHeaders(cookies, BAIDU_WEB_UA, null), null, cookies, sink);

        if (!passcode.isEmpty()) {
            String verifyUrl =
                    endpoints.baiduPanBase
                            + "/share/verify?t="
                            + System.currentTimeMillis()
                            + "&surl="
                            + enc(shortUrl)
                            + "&channel=chunlei&web=1&bdstoken=&clienttype=0";
            Map<String, String> vh =
                    baiduHeaders(
                            cookies,
                            BAIDU_WEB_UA,
                            endpoints.baiduPanBase + "/share/init?surl=" + enc(surl));
            vh.put("Content-Type", "application/x-www-form-urlencoded");
            ApiResponse vr =
                    apiCall(
                            "POST",
                            verifyUrl,
                            vh,
                            "pwd=" + enc(passcode) + "&vcode=&vcode_str=",
                            cookies,
                            sink);
            JSONObject vj = new JSONObject(vr.body);
            if (vj.optInt("errno", -1) != 0) {
                throw new IOException("baidu verify failed: errno=" + vj.optInt("errno", -1));
            }
            String randsk = vj.optString("randsk", "").trim();
            if (!randsk.isEmpty()) cookies.put("BDCLND", randsk);
        }

        // Step 2: List public share to extract share_id, uk, and target fs_id
        String shareListUrl =
                endpoints.baiduPanBase
                        + "/share/list?page=1&num=100&desc=1&showempty=0&order=time&view_mode=1"
                        + "&channel=chunlei&web=1&bdstoken=&clienttype=0&root=1&shorturl="
                        + enc(shortUrl);
        ApiResponse slRes =
                apiCall(
                        "GET",
                        shareListUrl,
                        baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/s/" + surl),
                        null,
                        cookies,
                        sink);
        JSONObject slJson = new JSONObject(slRes.body);
        if (slJson.optInt("errno", -1) != 0) {
            throw new IOException("baidu share list errno=" + slJson.optInt("errno", -1));
        }
        String uk = slJson.optString("uk", "").trim();
        String shareId = slJson.optString("share_id", "").trim();
        JSONArray slRows = slJson.optJSONArray("list");
        if (uk.isEmpty() || shareId.isEmpty() || slRows == null) {
            throw new IOException("baidu share metadata incomplete");
        }
        String shareFsId = "";
        String shareFileName = "";
        for (int i = 0; i < slRows.length(); i++) {
            JSONObject row = slRows.optJSONObject(i);
            if (row == null || row.optInt("isdir", 0) == 1) continue;
            String fname = row.optString("server_filename", "").trim();
            if (matchesShareTargetFile(fname, share)) {
                shareFsId = String.valueOf(row.opt("fs_id"));
                shareFileName = fname;
                break;
            }
        }
        if (shareFsId.isEmpty()) throw new IOException("baidu share missing target package");

        // Step 3: Obtain account `bdstoken`
        String bdstoken = fetchBaiduBdstoken(cookies, sink);
        if (bdstoken.isEmpty()) throw new IOException("baidu bdstoken unavailable");

        // Step 4: Ensure `/MarcoMovie更新包` directory exists
        String otaDirPath = "/" + OTA_FOLDER_NAME;
        List<JSONObject> existing = ensureAndListBaiduOtaDir(otaDirPath, bdstoken, cookies, sink);

        // Step 5: Transfer share file into `/MarcoMovie更新包` (triggers valid CPS save)
        String transferUrl =
                endpoints.baiduPanBase
                        + "/share/transfer?app_id=250528&web=1&clienttype=0&channel=chunlei"
                        + "&bdstoken="
                        + enc(bdstoken)
                        + "&shareid="
                        + enc(shareId)
                        + "&from="
                        + enc(uk)
                        + "&ondup=overwrite&async=0";
        Map<String, String> th =
                baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/s/" + surl);
        th.put("Content-Type", "application/x-www-form-urlencoded");
        String tBody =
                "fsidlist=" + enc("[" + shareFsId + "]") + "&path=" + enc(otaDirPath);
        ApiResponse tr = apiCall("POST", transferUrl, th, tBody, cookies, sink);
        JSONObject tj = new JSONObject(tr.body);
        int tErrno = tj.optInt("errno", -1);
        if (tErrno != 0 && tErrno != -30) {
            throw new IOException("baidu share transfer errno=" + tErrno);
        }

        // Step 6: Locate saved file fs_id & prune older `MarcoMovie-*` packages
        List<JSONObject> after = listBaiduOtaDir(otaDirPath, cookies, sink);
        String targetSavedPath = otaDirPath + "/" + shareFileName;
        String ownedFsId = "";
        JSONArray stalePaths = new JSONArray();
        List<JSONObject> combined = new ArrayList<>(existing);
        combined.addAll(after);
        java.util.Set<String> seenPaths = new java.util.HashSet<>();
        for (JSONObject row : after) {
            if (row.optInt("isdir", 0) == 1) continue;
            String p = row.optString("path", "").trim();
            if (targetSavedPath.equals(p)) {
                ownedFsId = String.valueOf(row.opt("fs_id"));
                break;
            }
        }
        for (JSONObject row : combined) {
            if (row.optInt("isdir", 0) == 1) continue;
            String p = row.optString("path", "").trim();
            String n = row.optString("server_filename", "").trim();
            if (p.isEmpty() || p.equals(targetSavedPath) || !seenPaths.add(p)) continue;
            if (n.startsWith("MarcoMovie-")) stalePaths.put(p);
        }
        if (stalePaths.length() > 0) {
            try {
                Map<String, String> dh =
                        baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/disk/main");
                dh.put("Content-Type", "application/x-www-form-urlencoded");
                apiCall(
                        "POST",
                        endpoints.baiduPanBase
                                + "/api/filemanager?opera=delete&async=0&web=1&app_id=250528&clienttype=0&bdstoken="
                                + enc(bdstoken),
                        dh,
                        "filelist=" + enc(stalePaths.toString()),
                        cookies,
                        sink);
            } catch (Exception ignored) {
            }
        }

        // Step 7: Resolve direct CDN download URL via filemetas (fallback PCS locatedownload)
        String dlink = "";
        if (!ownedFsId.isEmpty()) {
            ApiResponse mr =
                    apiCall(
                            "GET",
                            endpoints.baiduPanBase
                                    + "/api/filemetas?dlink=1&fsids="
                                    + enc("[" + ownedFsId + "]"),
                            baiduHeaders(cookies, BAIDU_MEDIA_UA, endpoints.baiduPanBase + "/"),
                            null,
                            cookies,
                            sink);
            JSONObject mj = new JSONObject(mr.body);
            JSONArray info = mj.optJSONArray("info");
            if (info != null && info.length() > 0 && info.optJSONObject(0) != null) {
                dlink = info.optJSONObject(0).optString("dlink", "").trim();
            }
        }
        if (dlink.isEmpty()) {
            ApiResponse pr =
                    apiCall(
                            "GET",
                            endpoints.baiduPcsBase
                                    + "/rest/2.0/pcs/file?method=locatedownload&app_id=250528&ver=4.0&path="
                                    + enc(targetSavedPath),
                            baiduHeaders(cookies, BAIDU_MEDIA_UA, endpoints.baiduPanBase + "/"),
                            null,
                            cookies,
                            sink);
            JSONObject pj = new JSONObject(pr.body);
            JSONArray urls = pj.optJSONArray("urls");
            if (urls != null && urls.length() > 0 && urls.optJSONObject(0) != null) {
                dlink = urls.optJSONObject(0).optString("url", "").trim();
            }
        }
        if (dlink.isEmpty()) throw new IOException("baidu dlink unavailable");

        Map<String, String> dlHeaders =
                baiduHeaders(cookies, BAIDU_MEDIA_UA, endpoints.baiduPanBase + "/");
        dlHeaders.put("Accept-Encoding", "identity");
        streamBinaryToFile(dlink, dlHeaders, dest, maxBytes, sink);
    }

    private String fetchBaiduBdstoken(Map<String, String> cookies, ProgressSink sink)
            throws Exception {
        String tplUrl =
                endpoints.baiduPanBase
                        + "/api/gettemplatevariable?fields=%5B%22bdstoken%22%2C%22uk%22%5D"
                        + "&channel=chunlei&web=1&app_id=250528&clienttype=0";
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt == 1) {
                apiCall(
                        "GET",
                        endpoints.baiduPanBase + "/disk/main",
                        baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/"),
                        null,
                        cookies,
                        sink);
            }
            ApiResponse res =
                    apiCall(
                            "GET",
                            tplUrl,
                            baiduHeaders(
                                    cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/disk/main"),
                            null,
                            cookies,
                            sink);
            JSONObject json = new JSONObject(res.body);
            JSONObject result = json.optJSONObject("result");
            if (json.optInt("errno", -1) == 0 && result != null) {
                String tok = result.optString("bdstoken", "").trim();
                if (!tok.isEmpty()) return tok;
            }
        }
        return "";
    }

    private List<JSONObject> ensureAndListBaiduOtaDir(
            String dirPath, String bdstoken, Map<String, String> cookies, ProgressSink sink)
            throws Exception {
        try {
            return listBaiduOtaDir(dirPath, cookies, sink);
        } catch (IOException notFound) {
            Map<String, String> ch =
                    baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/disk/main");
            ch.put("Content-Type", "application/x-www-form-urlencoded");
            ApiResponse cr =
                    apiCall(
                            "POST",
                            endpoints.baiduPanBase
                                    + "/api/create?a=commit&app_id=250528&web=1&clienttype=0&channel=chunlei&bdstoken="
                                    + enc(bdstoken),
                            ch,
                            "path=" + enc(dirPath) + "&isdir=1&block_list=%5B%5D",
                            cookies,
                            sink);
            JSONObject cj = new JSONObject(cr.body);
            if (cj.optInt("errno", -1) != 0) {
                throw new IOException("baidu create ota folder errno=" + cj.optInt("errno", -1));
            }
            return new ArrayList<>();
        }
    }

    private List<JSONObject> listBaiduOtaDir(
            String dirPath, Map<String, String> cookies, ProgressSink sink) throws Exception {
        ApiResponse lr =
                apiCall(
                        "GET",
                        endpoints.baiduPanBase
                                + "/api/list?dir="
                                + enc(dirPath)
                                + "&order=time&desc=1&start=0&limit=100&web=1&showempty=0",
                        baiduHeaders(cookies, BAIDU_WEB_UA, endpoints.baiduPanBase + "/disk/main"),
                        null,
                        cookies,
                        sink);
        JSONObject lj = new JSONObject(lr.body);
        if (lj.optInt("errno", -1) != 0) {
            throw new IOException("baidu list errno=" + lj.optInt("errno", -1));
        }
        JSONArray arr = lj.optJSONArray("list");
        List<JSONObject> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r != null) out.add(r);
            }
        }
        return out;
    }

    private static Map<String, String> baiduHeaders(
            Map<String, String> cookies, String ua, String referer) {
        Map<String, String> h = new LinkedHashMap<>();
        if (cookies != null && !cookies.isEmpty()) h.put("Cookie", formatCookies(cookies));
        h.put("User-Agent", ua);
        if (referer != null && !referer.isEmpty()) h.put("Referer", referer);
        h.put("Accept", "application/json");
        return h;
    }

    // -------------------------------------------------------------------------
    // 3. SAFE STREAMING DOWNLOAD & ZIP_STORED EXTRACTION (ZIP-BOMB IMMUNE)
    // -------------------------------------------------------------------------

    private static boolean matchesShareTargetFile(String fileName, UpdateRelease.PanShare share) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if ("zip".equalsIgnoreCase(share.archive)) {
            return lower.endsWith(".zip") && fileName.startsWith("MarcoMovie-");
        }
        return fileName.equals(share.entry)
                || (lower.endsWith(".apk") && fileName.startsWith("MarcoMovie-"));
    }

    static void extractVerifiedEntryFromZip(
            File zipFile,
            String expectedEntryName,
            long expectedApkSize,
            File outApkPart,
            ProgressSink sink)
            throws Exception {
        if (expectedEntryName == null
                || expectedEntryName.isEmpty()
                || expectedEntryName.contains("/")
                || expectedEntryName.contains("\\")
                || expectedEntryName.contains("..")) {
            throw new IOException("unsafe zip entry target");
        }
        boolean found = false;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                checkCancel(sink);
                if (entry.isDirectory()) continue;
                String rawName = entry.getName();
                if (rawName == null || rawName.contains("..")) continue;
                String baseName = rawName.replace('\\', '/');
                int slash = baseName.lastIndexOf('/');
                if (slash >= 0) baseName = baseName.substring(slash + 1);
                if (!expectedEntryName.equals(baseName)) continue;

                try (OutputStream out = new FileOutputStream(outApkPart, false)) {
                    byte[] buf = new byte[32768];
                    long written = 0L;
                    int n;
                    while ((n = zis.read(buf)) != -1) {
                        checkCancel(sink);
                        written += n;
                        if (written > expectedApkSize) {
                            throw new IOException("zip entry exceeds declared APK size");
                        }
                        out.write(buf, 0, n);
                    }
                    if (written != expectedApkSize) {
                        throw new IOException("zip entry size mismatch");
                    }
                }
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IOException("target APK entry not found in OTA zip");
        }
    }

    private void streamBinaryToFile(
            String url,
            Map<String, String> headers,
            File dest,
            long maxAllowedBytes,
            ProgressSink sink)
            throws Exception {
        String current = url;
        for (int hops = 0; hops < 6; hops++) {
            checkCancel(sink);
            validateTransportUrl(current);
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setUseCaches(false);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            if (sink != null) sink.onConnection(conn);
            try {
                int status = conn.getResponseCode();
                if (status == 301
                        || status == 302
                        || status == 303
                        || status == 307
                        || status == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IOException("empty redirect");
                    String next = new URI(current).resolve(loc).toString();
                    // Strip account Cookie if CDN redirects outside provider domains
                    if (!sameCookieDomain(current, next)) {
                        headers = new LinkedHashMap<>(headers);
                        headers.remove("Cookie");
                    }
                    current = next;
                    continue;
                }
                if (status != 200 && status != 206) {
                    throw new IOException("pan cdn HTTP " + status);
                }
                long declared = conn.getContentLengthLong();
                if (declared > maxAllowedBytes) {
                    throw new IOException("pan cdn content-length exceeds limit");
                }
                try (InputStream in = conn.getInputStream();
                        OutputStream out = new FileOutputStream(dest, false)) {
                    byte[] buf = new byte[32768];
                    long total = 0L;
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        checkCancel(sink);
                        total += n;
                        if (total > maxAllowedBytes) {
                            throw new IOException("pan cdn stream exceeds limit");
                        }
                        out.write(buf, 0, n);
                        if (sink != null && declared > 0) {
                            int pct = (int) Math.min(99L, (total * 100L) / declared);
                            if (pct != lastPct) {
                                lastPct = pct;
                                sink.onProgress(pct);
                            }
                        }
                    }
                    if (declared > 0 && total != declared) {
                        throw new IOException("pan cdn short read");
                    }
                    if (total <= 0) {
                        throw new IOException("pan cdn empty body");
                    }
                    if (sink != null) sink.onProgress(100);
                    return;
                }
            } finally {
                if (sink != null) sink.onConnection(null);
                conn.disconnect();
            }
        }
        throw new IOException("pan cdn redirect limit");
    }

    private static final class ApiResponse {
        final int code;
        final String body;

        ApiResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private ApiResponse apiCall(
            String method,
            String url,
            Map<String, String> headers,
            String body,
            Map<String, String> cookieJar,
            ProgressSink sink)
            throws Exception {
        checkCancel(sink);
        validateTransportUrl(url);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        conn.setUseCaches(false);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        if (sink != null) sink.onConnection(conn);
        try {
            if (body != null) {
                conn.setDoOutput(true);
                byte[] outBytes = body.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(outBytes);
                }
            }
            int code = conn.getResponseCode();
            if (cookieJar != null) {
                Map<String, List<String>> respHeaders = conn.getHeaderFields();
                if (respHeaders != null) {
                    for (Map.Entry<String, List<String>> entry : respHeaders.entrySet()) {
                        if (entry.getKey() != null
                                && "set-cookie".equalsIgnoreCase(entry.getKey())
                                && entry.getValue() != null) {
                            for (String sc : entry.getValue()) {
                                absorbSetCookie(cookieJar, sc);
                            }
                        }
                    }
                }
            }
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) return new ApiResponse(code, "{}");
            try (InputStream in = stream;
                    ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    checkCancel(sink);
                    if (bos.size() + n > MAX_API_BYTES) {
                        throw new IOException("pan api response too large");
                    }
                    bos.write(buf, 0, n);
                }
                return new ApiResponse(
                        code, new String(bos.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            if (sink != null) sink.onConnection(null);
            conn.disconnect();
        }
    }

    private void validateTransportUrl(String url) throws IOException {
        try {
            URI u = new URI(url);
            String scheme = u.getScheme();
            String host = u.getHost();
            if (host == null || u.getUserInfo() != null) {
                throw new IOException("untrusted pan url");
            }
            if (endpoints.allowInsecureTestLoopback
                    && "http".equalsIgnoreCase(scheme)
                    && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host))) {
                return;
            }
            if (!"https".equalsIgnoreCase(scheme)) {
                throw new IOException("https required for pan ota");
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("malformed pan url", e);
        }
    }

    private static boolean sameCookieDomain(String fromUrl, String toUrl) {
        try {
            String h1 = new URI(fromUrl).getHost();
            String h2 = new URI(toUrl).getHost();
            if (h1 == null || h2 == null) return false;
            h1 = h1.toLowerCase(Locale.ROOT);
            h2 = h2.toLowerCase(Locale.ROOT);
            if (h1.equals(h2)) return true;
            if ((h1.endsWith(".quark.cn") || "pan.quark.cn".equals(h1))
                    && h2.endsWith(".quark.cn")) return true;
            if ((h1.endsWith(".baidu.com") || h1.endsWith(".baidupcs.com"))
                    && (h2.endsWith(".baidu.com") || h2.endsWith(".baidupcs.com"))) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    static void absorbSetCookie(Map<String, String> jar, String setCookie) {
        if (jar == null || setCookie == null) return;
        String[] parts = setCookie.split(";");
        if (parts.length == 0) return;
        for (int i = 1; i < parts.length; i++) {
            String attr = parts[i].trim();
            int aEq = attr.indexOf('=');
            if (aEq <= 0) continue;
            String aName = attr.substring(0, aEq).trim().toLowerCase(Locale.ROOT);
            String aVal = attr.substring(aEq + 1).trim();
            if ("max-age".equals(aName)) {
                try {
                    if (Long.parseLong(aVal) <= 0L) return;
                } catch (NumberFormatException ignored) {
                }
            } else if ("expires".equals(aName) && aVal.contains("1970")) {
                return;
            }
        }
        String pair = parts[0].trim();
        int eq = pair.indexOf('=');
        if (eq <= 0) return;
        String k = pair.substring(0, eq).trim();
        String v = pair.substring(eq + 1).trim();
        if (k.isEmpty()
                || v.isEmpty()
                || "deleted".equalsIgnoreCase(v)
                || "null".equalsIgnoreCase(v)
                || "undefined".equalsIgnoreCase(v)) {
            return;
        }
        // Never overwrite primary long-lived tokens with short placeholder strings
        if (("__pus".equalsIgnoreCase(k) || "BDUSS".equalsIgnoreCase(k)) && v.length() < 12) {
            return;
        }
        String existingKey = null;
        for (String existing : jar.keySet()) {
            if (k.equalsIgnoreCase(existing)) {
                existingKey = existing;
                break;
            }
        }
        jar.put(existingKey != null ? existingKey : k, v);
    }

    private static String formatCookies(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    private static void checkCancel(ProgressSink sink) throws InterruptedIOException {
        if (sink != null && sink.isCancelled()) throw new InterruptedIOException();
    }
}
