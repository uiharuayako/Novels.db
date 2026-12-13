package dev.novelsdb.android;

import android.util.Log;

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
    private static final String RELEASES = "https://github.com/" + REPO + "/releases/";
    private static final Pattern TAG = Pattern.compile("android-v([0-9]+\\.[0-9]+\\.[0-9]+)");

    private String apkName() {
        return "Novels.db-Android-" + version + ".apk";
    }

    String downloadUrl() {
        return RELEASES + "download/android-v" + version + "/" + apkName();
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

    private static HttpURLConnection open(String url) throws IOException {
        // GitHub is independent of the configured library and its session cookies.
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("User-Agent", "Novels.db-Android");
        return connection;
    }

    static AppRelease latest() throws IOException, JSONException {
        HttpURLConnection connection = open("https://api.github.com/repos/" + REPO + "/releases");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int status = connection.getResponseCode();
            if (status == 429 || (status == 403 && "0".equals(connection.getHeaderField("X-RateLimit-Remaining")))) {
                Log.i("NovelsUpdates", "GitHub API rate limited, checking the latest release link");
                return latestFromLink();
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
                return latest(new JSONArray(bytes.toString("UTF-8")));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static AppRelease latestFromLink() throws IOException {
        String page = redirect(RELEASES + "latest");
        String prefix = RELEASES + "tag/";
        if (!page.startsWith(prefix)) throw new IOException("Unexpected GitHub release page");
        Matcher tag = TAG.matcher(page.substring(prefix.length()));
        if (!tag.matches()) throw new IOException("Latest release is not an Android build");
        AppRelease release = new AppRelease(tag.group(1));
        // Confirm the exact APK exists without following the redirect to the binary.
        redirect(release.downloadUrl());
        return release;
    }

    private static String redirect(String url) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            connection.setRequestMethod("HEAD");
            connection.setInstanceFollowRedirects(false);
            int status = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (status != HttpURLConnection.HTTP_MOVED_TEMP || location == null) {
                throw new IOException("Expected a GitHub release redirect, got HTTP " + status);
            }
            return location;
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
