package dev.novelsdb.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class ReaderTocSheet {
    record FolderRow(String title, boolean active, boolean downloaded) {}

    interface Listener {
        void onSelectChapter(ReaderText.Position position);
        void onSelectFolderBook(int originalIndex);
        void onSelectBookmark(ReaderStyle.Bookmark bookmark);
        void onAddCurrentBookmark();
        void onDeleteBookmark(ReaderStyle.Bookmark bookmark);
        void onRequestFolderEntries(String before, String after);
        void onDismissed();
    }

    static final int TAB_CHAPTERS = 0;
    static final int TAB_BOOKS = 1;
    static final int TAB_BOOKMARKS = 2;

    private final Context context;
    private final Listener listener;
    private final FrameLayout root;
    private final View scrim;
    private final LinearLayout sheet;
    private final View dragHandle;
    private final LinearLayout titleRow;
    private final TextView bookTitleView;
    private final ImageView titleChevron;
    private final LinearLayout segmentBar;
    private final TextView[] segmentTabs = new TextView[3];
    private final LinearLayout subHeader;
    private final TextView subLeft;
    private final TextView subRight;
    private final TextView previousPage;
    private final TextView nextPage;
    private final View headerDivider;
    private final FrameLayout listContainer;
    private final ListView listView;
    private final TextView emptyNotice;
    private final FrameLayout fastScrollTrack;
    private final ImageView fastScrollThumb;
    private final TocAdapter adapter = new TocAdapter();

    private ReaderStyle style;
    private boolean ink;
    private int activeTab = TAB_CHAPTERS;
    private boolean reverseChapters;
    private boolean reverseBooks;
    private int activeChapterIdx = -1;
    private boolean showing;
    private boolean folderRequested;
    private float dragStartY;
    private float fastScrollStartY;
    private int fastScrollStartTop;
    private boolean draggingThumb;

    private List<ReaderText.Row> chapters = Collections.emptyList();
    private String chapterStatus = "";
    private List<FolderRow> folderRows = Collections.emptyList();
    private String folderStatus = "正在读取书目…";
    private String beforeId, afterId;
    private List<ReaderStyle.Bookmark> bookmarks = Collections.emptyList();

    ReaderTocSheet(Context context, ReaderStyle style, boolean ink, Listener listener) {
        this.context = context;
        this.style = style;
        this.ink = ink;
        this.listener = listener;

        root = new FrameLayout(context);
        root.setVisibility(View.GONE);
        root.setClickable(true);

        scrim = new View(context);
        scrim.setOnClickListener(v -> dismiss());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(-1, -1);
        sheetLp.gravity = Gravity.BOTTOM;
        sheetLp.topMargin = Math.max(dp(16), context.getResources().getDisplayMetrics().heightPixels / 7);
        root.addView(sheet, sheetLp);

        // Drag handle area
        FrameLayout handleWrap = new FrameLayout(context) {
            @Override public boolean performClick() { return super.performClick(); }
            @Override public boolean onTouchEvent(MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        dragStartY = event.getRawY();
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dy = Math.max(0f, event.getRawY() - dragStartY);
                        sheet.setTranslationY(dy);
                        return true;
                    }
                    case MotionEvent.ACTION_UP -> {
                        float dy = sheet.getTranslationY();
                        if (dy > dp(90)) dismiss();
                        else if (dy > 0f) sheet.animate().translationY(0f).setDuration(150).start();
                        else performClick();
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL -> {
                        if (sheet.getTranslationY() > 0f) sheet.animate().translationY(0f).setDuration(150).start();
                        return true;
                    }
                    default -> { return super.onTouchEvent(event); }
                }
            }
        };
        dragHandle = new View(context);
        FrameLayout.LayoutParams handleLp = new FrameLayout.LayoutParams(dp(32), dp(3.5f));
        handleLp.gravity = Gravity.CENTER;
        handleWrap.addView(dragHandle, handleLp);
        sheet.addView(handleWrap, -1, dp(24));

        // Book title row
        titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(16), 0, dp(16), 0);
        bookTitleView = new TextView(context);
        bookTitleView.setTextSize(17);
        bookTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        bookTitleView.setSingleLine();
        bookTitleView.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(bookTitleView, new LinearLayout.LayoutParams(-2, -2, 0));
        titleChevron = new ImageView(context);
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        chevLp.setMarginStart(dp(4));
        titleRow.addView(titleChevron, chevLp);
        titleRow.setOnClickListener(v -> switchToTab(TAB_BOOKS));
        sheet.addView(titleRow, -1, dp(42));

        // 3-tab segmented pill bar
        segmentBar = new LinearLayout(context);
        segmentBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(-1, dp(36));
        segLp.setMargins(dp(14), dp(6), dp(14), dp(4));
        String[] labels = {"目录", "书目", "书签"};
        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            TextView tab = new TextView(context);
            tab.setText(labels[i]);
            tab.setTextSize(14);
            tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(v -> switchToTab(tabIdx));
            segmentTabs[i] = tab;
            segmentBar.addView(tab, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        sheet.addView(segmentBar, segLp);

        // Sub-header (count / sort or add bookmark)
        subHeader = new LinearLayout(context);
        subHeader.setOrientation(LinearLayout.HORIZONTAL);
        subHeader.setGravity(Gravity.CENTER_VERTICAL);
        subHeader.setPadding(dp(16), 0, dp(16), 0);
        subLeft = new TextView(context);
        subLeft.setTextSize(13);
        subLeft.setSingleLine();
        subLeft.setEllipsize(TextUtils.TruncateAt.END);
        subHeader.addView(subLeft, new LinearLayout.LayoutParams(0, -2, 1f));

        previousPage = pageButton("上一页", true);
        nextPage = pageButton("下一页", false);
        subRight = new TextView(context);
        subRight.setTextSize(13);
        subRight.setPadding(dp(10), dp(8), 0, dp(8));
        subRight.setOnClickListener(v -> onSubRightClick());
        subHeader.addView(subRight, new LinearLayout.LayoutParams(-2, -2));
        sheet.addView(subHeader, -1, dp(44));

        headerDivider = new View(context);
        sheet.addView(headerDivider, -1, Math.max(1, dp(0.5f)));

        // List container + fast scroll thumb
        listContainer = new FrameLayout(context);
        listView = new ListView(context);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setFastScrollEnabled(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, pos, id) -> onRowClicked(pos));
        listContainer.addView(listView, new FrameLayout.LayoutParams(-1, -1));

        emptyNotice = new TextView(context);
        emptyNotice.setTextSize(14);
        emptyNotice.setGravity(Gravity.CENTER);
        emptyNotice.setPadding(dp(24), dp(36), dp(24), dp(36));
        emptyNotice.setVisibility(View.GONE);
        listContainer.addView(emptyNotice, new FrameLayout.LayoutParams(-1, -1));

        fastScrollTrack = new FrameLayout(context) {
            @Override public boolean performClick() { return super.performClick(); }
            @Override public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP && !draggingThumb) performClick();
                return handleFastScrollTouch(event);
            }
        };
        fastScrollThumb = new ImageView(context);
        fastScrollThumb.setScaleType(ImageView.ScaleType.FIT_XY);
        FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(dp(16), dp(40));
        thumbLp.gravity = Gravity.END | Gravity.TOP;
        thumbLp.setMarginEnd(dp(4));
        fastScrollTrack.addView(fastScrollThumb, thumbLp);
        fastScrollTrack.setVisibility(View.GONE);
        FrameLayout.LayoutParams trackLp = new FrameLayout.LayoutParams(dp(28), -1);
        trackLp.gravity = Gravity.END;
        listContainer.addView(fastScrollTrack, trackLp);

        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int scrollState) {}
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                if (!draggingThumb) syncFastScrollThumb(first, visible, total);
            }
        });

        sheet.addView(listContainer, new LinearLayout.LayoutParams(-1, 0, 1f));
        updateTheme(style, ink);
    }

    private TextView pageButton(String label, boolean previous) {
        TextView button = new TextView(context);
        button.setText(label);
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setOnClickListener(v -> {
            boolean before = previous != reverseBooks;
            listener.onRequestFolderEntries(before ? beforeId : null, before ? null : afterId);
        });
        subHeader.addView(button, new LinearLayout.LayoutParams(-2, -1));
        return button;
    }

    View view() { return root; }

    boolean isShowing() { return showing; }

    void setTopInset(int topPx) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        int target = Math.max(Math.max(0, topPx) + dp(16),
            context.getResources().getDisplayMetrics().heightPixels / 7);
        if (lp.topMargin != target) {
            lp.topMargin = target;
            sheet.setLayoutParams(lp);
        }
    }

    void show(String bookTitle, List<ReaderText.Row> chapters, String chapterStatus,
              int currentOffset, List<ReaderStyle.Bookmark> bookmarks) {
        this.chapters = chapters == null ? Collections.emptyList() : chapters;
        this.chapterStatus = chapterStatus == null ? "" : chapterStatus;
        this.activeChapterIdx = ReaderText.currentChapterIndex(this.chapters, currentOffset);
        this.bookmarks = bookmarks == null ? Collections.emptyList() : bookmarks;
        this.folderRequested = false;

        bookTitleView.setText(bookTitle == null ? "" : bookTitle);
        activeTab = TAB_CHAPTERS;
        showing = true;
        refreshContent();
        updateTheme(style, ink);

        scrim.animate().cancel();
        sheet.animate().setListener(null).cancel();
        root.setVisibility(View.VISIBLE);
        if (ink) {
            scrim.setAlpha(1f);
            sheet.setTranslationY(0f);
        } else {
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(200).start();
            ReaderMenuOverlay.slideIn(sheet, false, 220, () -> showing);
        }
        scrollToActiveChapter();
    }

    void updateChapters(List<ReaderText.Row> chapters, String chapterStatus, int currentOffset) {
        this.chapters = chapters == null ? Collections.emptyList() : chapters;
        this.chapterStatus = chapterStatus == null ? "" : chapterStatus;
        this.activeChapterIdx = ReaderText.currentChapterIndex(this.chapters, currentOffset);
        if (showing && activeTab == TAB_CHAPTERS) {
            refreshContent();
            scrollToActiveChapter();
        }
    }

    void setFolderEntries(String status, List<FolderRow> rows, String before, String after) {
        folderStatus = status;
        folderRows = rows;
        beforeId = before;
        afterId = after;
        if (showing && activeTab == TAB_BOOKS) {
            refreshContent();
            scrollToCurrentBook();
        }
    }

    void setBookmarks(List<ReaderStyle.Bookmark> bookmarks) {
        this.bookmarks = bookmarks == null ? Collections.emptyList() : bookmarks;
        if (showing && activeTab == TAB_BOOKMARKS) refreshContent();
    }

    void dismiss() {
        if (!showing) return;
        scrim.animate().cancel();
        sheet.animate().setListener(null).cancel();
        showing = false;
        if (ink) {
            root.setVisibility(View.GONE);
            listener.onDismissed();
            return;
        }
        scrim.animate().alpha(0f).setDuration(170).start();
        sheet.animate().translationY(Math.max(dp(400), sheet.getHeight()))
            .setDuration(190)
            .setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    sheet.animate().setListener(null);
                    if (!showing) {
                        root.setVisibility(View.GONE);
                        listener.onDismissed();
                    }
                }
            }).start();
    }

    void switchToTab(int tab) {
        if (activeTab == tab) {
            if (tab == TAB_CHAPTERS) scrollToActiveChapter();
            return;
        }
        activeTab = tab;
        if (tab == TAB_BOOKS && !folderRequested) {
            folderRequested = true;
            listener.onRequestFolderEntries(null, null);
        }
        refreshContent();
        updateTheme(style, ink);
        if (tab == TAB_CHAPTERS) scrollToActiveChapter();
        if (tab == TAB_BOOKS) scrollToCurrentBook();
    }

    void updateTheme(ReaderStyle style, boolean ink) {
        this.style = style;
        this.ink = ink;
        scrim.setBackgroundColor(style.scrim(ink));
        sheet.setBackground(ReaderIcons.topRoundedSheetDrawable(style.chromeBg(ink), dp(18)));
        dragHandle.setBackground(ReaderIcons.pillDrawable(
            ink ? 0xFF888888 : (style.isDark(ink) ? 0xFF454549 : 0xFFDCDCDC), dp(2), 0, 0));
        bookTitleView.setTextColor(style.chromeText(ink));
        titleChevron.setImageDrawable(ReaderIcons.chevronRight(context, style.chromeText(ink)));
        segmentBar.setBackground(ReaderIcons.pillDrawable(style.pillBg(ink), dp(18), 0, 0));

        for (int i = 0; i < 3; i++) {
            TextView tab = segmentTabs[i];
            boolean selected = i == activeTab;
            if (selected) {
                tab.setBackground(ReaderIcons.pillDrawable(style.activePillBg(ink), dp(18), 0, 0));
                tab.setTextColor(style.activePillText(ink));
                tab.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                tab.setBackground(null);
                tab.setTextColor(style.chromeMuted(ink));
                tab.setTypeface(Typeface.DEFAULT);
            }
        }
        subLeft.setTextColor(style.chromeMuted(ink));
        previousPage.setTextColor(style.chromeText(ink));
        nextPage.setTextColor(style.chromeText(ink));
        subRight.setTextColor(activeTab == TAB_BOOKMARKS ? style.chromeText(ink) : style.chromeMuted(ink));
        headerDivider.setBackgroundColor(style.divider(ink));
        emptyNotice.setTextColor(style.chromeMuted(ink));
        fastScrollThumb.setImageDrawable(ReaderIcons.fastScrollThumb(
            context, style.pillBg(ink), style.chromeMuted(ink)));
        adapter.notifyDataSetChanged();
    }

    private void onSubRightClick() {
        if (activeTab == TAB_CHAPTERS) {
            reverseChapters = !reverseChapters;
            refreshContent();
            scrollToActiveChapter();
        } else if (activeTab == TAB_BOOKS) {
            reverseBooks = !reverseBooks;
            refreshContent();
            scrollToCurrentBook();
        } else if (activeTab == TAB_BOOKMARKS) {
            listener.onAddCurrentBookmark();
        }
    }

    private void refreshContent() {
        List<DisplayRow> display = new ArrayList<>();
        previousPage.setVisibility(activeTab == TAB_BOOKS && (reverseBooks ? afterId : beforeId) != null ? View.VISIBLE : View.GONE);
        nextPage.setVisibility(activeTab == TAB_BOOKS && (reverseBooks ? beforeId : afterId) != null ? View.VISIBLE : View.GONE);
        if (activeTab == TAB_CHAPTERS) {
            subLeft.setText(chapterStatus.isEmpty() ? "共 " + chapters.size() + " 章" : chapterStatus);
            subRight.setText(reverseChapters ? "倒序" : "正序");
            int n = chapters.size();
            for (int i = 0; i < n; i++) {
                int idx = reverseChapters ? (n - 1 - i) : i;
                ReaderText.Row row = chapters.get(idx);
                display.add(new DisplayRow(row.title(), "", "", idx == activeChapterIdx, false, idx));
            }
            emptyNotice.setText("暂无目录");
        } else if (activeTab == TAB_BOOKS) {
            subLeft.setText(folderStatus);
            subRight.setText(reverseBooks ? "倒序" : "正序");
            int n = folderRows.size();
            for (int i = 0; i < n; i++) {
                int idx = reverseBooks ? (n - 1 - i) : i;
                FolderRow row = folderRows.get(idx);
                String pill = row.active() ? "当前阅读" : (row.downloaded() ? "已下载" : "在线");
                display.add(new DisplayRow(row.title(), "", pill, row.active(), false, idx));
            }
            emptyNotice.setText(folderStatus);
        } else {
            subLeft.setText(String.format(Locale.ROOT, "共 %d 条书签", bookmarks.size()));
            subRight.setText("+ 添加书签");
            for (int i = 0; i < bookmarks.size(); i++) {
                ReaderStyle.Bookmark bm = bookmarks.get(i);
                String title = bm.chapter().isEmpty() ? bm.excerpt() : bm.chapter();
                String sub = bm.chapter().isEmpty() ? "" : bm.excerpt();
                display.add(new DisplayRow(title.isEmpty() ? "书签" : title, sub, "", false, true, i));
            }
            emptyNotice.setText("还没有书签\n点击右上角「+ 添加书签」保存当前阅读位置");
        }
        adapter.setItems(display);
        boolean empty = display.isEmpty();
        emptyNotice.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        listView.post(() -> syncFastScrollThumb(
            listView.getFirstVisiblePosition(),
            listView.getChildCount(),
            adapter.getCount()));
    }

    private void scrollToActiveChapter() {
        if (activeTab != TAB_CHAPTERS || activeChapterIdx < 0 || chapters.isEmpty()) return;
        int pos = reverseChapters ? (chapters.size() - 1 - activeChapterIdx) : activeChapterIdx;
        listView.post(() -> {
            int offsetY = Math.max(0, listContainer.getHeight() / 3);
            listView.setSelectionFromTop(pos, offsetY);
        });
    }

    private void scrollToCurrentBook() {
        if (folderRows.isEmpty()) return;
        for (int i = 0; i < folderRows.size(); i++) {
            if (folderRows.get(i).active()) {
                int pos = reverseBooks ? folderRows.size() - 1 - i : i;
                listView.setSelectionFromTop(pos, listContainer.getHeight() / 3);
                return;
            }
        }
        listView.setSelection(0);
    }

    private void onRowClicked(int pos) {
        if (pos < 0 || pos >= adapter.items.size()) return;
        DisplayRow item = adapter.items.get(pos);
        if (activeTab == TAB_CHAPTERS) {
            dismiss();
            listener.onSelectChapter(chapters.get(item.sourceIndex).position());
        } else if (activeTab == TAB_BOOKS) {
            dismiss();
            listener.onSelectFolderBook(item.sourceIndex);
        } else if (activeTab == TAB_BOOKMARKS) {
            dismiss();
            listener.onSelectBookmark(bookmarks.get(item.sourceIndex));
        }
    }

    private void syncFastScrollThumb(int first, int visible, int total) {
        if (fastScrollTrack == null) return;
        if (total <= 0 || visible <= 0 || total <= visible) {
            fastScrollTrack.setVisibility(View.GONE);
            return;
        }
        fastScrollTrack.setVisibility(View.VISIBLE);
        int trackH = listContainer.getHeight();
        int thumbH = fastScrollThumb.getHeight() > 0 ? fastScrollThumb.getHeight() : dp(40);
        int travel = Math.max(1, trackH - thumbH - dp(8));
        float fraction = Math.max(0f, Math.min(1f, (float) first / Math.max(1, total - visible)));
        fastScrollThumb.setTranslationY(dp(4) + travel * fraction);
    }

    private boolean handleFastScrollTouch(MotionEvent event) {
        int total = adapter.getCount();
        int trackH = listContainer.getHeight();
        int thumbH = fastScrollThumb.getHeight() > 0 ? fastScrollThumb.getHeight() : dp(40);
        int travel = Math.max(1, trackH - thumbH - dp(8));
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                draggingThumb = true;
                fastScrollStartY = event.getRawY();
                fastScrollStartTop = Math.round(fastScrollThumb.getTranslationY());
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!draggingThumb) return false;
                int top = Math.max(dp(4), Math.min(dp(4) + travel,
                    fastScrollStartTop + Math.round(event.getRawY() - fastScrollStartY)));
                fastScrollThumb.setTranslationY(top);
                float fraction = (float) (top - dp(4)) / travel;
                int visible = Math.max(1, listView.getChildCount());
                int target = Math.max(0, Math.min(total - 1, Math.round(fraction * Math.max(0, total - visible))));
                listView.setSelection(target);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingThumb = false;
                return true;
            }
            default -> { return false; }
        }
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private record DisplayRow(String title, String subtitle, String badge,
                              boolean active, boolean deletable, int sourceIndex) {}

    private final class TocAdapter extends BaseAdapter {
        private List<DisplayRow> items = Collections.emptyList();

        void setItems(List<DisplayRow> items) {
            this.items = items;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public DisplayRow getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);

                LinearLayout content = new LinearLayout(context);
                content.setOrientation(LinearLayout.HORIZONTAL);
                content.setGravity(Gravity.CENTER_VERTICAL);
                content.setPadding(dp(12), dp(13), dp(26), dp(13));

                View bar = new View(context);
                LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3), dp(18));
                barLp.setMarginEnd(dp(8));
                content.addView(bar, barLp);

                LinearLayout textCol = new LinearLayout(context);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView title = new TextView(context);
                title.setTextSize(15);
                title.setSingleLine();
                title.setEllipsize(TextUtils.TruncateAt.END);
                TextView sub = new TextView(context);
                sub.setTextSize(12);
                sub.setSingleLine();
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(3), 0, 0);
                textCol.addView(title, -1, -2);
                textCol.addView(sub, -1, -2);
                content.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView badge = new TextView(context);
                badge.setTextSize(11);
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
                badgeLp.setMarginStart(dp(8));
                content.addView(badge, badgeLp);

                TextView remove = new TextView(context);
                remove.setText("×");
                remove.setTextSize(18);
                remove.setGravity(Gravity.CENTER);
                remove.setPadding(dp(12), dp(2), dp(4), dp(2));
                content.addView(remove, new LinearLayout.LayoutParams(-2, -2));

                row.addView(content, -1, -2);

                View divider = new View(context);
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
                divLp.setMargins(dp(16), 0, dp(16), 0);
                row.addView(divider, divLp);

                holder = new RowHolder(row, bar, title, sub, badge, remove, divider);
                row.setTag(holder);
            } else {
                holder = (RowHolder) convertView.getTag();
            }

            DisplayRow item = items.get(position);
            int accentColor = ink ? style.chromeText(ink)
                : (style.isDark(ink) ? 0xFF6BA3FF : 0xFF2B7AF6);
            holder.bar.setVisibility(item.active ? View.VISIBLE : View.INVISIBLE);
            holder.bar.setBackground(ReaderIcons.pillDrawable(accentColor, dp(2), 0, 0));

            holder.title.setText(item.title);
            holder.title.setTypeface(item.active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            holder.title.setTextColor(item.active ? accentColor : style.chromeText(ink));

            if (item.subtitle.isEmpty()) {
                holder.sub.setVisibility(View.GONE);
            } else {
                holder.sub.setVisibility(View.VISIBLE);
                holder.sub.setText(item.subtitle);
                holder.sub.setTextColor(style.chromeMuted(ink));
            }

            if (item.badge.isEmpty()) {
                holder.badge.setVisibility(View.GONE);
            } else {
                holder.badge.setVisibility(View.VISIBLE);
                holder.badge.setText(item.badge);
                if (item.active) {
                    holder.badge.setBackground(ReaderIcons.pillDrawable(
                        ink ? style.activePillBg(ink) : accentColor, dp(10), 0, 0));
                    holder.badge.setTextColor(0xFFFFFFFF);
                } else {
                    holder.badge.setBackground(ReaderIcons.pillDrawable(style.pillBg(ink), dp(10), 0, 0));
                    holder.badge.setTextColor(style.chromeMuted(ink));
                }
            }

            if (item.deletable) {
                holder.remove.setVisibility(View.VISIBLE);
                holder.remove.setTextColor(style.chromeMuted(ink));
                ReaderStyle.Bookmark target = item.sourceIndex >= 0 && item.sourceIndex < bookmarks.size()
                    ? bookmarks.get(item.sourceIndex) : null;
                holder.remove.setOnClickListener(target == null ? null : v -> listener.onDeleteBookmark(target));
            } else {
                holder.remove.setVisibility(View.GONE);
                holder.remove.setOnClickListener(null);
            }

            holder.divider.setBackgroundColor(style.divider(ink));
            return holder.root;
        }
    }

    private record RowHolder(View root, View bar, TextView title, TextView sub, TextView badge,
                             TextView remove, View divider) {}
}
