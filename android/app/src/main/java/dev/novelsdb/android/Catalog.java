package dev.novelsdb.android;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Catalog {
    record SearchPage(List<Map<String, Object>> items, int nextPage, String searchId) {}
    record Directory(String path, String title, List<Map<String, String>> breadcrumbs,
                     List<Map<String, Object>> items, String cursor) {}

    private final Instance instance;
    private final Transfers transfers;

    Catalog(Instance instance, Transfers transfers) {
        this.instance = instance;
        this.transfers = transfers;
    }

    SearchPage search(String query, int page, String searchId) throws IOException, JSONException {
        URI endpoint = instance.base.resolve("api/search");
        JSONObject data;
        if (page == 1) {
            String csrf = transfers.readJson(instance.base.resolve("api/account")).getString("csrf");
            data = transfers.requestJson(endpoint, new JSONObject().put("query", query), csrf);
        } else {
            URI url = URI.create(Uri.parse(endpoint.toString()).buildUpon()
                .appendQueryParameter("query", query)
                .appendQueryParameter("page", Integer.toString(page))
                .appendQueryParameter("search_id", searchId).build().toString());
            data = transfers.readJson(url);
        }
        JSONArray raw = data.getJSONArray("items");
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.getJSONObject(i);
            Map<String, Object> item = new HashMap<>();
            item.put("key", page + ":" + i);
            item.put("title", row.getString("title"));
            item.put("format", text(row, "format"));
            item.put("snippet", text(row, "snippet"));
            item.put("document", text(row, "document_id"));
            item.put("preview", text(row, "preview_url"));
            items.add(item);
        }
        return new SearchPage(items, data.optInt("next_page", 0), text(data, "search_id"));
    }

    Directory list(String path, String cursor) throws IOException, JSONException {
        Uri.Builder builder = Uri.parse(instance.base.resolve("api/files").toString()).buildUpon();
        if (!path.isEmpty()) builder.appendQueryParameter("path", path);
        if (!cursor.isEmpty()) builder.appendQueryParameter("cursor", cursor);
        JSONObject data = transfers.readJson(URI.create(builder.build().toString()));
        JSONArray raw = data.getJSONArray("items");
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.getJSONObject(i);
            Map<String, Object> item = new HashMap<>();
            item.put("name", row.getString("name"));
            item.put("path", text(row, "path"));
            item.put("kind", row.getString("kind"));
            item.put("format", text(row, "format"));
            item.put("supported", row.optBoolean("supported"));
            item.put("unavailable", text(row, "unavailable_reason"));
            items.add(item);
        }
        JSONArray crumbData = data.getJSONArray("breadcrumbs");
        List<Map<String, String>> breadcrumbs = new ArrayList<>();
        for (int i = 0; i < crumbData.length(); i++) {
            JSONObject crumb = crumbData.getJSONObject(i);
            Map<String, String> row = new HashMap<>();
            row.put("name", crumb.getString("name"));
            row.put("path", crumb.getString("path"));
            breadcrumbs.add(row);
        }
        return new Directory(data.getString("path"), data.getString("title"), breadcrumbs, items, text(data, "next_cursor"));
    }

    URI openFile(String path) throws IOException {
        URI endpoint = URI.create(Uri.parse(instance.base.resolve("files/open").toString()).buildUpon()
            .appendQueryParameter("path", path).build().toString());
        HttpURLConnection response = transfers.open(endpoint);
        try {
            response.setRequestProperty("Accept", "application/json");
            int status = response.getResponseCode();
            if (status != 303) {
                Transfers.checkStatus(response);
                throw new Transfers.Problem("实例未返回可用的阅读地址。");
            }
            String location = response.getHeaderField("Location");
            URI page = location == null ? endpoint : endpoint.resolve(location);
            String document = Uri.parse(page.toString()).getQueryParameter("document_id");
            if (!instance.route(page).equals("/reader") || !isDocument(document)) {
                throw new Transfers.Problem("实例未返回可用的阅读地址。");
            }
            return readerPage(instance, document);
        } finally {
            response.disconnect();
        }
    }

    static URI readerPage(Instance instance, String document) {
        if (!isDocument(document)) throw new IllegalArgumentException("无效的书目编号。");
        return instance.base.resolve("reader?document_id=" + document);
    }

    static boolean isDocument(String document) {
        return document != null && document.matches("[a-f0-9]{32}");
    }

    private static String text(JSONObject object, String key) {
        return object.isNull(key) ? "" : object.optString(key);
    }
}
