package com.pilipala.marcomovie;

import android.content.Context;
import android.content.SharedPreferences;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * End-to-end pure-JVM verification for Android Mobile's 3-lane OTA pipeline:
 *  1. Cross-language MMSPON1 Ed25519 token verification, domain separation from MMAILAB1,
 *     installation device hash generation, and AppLog redaction.
 *  2. UpdateManager Lane 1 (Sponsor Direct-Mirror with Authorization + X-Device-Hash).
 *  3. Automatic fallback from Sponsor 403 (`device_limit_reached`) -> Lane 2 Quark share transfer,
 *     `/MarcoMovie更新包` creation, "keep-latest & prune-older" cleanup, ZIP_STORED extraction, and
 *     SHA-256 verification.
 *  4. UpdateManager Lane 2 Baidu Netdisk share verify -> transfer -> prune-older -> filemetas dlink
 *     -> ZIP_STORED extraction & verification.
 *  5. Zip-bomb stream cutoff defense -> automatic fallback to Lane 3 GitHub official URL.
 */
public final class SponsorAndPanOtaChecks {
    private static int checks = 0;

    private static void check(boolean cond, String label) {
        if (!cond) throw new AssertionError("FAILED: " + label);
        checks++;
    }

    private static final class MemorySharedPrefs implements SharedPreferences {
        private final Map<String, Object> data = new HashMap<>();

        @Override
        public synchronized Map<String, ?> getAll() {
            return new HashMap<>(data);
        }

        @Override
        public synchronized String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }

        @Override
        public synchronized Set<String> getStringSet(String key, Set<String> defValues) {
            return defValues;
        }

        @Override
        public synchronized int getInt(String key, int defValue) {
            Object v = data.get(key);
            return v instanceof Integer ? (Integer) v : defValue;
        }

