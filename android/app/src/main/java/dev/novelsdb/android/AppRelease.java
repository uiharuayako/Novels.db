package dev.novelsdb.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record AppRelease(String version) {
    private static final String REPO = "uiharuayako/Novels.db";
    private static final Pattern TAG = Pattern.compile("android-v([0-9]+\\.[0-9]+\\.[0-9]+)");

    private String apkName() {
        return "Novels.db-Android-" + version + ".apk";
    }

    String downloadUrl() {
        return "https://github.com/" + REPO + "/releases/download/android-v" + version + "/" + apkName();
    }

    boolean newerThan(String installed) {
        String[] latest = version.split("\\.");
        String[] current = installed.split("\\.");
        for (int i = 0; i < latest.length; i++) {
            int order = new BigInteger(latest[i]).compareTo(new BigInteger(current[i]));
            if (order != 0) return order > 0;
        }
        return false;
    }

    static AppRelease latest() throws IOException, JSONException {
        // GitHub is independent of the configured library and its session cookies.
        URI url = URI.create("https://api.github.com/repos/" + REPO + "/releases");
        HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("User-Agent", "Novels.db-Android");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try (InputStream input = connection.getInputStream()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            return latest(new JSONArray(bytes.toString("UTF-8")));
        } finally {
            connection.disconnect();
        }
    }

    static AppRelease latest(JSONArray releases) throws IOException, JSONException {
        AppRelease latest = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.getJSONObject(i);
            if (release.getBoolean("draft") || release.getBoolean("prerelease")) continue;
            Matcher tag = TAG.matcher(release.getString("tag_name"));
            if (!tag.matches()) continue;
            AppRelease candidate = new AppRelease(tag.group(1));
            if (latest != null && !candidate.newerThan(latest.version())) continue;
            JSONArray assets = release.getJSONArray("assets");
            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.getJSONObject(j);
                if (candidate.apkName().equals(asset.getString("name")) && "uploaded".equals(asset.getString("state"))) {
                    latest = candidate;
                    break;
                }
            }
        }
        if (latest == null) throw new IOException("No published Android APK on GitHub");
        return latest;
    }
}
