package dev.novelsdb.android;

import android.net.Uri;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Transfers {
    private static final Pattern EXTENDED_NAME = Pattern.compile(
        "(?:^|;)\\s*filename\\*=UTF-8'[^']*'([^;]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADER_NAME = Pattern.compile(
        "(?:^|;)\\s*filename\\s*=\\s*(?:\"([^\"]*)\"|([^;]*))", Pattern.CASE_INSENSITIVE);

    record Source(URI url, String name, long size, Library.Origin origin, Library.Folder folder) {
        Source(URI url, String name, long size) { this(url, name, size, null, null); }
    }
    record Choice(String label, Source source) {}
    record ShelfFolder(List<Choice> files, boolean truncated) {}
    record SiblingPage(List<Source> items, String before, String after) {}

    // Only these exception messages are safe to show. Network errors can contain signed URLs.
    static final class Problem extends IOException {
        final int status;

        Problem(String message) { this(0, message); }

        Problem(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final Instance instance;
    private final Library library;
    private final String userAgent;

    Transfers(Instance instance, Library library, String userAgent) {
        this.instance = instance;
        this.library = library;
        this.userAgent = userAgent;
    }

    List<Choice> readerChoices(URI page, boolean folder) throws IOException, JSONException {
        String route = instance.route(page);
        String api;
        if (route.equals("/reader")) api = "api/reader";
        else if (route.matches("/s/[A-Za-z0-9_-]{64}")) api = route.substring(1) + "/api";
        else throw new Problem("请在实例内打开阅读页。");

        Uri.Builder endpoint = Uri.parse(instance.base.resolve(api + (folder ? "/folder" : "/book"))
            .toString()).buildUpon().encodedQuery(page.getRawQuery());
        if (Uri.parse(page.toString()).getQueryParameter("resnum") == null) {
            endpoint.appendQueryParameter("resnum", "0");
        }
        JSONObject payload = readManifest(endpoint.build());
        List<Choice> choices = new ArrayList<>();
        if (folder) {
            JSONArray items = payload.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) choices.add(choice(items.getJSONObject(i)));
        } else {
            choices.add(choice(payload.getJSONObject("book")));
        }
        return choices;
    }

    Library.Book recoverFolder(Library.Book book) throws IOException, JSONException {
        URI page = Catalog.readerPage(instance, book.origin.document());
        Source source = readerChoices(page, false).get(0).source();
        return source == null ? book : library.rememberFolder(book, source.folder());
    }

    ShelfFolder shelfFolder(String document) throws IOException, JSONException {
        JSONObject data = readJson(instance.base.resolve("api/reader/folder?resume=0&folder_id=" + document));
        String root = data.getString("root");
        String prefix = root.endsWith("/") ? root : root + "/";
        JSONArray items = data.getJSONArray("items");
        List<Choice> files = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            Source source = choice(item).source();
            if (source == null) continue;
            String path = item.getString("path");
            files.add(new Choice(path.startsWith(prefix) ? path.substring(prefix.length()) : source.name(), source));
        }
        if (files.isEmpty()) throw new Problem("文件夹里没有可下载的书目。");
        files.sort(Comparator.comparing(Choice::label, Library.filenameOrder()));
        return new ShelfFolder(files, data.optBoolean("truncated"));
    }

    SiblingPage siblings(Library.Book book, String before, String after) throws IOException, JSONException {
        String page = before != null ? "&before_id=" + before : after != null ? "&after_id=" + after : "";
        return readSiblings(book, "siblings", page);
    }

    private SiblingPage readSiblings(Library.Book book, String scope, String page) throws IOException, JSONException {
        String document = book.origin.document();
        if (!Catalog.isDocument(document) || !instance.libraryKey().equals(book.origin.instance())) {
            throw new Problem("无法在此实例定位当前书目。");
        }
        JSONObject data = readJson(instance.base.resolve("api/reader/folder?resume=0&document_id=" + document
            + "&scope=" + scope + page));
        JSONArray items = data.getJSONArray("items");
        Source current = null;
        List<Source> siblings = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            Source source = choice(items.getJSONObject(i)).source();
            if (source == null || source.folder() == null) continue;
            if (document.equals(source.origin().document())) current = source;
            siblings.add(source);
        }
        if (page.isEmpty() && current == null) throw new Problem("无法在实例目录中定位当前书目。");
        if (current != null) library.rememberFolder(book, current.folder());
        Library.Folder folder = current != null ? current.folder() : library.get(book.id).folder;
        if (data.optBoolean("truncated")) throw new Problem("实例目录清单不完整。");
        siblings.removeIf(source -> !source.folder().equals(folder));
        if (siblings.isEmpty()) throw new Problem("目录已变化，请重新打开书目。");
        if (!scope.equals(data.optString("scope"))) {
            // Older servers ignore scope and return a recursive, unpaged list.
            siblings.sort(Comparator.comparing(Source::name, Library.filenameOrder())
                .thenComparing(source -> source.origin().document()));
            return new SiblingPage(siblings, null, null);
        }
        return new SiblingPage(siblings,
            data.optBoolean("hasPrevious") ? siblings.get(0).origin().document() : null,
            data.optBoolean("hasNext") ? siblings.get(siblings.size() - 1).origin().document() : null);
    }

    Source following(Library.Book book) throws IOException, JSONException {
        List<Source> siblings = readSiblings(book, "next", "").items();
        for (int i = 0; i + 1 < siblings.size(); i++) {
            if (book.origin.equals(siblings.get(i).origin())) return siblings.get(i + 1);
        }
        return null;
    }

    private JSONObject readManifest(Uri endpoint) throws IOException, JSONException {
        return readJson(URI.create(endpoint.toString()));
    }

    JSONObject readJson(URI endpoint) throws IOException, JSONException {
        return requestJson(endpoint, null, null);
    }

    void recordReadingOpen(String documentId, String readId, String csrf) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("document_id", documentId).put("read_id", readId);
        requestJson(instance.base.resolve("api/leaderboard/open"), body, csrf);
    }

    JSONObject requestJson(URI endpoint, JSONObject body, String csrf) throws IOException, JSONException {
        HttpURLConnection response = open(endpoint);
        try {
            response.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                response.setRequestMethod("POST");
                response.setRequestProperty("Content-Type", "application/json");
                response.setRequestProperty("X-CSRF-Token", csrf);
                response.setFixedLengthStreamingMode(data.length);
                response.setDoOutput(true);
                try (OutputStream stream = response.getOutputStream()) {
                    stream.write(data);
                }
            }
            checkStatus(response);
            if (!"application/json".equals(mediaType(response))) throw new Problem("实例未返回有效数据。");
            try (InputStream stream = response.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = stream.read(buffer)) != -1;) bytes.write(buffer, 0, count);
                return new JSONObject(bytes.toString("UTF-8"));
            }
        } finally {
            response.disconnect();
        }
    }

    private Choice choice(JSONObject item) throws JSONException, IOException {
        String name = safeName(item.getString("name"));
        if (item.optBoolean("readOnlyPreview")) return new Choice(name, null);
        URI url = instance.base.resolve(item.getString("url"));
        long size = item.getLong("size");
        if (!instance.route(url).matches("/api/reader/file/[^/]+") || size < 0) {
            throw new Problem("实例未返回有效的原件地址。");
        }
        String path = item.optString("relativePath", item.optString("path"));
        // Folder manifests can have relative paths, while book metadata may have absolute server paths.
        String label = !path.isEmpty() && !path.startsWith("/") && !path.contains(":") ? path : name;
        String document = item.optString("documentId");
        Library.Origin origin = document.matches("[a-f0-9]{32}") ? new Library.Origin(instance.libraryKey(), document) : null;
        Library.Folder folder = origin == null ? null : Library.Folder.fromFile(origin.instance(), item.optString("path"));
        return new Choice(label, new Source(url, name, size, origin, folder));
    }

    private Source searchedPdf(URI download, String resultIndex) throws IOException {
        Uri.Builder endpoint = Uri.parse(instance.base.resolve("api/reader/book").toString()).buildUpon();
        String raw = download.getRawQuery();
        if (raw != null) {
            List<String> parameters = new ArrayList<>();
            for (String parameter : raw.split("&")) {
                String name = Uri.decode(parameter.split("=", 2)[0]);
                // Reuse the search query with the index from the download path.
                if (!name.equals("resnum") && !name.equals("document_id")) parameters.add(parameter);
            }
            if (!parameters.isEmpty()) endpoint.encodedQuery(String.join("&", parameters));
        }
        endpoint.appendQueryParameter("resnum", resultIndex);
        try {
            JSONObject item = readManifest(endpoint.build()).getJSONObject("book");
            Source original = choice(item).source();
            if (original == null || !"pdf".equals(item.optString("format"))) {
                throw new Problem("实例未返回 PDF 原件信息。");
            }
            return original;
        } catch (JSONException error) {
            throw new Problem("实例未返回有效的 PDF 原件信息。");
        }
    }

    Library.Book save(Source source) throws IOException {
        Library.Book existing = library.find(source.origin());
        if (existing != null) return library.rememberFolder(existing, source.folder());
        HttpURLConnection response = open(source.url());
        boolean pdf = false;
        try {
            int status = response.getResponseCode();
            String route = instance.route(source.url());
            if (status == 303 && route.matches("/download/\\d+")) {
                String location = response.getHeaderField("Location");
                URI redirected = location == null ? source.url() : source.url().resolve(location);
                if (instance.route(redirected).matches("/staticdoc/[^/]+")) {
                    response.disconnect();
                    source = searchedPdf(source.url(), route.substring("/download/".length()));
                    response = open(redirected);
                    pdf = true;
                }
            }
            checkStatus(response);
            String mime = mediaType(response);
            String name = source.name();
            if (pdf) {
                if (!"application/pdf".equals(mime)) throw new Problem("实例未返回 PDF 文件。");
            } else if (name == null) {
                String disposition = response.getHeaderField("Content-Disposition");
                if (disposition == null || !disposition.toLowerCase(Locale.ROOT).matches("attachment(\\s*;.*)?")) {
                    throw new Problem("实例未返回可下载的附件。");
                }
                name = filename(disposition);
            }
            if (source.name() != null && ("text/html".equals(mime) || "application/xhtml+xml".equals(mime))
                    && !Library.extension(name).matches("html?|xhtml|mhtml|mht")) {
                throw new Problem("实例返回了网页，请确认登录状态。");
            }
            long length = response.getHeaderFieldLong("Content-Length", -1);
            if (source.size() >= 0 && length >= 0 && source.size() != length) {
                throw new Problem("文件大小已变化，请重新打开阅读页后下载。");
            }
            try (InputStream body = response.getInputStream()) {
                return library.add(safeName(name), Library.mimeFor(name, mime), body,
                    source.size() >= 0 ? source.size() : length, source.origin(), source.folder());
            }
        } finally {
            response.disconnect();
        }
    }

    HttpURLConnection open(URI url) throws IOException {
        if (!instance.sameOrigin(url) || instance.route(url).isEmpty()) {
            throw new Problem("已阻止下载非当前实例的地址。");
        }
        HttpURLConnection response = (HttpURLConnection) url.toURL().openConnection();
        response.setInstanceFollowRedirects(false);
        response.setConnectTimeout(15000);
        response.setReadTimeout(30000);
        response.setRequestProperty("User-Agent", userAgent);
        response.setRequestProperty("Accept-Encoding", "identity");
        String cookie = CookieManager.getInstance().getCookie(url.toString());
        if (cookie != null) response.setRequestProperty("Cookie", cookie);
        return response;
    }

    static void checkStatus(HttpURLConnection response) throws IOException {
        int status = response.getResponseCode();
        if (status == 200) return;
        if (status == 401 || (status >= 300 && status < 400)) {
            throw new Problem(status, "服务器要求登录或重定向了请求，请返回实例确认会话。");
        }
        if (status == 403) throw new Problem(status, "没有下载权限或文件链接已失效，请重新打开文档。");
        throw new Problem(status, "实例请求失败（HTTP " + status + "）。");
    }

    private static String mediaType(HttpURLConnection response) {
        String header = response.getContentType();
        return header == null ? null : header.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static String filename(String disposition) throws IOException {
        Matcher extended = EXTENDED_NAME.matcher(disposition);
        if (extended.find()) {
            return URLDecoder.decode(extended.group(1).trim().replace("+", "%2B"), "UTF-8");
        }
        Matcher plain = HEADER_NAME.matcher(disposition);
        if (!plain.find()) throw new Problem("服务器未提供附件文件名。");
        String name = plain.group(1) != null ? plain.group(1) : plain.group(2).trim();
        if (StandardCharsets.ISO_8859_1.newEncoder().canEncode(name)) {
            try {
                // Some deployments send UTF-8 inside the legacy quoted filename field.
                return StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(name.getBytes(StandardCharsets.ISO_8859_1))).toString();
            } catch (CharacterCodingException error) {
                return name;
            }
        }
        return name;
    }

    private static String safeName(String name) {
        String cleaned = name.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
        return cleaned.isEmpty() || cleaned.equals(".") || cleaned.equals("..") ? "document" : cleaned;
    }
}
