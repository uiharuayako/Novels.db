package dev.novelsdb.android;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.LineHeightSpan;
import android.widget.TextView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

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

    static final class ParagraphSpacingSpan implements LineHeightSpan {
        private final int extraPx;

        ParagraphSpacingSpan(int extraPx) { this.extraPx = extraPx; }

        @Override public void chooseHeight(CharSequence text, int start, int end,
                                           int spanstartv, int v, Paint.FontMetricsInt fm) {
            if (extraPx > 0 && end > start && end <= text.length() && text.charAt(end - 1) == '\n') {
                fm.descent += extraPx;
                fm.bottom += extraPx;
            }
        }
    }

    static CharSequence styleText(String slice, float paragraphSpacingPx, float lineMult) {
        if (slice == null || slice.isEmpty() || paragraphSpacingPx <= 0.5f || slice.indexOf('\n') < 0) {
            return slice;
        }
        int extraPx = Math.max(1, Math.round(paragraphSpacingPx / Math.max(1f, lineMult)));
        SpannableString spanned = new SpannableString(slice);
        spanned.setSpan(new ParagraphSpacingSpan(extraPx), 0, slice.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return spanned;
    }

    // Keep a per-layout index of page starts. The persistent position is a text offset, so it
    // can be mapped to the enclosing page after a rotation or a change in text layout settings.
    private record Viewport(int width, int height, TextPaint paint, float textSize, Typeface typeface,
                            float extra, float spacing, boolean fallbackSpacing,
                            float paragraphSpacingPx, boolean justify) {}

    private final String text;
    private final Viewport viewport;
    private final List<Integer> starts;
    private int page;
    private boolean lastPageKnown;

    TextPages(String text) {
        this(text, null, Collections.singletonList(0));
    }

    private TextPages(String text, Viewport viewport, List<Integer> starts) {
        this.text = text;
        this.viewport = viewport;
        this.starts = new ArrayList<>(starts);
    }

    String text() { return text; }
    boolean isMeasured() { return viewport != null; }

    private static int width(TextView view) {
        return view.getWidth() - view.getPaddingLeft() - view.getPaddingRight();
    }

    private static int height(TextView view) {
        return view.getHeight() - view.getPaddingTop() - view.getPaddingBottom();
    }

    boolean matches(TextView view, float paragraphSpacingPx, boolean justify) {
        return isMeasured()
            && viewport.width() == width(view)
            && viewport.height() == height(view)
            && Float.compare(viewport.textSize(), view.getTextSize()) == 0
            && Objects.equals(viewport.typeface(), view.getTypeface())
            && Float.compare(viewport.extra(), view.getLineSpacingExtra()) == 0
            && Float.compare(viewport.spacing(), view.getLineSpacingMultiplier()) == 0
            && Float.compare(viewport.paragraphSpacingPx(), paragraphSpacingPx) == 0
            && viewport.justify() == justify;
    }

    // The worker operates on its own index and paint. The visible page can remain on screen.
    TextPages forViewport(TextView view, float paragraphSpacingPx, boolean justify) {
        if (width(view) <= 0 || height(view) <= 0) return null;
        Viewport size = new Viewport(width(view), height(view), new TextPaint(view.getPaint()),
            view.getTextSize(), view.getTypeface(),
            view.getLineSpacingExtra(), view.getLineSpacingMultiplier(),
            Build.VERSION.SDK_INT >= 28 && view.isFallbackLineSpacing(),
            paragraphSpacingPx, justify);
        boolean sameSize = matches(view, paragraphSpacingPx, justify);
        TextPages result = new TextPages(text, size, sameSize ? starts : Collections.singletonList(0));
        result.lastPageKnown = sameSize && lastPageKnown;
        return result;
    }

    boolean locate(int position) {
        int target = Math.max(0, Math.min(position, text.length() - 1));
        while (starts.get(starts.size() - 1) < target) {
            if (Thread.currentThread().isInterrupted()) return false;
            if (end(starts.size() - 1) >= text.length()) break;
        }
        int found = Collections.binarySearch(starts, target);
        page = found >= 0 ? found : -found - 2;
        if (Thread.currentThread().isInterrupted()) return false;
        end(page);
        return !Thread.currentThread().isInterrupted();
    }

    private int end(int index) {
        if (index + 1 < starts.size()) return starts.get(index + 1);
        int start = starts.get(index);
        if (lastPageKnown || start >= text.length()) return text.length();
        int limit = start + Math.min(text.length() - start, 4096);
        int paraExtra = viewport.paragraphSpacingPx() > 0.5f
            ? Math.max(1, Math.round(viewport.paragraphSpacingPx() / Math.max(1f, viewport.spacing()))) : 0;
        for (;;) {
            if (limit < text.length() && Character.isLowSurrogate(text.charAt(limit))) limit++;
            CharSequence chunk = styleText(text.substring(start, limit),
                viewport.paragraphSpacingPx(), viewport.spacing());
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(chunk, 0, chunk.length(),
                    viewport.paint(), viewport.width())
                .setIncludePad(false)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setLineSpacing(viewport.extra(), viewport.spacing());
            if (Build.VERSION.SDK_INT >= 28) {
                builder.setUseLineSpacingFromFallbacks(viewport.fallbackSpacing());
            }
            if (viewport.justify()) {
                builder.setJustificationMode(android.graphics.text.LineBreaker.JUSTIFICATION_MODE_INTER_WORD);
            }
            StaticLayout layout = builder.build();
            int lines = layout.getLineCount();
            int outside = layout.getLineForVertical(viewport.height());
            int outsideBottom = layout.getLineBottom(outside);
            if (paraExtra > 0) {
                int lineEnd = layout.getLineEnd(outside);
                if (lineEnd > 0 && chunk.charAt(lineEnd - 1) == '\n') {
                    // Trailing '\n' is stripped when displaying the page, so ignore its paragraph gap.
                    outsideBottom = Math.max(layout.getLineTop(outside), outsideBottom - paraExtra);
                }
            }
            if (outsideBottom > viewport.height() || (outside < lines - 1)) {
                int last = outsideBottom > viewport.height() ? outside - 1 : outside;
                int next = start + layout.getLineEnd(Math.max(0, last));
                if (next < text.length()) starts.add(next);
                else lastPageKnown = true;
                return next;
            }
            if (limit == text.length()) {
                lastPageKnown = true;
                return limit;
            }
            limit += Math.min(text.length() - limit, limit - start);
        }
    }

    boolean canTurn(int direction) {
        return direction < 0 ? page > 0 : end(page) < text.length();
    }

    boolean turn(int direction) {
        if (!canTurn(direction)) return false;
        page += direction;
        return true;
    }

    int progress() {
        return text.isEmpty() ? 100 : Math.round(100f * end(page) / text.length());
    }

    int endOffset() { return end(page); }

    float progressFraction() {
        return text.isEmpty() ? 1f : Math.max(0f, Math.min(1f, (float) end(page) / text.length()));
    }

    String progressText() {
        return text.isEmpty() ? "100.00%" : String.format(Locale.US, "%.2f%%", 100.0 * end(page) / text.length());
    }

    int offsetForFraction(float fraction) {
        if (text.isEmpty()) return 0;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        return Math.max(0, Math.min(text.length() - 1, Math.round(clamped * (text.length() - 1))));
    }

    String currentExcerpt() {
        String raw = contentText(page).replace('\n', ' ').replace('\t', ' ').trim();
        if (raw.length() <= 42) return raw;
        int end = 42;
        if (Character.isLowSurrogate(raw.charAt(end))) end--;
        return raw.substring(0, end) + "…";
    }

    int pageNumber() { return page + 1; }
    int position() { return starts.get(page); }

    CharSequence content() {
        return styledContent(page);
    }

    CharSequence adjacentContent(int direction) {
        return styledContent(page + direction);
    }

    private CharSequence styledContent(int index) {
        String raw = contentText(index);
        if (viewport == null) return raw;
        return styleText(raw, viewport.paragraphSpacingPx(), viewport.spacing());
    }

    private String contentText(int index) {
        int start = starts.get(index);
        int end = end(index);
        // Avoid introducing an extra blank line at the end of a split paragraph.
        if (end > start && text.charAt(end - 1) == '\n') end--;
        return text.substring(start, end);
    }
}
