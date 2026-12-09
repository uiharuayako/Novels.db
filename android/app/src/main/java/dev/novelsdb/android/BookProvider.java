package dev.novelsdb.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

public final class BookProvider extends ContentProvider {
    private Library library;

    @Override public boolean onCreate() {
        library = new Library(getContext());
        return true;
    }

    private Library.Book book(Uri uri) throws FileNotFoundException {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2) throw new FileNotFoundException();
        try {
            Library.Book book = library.get(parts.get(0));
            if (!book.name.equals(parts.get(1))) throw new FileNotFoundException();
            return book;
        } catch (IOException error) {
            throw new FileNotFoundException(error.getMessage());
        }
    }

    @Override public String getType(Uri uri) {
        try {
            return book(uri).mime;
        } catch (FileNotFoundException error) {
            return null;
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String[] columns = projection == null ? new String[] {
            OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE
        } : projection;
        MatrixCursor cursor = new MatrixCursor(columns);
        try {
            Library.Book book = book(uri);
            MatrixCursor.RowBuilder row = cursor.newRow();
            for (String column : columns) {
                row.add(switch (column) {
                    case OpenableColumns.DISPLAY_NAME -> book.name;
                    case OpenableColumns.SIZE -> book.file.length();
                    default -> null;
                });
            }
        } catch (FileNotFoundException error) {
            // Openable providers report absent documents as an empty cursor.
        }
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只允许读取。");
        return ParcelFileDescriptor.open(book(uri).file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
