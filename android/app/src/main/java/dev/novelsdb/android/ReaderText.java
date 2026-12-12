package dev.novelsdb.android;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Navigation and literal search use offsets in the same decoded text that is paginated. */
final class ReaderText {
    private static final int SEARCH_LIMIT = 200;
    private static final int HEADING_LIMIT = 1000;
    private static final Pattern CHAPTER = Pattern.compile(
        "[ \\t\\u3000]*(第[〇零一二三四五六七八九十百千万两\\d]+[章节卷部回篇].{0,70}"
            + "|(?:chapter|part|book)[ \\t]+[\\divxlcdm]+.{0,70}|序章|序言|前言|楔子|尾声|后记|附录)[ \\t]*",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern ATX = Pattern.compile(" {0,3}#{1,6}[ \\t]+(.+?)(?:[ \\t]+#+)?[ \\t]*");
    private static final Pattern FENCE = Pattern.compile(" {0,3}(\u0060{3,}|~{3,})(.*)");

    record Position(int offset, int matchLength) {}
    record Row(String title, Position position) {}
    record Results(List<Row> rows, String status) {}

    static boolean isHeadingLine(String text, int start, int end) {
        if (end - start <= 0 || end - start > 300) return false;
        return CHAPTER.matcher(text).region(start, end).matches()
            || ATX.matcher(text).region(start, end).matches();
    }

    static Results outline(String text, boolean markdown) {
        List<Row> rows = new ArrayList<>();
        Matcher chapter = CHAPTER.matcher(text);
        Matcher atx = ATX.matcher(text);
        Matcher fence = FENCE.matcher(text);
        char fenceMark = 0;
        int fenceLength = 0;
        for (int start = 0; start < text.length();) {
            if (Thread.currentThread().isInterrupted()) return null;
            int newline = text.indexOf('\n', start);
            int end = newline < 0 ? text.length() : newline;
            if (markdown && fence.region(start, end).lookingAt()) {
                char mark = text.charAt(fence.start(1));
                int length = fence.end(1) - fence.start(1);
                if (fenceMark == 0) {
                    fenceMark = mark;
                    fenceLength = length;
                } else if (mark == fenceMark && length >= fenceLength
                        && fence.group(2).trim().isEmpty()) {
                    fenceMark = 0;
                }
            } else if (end - start <= 300 && fenceMark == 0) {
                Matcher heading = markdown && atx.region(start, end).matches() ? atx : chapter;
                if (heading == atx || heading.region(start, end).matches()) {
                    if (rows.size() == HEADING_LIMIT) {
                        addProgress(rows, text.length());
                        return new Results(rows, "仅显示前 " + HEADING_LIMIT + " 个标题，也可按进度跳转。");
                    }
                    rows.add(new Row(heading.group(1).trim(), new Position(heading.start(1), 0)));
                }
            }
            start = end + 1;
        }
        if (!rows.isEmpty()) return new Results(rows, "");
        if (text.isEmpty()) return new Results(rows, "这本书没有正文。");
        addProgress(rows, text.length());
        return new Results(rows, "未找到章节标题，可按阅读进度跳转。");
    }

    private static void addProgress(List<Row> rows, int length) {
        rows.add(new Row("书首", new Position(0, 0)));
        for (int percent = 10; percent < 100; percent += 10) {
            rows.add(new Row(percent + "%", new Position((int) (length * (long) percent / 100), 0)));
        }
        rows.add(new Row("书末", new Position(length - 1, 0)));
    }

    static Results search(String text, String query) {
        List<Row> rows = new ArrayList<>();
        Matcher match = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
            .matcher(text);
        while (!Thread.currentThread().isInterrupted() && match.find()) {
            if (rows.size() == SEARCH_LIMIT) return new Results(rows, "仅显示前 " + SEARCH_LIMIT + " 处匹配。");
            int percent = (int) (100L * match.start() / text.length());
            rows.add(new Row(percent + "% · " + excerpt(text, match.start(), match.end()),
                new Position(match.start(), match.end() - match.start())));
        }
        if (Thread.currentThread().isInterrupted()) return null;
        return new Results(rows, rows.isEmpty() ? "未找到匹配。" : "找到 " + rows.size() + " 处匹配。");
    }

    private static String excerpt(String text, int start, int end) {
        int from = Math.max(0, start - 28);
        int to = Math.min(text.length(), Math.min(start + 64, end) + 28);
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
        if (to < text.length() && Character.isLowSurrogate(text.charAt(to))) to++;
        return (from > 0 ? "…" : "") + text.substring(from, to).replace('\n', ' ').replace('\t', ' ')
            + (to < text.length() ? "…" : "");
    }

    static int currentChapterIndex(List<Row> rows, int offset) {
        if (rows == null || rows.isEmpty()) return -1;
        int low = 0;
        int high = rows.size() - 1;
        int result = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (rows.get(mid).position().offset() <= offset) {
                result = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return result;
    }

    static Row adjacentChapter(List<Row> rows, int offset, int direction) {
        if (rows == null || rows.isEmpty() || direction == 0) return null;
        int current = currentChapterIndex(rows, offset);
        int target = direction < 0 ? (current > 0 ? current - 1 : -1) : current + 1;
        if (target < 0 || target >= rows.size()) return null;
        return rows.get(target);
    }
}
