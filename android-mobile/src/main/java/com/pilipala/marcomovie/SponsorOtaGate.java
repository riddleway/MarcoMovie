// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.marcomovie;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Offline RFC 8032 Ed25519 verifier and local credential gate for Marco Movie Sponsor Direct-Mirror
 * OTA tokens ({@code MMSPON1.<payload_b64url>.<sig_b64url>}).
 *
 * <p>Signing message: {@code utf8("marco-sponsor-ota-v1:") + decoded_payload_bytes}. Online device
 * binding limits (default 2 devices), per-version download caps, and multi-city anomaly freezes are
 * enforced by the Cloudflare Worker + D1 gateway using {@link #deviceHash(Store)}.
 *
 * <p>Persists strictly inside device-local {@link #PREFS_FILE} outside {@link Prefs#KEYS} so
 * cross-device cloud backups never clone a sponsor token or installation device hash onto other
 * devices.
 */
final class SponsorOtaGate {
    static final String TOKEN_PREFIX = "MMSPON1";
    static final String SIGNING_DOMAIN_PREFIX = "marco-sponsor-ota-v1:";
    static final String PREFS_FILE = "marco_sponsor_ota";
    static final String KEY_ACTIVE_TOKEN = "active_sponsor_token";
    static final String KEY_ACTIVATED_AT = "activated_at_ms";
    static final String KEY_INSTALL_DEVICE_ID = "install_device_id";

    static final String PLATFORM_ANDROID_MOBILE = "android-mobile";
    static final int DEFAULT_MAX_DEVICES = 2;

    private static final Pattern TOKEN_EXTRACT_RE =
            Pattern.compile("MMSPON1\\.([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+)");
    private static final Pattern CARD_ID_RE = Pattern.compile("^[A-Za-z0-9_-]{6,48}$");

    private SponsorOtaGate() {}

    interface Store {
        String getString(String key, String def);

        void putString(String key, String value);

        long getLong(String key, long def);

        void putLong(String key, long value);

        void remove(String key);
    }

    static final class SharedPrefsStore implements Store {
        private final SharedPreferences prefs;

        SharedPrefsStore(Context ctx) {
            this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS_FILE, 0);
        }

        @Override
        public String getString(String key, String def) {
            return prefs.getString(key, def);
        }

        @Override
        public void putString(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        @Override
        public long getLong(String key, long def) {
            return prefs.getLong(key, def);
        }

        @Override
        public void putLong(String key, long value) {
            prefs.edit().putLong(key, value).apply();
        }

        @Override
        public void remove(String key) {
            prefs.edit().remove(key).apply();
        }
    }

    static final class MemoryStore implements Store {
        private final java.util.Map<String, Object> map = new java.util.HashMap<>();

        @Override
        public synchronized String getString(String key, String def) {
            Object v = map.get(key);
            return v instanceof String ? (String) v : def;
        }

        @Override
        public synchronized void putString(String key, String value) {
            if (value == null) map.remove(key);
            else map.put(key, value);
        }

        @Override
        public synchronized long getLong(String key, long def) {
            Object v = map.get(key);
            return v instanceof Long ? (Long) v : def;
        }

        @Override
        public synchronized void putLong(String key, long value) {
            map.put(key, value);
        }

        @Override
        public synchronized void remove(String key) {
            map.remove(key);
        }
    }

    static final class VerifyResult {
        final boolean ok;
        final boolean signatureValid;
        final String errorReason;
        final String cardId;
        final String tag;
        final int maxDevices;
        final long issuedAtEpochSec;
        final long expiresAtEpochSec;
        final String platformSpec;
        final String canonicalToken;

        private VerifyResult(
                boolean ok,
                boolean signatureValid,
                String errorReason,
                String cardId,
                String tag,
                int maxDevices,
                long issuedAtEpochSec,
                long expiresAtEpochSec,
                String platformSpec,
                String canonicalToken) {
            this.ok = ok;
            this.signatureValid = signatureValid;
            this.errorReason = errorReason == null ? "" : errorReason;
            this.cardId = cardId == null ? "" : cardId;
            this.tag = tag == null ? "" : tag;
            this.maxDevices = maxDevices;
            this.issuedAtEpochSec = issuedAtEpochSec;
            this.expiresAtEpochSec = expiresAtEpochSec;
            this.platformSpec =
                    platformSpec == null || platformSpec.trim().isEmpty()
                            ? "all"
                            : platformSpec.trim();
            this.canonicalToken = canonicalToken == null ? "" : canonicalToken;
        }

        static VerifyResult fail(String reason) {
            return new VerifyResult(false, false, reason, "", "", 0, 0L, 0L, "all", "");
        }

        static VerifyResult failAfterValidSig(
                String reason,
                String cardId,
                String tag,
                int maxDevices,
                long iat,
                long exp,
                String plat,
                String canonical) {
            return new VerifyResult(
                    false, true, reason, cardId, tag, maxDevices, iat, exp, plat, canonical);
        }

        static VerifyResult success(
                String cardId,
                String tag,
                int maxDevices,
                long iat,
                long exp,
                String plat,
                String canonical) {
            return new VerifyResult(
                    true, true, "", cardId, tag, maxDevices, iat, exp, plat, canonical);
        }

        String expireDateLabel() {
            if (!ok) return "";
            if (expiresAtEpochSec <= 0L) return "永久有效";
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            return fmt.format(new Date(expiresAtEpochSec * 1000L));
        }

        String summaryBadge() {
            if (!ok) return "未配置";
            StringBuilder sb = new StringBuilder();
            sb.append(tag.isEmpty() ? cardId : tag);
            sb.append(" · 限绑 ").append(maxDevices).append(" 台");
            sb.append(" · ");
            sb.append(expiresAtEpochSec <= 0L ? "永久有效" : ("至 " + expireDateLabel()));
            return sb.toString();
        }
    }

    static String extractToken(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        Matcher direct = TOKEN_EXTRACT_RE.matcher(trimmed);
        while (direct.find()) {
            byte[] sig = AiBetaGate.base64UrlDecode(direct.group(2));
            if (sig != null && sig.length == 64) {
                return direct.group(0);
            }
        }
        String collapsed = AiBetaGate.stripWhitespace(trimmed);
        Matcher m2 = TOKEN_EXTRACT_RE.matcher(collapsed);
        while (m2.find()) {
            byte[] sig = AiBetaGate.base64UrlDecode(m2.group(2));
            if (sig != null && sig.length == 64) {
                return m2.group(0);
            }
        }
        Matcher fallback = TOKEN_EXTRACT_RE.matcher(collapsed);
        return fallback.find() ? fallback.group(0) : collapsed;
    }

    static boolean matchesPlatform(String tokenPlat, String targetPlatform) {
        String tp = tokenPlat == null ? "all" : tokenPlat.trim().toLowerCase(Locale.ROOT);
        String target =
                targetPlatform == null
                        ? PLATFORM_ANDROID_MOBILE
                        : targetPlatform.trim().toLowerCase(Locale.ROOT);
        if (tp.isEmpty() || "all".equals(tp) || "*".equals(tp)) return true;
        if ("mobile".equals(tp)) tp = PLATFORM_ANDROID_MOBILE;
        if (tp.equals(target)) return true;
        return "android".equals(tp)
                && ("android".equals(target)
                        || "android-mobile".equals(target)
                        || "android-tv".equals(target)
                        || "android-lite".equals(target));
    }

    static VerifyResult verifyToken(String rawCode, long nowEpochMillis) {
        return verifyToken(
                rawCode,
                nowEpochMillis,
                AiBetaGate.hexToBytes(AiBetaGate.DEFAULT_PUBLIC_KEY_HEX),
                PLATFORM_ANDROID_MOBILE);
    }

    static VerifyResult verifyToken(
            String rawCode, long nowEpochMillis, byte[] pubKey32, String targetPlatform) {
        String cleaned = extractToken(rawCode);
        if (cleaned.isEmpty()) return VerifyResult.fail("请输入赞助者加速密钥");
        if (pubKey32 == null || pubKey32.length != 32) {
            return VerifyResult.fail("内置 Ed25519 验签公钥异常");
        }
        Matcher m = TOKEN_EXTRACT_RE.matcher(cleaned);
        if (!m.matches()) {
            return VerifyResult.fail("密钥格式不正确（应为 MMSPON1.<载荷>.<签名>）");
        }
        String payloadB64 = m.group(1);
        String sigB64 = m.group(2);
        byte[] payloadBytes = AiBetaGate.base64UrlDecode(payloadB64);
        byte[] sigBytes = AiBetaGate.base64UrlDecode(sigB64);
        if (payloadBytes == null
                || payloadBytes.length == 0
                || sigBytes == null
                || sigBytes.length != 64) {
            return VerifyResult.fail("密钥编码损坏，请确认完整复制了整段密钥");
        }

        byte[] domain = SIGNING_DOMAIN_PREFIX.getBytes(StandardCharsets.UTF_8);
        byte[] message = new byte[domain.length + payloadBytes.length];
        System.arraycopy(domain, 0, message, 0, domain.length);
        System.arraycopy(payloadBytes, 0, message, domain.length, payloadBytes.length);

        if (!AiBetaGate.Ed25519.verify(pubKey32, message, sigBytes)) {
            return VerifyResult.fail("密钥 Ed25519 离线签名校验未通过，请确认来源为作者签发");
        }

        JSONObject claims;
        try {
            claims = new JSONObject(new String(payloadBytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return VerifyResult.fail("密钥载荷无法解析");
        }

        int version = claims.optInt("v", 0);
        if (version != 1) {
            return VerifyResult.fail("不支持的密钥版本（v" + version + "）");
        }
        String cardId = claims.optString("id", "").trim();
        if (!CARD_ID_RE.matcher(cardId).matches()) {
            return VerifyResult.fail("密钥缺少有效的唯一卡号标识");
        }
        int maxDev = claims.optInt("max_dev", DEFAULT_MAX_DEVICES);
        if (maxDev < 1 || maxDev > 10) {
            return VerifyResult.fail("密钥设备绑定配额超出有效范围");
        }
        String tag = claims.optString("tag", "").trim();
        long iat = Math.max(0L, claims.optLong("iat", 0L));
        long exp = Math.max(0L, claims.optLong("exp", 0L));
        String plat = claims.optString("plat", "all").trim();
        if (plat.isEmpty()) plat = "all";

        String canonical = TOKEN_PREFIX + "." + payloadB64 + "." + sigB64;
        if (!matchesPlatform(plat, targetPlatform)) {
            return VerifyResult.failAfterValidSig(
                    "该赞助密钥不适用于当前设备平台（" + plat + "）",
                    cardId,
                    tag,
                    maxDev,
                    iat,
                    exp,
                    plat,
                    canonical);
        }
        long nowSec = nowEpochMillis / 1000L;
        if (exp > 0L && nowSec > exp) {
            return VerifyResult.failAfterValidSig(
                    "该赞助密钥已到期", cardId, tag, maxDev, iat, exp, plat, canonical);
        }
        return VerifyResult.success(cardId, tag, maxDev, iat, exp, plat, canonical);
    }

    static VerifyResult currentStatus(Store store, long nowEpochMillis, byte[] pubKey32) {
        if (store == null) return VerifyResult.fail("未配置密钥");
        String saved = store.getString(KEY_ACTIVE_TOKEN, "");
        if (saved == null || saved.trim().isEmpty()) {
            return VerifyResult.fail("尚未配置赞助者加速密钥");
        }
        return verifyToken(saved, nowEpochMillis, pubKey32, PLATFORM_ANDROID_MOBILE);
    }

    static VerifyResult currentStatus(Context ctx) {
        if (ctx == null) return VerifyResult.fail("上下文无效");
        return currentStatus(
                new SharedPrefsStore(ctx),
                System.currentTimeMillis(),
                AiBetaGate.hexToBytes(AiBetaGate.DEFAULT_PUBLIC_KEY_HEX));
    }

    static VerifyResult activate(
            Store store, String rawCode, long nowEpochMillis, byte[] pubKey32) {
        VerifyResult r = verifyToken(rawCode, nowEpochMillis, pubKey32, PLATFORM_ANDROID_MOBILE);
        if (r.ok && store != null) {
            store.putString(KEY_ACTIVE_TOKEN, r.canonicalToken);
            store.putLong(KEY_ACTIVATED_AT, nowEpochMillis);
            AppLog.registerSecretForRedaction(r.canonicalToken);
        }
        return r;
    }

    static VerifyResult activate(Context ctx, String rawCode) {
        if (ctx == null) return VerifyResult.fail("上下文无效");
        return activate(
                new SharedPrefsStore(ctx),
                rawCode,
                System.currentTimeMillis(),
                AiBetaGate.hexToBytes(AiBetaGate.DEFAULT_PUBLIC_KEY_HEX));
    }

    static void deactivate(Store store) {
        if (store == null) return;
        store.remove(KEY_ACTIVE_TOKEN);
        store.remove(KEY_ACTIVATED_AT);
    }

    static void deactivate(Context ctx) {
        if (ctx != null) deactivate(new SharedPrefsStore(ctx));
    }

    /**
     * Generates and persists a random installation-scoped UUID and hashes it with a domain salt.
     * Collects zero hardware identifiers (no IMEI, Android ID, or MAC).
     */
    static synchronized String deviceHash(Store store) {
        if (store == null) {
            return NetdiskStore.sha256Hex("marco-ota-device-v1:" + UUID.randomUUID().toString());
        }
        String installId = store.getString(KEY_INSTALL_DEVICE_ID, "");
        if (installId == null || installId.trim().length() < 16) {
            installId = UUID.randomUUID().toString() + "-" + UUID.randomUUID().toString();
            store.putString(KEY_INSTALL_DEVICE_ID, installId);
        }
        return NetdiskStore.sha256Hex("marco-ota-device-v1:" + installId.trim());
    }

    static String deviceHash(Context ctx) {
        return deviceHash(ctx == null ? null : new SharedPrefsStore(ctx));
    }

    /** Bottom sheet for entering, inspecting, or clearing a unified MMSPON1 sponsor mirror key. */
    static void showConfigSheet(final MainActivity a, final Runnable onChanged) {
        if (a == null || a.isFinishing()) return;
        final MobileTheme.Palette p = MobileTheme.of(a);
        final VerifyResult cur = currentStatus(a);
        final MobileBottomSheet.SheetHandle[] hRef = new MobileBottomSheet.SheetHandle[1];

        LinearLayout body = a.vertical();

        TextView desc =
                a.text(
                        "Marco Movie 永久免费开源，普通用户可通过本机夸克网盘转存享受国内极速更新。自愿捐赠赞助者可在此填入作者签发的 MMSPON1.… 专属密钥，免网盘转存直接从私有高速镜像站一键拉取更新（云端自动保护绑定设备上限）。",
                        13f,
                        p.textSecondary);
        desc.setLineSpacing(a.dp(3), 1f);
        body.addView(desc, new LinearLayout.LayoutParams(-1, -2));

        if (cur.ok) {
            a.gap(body, 12);
            LinearLayout activeBox = a.vertical();
            activeBox.setPadding(a.dp(13), a.dp(11), a.dp(13), a.dp(11));
            activeBox.setBackground(
                    MobileTheme.outlinedBg(
                            a,
                            MobileTheme.withAlpha(p.success, p.isDark ? 0x22 : 0x14),
                            MobileTheme.withAlpha(p.success, p.isDark ? 0x55 : 0x38),
                            14));
            TextView badgeTitle = a.text("当前已激活赞助者极速直连", 13f, p.success);
            badgeTitle.setTypeface(null, Typeface.BOLD);
            activeBox.addView(badgeTitle);
            TextView badgeMeta =
                    a.text(
                            "标识："
                                    + (cur.tag.isEmpty() ? cur.cardId : cur.tag)
                                    + " · 限绑 "
                                    + cur.maxDevices
                                    + " 台设备 · "
                                    + (cur.expiresAtEpochSec <= 0L
                                            ? "永久有效"
                                            : ("有效至 " + cur.expireDateLabel())),
                            12f,
                            p.textPrimary);
            badgeMeta.setPadding(0, a.dp(4), 0, 0);
            activeBox.addView(badgeMeta);
            body.addView(activeBox, new LinearLayout.LayoutParams(-1, -2));
        }

        a.gap(body, 14);
        TextView lbl = a.text("赞助者直连密钥（MMSPON1.…）", 12.5f, p.textSecondary);
        lbl.setTypeface(null, Typeface.BOLD);
        body.addView(lbl);
        a.gap(body, 6);

        final EditText codeInput = new EditText(a);
        codeInput.setHint("粘贴完整的 MMSPON1.… 密钥");
        codeInput.setHintTextColor(p.textTertiary);
        codeInput.setTextColor(p.textPrimary);
        codeInput.setTextSize(13.5f);
        codeInput.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        codeInput.setMinLines(2);
        codeInput.setMaxLines(4);
        codeInput.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        codeInput.setBackground(MobileTheme.subtleBg(a, 12));
        body.addView(codeInput, new LinearLayout.LayoutParams(-1, -2));

        a.gap(body, 8);
        LinearLayout toolRow = a.row();
        toolRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView pasteBtn = a.text("从剪贴板粘贴", 12.5f, p.accent);
        pasteBtn.setTypeface(null, Typeface.BOLD);
        pasteBtn.setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7));
        pasteBtn.setBackground(MobileTheme.subtleBg(a, 999));
        pasteBtn.setOnClickListener(
                v -> {
                    try {
                        ClipboardManager cm =
                                (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                        ClipData clip = cm == null ? null : cm.getPrimaryClip();
                        if (clip != null && clip.getItemCount() > 0) {
                            CharSequence cs = clip.getItemAt(0).coerceToText(a);
                            if (cs != null && cs.length() > 0) {
                                codeInput.setText(cs.toString().trim());
                                codeInput.setSelection(codeInput.getText().length());
                                return;
                            }
                        }
                        a.toast("剪贴板为空");
                    } catch (Exception e) {
                        a.toast("无法读取剪贴板，请长按输入框粘贴");
                    }
                });
        toolRow.addView(pasteBtn, new LinearLayout.LayoutParams(-2, -2));

        View spacer = new View(a);
        toolRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (cur.ok) {
            TextView clearBtn = a.text("清除已绑密钥", 12.5f, p.warning);
            clearBtn.setTypeface(null, Typeface.BOLD);
            clearBtn.setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7));
            clearBtn.setBackground(MobileTheme.subtleBg(a, 999));
            clearBtn.setOnClickListener(
                    v -> {
                        deactivate(a);
                        if (hRef[0] != null) hRef[0].dismiss();
                        if (onChanged != null) onChanged.run();
                        a.toast("已清除本机赞助密钥，后续更新将优先使用网盘极速通道");
                    });
            toolRow.addView(clearBtn, new LinearLayout.LayoutParams(-2, -2));
        }
        body.addView(toolRow, new LinearLayout.LayoutParams(-1, -2));

        a.gap(body, 14);
        TextView saveBtn = a.text("验证并启用镜像直连", 14.5f, p.accentOnFill);
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setTypeface(null, Typeface.BOLD);
        saveBtn.setMinHeight(a.dp(44));
        saveBtn.setMinimumHeight(a.dp(44));
        saveBtn.setBackground(a.bg(p.accent, 13));
        MobileMotion.bindPress(saveBtn, 0.97f);
        saveBtn.setOnClickListener(
                v -> {
                    String raw = codeInput.getText() == null ? "" : codeInput.getText().toString();
                    VerifyResult res = activate(a, raw);
                    if (!res.ok) {
                        a.toast(res.errorReason.isEmpty() ? "密钥验证未通过" : res.errorReason);
                        return;
                    }
                    if (hRef[0] != null) hRef[0].dismiss();
                    if (onChanged != null) onChanged.run();
                    a.toast("已启用赞助者直连加速（" + res.summaryBadge() + "）");
                });
        body.addView(saveBtn, new LinearLayout.LayoutParams(-1, a.dp(44)));

        a.gap(body, 10);
        TextView donateBtn = a.text("前往支持作者 / 了解赞助福利", 13f, p.textSecondary);
        donateBtn.setGravity(Gravity.CENTER);
        donateBtn.setPadding(0, a.dp(10), 0, a.dp(6));
        donateBtn.setOnClickListener(
                v -> {
                    if (hRef[0] != null) hRef[0].dismiss();
                    MobileAuthorNotice.showDonationSheet(a);
                });
        body.addView(donateBtn, new LinearLayout.LayoutParams(-1, -2));

        hRef[0] =
                MobileBottomSheet.showHandle(
                        a,
                        "赞助者免转存镜像加速",
                        "配置 MMSPON1 密钥后免网盘转存直连拉取 OTA 更新",
                        null,
                        null,
                        body,
                        true);
    }
}
