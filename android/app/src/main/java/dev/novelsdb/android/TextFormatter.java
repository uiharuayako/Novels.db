package dev.novelsdb.android;

import java.util.Arrays;

/**
 * Reversible TXT / Markdown formatter (clean blank lines, trailing spaces, and smart first-line indent)
 * with fast O(log N) bidirectional offset mapping between raw text and formatted display text.
 */
final class TextFormatter {
    private TextFormatter() {}

    static final class Formatted {
        final String text;
        final boolean identity;
        private final int rawLength;
        private final int[] rawStarts;
        private final int[] displayStarts;
        private final int[] rawContentStarts;
        private final int[] displayContentStarts;
        private final int count;

        Formatted(String raw) {
            this.text = raw;
            this.identity = true;
            this.rawLength = raw.length();
            this.rawStarts = null;
            this.displayStarts = null;
            this.rawContentStarts = null;
            this.displayContentStarts = null;
            this.count = 0;
        }

        Formatted(String text, int rawLength, int[] rawStarts, int[] displayStarts,
                  int[] rawContentStarts, int[] displayContentStarts, int count) {
            this.text = text;
            this.identity = false;
            this.rawLength = rawLength;
            this.rawStarts = rawStarts;
            this.displayStarts = displayStarts;
            this.rawContentStarts = rawContentStarts;
            this.displayContentStarts = displayContentStarts;
            this.count = count;
        }

        int toRawOffset(int displayOffset) {
            if (identity || count == 0) return Math.max(0, Math.min(rawLength, displayOffset));
            int clamped = Math.max(0, Math.min(text.length(), displayOffset));
            int idx = Arrays.binarySearch(displayStarts, 0, count, clamped);
            if (idx < 0) idx = Math.max(0, -idx - 2);
            int delta = Math.max(0, clamped - displayContentStarts[idx]);
            int nextRawStart = idx + 1 < count ? rawStarts[idx + 1] : rawLength;
            return Math.max(0, Math.min(nextRawStart, rawContentStarts[idx] + delta));
        }

        int toDisplayOffset(int rawOffset) {
            if (identity || count == 0) return Math.max(0, Math.min(text.length(), rawOffset));
            int clamped = Math.max(0, Math.min(rawLength, rawOffset));
            int idx = Arrays.binarySearch(rawStarts, 0, count, clamped);
            if (idx < 0) idx = Math.max(0, -idx - 2);
            int delta = Math.max(0, clamped - rawContentStarts[idx]);
            int nextDispStart = idx + 1 < count ? displayStarts[idx + 1] : text.length();
            return Math.max(0, Math.min(nextDispStart, displayContentStarts[idx] + delta));
        }
    }

