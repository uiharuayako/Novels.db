package dev.novelsdb.android;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class ReadingLog {
    private final SharedPreferences prefs;

    ReadingLog(SharedPreferences prefs) { this.prefs = prefs; }

    void opened(Library.Book book) {
        prefs.edit()
            .putLong("opened:" + book.id, System.currentTimeMillis())
            .putLong("opens:" + book.id, count(book) + 1)
            .putLong("reading_opens_total", total() + 1)
            .apply();
    }

    void remove(Library.Book book) {
        prefs.edit().remove("opened:" + book.id).remove("opens:" + book.id).apply();
    }

    long total() { return prefs.getLong("reading_opens_total", 0); }

    long count(Library.Book book) { return prefs.getLong("opens:" + book.id, 0); }

    long lastOpened(Library.Book book) { return prefs.getLong("opened:" + book.id, 0); }

    List<Library.Book> recent(List<Library.Book> books) {
        List<Library.Book> history = new ArrayList<>();
        for (Library.Book book : books) {
            if (lastOpened(book) != 0) history.add(book);
        }
        history.sort(Comparator.comparingLong(this::lastOpened).reversed());
        return history;
    }
}
