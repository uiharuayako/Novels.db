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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Catalog {
    record SearchPage(List<Map<String, Object>> items, int page, int pageSize, int total,
                      int nextPage, String searchId) {}
    record Directory(String path, String title, List<Map<String, String>> breadcrumbs,
                     List<Map<String, Object>> items, String cursor) {}
    record ShelfBook(String title, String format, String folderName) {
        boolean isFolder() { return "folder".equals(format); }
    }

    private final Instance instance;
    private final Transfers transfers;

    Catalog(Instance instance, Transfers transfers) {
        this.instance = instance;
        this.transfers = transfers;
    }

    Map<String, Object> today(boolean advance) throws IOException, JSONException {
        JSONObject data;
        if (advance) {
            String csrf = transfers.readJson(instance.base.resolve("api/account")).getString("csrf");
            data = transfers.requestJson(instance.base.resolve("api/today/random"), new JSONObject(), csrf);
        } else {
            data = transfers.readJson(instance.base.resolve("api/today"));
        }
        JSONArray raw = data.getJSONArray("items");
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.getJSONObject(i);
            JSONObject sources = row.getJSONObject("sources");
            Map<String, Object> item = new HashMap<>();
            item.put("document", row.getString("document_id"));
            item.put("title", row.getString("title"));
            item.put("format", row.getString("format"));
            item.put("folder", row.getString("folder_name"));
            item.put("query", text(row, "source_query"));
            item.put("primary", row.getString("primary_source"));
            item.put("reads", row.optInt("reads"));
            item.put("random", sources.optInt("random"));
            item.put("search", sources.optInt("search"));
            item.put("leaderboard", sources.optInt("leaderboard"));
            items.add(item);
        }
        Map<String, Object> today = new HashMap<>();
        today.put("canChangeRandom", data.has("random_batch"));
        if (data.has("reader_count")) today.put("readerCount", data.getInt("reader_count"));
        today.put("date", data.getString("date"));
        today.put("notice", data.getString("notice"));
        today.put("items", items);
        return today;
    }

    Map<Library.Origin, ShelfBook> bookshelf() throws IOException, JSONException {
        Map<Library.Origin, ShelfBook> books = new HashMap<>();
        URI endpoint = instance.base.resolve("api/bookshelf");
        String cursor = "";
        Set<String> seen = new HashSet<>();
        int pages = 0;
        do {
            Uri.Builder url = Uri.parse(endpoint.toString()).buildUpon();
            if (!cursor.isEmpty()) url.appendQueryParameter("cursor", cursor);
            JSONObject data = transfers.readJson(URI.create(url.toString()));
            JSONArray items = data.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject row = items.getJSONObject(i);
                String document = row.getString("document_id");
                if (!isDocument(document)) throw new Transfers.Problem("实例返回了无效的书目编号。");
                books.put(new Library.Origin(instance.libraryKey(), document),
                    new ShelfBook(row.getString("title"), row.getString("format"), row.getString("folder_name")));
            }
            cursor = text(data, "next_cursor");
            pages++;
        } while (!cursor.isEmpty() && pages < 100 && seen.add(cursor));
        return books;
    }

    Map<String, Object> searchOptions() throws IOException, JSONException {
        JSONObject data = transfers.readJson(instance.base.resolve("api/search/options"));
        JSONArray dirs = data.getJSONArray("dirs");
        List<String> folders = new ArrayList<>();
        for (int i = 0; i < dirs.length(); i++) folders.add(dirs.getString(i));
        Map<String, Object> options = new HashMap<>();
        options.put("dirs", folders);
        options.put("defaultSort", data.getString("default_sort"));
        options.put("pageSize", data.getInt("page_size"));
        options.put("locked", data.getBoolean("locked"));
        options.put("stem", data.getBoolean("stem"));
        options.put("collapsedups", data.getBoolean("collapsedups"));
        return options;
    }

    Map<String, Object> searchHistory(String cursor) throws IOException, JSONException {
        Uri.Builder url = Uri.parse(instance.base.resolve("api/search/history").toString()).buildUpon();
        if (!cursor.isEmpty()) url.appendQueryParameter("cursor", cursor);
        JSONObject data = transfers.readJson(URI.create(url.toString()));
        JSONArray raw = data.getJSONArray("items");
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.getJSONObject(i);
            JSONObject fields = row.getJSONObject("params");
            Map<String, String> params = new HashMap<>();
            for (var keys = fields.keys(); keys.hasNext();) {
                String key = keys.next();
                params.put(key, fields.getString(key));
            }
            Map<String, Object> item = new HashMap<>();
            item.put("id", row.getString("id"));
            item.put("params", params);
            item.put("total", row.getInt("result_count"));
            item.put("time", row.getLong("completed_at"));
            items.add(item);
        }
        Map<String, Object> page = new HashMap<>();
        page.put("items", items);
        page.put("enabled", data.getBoolean("enabled"));
        page.put("cursor", text(data, "next_cursor"));
        return page;
    }

    SearchPage search(Map<String, String> params, int page, String searchId) throws IOException, JSONException {
        URI endpoint = instance.base.resolve("api/search");
        JSONObject data;
        // A new search records history. Browsing back to page one is still a GET,
        // including when history is paused and the server returns an empty ID.
        if (searchId == null) {
            String csrf = transfers.readJson(instance.base.resolve("api/account")).getString("csrf");
            data = transfers.requestJson(endpoint, new JSONObject(params), csrf);
        } else {
            Uri.Builder builder = Uri.parse(endpoint.toString()).buildUpon();
            params.forEach(builder::appendQueryParameter);
            URI url = URI.create(builder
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
            String path = text(row, "folder_path");
            item.put("folder", path.isEmpty() ? text(row, "folder") : path);
            item.put("modified", text(row, "modified"));
            item.put("author", text(row, "author"));
            item.put("snippet", text(row, "snippet"));
            item.put("document", text(row, "document_id"));
            item.put("preview", text(row, "preview_url"));
            items.add(item);
        }
        return new SearchPage(items, data.getInt("page"), data.optInt("page_size", 0),
            data.optInt("total", -1), data.optInt("next_page", 0), text(data, "search_id"));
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