    static Formatted format(String raw, boolean markdown, boolean autoFormat, ReaderStyle.IndentMode indentMode) {
        if (raw == null || raw.isEmpty()) return new Formatted(raw == null ? "" : raw);
        if (!autoFormat && indentMode == ReaderStyle.IndentMode.OFF) {
            return new Formatted(raw);
        }

        int len = raw.length();
        StringBuilder out = new StringBuilder(len + Math.min(len / 8, 65536));
        int cap = 256;
        int[] rawStarts = new int[cap];
        int[] displayStarts = new int[cap];
        int[] rawContentStarts = new int[cap];
        int[] displayContentStarts = new int[cap];
        int count = 0;

        char fenceMark = 0;
        int fenceLength = 0;

        for (int start = 0; start < len;) {
            int nl = raw.indexOf('\n', start);
            int end = nl < 0 ? len : nl;

            int trimEnd = end;
            if (autoFormat && fenceMark == 0) {
                while (trimEnd > start && isHorizontalSpace(raw.charAt(trimEnd - 1))) {
                    trimEnd--;
                }
            }

            int leadEnd = start;
            boolean hasExistingIndent = false;
            int asciiSpaces = 0;
            while (leadEnd < trimEnd && isHorizontalSpace(raw.charAt(leadEnd))) {
                char c = raw.charAt(leadEnd);
                if (c == '\u3000' || c == '\t') {
                    hasExistingIndent = true;
                } else {
                    asciiSpaces++;
                    if (asciiSpaces >= 2) hasExistingIndent = true;
                }
                leadEnd++;
            }

            boolean isBlank = leadEnd == trimEnd;

            if (markdown) {
                int fenceCheck = checkFence(raw, start, trimEnd);
                if (fenceCheck != 0) {
                    char mark = raw.charAt(start + (fenceCheck & 0xFF) - 1);
                    int fLen = fenceCheck >>> 8;
                    if (fenceMark == 0) {
                        fenceMark = mark;
                        fenceLength = fLen;
                    } else if (mark == fenceMark && fLen >= fenceLength && isFenceCloseOnly(raw, start + (fenceCheck & 0xFF) - 1 + fLen, trimEnd)) {
                        fenceMark = 0;
                    }
                }
            }

            if (autoFormat && isBlank && fenceMark == 0) {
                start = end + 1;
                continue;
            }

            if (count == cap) {
                cap *= 2;
                rawStarts = Arrays.copyOf(rawStarts, cap);
                displayStarts = Arrays.copyOf(displayStarts, cap);
                rawContentStarts = Arrays.copyOf(rawContentStarts, cap);
                displayContentStarts = Arrays.copyOf(displayContentStarts, cap);
            }

            if (count > 0) out.append('\n');

            int displayLineStart = out.length();
            int rawContentStart = start;
            int displayContentStart = displayLineStart;

            if (isBlank || fenceMark != 0 || indentMode == ReaderStyle.IndentMode.OFF
                    || shouldSkipIndent(raw, leadEnd, trimEnd, markdown)) {
                out.append(raw, start, trimEnd);
                rawContentStart = start;
                displayContentStart = displayLineStart;
            } else if (indentMode == ReaderStyle.IndentMode.FORCE) {
                out.append("\u3000\u3000");
                rawContentStart = leadEnd;
                displayContentStart = displayLineStart + 2;
                out.append(raw, leadEnd, trimEnd);
            } else {
                // IndentMode.AUTO
                if (hasExistingIndent) {
                    out.append(raw, start, trimEnd);
                    rawContentStart = start;
                    displayContentStart = displayLineStart;
                } else {
                    // Strip single stray leading ASCII space if present, then prepend 2 full-width spaces.
                    out.append("\u3000\u3000");
                    rawContentStart = leadEnd;
                    displayContentStart = displayLineStart + 2;
                    out.append(raw, leadEnd, trimEnd);
                }
            }

            rawStarts[count] = start;
            displayStarts[count] = displayLineStart;
            rawContentStarts[count] = rawContentStart;
            displayContentStarts[count] = displayContentStart;
            count++;

            start = end + 1;
        }

        return new Formatted(out.toString(), len, rawStarts, displayStarts,
            rawContentStarts, displayContentStarts, count);
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t' || c == '\u3000' || c == '\u00A0';
    }

    private static boolean shouldSkipIndent(String raw, int contentStart, int contentEnd, boolean markdown) {
        if (contentStart >= contentEnd) return true;
        if (ReaderText.isHeadingLine(raw, contentStart, contentEnd)) return true;
        if (!markdown) return false;
        char first = raw.charAt(contentStart);
        if (first == '#' || first == '>' || first == '|') return true;
        if ((first == '-' || first == '*' || first == '+') && contentStart + 1 < contentEnd
                && isHorizontalSpace(raw.charAt(contentStart + 1))) {
            return true;
        }
        if ((first == '-' || first == '*' || first == '_') && contentEnd - contentStart >= 3) {
            return true;
        }
        int p = contentStart;
        while (p < contentEnd && raw.charAt(p) >= '0' && raw.charAt(p) <= '9') p++;
        if (p > contentStart && p + 1 < contentEnd && (raw.charAt(p) == '.' || raw.charAt(p) == ')')
                && raw.charAt(p + 1) == ' ') {
            return true;
        }
        return false;
    }

    private static int checkFence(String raw, int start, int end) {
        int p = start;
        while (p < end && p - start < 3 && raw.charAt(p) == ' ') p++;
        if (p >= end) return 0;
        char mark = raw.charAt(p);
        if (mark != '`' && mark != '~') return 0;
        int q = p;
        while (q < end && raw.charAt(q) == mark) q++;
        int count = q - p;
        if (count < 3) return 0;
        return (count << 8) | (p - start + 1);
    }

    private static boolean isFenceCloseOnly(String raw, int from, int end) {
        for (int i = from; i < end; i++) {
            if (!isHorizontalSpace(raw.charAt(i))) return false;
        }
        return true;
    }
}
