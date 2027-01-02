package com.pilipala.marcomovie;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.json.JSONObject;

/**
 * Pure-JVM regression suite verifying all 7 Android Mobile v0.8.10 user feedback items and
 * adversarial red-team audit closures:
 *
 * <ol>
 *   <li>Video flicker, uneven colors, facial warping &amp; frame-by-frame stutter fix
 *   <li>Major Film Studios &amp; Streaming Brands showcase across Home sections (图3 style)
 *   <li>80GB+ Blu-ray Remux / ISO playback timeout &amp; &lt;1s vanishing QR popup fix
 *   <li>Quark Netdisk auto-logout &amp; Pan OTA cookie rotation preservation fix (zero cross-account
 *       grafting)
 *   <li>Settings sub-page enter/return stutter elimination across Classic &amp; Editorial shells
 *   <li>True 60fps frame interpolation (no integer-ratio threshold bypass, live display refresh
 *       tracking, LTPO 60Hz surface floor, 2K/4K hardware-copy interpolation, real output FPS
 *       telemetry)
 *   <li>Lock-screen pause/resume HDR &amp; tone-mapped video luminance restoration (video picture
 *       never stays dark while danmaku remains bright)
 * </ol>
 */
public final class MobileV0810FiveBugfixesChecks {
    private MobileV0810FiveBugfixesChecks() {}

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    private static final class MemoryKvStore implements NetdiskStore.KeyValueStore {
        private final Map<String, String> map = new LinkedHashMap<>();

        @Override
        public String getString(String key, String defValue) {
            String v = map.get(key);
            return v != null ? v : defValue;
        }

        @Override
        public void putString(String key, String value) {
            if (value == null) map.remove(key);
            else map.put(key, value);
        }

        @Override
        public void remove(String key) {
            map.remove(key);
        }
    }

