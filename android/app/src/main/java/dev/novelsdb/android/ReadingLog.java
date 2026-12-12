package dev.novelsdb.android;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class ReadingLog {
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable checkpoint = () -> saveElapsed(true);
    private long started = -1;

    ReadingLog(SharedPreferences prefs) { this.prefs = prefs; }

    void opened(Library.Book book) {
        SharedPreferences.Editor update = prefs.edit().putLong("reading_opens_total", total() + 1);
        // Online-only documents have no local original to reopen in History.
        if (book != null) {
            update.putLong("opened:" + book.id, System.currentTimeMillis())
                .putLong("opens:" + book.id, count(book) + 1);
        }
        update.apply();
    }

    long durationMillis() { return prefs.getLong("reading_duration_ms", 0); }

    void setActive(boolean active) {
        if (active == (started >= 0)) return;
        if (active) {
            started = SystemClock.uptimeMillis();
            handler.postDelayed(checkpoint, 60_000);
        } else {
            handler.removeCallbacks(checkpoint);
            saveElapsed(false);
        }
    }

    private void saveElapsed(boolean keepReading) {
        long now = SystemClock.uptimeMillis();
        prefs.edit().putLong("reading_duration_ms", durationMillis() + (now - started)).apply();
        started = keepReading ? now : -1;
        if (keepReading) handler.postDelayed(checkpoint, 60_000);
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
