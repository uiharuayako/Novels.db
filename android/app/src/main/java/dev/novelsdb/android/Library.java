package dev.novelsdb.android;

import android.content.Context;
import android.icu.text.Collator;
import android.icu.text.RuleBasedCollator;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class Library {
    private static final Object ADD_LOCK = new Object();
    private final File root;

    Library(Context context) {
        root = new File(context.getFilesDir(), "library");
    }

    record Origin(String instance, String document) {}

    record Folder(String instance, String path) {
        static Folder fromFile(String instance, String path) {
            int separator = path.lastIndexOf('/');
            return separator < 0 ? null : new Folder(instance, path.substring(0, Math.max(1, separator)));
        }

        String name() { return path.equals("/") ? path : path.substring(path.lastIndexOf('/') + 1); }
    }

    static Comparator<String> filenameOrder() {
        RuleBasedCollator collator = (RuleBasedCollator) Collator.getInstance(Locale.ROOT);
        collator.setNumericCollation(true);
        Comparator<String> order = collator::compare;
        return order.thenComparing(Comparator.naturalOrder());
    }

    static Comparator<Book> bookOrder() {
        return Comparator.comparing((Book book) -> book.name, filenameOrder())
            .thenComparing(book -> book.origin == null ? book.id : book.origin.document());
    }

    static final class Book {
        final String id;
        final String name;
        final String mime;
        final File file;
        final Origin origin;
        final Folder folder;

        Book(String id, String name, String mime, File file, Origin origin, Folder folder) {
            this.id = id;
            this.name = name;
            this.mime = mime;
            this.file = file;
            this.origin = origin;
            this.folder = folder;
        }

        Uri uri(Context context) {
            return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".books")
                .appendPath(id).appendPath(name).build();
        }

        boolean isText() {
            String extension = extension(name);
            return extension.equals("txt") || extension.equals("md") || extension.equals("markdown")
                || (extension.isEmpty() && "text/plain".equals(mime));
        }
    }

    Book find(Origin origin) throws IOException {
        if (origin == null) return null;
        for (Book book : list()) {
            if (origin.equals(book.origin)) return book;
        }
        return null;
    }

    Book next(Book current) throws IOException {
        if (current.folder == null) return null;
        Comparator<Book> order = bookOrder();
        return list().stream()
            .filter(book -> current.folder.equals(book.folder) && order.compare(book, current) > 0)
            .min(order).orElse(null);
    }

    Book add(String name, String mime, InputStream input, long expected, Origin origin, Folder folder)
            throws IOException {
        synchronized (ADD_LOCK) {
            Book existing = find(origin);
            if (existing != null) return rememberFolder(existing, folder);
            return store(name, mime, input, expected, origin, folder);
        }
    }

    private Book store(String name, String mime, InputStream input, long expected, Origin origin, Folder folder)
            throws IOException {
        String id = UUID.randomUUID().toString();
        File staging = new File(root, "." + id + ".part");
        File destination = new File(root, id);
        Files.createDirectories(staging.toPath());
        File payload = new File(staging, "content");
        File info = new File(staging, "info.json");
        try {
            long length = Files.copy(input, payload.toPath());
            if (expected >= 0 && expected != length) throw new IOException("文件传输不完整。");
            Book book = new Book(id, name, mime, new File(destination, "content"), origin, folder);
            writeInfo(info, book);
            // Only complete downloads become visible in the shelf.
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE);
            return book;
        } finally {
            if (staging.isDirectory()) {
                payload.delete();
                info.delete();
                staging.delete();
            }
        }
    }

    Book rememberFolder(Book book, Folder folder) throws IOException {
        if (folder == null || folder.equals(book.folder)) return book;
        synchronized (ADD_LOCK) {
            File entry = book.file.getParentFile();
            File staged = new File(entry, "info.part");
            Book updated = new Book(book.id, book.name, book.mime, book.file, book.origin, folder);
            try {
                writeInfo(staged, updated);
                Files.move(staged.toPath(), new File(entry, "info.json").toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(staged.toPath());
            }
            return updated;
        }
    }

    private static void writeInfo(File info, Book book) throws IOException {
        try {
            JSONObject metadata = new JSONObject();
            metadata.put("name", book.name);
            metadata.put("mime", book.mime);
            if (book.origin != null) {
                metadata.put("instance", book.origin.instance());
                metadata.put("document_id", book.origin.document());
            }
            if (book.folder != null) metadata.put("folder_path", book.folder.path());
            Files.write(info.toPath(), metadata.toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException error) {
            throw new IOException("无法保存书目信息。", error);
        }
    }

    List<Book> list() throws IOException {
        List<Book> books = new ArrayList<>();
        File[] entries = root.listFiles();
        if (entries == null) return books;
        for (File entry : entries) {
            if (!entry.getName().startsWith(".")) books.add(get(entry.getName()));
        }
        books.sort(Comparator.comparingLong((Book book) -> book.file.lastModified()).reversed());
        return books;
    }

    void clearInterruptedDownloads() throws IOException {
        File[] entries = root.listFiles((dir, name) -> name.startsWith(".") && name.endsWith(".part"));
        if (entries == null) return;
        for (File entry : entries) deleteStaging(entry);
    }

    Book get(String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new FileNotFoundException("无效的书目编号。");
        }
        File entry = new File(root, id);
        File payload = new File(entry, "content");
        if (!payload.isFile()) throw new FileNotFoundException("文件已移除。");
        try {
            byte[] data = Files.readAllBytes(new File(entry, "info.json").toPath());
            JSONObject metadata = new JSONObject(new String(data, StandardCharsets.UTF_8));
            String instance = metadata.optString("instance");
            String document = metadata.optString("document_id");
            Origin origin = instance.isEmpty() || document.isEmpty() ? null : new Origin(instance, document);
            String folderPath = metadata.optString("folder_path");
            Folder folder = origin == null || folderPath.isEmpty() ? null : new Folder(instance, folderPath);
            return new Book(id, metadata.getString("name"), metadata.getString("mime"), payload, origin, folder);
        } catch (JSONException error) {
            throw new IOException("无法读取书目信息。", error);
        }
    }

    void delete(Book book) throws IOException {
        synchronized (ADD_LOCK) {
            File entry = book.file.getParentFile();
            File retired = new File(root, "." + book.id + ".part");
            Files.move(entry.toPath(), retired.toPath(), StandardCopyOption.ATOMIC_MOVE);
            deleteStaging(retired);
        }
    }

    private static void deleteStaging(File entry) throws IOException {
        Files.deleteIfExists(new File(entry, "content").toPath());
        Files.deleteIfExists(new File(entry, "info.json").toPath());
        Files.deleteIfExists(new File(entry, "info.part").toPath());
        Files.deleteIfExists(entry.toPath());
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static String mimeFor(String name, String header) {
        String extension = extension(name);
        if (extension.equals("epub")) return "application/epub+zip";
        if (extension.equals("md") || extension.equals("markdown")) return "text/markdown";
        if (header != null && !header.equals("application/octet-stream")) return header;
        String known = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return known == null ? "application/octet-stream" : known;
    }
}