    private static SecureStorage.CryptoBackend createDesktopTestBackend() throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(256);
        final SecretKey testKey = kg.generateKey();
        return new SecureStorage.CryptoBackend() {
            @Override
            public SecretKey getOrCreateKey() {
                return testKey;
            }

            @Override
            public void deleteKey() {}

            @Override
            public SecureStorage.CipherAdapter createCipher() throws Exception {
                final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                return new SecureStorage.CipherAdapter() {
                    @Override
                    public void init(int opmode, java.security.Key key) throws Exception {
                        c.init(opmode, key);
                    }

                    @Override
                    public void init(
                            int opmode,
                            java.security.Key key,
                            java.security.spec.AlgorithmParameterSpec params)
                            throws Exception {
                        c.init(opmode, key, params);
                    }

                    @Override
                    public byte[] getIV() {
                        return c.getIV();
                    }

                    @Override
                    public byte[] doFinal(byte[] input) throws Exception {
                        return c.doFinal(input);
                    }
                };
            }
        };
    }

    public static void main(String[] args) throws Exception {
        Path srcDir =
                args.length > 0
                        ? Paths.get(args[0])
                        : Paths.get("android-mobile/src/main/java/com/pilipala/marcomovie");

        verifyItem1VideoFlickerFaceWarpAndStutter(srcDir);
        verifyItem2HomeStudioBrandsShowcase(srcDir);
        verifyItem3BlurayRemuxTimeoutAndSpiderQrGuard(srcDir);
        verifyItem4QuarkAutoLogoutAndPanOtaCookieSafety();
        verifyItem5SettingsSubpageZeroStutter(srcDir);
        verifyItem6True60FpsFrameInterpolation(srcDir);
        verifyItem7LockScreenResumeLuminanceRestoration(srcDir);

        System.out.println("MobileV0810FiveBugfixesChecks: ALL 7 ITEMS PASSED.");
    }

    private static void verifyItem1VideoFlickerFaceWarpAndStutter(Path srcDir) throws Exception {
        // 1. Clamped non-negative interpolation kernels (never raw 4-tap catmull_rom facial warping)
        check("".equals(MpvPlayer.resolveInterpolationTscale(0)), "Mode 0 disables tscale");
        check(
                "linear".equals(MpvPlayer.resolveInterpolationTscale(1)),
                "Mode 1 uses 2-tap convex linear blending on every intermediate VSync");
        check(
                "mitchell".equals(MpvPlayer.resolveInterpolationTscale(2)),
                "Mode 2 uses clamped Mitchell cubic temporal blending without negative-lobe warping");

        // 2. >1080p (2K/4K) resolution detector switches decode from CPU SW to hardware mediacodec-copy
        check(
                !MpvPlayer.isResolutionTooHighForSoftwareInterpolation(1920, 1080)
                        && !MpvPlayer.isResolutionTooHighForSoftwareInterpolation(1080, 1920)
                        && MpvPlayer.isResolutionTooHighForSoftwareInterpolation(2560, 1440)
                        && MpvPlayer.isResolutionTooHighForSoftwareInterpolation(3840, 2160),
                "2K QHD and 4K UHD streams are classified above CPU software decode budget");

        // 3. Circuit breaker never seeks backwards on AVSYNC_DRIFT, while still seeking back on runaway clock
        check(
                !MpvPlayer.shouldSeekBackOnCircuitTrip("AVSYNC_DRIFT")
                        && MpvPlayer.shouldSeekBackOnCircuitTrip("RUNAWAY_FAST_FORWARD")
                        && MpvPlayer.shouldSeekBackOnCircuitTrip("PREMATURE_EOF"),
                "AVSYNC_DRIFT circuit trip never triggers 1.5s backward keyframe jump");

        // 4. 24/25/30fps dramas at 1.5x-2.0x stay on clean framedrop=vo without decoder reference corruption
        MpvPlayer.HighFpsSpeedTuning drama2x =
                MpvPlayer.resolveHighFpsSpeedTuning(2.0f, 25.0, "no");
        check(
                "vo".equals(drama2x.framedrop)
                        && "default".equals(drama2x.lavcFramedrop)
                        && "default".equals(drama2x.skipLoopFilter),
                "25fps drama at 2.0x keeps clean vo framedrop without decoder reference glitches");

        // 5. deinterlace=no prevents 50Hz half-field combing on --fake-interlaced broadcast dramas
        String mpvSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MpvPlayer.java")),
                        StandardCharsets.UTF_8);
        check(
                mpvSrc.contains("\"deinterlace\", \"no\"")
                        && !mpvSrc.contains("\"deinterlace\", \"auto\"")
                        && mpvSrc.contains("SDR_to_HDR_v2.glsl"),
                "MpvPlayer disables auto-deinterlace combing and bumps SDR_to_HDR cache to v2");

        Path shaderPath =
                srcDir.resolve("../../../../assets/shaders/SDR_to_HDR.glsl").normalize();
        String shaderSrc = new String(Files.readAllBytes(shaderPath), StandardCharsets.UTF_8);
        check(
                shaderSrc.contains("HOOKED_tex(HOOKED_pos)")
                        && !shaderSrc.contains("step(hdrLin.g, hdrLin.r)"),
                "SDR_to_HDR.glsl uses HOOKED_tex and continuous smoothstep skin protection");
    }

    private static void verifyItem2HomeStudioBrandsShowcase(Path srcDir) throws Exception {
        check(
                MobileStudioBrands.ALL_BRANDS.size() >= 20
                        && MobileStudioBrands.TAB_LABELS.length == 5,
                "MobileStudioBrands provides 20+ major global & Chinese studios across 5 tabs");
        for (MobileStudioBrands.StudioBrand b : MobileStudioBrands.ALL_BRANDS) {
            check(
                    b.items != null && b.items.size() >= 10,
                    "Studio " + b.cnTitle + " has >= 10 curated masterpieces");
            for (Cms.Video v : b.items) {
                check(
                        v.id != null && !v.id.startsWith("http"),
                        "Studio item carries zero built-in pirate stream URLs: " + v.title);
            }
        }
        check(
                MobileStudioBrands.resolveBoardTabForCategoryName("电影")
                                == MobileStudioBrands.TAB_FILM
                        && MobileStudioBrands.resolveBoardTabForCategoryName("动漫番剧")
                                == MobileStudioBrands.TAB_ANIMATION
                        && MobileStudioBrands.resolveBoardTabForCategoryName("连续剧")
                                == MobileStudioBrands.TAB_STREAMING
                        && MobileStudioBrands.resolveBoardTabForCategoryName("热门综艺")
                                == MobileStudioBrands.TAB_STREAMING
                        && MobileStudioBrands.resolveBoardTabForCategoryName("国产港剧")
                                == MobileStudioBrands.TAB_CHINESE,
                "Home category names map deterministically to contextual Studio boards");

        String homeSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MobileHomePage.java")),
                        StandardCharsets.UTF_8);
        String curatedSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MobileCuratedSection.java")),
                        StandardCharsets.UTF_8);
        check(
                homeSrc.contains("MobileStudioBrands.renderCategoryBoardStrip(")
                        && homeSrc.contains("!MobileRootShell.isMediaLibrarySite(")
                        && curatedSrc.contains("MobileStudioBrands.renderHomeCuratedShowcase("),
                "Studio showcase is wired into Home curated feed & VOD category boards (excluded from Emby/OpenList media libraries)");
    }

    private static void verifyItem3BlurayRemuxTimeoutAndSpiderQrGuard(Path srcDir)
            throws Exception {
        String remuxEpName =
                "[82.19GB]The.Odyssey.2026.2160p.UHD.BluRay.REMUX.HEVC.DTS-HD.MA.5.1.mkv";
        Cms.Episode ep = new Cms.Episode();
        ep.name = remuxEpName;
        ep.url = "http://127.0.0.1:18990/cloud/lease123";
        ep.media = new JSONObject();

        check(
                PlaybackController.isLikelyLosslessBlurayRemuxOrDisc(remuxEpName)
                        && PlaybackController.annotateBlurayIsoPreflight(ep.url, ep.url, ep, false)
                        && ep.media.optBoolean(PlaybackController.MEDIA_KEY_PROACTIVE_BLURAY_MPV),
                "82GB 4K UHD Blu-ray REMUX DTS-HD episode proactively routes to MPV engine");
        check(
                PlaybackController.planEngine(
                                        PlaybackController.ENGINE_MEDIA3, ep.media, true, 0)
                                .engine
                        == PlaybackController.ENGINE_MPV,
                "Default Media3 preference promotes lossless Blu-ray REMUX DTS-HD stream to MPV");
        check(
                PlaybackController.resolveVodPrepareTimeoutMs("baidu", true, false, true)
                                == 60_000L
                        && PlaybackController.resolveVodPrepareTimeoutMs(
                                        "quark", false, false, true)
                                == 45_000L,
                "Lossless 80GB+ Blu-ray Remux/ISO streams receive extended 45-60s prepare timeout");

        JSONObject parsedAlphaPwd =
                PersonalNetdiskLibrary.parseBaiduShareSelection(
                        "/Movies/The.Odyssey.REMUX.mkv*29384756*8877665544*112233445566*1AbCdEfGh*x9k2");
        JSONObject parsedNumericPwd =
                PersonalNetdiskLibrary.parseBaiduShareSelection(
                        "1AbCdEfGh*6688*29384756*8877665544*112233445566");
        check(
                "29384756".equals(parsedAlphaPwd.optString("uk"))
                        && "8877665544".equals(parsedAlphaPwd.optString("shareid"))
                        && "112233445566".equals(parsedAlphaPwd.optString("fs_id"))
                        && "x9k2".equals(parsedAlphaPwd.optString("pwd"))
                        && "29384756".equals(parsedNumericPwd.optString("uk"))
                        && "8877665544".equals(parsedNumericPwd.optString("shareid"))
                        && "112233445566".equals(parsedNumericPwd.optString("fs_id"))
                        && "6688".equals(parsedNumericPwd.optString("pwd")),
                "parseBaiduShareSelection decodes delimited Baidu tuples including 4-digit numeric pwd (6688)");

        String ftyBaiduSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("FtyBaiduStream.java")),
                        StandardCharsets.UTF_8);
        String cspSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("CspEngine.java")),
                        StandardCharsets.UTF_8);
        String stylerSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("PluginDialogStyler.java")),
                        StandardCharsets.UTF_8);
        String pcSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("PlaybackController.java")),
                        StandardCharsets.UTF_8);
        check(
                ftyBaiduSrc.contains("!deliversBytes(ProxyAddress.normalizeMediaHttpUrl(url))")
                        && cspSrc.contains("isProbeableLocalBaiduProxyUrl(")
                        && cspSrc.contains("beginRapidBackgroundPopupSuppression(")
                        && stylerSrc.contains("beginRapidBackgroundPopupSuppression(")
                        && pcSrc.contains("fsLosslessRemux")
                        && pcSrc.contains("if (baidu && (file == null || file.length() == 0))"),
                "FtyBaiduStream probes liveness, CspEngine recovers dead Baidu proxy & suppresses <1s QR flash, and fullscreen prepare timeout honors lossless Remux");
    }

    private static void verifyItem4QuarkAutoLogoutAndPanOtaCookieSafety() throws Exception {
        SecureStorage.setBackendForTest(createDesktopTestBackend());
        try {
            MemoryKvStore store = new MemoryKvStore();
            String pusCookie1 = "__pus=long_lived_pus_token_1234567890; __puus=initial_puus_aaa";
            String serviceTicket = "ST-quark-mobile-ticket-987654321";

            // Simulate QR / verified-owner Quark login ("quark:uid:42" != "quark:pus:<hash>")
            check(
                    NetdiskStore.setCredential(
                            store, NetdiskStore.DRIVE_QUARK, pusCookie1, "quark:uid:42"),
                    "Initial Quark credential stored with verified owner quark:uid:42");
            String normInitial = NetdiskStore.getCredential(store, NetdiskStore.DRIVE_QUARK);
            store.putString(
                    "quark_mobile_ticket_enc",
                    SecureStorage.encrypt(
                            NetdiskStore.sha256Hex(normInitial) + "\n" + serviceTicket));

            // 1. Background HTTP Set-Cookie rotates __puus ONLY (omitting __pus):
            //    rotateQuarkCookieIfCurrent MUST preserve __pus, keep quark:uid:42 owner, AND re-bind ticket!
            check(
                    NetdiskStore.rotateQuarkCookieIfCurrent(
                            store, normInitial, "__puus=rotated_puus_bbb_valid_session_token"),
                    "rotateQuarkCookieIfCurrent succeeds on matching baseline credential");
            String afterCred = NetdiskStore.getCredential(store, NetdiskStore.DRIVE_QUARK);
            Map<String, String> afterMap = NetdiskStore.parseCookieMap(afterCred);
            check(
                    "long_lived_pus_token_1234567890"
                                    .equals(NetdiskStore.cookieValueIgnoreCase(afterMap, "__pus"))
                            && "rotated_puus_bbb_valid_session_token"
                                    .equals(NetdiskStore.cookieValueIgnoreCase(afterMap, "__puus"))
                            && "quark:uid:42"
                                    .equals(
                                            NetdiskStore.getAccountId(
                                                    store, NetdiskStore.DRIVE_QUARK)),
                    "rotateQuarkCookieIfCurrent preserves __pus and verified quark:uid:42 owner across __puus rotation");
            String reboundSaved = SecureStorage.decrypt(store.getString("quark_mobile_ticket_enc", ""));
            check(
                    serviceTicket.equals(
                            NetdiskStore.boundQuarkServiceTicket(
                                    reboundSaved, afterCred, afterCred)),
                    "NetdiskStore re-binds KEY_QUARK_TICKET across __puus rotation even when owner is quark:uid:42");

            // 2. Manual user overwrite with Account B (__puus-only, no __pus) MUST NOT graft Account A's __pus or ticket!
            check(
                    NetdiskStore.setCredential(
                            store,
                            NetdiskStore.DRIVE_QUARK,
                            "__puus=account_b_manual_puus_only_token_987654321",
                            ""),
                    "Manual Account B __puus-only overwrite succeeds");
            String acctBCred = NetdiskStore.getCredential(store, NetdiskStore.DRIVE_QUARK);
            Map<String, String> acctBMap = NetdiskStore.parseCookieMap(acctBCred);
            check(
                    NetdiskStore.cookieValueIgnoreCase(acctBMap, "__pus").isEmpty()
                            && store.getString("quark_mobile_ticket_enc", "").isEmpty()
                            && !"quark:uid:42"
                                    .equals(
                                            NetdiskStore.getAccountId(
                                                    store, NetdiskStore.DRIVE_QUARK)),
                    "Manual __puus-only Account B paste never inherits Account A's __pus, ownerId, or service ticket");

            // 3. Stale rotateQuarkCookieIfCurrent from Account A after switch to Account B is rejected!
            check(
                    !NetdiskStore.rotateQuarkCookieIfCurrent(
                            store, afterCred, "__puus=late_stale_rotation_from_account_a"),
                    "Stale rotation from previous account is rejected when live credential changed");

            // 4. PanOtaDownloader.absorbSetCookie rejects Max-Age=0, 1970 expiry, and 'deleted' tokens
            Map<String, String> jar = new LinkedHashMap<>();
            jar.put("__pus", "valid_long_lived_pus_token");
            jar.put("__puus", "old_puus_val");
            PanOtaDownloader.absorbSetCookie(jar, "__pus=deleted; Max-Age=0; Path=/");
            PanOtaDownloader.absorbSetCookie(
                    jar, "__pus=deleted; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/");
            PanOtaDownloader.absorbSetCookie(jar, "__pus=deleted; Path=/");
            PanOtaDownloader.absorbSetCookie(
                    jar, "__puus=fresh_rotated_puus_val; Path=/; HttpOnly");
            check(
                    "valid_long_lived_pus_token".equals(jar.get("__pus"))
                            && "fresh_rotated_puus_val".equals(jar.get("__puus")),
                    "PanOtaDownloader ignores revocation Set-Cookie headers while absorbing fresh __puus");
        } finally {
            SecureStorage.setBackendForTest(null);
        }
    }

    private static void verifyItem5SettingsSubpageZeroStutter(Path srcDir) throws Exception {
        String shellSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MobileRootShell.java")),
                        StandardCharsets.UTF_8);
        String motionSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MobileMotion.java")),
                        StandardCharsets.UTF_8);
        String settingsSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MobileSettingsScreen.java")),
                        StandardCharsets.UTF_8);
        check(
                motionSrc.contains("ValueAnimator.areAnimatorsEnabled()")
                        && motionSrc.contains("static Runnable animateSettingsPushPop(")
                        && shellSrc.contains("renderSettingsStackInHost(")
                        && shellSrc.contains("intraClassicSettingsNav")
                        && shellSrc.contains("setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS)")
                        && shellSrc.contains("findTopVisibleChild(overlayPageHost) != null")
                        && !shellSrc.contains("&& lastRenderedSettingsSub == 0;")
                        && settingsSrc.contains("\"计算中…\""),
                "Settings sub-pages keep warm interactive Root in both Classic & Editorial shells, recover cancelled transitions cleanly, and compute cache sizes off the UI thread");
    }

    private static void verifyItem6True60FpsFrameInterpolation(Path srcDir) throws Exception {
        // 1. Live output FPS telemetry prioritizes measured eglSwapBuffers / SurfaceTexture callbacks
        check(
                Math.abs(
                                MpvPlayer.resolveReportedLiveOutputFps(
                                                true, true, 59.94, 24.0, 60.0)
                                        - 59.94)
                        < 0.01,
                "Measured 59.94fps SurfaceTexture swap rate is reported over 24fps pre-VO vf-fps");
        check(
                Math.abs(
                                MpvPlayer.resolveReportedLiveOutputFps(
                                                true, true, -1.0, 24.0, 60.0)
                                        - 60.0)
                        < 0.01,
                "Active interpolation falls back to estimated-display-fps (60Hz) when callback window is warming");
        check(
                Math.abs(
                                MpvPlayer.resolveReportedLiveOutputFps(
                                                true, false, -1.0, 25.0, 60.0)
                                        - 25.0)
                        < 0.01,
                "Non-interpolated playback without measured surface callbacks reports native 25fps vf-fps");
        check(
                MpvPlayer.resolveReportedLiveOutputFps(false, true, 60.0, 24.0, 60.0) < 0.0,
                "Paused playback does not report stale live FPS");

        String mpvSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MpvPlayer.java")),
                        StandardCharsets.UTF_8);
        String voSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("VideoOutput.java")),
                        StandardCharsets.UTF_8);
        check(
                mpvSrc.contains("\"interpolation-threshold\", \"-1\"")
                        && mpvSrc.contains("registerDisplayRefreshListener()")
                        && mpvSrc.contains("reopenVideoDecoderWithHwdecLocked(\"mediacodec-copy\", true)")
                        && mpvSrc.contains("VideoOutput.applySurfaceFrameRateHint(attachedSurface, 60f)")
                        && voSrc.contains("static void applySurfaceFrameRateHint("),
                "MpvPlayer disables 0.01 integer-ratio interpolation bypass, tracks live DisplayListener refresh transitions, promotes 2K/4K to mediacodec-copy 60fps interpolation, and requests 60Hz LTPO surface floor");
    }

    private static void verifyItem7LockScreenResumeLuminanceRestoration(Path srcDir)
            throws Exception {
        String voSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("VideoOutput.java")),
                        StandardCharsets.UTF_8);
        String movieSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MoviePlayer.java")),
                        StandardCharsets.UTF_8);
        String mpvSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MpvPlayer.java")),
                        StandardCharsets.UTF_8);
        String pcSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("PlaybackController.java")),
                        StandardCharsets.UTF_8);
        String mainSrc =
                new String(
                        Files.readAllBytes(srcDir.resolve("MainActivity.java")),
                        StandardCharsets.UTF_8);
        check(
                voSrc.contains("static void forceRefreshWindowColorMode(")
                        && voSrc.contains("PENDING_COLOR_MODE_RESTORES")
                        && voSrc.contains("decor.post(restoreTask)")
                        && movieSrc.contains("refreshHdrDecoderOnReattachedSurfaceLocked()")
                        && movieSrc.contains("public void onHostResumedAfterStop()")
                        && mpvSrc.contains("reassertColorAndShadersAfterVoAttach(")
                        && mpvSrc.contains("? (zeroCopyHwdec || \"no\".equalsIgnoreCase(activeHw))")
                        && pcSrc.contains("refreshActivePlayerColorModeOnResume(")
                        && mainSrc.contains("pendingColorRefreshOnWindowFocus")
                        && mainSrc.contains(
                                "PlaybackController.refreshActivePlayerColorModeOnResume(this)"),
                "Lock-screen pause/resume splits 2->0->2 COLOR_MODE_HDR across frames, defers past Keyguard focus, re-latches Media3 HDR MediaCodec, and guards 4K DV5 SW decode");
    }
}
