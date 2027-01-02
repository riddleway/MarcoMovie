// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.marcomovie;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Edition-bound metadata shared by the Android updater and offline behavior checks. */
class UpdateRelease {
    static final class PanShare {
        final String provider;
        final String shareUrl;
        final String passcode;
        final String archive;
        final String entry;

        PanShare(String provider, String shareUrl, String passcode, String archive, String entry) {
            this.provider = provider;
            this.shareUrl = shareUrl;
            this.passcode = passcode == null ? "" : passcode;
            this.archive = archive == null || archive.isEmpty() ? "zip" : archive;
            this.entry = entry;
        }
    }

    final int code, minSdk;
    final long size;
    final String version, url, sha, notes;
    final boolean preview;
    final String[] downloads;
    final String sponsorUrl;
    final List<PanShare> panShares;

    boolean hasPanProvider(String provider) {
        if (provider == null || provider.isEmpty()) return false;
        for (PanShare s : panShares) {
            if (provider.equalsIgnoreCase(s.provider)) return true;
        }
        return false;
    }

    UpdateRelease(JSONObject data, String channel, boolean mobile) throws Exception {
        if (data.getInt("schema") != 1) throw new IOException("Unsupported feed");
        boolean dedicated = data.has("platform");
        if (dedicated && !UpdatePolicy.platform(mobile).equals(data.getString("platform")))
            throw new IOException("更新信息与安装版本不匹配");
        // Legacy feeds contain TV metadata at the root. A phone MUST have its own
        // mobile artifact; absence is not permission to use the TV package.
        JSONObject artifact = !dedicated && mobile ? data.getJSONObject("mobile") : data;
        code =
                artifact.has("versionCode")
                        ? artifact.getInt("versionCode")
                        : data.getInt("versionCode");
        version =
                artifact.has("versionName")
                        ? artifact.getString("versionName")
                        : data.getString("versionName");
        minSdk = artifact.has("minSdk") ? artifact.getInt("minSdk") : data.getInt("minSdk");
        size = artifact.getLong("size");
        url = artifact.getString("url");
        sha = artifact.getString("sha256");
        preview =
                artifact.has("prerelease")
                        ? artifact.getBoolean("prerelease")
                        : data.getBoolean("prerelease");
        notes = artifact.optString("notes", data.optString("notes", ""));
        UpdatePolicy.validate(code, version, minSdk, size, sha, url, preview, channel, mobile);
        downloads =
                UpdatePolicy.downloads(version, mobile, url, artifact.optString("githubUrl", ""));
        if (notes.length() > 8000) throw new IOException("Notes too long");

        String rawSponsor = artifact.optString("sponsorUrl", "").trim();
        if (!rawSponsor.isEmpty()) {
            if (!UpdatePolicy.sponsorUrl(rawSponsor, version, mobile)) {
                throw new IllegalArgumentException("Invalid sponsorUrl for edition");
            }
            sponsorUrl = rawSponsor;
        } else {
            sponsorUrl = "";
        }

        String defaultEntry = "MarcoMovie-" + version + "-" + UpdatePolicy.platform(mobile) + ".apk";
        List<PanShare> parsedShares = new ArrayList<>();
        JSONArray rawShares = artifact.optJSONArray("panShares");
        if (rawShares != null) {
            for (int i = 0; i < rawShares.length(); i++) {
                JSONObject item = rawShares.optJSONObject(i);
                if (item == null) continue;
                String prov = item.optString("provider", "").trim().toLowerCase(Locale.ROOT);
                String sUrl = item.optString("shareUrl", "").trim();
                String pwd = item.optString("passcode", "").trim();
                String arch = item.optString("archive", "zip").trim().toLowerCase(Locale.ROOT);
                String entry = item.optString("entry", defaultEntry).trim();
                if (!UpdatePolicy.panShareUrl(prov, sUrl)) continue;
                if (!"zip".equals(arch) && !"apk".equals(arch)) continue;
                if (entry.isEmpty()
                        || !entry.endsWith(".apk")
                        || entry.contains("/")
                        || entry.contains("\\")
                        || entry.contains("..")) continue;
                if (!pwd.isEmpty() && !pwd.matches("[A-Za-z0-9]{4,8}")) continue;
                parsedShares.add(new PanShare(prov, sUrl, pwd, arch, entry));
            }
        }
        panShares = Collections.unmodifiableList(parsedShares);
    }
}