        @Override
        public synchronized long getLong(String key, long defValue) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }

        @Override
        public synchronized float getFloat(String key, float defValue) {
            Object v = data.get(key);
            return v instanceof Float ? (Float) v : defValue;
        }

        @Override
        public synchronized boolean getBoolean(String key, boolean defValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }

        @Override
        public synchronized boolean contains(String key) {
            return data.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new Editor() {
                private final Map<String, Object> updates = new HashMap<>();
                private boolean clear = false;

                @Override
                public Editor putString(String key, String value) {
                    updates.put(key, value);
                    return this;
                }

                @Override
                public Editor putStringSet(String key, Set<String> values) {
                    updates.put(key, values);
                    return this;
                }

                @Override
                public Editor putInt(String key, int value) {
                    updates.put(key, value);
                    return this;
                }

                @Override
                public Editor putLong(String key, long value) {
                    updates.put(key, value);
                    return this;
                }

                @Override
                public Editor putFloat(String key, float value) {
                    updates.put(key, value);
                    return this;
                }

                @Override
                public Editor putBoolean(String key, boolean value) {
                    updates.put(key, value);
                    return this;
                }

                @Override
                public Editor remove(String key) {
                    updates.put(key, null);
                    return this;
                }

                @Override
                public Editor clear() {
                    clear = true;
                    return this;
                }

                @Override
                public boolean commit() {
                    apply();
                    return true;
                }

                @Override
                public void apply() {
                    synchronized (MemorySharedPrefs.this) {
                        if (clear) data.clear();
                        for (Map.Entry<String, Object> e : updates.entrySet()) {
                            if (e.getValue() == null) data.remove(e.getKey());
                            else data.put(e.getKey(), e.getValue());
                        }
                    }
                }
            };
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {}

        @Override
        public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {}
    }

    private static UpdateManager createTestManager(
            File updateDir,
            SharedPreferences prefs,
            UpdateManager.Connector connector,
            UpdateManager.ApkVerifier verifier,
            SponsorOtaGate.Store sponsorStore,
            byte[] pubKey,
            PanOtaDownloader panDownloader) {
        UpdateManager m =
                new UpdateManager(
                        null,
                        prefs,
                        connector,
                        dir -> 256L * 1024 * 1024,
                        verifier,
                        MOBILE_ENV,
                        sponsorStore,
                        pubKey,
                        panDownloader);
        m.overrideUpdateFolder = updateDir;
        return m;
    }

    private static final class ByteHttpConn extends HttpURLConnection {
        private final int status;
        private final byte[] body;
        private final byte[] errBody;
        private final String contentRange;

        ByteHttpConn(String url, int status, byte[] body, byte[] errBody, String contentRange)
                throws Exception {
            super(new URL(url));
            this.status = status;
            this.body = body == null ? new byte[0] : body;
            this.errBody = errBody == null ? new byte[0] : errBody;
            this.contentRange = contentRange;
        }

        @Override
        public void disconnect() {}

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {}

        @Override
        public int getResponseCode() {
            return status;
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public String getHeaderField(String name) {
            if ("Content-Range".equalsIgnoreCase(name)) return contentRange;
            if ("Content-Length".equalsIgnoreCase(name)) return String.valueOf(body.length);
            return null;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            if (status >= 400) throw new IOException("HTTP " + status);
            return new java.io.ByteArrayInputStream(body);
        }

        @Override
        public InputStream getErrorStream() {
            return new java.io.ByteArrayInputStream(errBody);
        }
    }

    private static byte[] buildStoredZip(String entryName, byte[] entryBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.setMethod(ZipOutputStream.STORED);
            addStoredEntry(
                    zos,
                    "MarcoMovie-README.txt",
                    "Official Marco Movie OTA archive".getBytes(StandardCharsets.UTF_8));
            addStoredEntry(zos, entryName, entryBytes);
        }
        return bos.toByteArray();
    }

    private static void addStoredEntry(ZipOutputStream zos, String name, byte[] data)
            throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        e.setCrc(crc.getValue());
        zos.putNextEntry(e);
        zos.write(data);
        zos.closeEntry();
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody();
                ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) != -1) bos.write(b, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void respondJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void respondBytes(HttpExchange ex, int status, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static final UpdateManager.PackageEnv MOBILE_ENV =
            new UpdateManager.PackageEnv() {
                @Override
                public int installedCode(Context c) {
                    return 100;
                }

                @Override
                public String installedVersion(Context c) {
                    return "0.7.9";
                }

                @Override
                public boolean mobileEdition(Context c) {
                    return true;
                }

                @Override
                public int sdkInt() {
                    return 34;
                }
            };

    public static void main(String[] args) throws Exception {
        String pubHex = args[0];
        String pyValidToken = args[1];
        String jsValidToken = args[2];
        String iosOnlyToken = args[3];
        String expiredToken = args[4];
        String aiLabCrossToken = args[5];
        long baseNowMs = Long.parseLong(args[6]) * 1000L;
        byte[] pubKey = AiBetaGate.hexToBytes(pubHex);

        // 1. Cross-language MMSPON1 verification, domain separation & log redaction
        SponsorOtaGate.VerifyResult rPy =
                SponsorOtaGate.verifyToken(pyValidToken, baseNowMs + 5000L, pubKey, "android-mobile");
        check(rPy.ok && rPy.maxDevices == 2, "Python-minted MMSPON1 default max_dev=2 verifies");

        String wrappedJs =
                "赞助感谢密钥：\n"
                        + jsValidToken.substring(0, 22)
                        + "\n  "
                        + jsValidToken.substring(22)
                        + "\n请勿外传";
        SponsorOtaGate.VerifyResult rJs =
                SponsorOtaGate.verifyToken(wrappedJs, baseNowMs + 5000L, pubKey, "android-mobile");
        check(rJs.ok && rJs.maxDevices == 2, "Phone-JS wrapped MMSPON1 extracts & verifies");

        SponsorOtaGate.VerifyResult rIos =
                SponsorOtaGate.verifyToken(iosOnlyToken, baseNowMs + 5000L, pubKey, "android-mobile");
        check(!rIos.ok && rIos.signatureValid, "iOS-scoped MMSPON1 rejected on Android Mobile");

        SponsorOtaGate.VerifyResult rExp =
                SponsorOtaGate.verifyToken(
                        expiredToken, baseNowMs + 3L * 86400_000L, pubKey, "android-mobile");
        check(!rExp.ok && rExp.signatureValid, "Expired MMSPON1 rejected");

        SponsorOtaGate.VerifyResult rCross =
                SponsorOtaGate.verifyToken(
                        aiLabCrossToken, baseNowMs + 5000L, pubKey, "android-mobile");
        check(!rCross.ok && !rCross.signatureValid, "MMAILAB1 token cannot impersonate MMSPON1");

        String scrubbed = AppLog.sanitize("Header Authorization: Bearer " + pyValidToken + " leak=" + jsValidToken);
        check(
                !scrubbed.contains(pyValidToken)
                        && !scrubbed.contains(jsValidToken)
                        && scrubbed.contains("MMSPON1.[REDACTED]"),
                "AppLog scrubs MMSPON1 tokens");

        SponsorOtaGate.MemoryStore spStore = new SponsorOtaGate.MemoryStore();
        String dh1 = SponsorOtaGate.deviceHash(spStore);
        String dh2 = SponsorOtaGate.deviceHash(spStore);
        check(
                dh1.length() == 64 && dh1.equals(dh2) && dh1.matches("[0-9a-f]{64}"),
                "Stable installation device hash persisted locally");

        // Prepare synthetic signed APK payload & feed JSON
        byte[] apkBytes = new byte[4096];
        for (int i = 0; i < apkBytes.length; i++) apkBytes[i] = (byte) ((i * 31 + 7) & 0xff);
        File tmpRoot = Files.createTempDirectory("sponsor-pan-ota-test").toFile();
        File refApk = new File(tmpRoot, "ref.apk");
        Files.write(refApk.toPath(), apkBytes);
        String apkSha = UpdateManager.sha(refApk);
        String entryName = "MarcoMovie-0.8.0-android-mobile.apk";
        byte[] validZipBytes = buildStoredZip(entryName, apkBytes);

        // Oversized zip entry for zip-bomb cutoff check (entry has 8192 bytes > declared 4096)
        byte[] bombZipBytes = buildStoredZip(entryName, new byte[8192]);

        // Start local mock Quark + Baidu HTTP server
        List<String> deletedQuarkFids = new CopyOnWriteArrayList<>();
        List<String> savedQuarkTargets = new CopyOnWriteArrayList<>();
        List<String> deletedBaiduPaths = new CopyOnWriteArrayList<>();
        List<String> savedBaiduTargets = new CopyOnWriteArrayList<>();
        final boolean[] serveBombZipOnQuark = {false};

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        int port = server.getAddress().getPort();
        String baseHttp = "http://127.0.0.1:" + port;

        // Quark mock endpoints
        final boolean[] quarkSavedFlag = {false};
        server.createContext(
                "/quark/1/clouddrive/share/sharepage/token",
                ex -> respondJson(ex, 200, "{\"code\":0,\"status\":200,\"data\":{\"stoken\":\"stk_ok\"}}"));
        server.createContext(
                "/quark/1/clouddrive/share/sharepage/detail",
                ex ->
                        respondJson(
                                ex,
                                200,
                                "{\"code\":0,\"status\":200,\"data\":{\"list\":["
                                        + "{\"fid\":\"q_share_fid_080\",\"file_name\":\"MarcoMovie-0.8.0-android-mobile-ota.zip\","
                                        + "\"dir\":false,\"file_type\":1,\"share_fid_token\":\"ftok_080\"}"
                                        + "]}}"));
        server.createContext(
                "/quark/1/clouddrive/file/sort",
                ex -> {
                    String q = ex.getRequestURI().getQuery();
                    if (q != null && q.contains("pdir_fid=0")) {
                        respondJson(
                                ex,
                                200,
                                "{\"code\":0,\"status\":200,\"data\":{\"list\":["
                                        + "{\"fid\":\"q_ota_dir\",\"file_name\":\"MarcoMovie更新包\",\"dir\":true,\"file_type\":0}"
                                        + "]}}");
                    } else {
                        String listJson =
                                "{\"fid\":\"q_old_079\",\"file_name\":\"MarcoMovie-0.7.9-android-mobile-ota.zip\",\"dir\":false,\"file_type\":1}";
                        if (quarkSavedFlag[0]) {
                            listJson +=
                                    ",{\"fid\":\"q_owned_080\",\"file_name\":\"MarcoMovie-0.8.0-android-mobile-ota.zip\",\"dir\":false,\"file_type\":1}";
                        }
                        respondJson(
                                ex,
                                200,
                                "{\"code\":0,\"status\":200,\"data\":{\"list\":[" + listJson + "]}}");
                    }
                });
        server.createContext(
                "/quark/1/clouddrive/share/sharepage/save",
                ex -> {
                    JSONObject req = new JSONObject(readBody(ex));
                    savedQuarkTargets.add(req.optString("to_pdir_fid"));
                    quarkSavedFlag[0] = true;
                    respondJson(
                            ex,
                            200,
                            "{\"code\":0,\"status\":200,\"data\":{\"finish\":true,"
                                    + "\"save_as\":{\"save_as_top_fids\":[\"q_owned_080\"]}}}");
                });
        server.createContext(
                "/quark/1/clouddrive/file/delete",
                ex -> {
                    JSONObject req = new JSONObject(readBody(ex));
                    JSONArray arr = req.optJSONArray("filelist");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) deletedQuarkFids.add(arr.optString(i));
                    }
                    respondJson(ex, 200, "{\"code\":0,\"status\":200,\"data\":{}}");
                });
        server.createContext(
                "/quark/1/clouddrive/file/download",
                ex ->
                        respondJson(
                                ex,
                                200,
                                "{\"code\":0,\"status\":200,\"data\":[{\"download_url\":\""
                                        + baseHttp
                                        + "/quark-cdn/ota.zip\"}]}"));
        server.createContext(
                "/quark-cdn/ota.zip",
                ex -> {
                    String ck = ex.getRequestHeaders().getFirst("Cookie");
                    if (ck == null || !ck.contains("__pus=")) {
                        respondJson(ex, 403, "{\"error\":\"missing cookie\"}");
                        return;
                    }
                    respondBytes(ex, 200, serveBombZipOnQuark[0] ? bombZipBytes : validZipBytes);
                });

        // Baidu mock endpoints
        final boolean[] baiduSavedFlag = {false};
        server.createContext("/baidu/s/", ex -> respondBytes(ex, 200, new byte[0]));
        server.createContext(
                "/baidu/share/verify",
                ex -> respondJson(ex, 200, "{\"errno\":0,\"randsk\":\"bdclnd_ok\"}"));
        server.createContext(
                "/baidu/share/list",
                ex ->
                        respondJson(
                                ex,
                                200,
                                "{\"errno\":0,\"uk\":\"998877\",\"share_id\":\"554433\",\"list\":["
                                        + "{\"fs_id\":123456,\"server_filename\":\"MarcoMovie-0.8.0-android-mobile-ota.zip\",\"isdir\":0}"
                                        + "]}"));
        server.createContext(
                "/baidu/api/gettemplatevariable",
                ex -> respondJson(ex, 200, "{\"errno\":0,\"result\":{\"bdstoken\":\"bds_tok_1\"}}"));
        server.createContext(
                "/baidu/api/list",
                ex -> {
                    String items =
                            "{\"fs_id\":111,\"server_filename\":\"MarcoMovie-0.7.8-android-mobile-ota.zip\","
                                    + "\"path\":\"/MarcoMovie更新包/MarcoMovie-0.7.8-android-mobile-ota.zip\",\"isdir\":0}";
                    if (baiduSavedFlag[0]) {
                        items +=
                                ",{\"fs_id\":888,\"server_filename\":\"MarcoMovie-0.8.0-android-mobile-ota.zip\","
                                        + "\"path\":\"/MarcoMovie更新包/MarcoMovie-0.8.0-android-mobile-ota.zip\",\"isdir\":0}";
                    }
                    respondJson(ex, 200, "{\"errno\":0,\"list\":[" + items + "]}");
                });
        server.createContext(
                "/baidu/share/transfer",
                ex -> {
                    savedBaiduTargets.add(readBody(ex));
                    baiduSavedFlag[0] = true;
                    respondJson(ex, 200, "{\"errno\":0}");
                });
        server.createContext(
                "/baidu/api/filemanager",
                ex -> {
                    deletedBaiduPaths.add(readBody(ex));
                    respondJson(ex, 200, "{\"errno\":0}");
                });
        server.createContext(
                "/baidu/api/filemetas",
                ex ->
                        respondJson(
                                ex,
                                200,
                                "{\"errno\":0,\"info\":[{\"dlink\":\""
                                        + baseHttp
                                        + "/baidu-cdn/ota.zip\"}]}"));
        server.createContext(
                "/baidu-cdn/ota.zip",
                ex -> {
                    String ck = ex.getRequestHeaders().getFirst("Cookie");
                    String ua = ex.getRequestHeaders().getFirst("User-Agent");
                    if (ck == null
                            || !ck.contains("BDUSS=")
                            || ua == null
                            || !ua.contains("netdisk;P2SP")) {
                        respondJson(ex, 403, "{\"error\":\"forbidden\"}");
                        return;
                    }
                    respondBytes(ex, 200, validZipBytes);
                });
        server.start();

        try {
            String ghUrl =
                    "https://github.com/Pilipala9919/MarcoMovie/releases/download/android-mobile-v0.8.0/"
                            + entryName;
            JSONObject feedJson =
                    new JSONObject()
                            .put("schema", 1)
                            .put("platform", "android-mobile")
                            .put("versionName", "0.8.0")
                            .put("versionCode", 180)
                            .put("minSdk", 23)
                            .put("size", apkBytes.length)
                            .put("sha256", apkSha)
                            .put("url", ghUrl)
                            .put("githubUrl", ghUrl)
                            .put("sponsorUrl", UpdatePolicy.defaultSponsorUrl("0.8.0", true))
                            .put("prerelease", false)
                            .put("notes", "OTA 3-lane verification")
                            .put(
                                    "panShares",
                                    new JSONArray()
                                            .put(
                                                    new JSONObject()
                                                            .put("provider", "quark")
                                                            .put(
                                                                    "shareUrl",
                                                                    "https://pan.quark.cn/s/qkota080test")
                                                            .put("archive", "zip")
                                                            .put("entry", entryName))
                                            .put(
                                                    new JSONObject()
                                                            .put("provider", "baidu")
                                                            .put(
                                                                    "shareUrl",
                                                                    "https://pan.baidu.com/s/1bdota080test?pwd=abcd")
                                                            .put("passcode", "abcd")
                                                            .put("archive", "zip")
                                                            .put("entry", entryName)));

            UpdateManager.ApkVerifier hashVerifier =
                    (ctx, file, rel) -> {
                        if (file.length() != rel.size || !UpdateManager.sha(file).equals(rel.sha)) {
                            throw new IOException("digest mismatch");
                        }
                    };

            PanOtaDownloader.Endpoints testEp = new PanOtaDownloader.Endpoints();
            testEp.quarkApiBase = baseHttp + "/quark";
            testEp.baiduPanBase = baseHttp + "/baidu";
            testEp.baiduPcsBase = baseHttp + "/baidu-pcs";
            testEp.allowInsecureTestLoopback = true;

            // -----------------------------------------------------------------
            // Scenario A: Sponsor Direct-Mirror Lane 1 succeeds immediately
            // -----------------------------------------------------------------
            File cacheA = new File(tmpRoot, "cacheA");
            cacheA.mkdirs();
            SponsorOtaGate.MemoryStore sponsorStoreA = new SponsorOtaGate.MemoryStore();
            check(
                    SponsorOtaGate.activate(sponsorStoreA, pyValidToken, baseNowMs + 1000L, pubKey).ok,
                    "Activate sponsor token in Store A");
            NetdiskStore.MemoryStore netStoreA = new NetdiskStore.MemoryStore();
            List<String> requestedUrlsA = new ArrayList<>();
            List<Map<String, String>> capturedHeadersA = new ArrayList<>();

            UpdateManager mgrA =
                    createTestManager(
                            cacheA,
                            new MemorySharedPrefs(),
                            new UpdateManager.Connector() {
                                @Override
                                public HttpURLConnection open(String address, long offset)
                                        throws Exception {
                                    return open(address, offset, Collections.emptyMap());
                                }

                                @Override
                                public HttpURLConnection open(
                                        String address,
                                        long offset,
                                        Map<String, String> extraHeaders)
                                        throws Exception {
                                    requestedUrlsA.add(address);
                                    capturedHeadersA.add(
                                            extraHeaders == null
                                                    ? Collections.emptyMap()
                                                    : new HashMap<>(extraHeaders));
                                    return new ByteHttpConn(address, 200, apkBytes, null, null);
                                }
                            },
                            hashVerifier,
                            sponsorStoreA,
                            pubKey,
                            new PanOtaDownloader(netStoreA, testEp));
            UpdateManager.Release rel = new UpdateManager.Release(feedJson, "stable", true);
            mgrA.available = rel;
            mgrA.downloadFile(rel);
            check(mgrA.ready(), "Scenario A: Sponsor direct-mirror download ready & verified");
            check(
                    requestedUrlsA.size() == 1
                            && requestedUrlsA.get(0).startsWith(UpdatePolicy.SPONSOR_OTA_API),
                    "Scenario A: Hit sponsorUrl first without touching netdisk or GitHub");
            check(
                    ("Bearer " + pyValidToken).equals(capturedHeadersA.get(0).get("Authorization"))
                            && SponsorOtaGate.deviceHash(sponsorStoreA)
                                    .equals(capturedHeadersA.get(0).get("X-Device-Hash")),
                    "Scenario A: Sent exact Bearer MMSPON1 + X-Device-Hash headers");
            mgrA.worker.shutdownNow();

            // -----------------------------------------------------------------
            // Scenario B: Sponsor returns 403 device_limit_reached -> falls back
            //             to Lane 2 Quark share transfer, keeps new & prunes old!
            // -----------------------------------------------------------------
            File cacheB = new File(tmpRoot, "cacheB");
            cacheB.mkdirs();
            NetdiskStore.MemoryStore netStoreB = new NetdiskStore.MemoryStore();
            netStoreB.putString("netdisk_cred_quark", "__pus=test_quark_pus_12345; __puus=test_puus");

            UpdateManager mgrB =
                    createTestManager(
                            cacheB,
                            new MemorySharedPrefs(),
                            new UpdateManager.Connector() {
                                @Override
                                public HttpURLConnection open(String address, long offset)
                                        throws Exception {
                                    throw new AssertionError("Should not fall through to Lane 3 HTTP");
                                }

                                @Override
                                public HttpURLConnection open(
                                        String address,
                                        long offset,
                                        Map<String, String> extraHeaders)
                                        throws Exception {
                                    byte[] err =
                                            "{\"ok\":false,\"error\":\"device_limit_reached\"}"
                                                    .getBytes(StandardCharsets.UTF_8);
                                    throw new IOException("HTTP 403 " + new String(err, StandardCharsets.UTF_8));
                                }
                            },
                            hashVerifier,
                            sponsorStoreA,
                            pubKey,
                            new PanOtaDownloader(netStoreB, testEp));
            mgrB.available = rel;
            mgrB.downloadFile(rel);
            check(mgrB.ready(), "Scenario B: Quark transfer fallback unpacked & SHA-256 verified");
            check(
                    savedQuarkTargets.contains("q_ota_dir"),
                    "Scenario B: Saved into user's /MarcoMovie更新包 folder");
            check(
                    deletedQuarkFids.contains("q_old_079")
                            && !deletedQuarkFids.contains("q_owned_080"),
                    "Scenario B: Kept new 0.8.0 archive & pruned stale 0.7.9 archive");
            mgrB.worker.shutdownNow();

            // -----------------------------------------------------------------
            // Scenario C: No sponsor key, Quark logged out, Baidu logged in ->
            //             Lane 2 Baidu verify + transfer + prune-older + dlink!
            // -----------------------------------------------------------------
            File cacheC = new File(tmpRoot, "cacheC");
            cacheC.mkdirs();
            NetdiskStore.MemoryStore netStoreC = new NetdiskStore.MemoryStore();
            netStoreC.putString("netdisk_cred_baidu", "BDUSS=valid_baidu_bduss_token_1234567890;");

            UpdateManager mgrC =
                    createTestManager(
                            cacheC,
                            new MemorySharedPrefs(),
                            (address, offset) -> {
                                throw new AssertionError("Should not fall through to Lane 3 HTTP");
                            },
                            hashVerifier,
                            new SponsorOtaGate.MemoryStore(),
                            pubKey,
                            new PanOtaDownloader(netStoreC, testEp));
            mgrC.available = rel;
            mgrC.downloadFile(rel);
            check(mgrC.ready(), "Scenario C: Baidu transfer unpacked & SHA-256 verified");
            check(!savedBaiduTargets.isEmpty(), "Scenario C: Executed real Baidu /share/transfer");
            check(
                    !deletedBaiduPaths.isEmpty()
                            && deletedBaiduPaths.get(0).contains("0.7.8")
                            && !deletedBaiduPaths.get(0).contains("0.8.0"),
                    "Scenario C: Kept new 0.8.0 archive & pruned stale 0.7.8 archive on Baidu");
            mgrC.worker.shutdownNow();

            // -----------------------------------------------------------------
            // Scenario D: Zip-bomb defense cuts off oversized entry & falls back
            //             cleanly to Lane 3 official GitHub Release URL!
            // -----------------------------------------------------------------
            serveBombZipOnQuark[0] = true;
            File cacheD = new File(tmpRoot, "cacheD");
            cacheD.mkdirs();
            List<String> lane3Hits = new ArrayList<>();
            UpdateManager mgrD =
                    createTestManager(
                            cacheD,
                            new MemorySharedPrefs(),
                            (address, offset) -> {
                                lane3Hits.add(address);
                                if (address.startsWith(UpdatePolicy.MIRROR)) {
                                    throw new IOException("HTTP 404");
                                }
                                return new ByteHttpConn(address, 200, apkBytes, null, null);
                            },
                            hashVerifier,
                            new SponsorOtaGate.MemoryStore(),
                            pubKey,
                            new PanOtaDownloader(netStoreB, testEp));
            mgrD.available = rel;
            mgrD.downloadFile(rel);
            check(
                    mgrD.ready() && lane3Hits.contains(ghUrl),
                    "Scenario D: Zip-bomb blocked and fell back cleanly to official GitHub URL");
            mgrD.worker.shutdownNow();
        } finally {
            server.stop(0);
        }

        System.out.println("PASS SponsorAndPanOtaChecks (" + checks + " assertions)");
    }
}
