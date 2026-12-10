package dev.novelsdb.android;

import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.widget.TextView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

final class TextPages {
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    static String read(Library.Book book) throws IOException {
        if (book.file.length() > MAX_BYTES) {
            throw new Transfers.Problem("此文档超过 32 MiB，请用其他阅读器打开。");
        }
        byte[] bytes = Files.readAllBytes(book.file.toPath());
        if (bytes.length >= 2 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE) {
            return decode(bytes, 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF) {
            return decode(bytes, 2, StandardCharsets.UTF_16BE);
        }
        if (bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB
                && bytes[2] == (byte) 0xBF) {
            return decode(bytes, 3, StandardCharsets.UTF_8);
        }
        try {
            return decode(bytes, 0, StandardCharsets.UTF_8);
        } catch (CharacterCodingException invalidUtf8) {
            return decode(bytes, 0, Charset.forName("GB18030"));
        }
    }

    private static String decode(byte[] source, int offset, Charset charset) throws CharacterCodingException {
        return charset.newDecoder().decode(ByteBuffer.wrap(source, offset, source.length - offset))
            .toString().replace("\r\n", "\n").replace('\r', '\n');
    }

    // Keep a per-layout index of page starts. The persistent position is a text offset, so it
    // can be mapped to the enclosing page after a rotation or a change in system text size.
    private final String text;
    private final List<Integer> starts = new ArrayList<>();
    private int page;
    private int width;
    private int height;

    TextPages(String text) {
        this.text = text;
        starts.add(0);
    }

    void measure(TextView view, int position) {
        int availableWidth = view.getWidth() - view.getPaddingLeft() - view.getPaddingRight();
        int availableHeight = view.getHeight() - view.getPaddingTop() - view.getPaddingBottom();
        if (availableWidth <= 0 || availableHeight <= 0
                || (width == availableWidth && height == availableHeight)) return;
        width = availableWidth;
        height = availableHeight;
        starts.clear();
        starts.add(0);
        page = 0;
        while (end(page, view) <= position && end(page, view) < text.length()) page++;
    }

    private int end(int index, TextView view) {
        if (index + 1 < starts.size()) return starts.get(index + 1);
        int start = starts.get(index);
        if (width <= 0 || height <= 0 || start >= text.length()) return text.length();
        int limit = start + Math.min(text.length() - start, 4096);
        for (;;) {
            if (limit < text.length() && Character.isLowSurrogate(text.charAt(limit))) limit++;
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, start, limit, view.getPaint(), width)
                .setIncludePad(false)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setLineSpacing(view.getLineSpacingExtra(), view.getLineSpacingMultiplier());
            if (Build.VERSION.SDK_INT >= 28) {
                builder.setUseLineSpacingFromFallbacks(view.isFallbackLineSpacing());
            }
            StaticLayout layout = builder.build();
            int lines = layout.getLineCount();
            int outside = layout.getLineForVertical(height);
            if (layout.getLineBottom(outside) > height || (outside < lines - 1)) {
                int last = layout.getLineBottom(outside) > height ? outside - 1 : outside;
                int next = layout.getLineEnd(Math.max(0, last));
                if (next < text.length()) starts.add(next);
                return next;
            }
            if (limit == text.length()) return limit;
            limit += Math.min(text.length() - limit, limit - start);
        }
    }

    boolean canTurn(int direction, TextView view) {
        return direction < 0 ? page > 0 : end(page, view) < text.length();
    }

    boolean turn(int direction, TextView view) {
        if (!canTurn(direction, view)) return false;
        page += direction;
        return true;
    }

    int progress(TextView view) {
        return text.isEmpty() ? 100 : Math.round(100f * end(page, view) / text.length());
    }

    int pageNumber() { return page + 1; }
    int position() { return starts.get(page); }

    String content(TextView view) {
        return content(page, view);
    }

    String adjacentContent(int direction, TextView view) {
        return content(page + direction, view);
    }

    private String content(int index, TextView view) {
        int start = starts.get(index);
        int end = end(index, view);
        // Avoid introducing an extra blank line at the end of a split paragraph.
        if (end > start && text.charAt(end - 1) == '\n') end--;
        return text.substring(start, end);
    }
}
