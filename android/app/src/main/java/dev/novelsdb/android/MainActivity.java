package dev.novelsdb.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements Browser.Host {
    private static final int UPLOAD = 1;
    private static final int EXPORT = 2;
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static boolean libraryInitialized;

    private SharedPreferences prefs;
    private Library library;
    private Instance instance;
    private Browser browser;
    private String readerMode = "";
    private String controls;
    private boolean ink;
    private boolean downloading;
    private boolean switchingInstance;
    private enum Screen { ONLINE, SHELF, TEXT }
    private Screen screen = Screen.ONLINE;

    private LinearLayout root;
    private LinearLayout tabs;
    private FrameLayout frame;
    private LinearLayout footer;
    private Library.Book openBook;
    private TextPages pages;
    private TextView textPage;
    private TextView pageNumber;
    private Button pageBack;
    private Button pageNext;
    private int resumeOffset;
    private int screenVersion;
    private ValueCallback<Uri[]> upload;
    private String exportId;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("reader", MODE_PRIVATE);
        library = new Library(this);
        if (!libraryInitialized) {
            try {
                library.clearInterruptedDownloads();
                libraryInitialized = true;
            } catch (IOException error) {
                message("无法清理上次中断的下载。");
            }
        }
        try (InputStream in = getAssets().open("reader-controls.js")) {
            byte[] source = new byte[in.available()];
            new java.io.DataInputStream(in).readFully(source);
            controls = new String(source, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load packaged reader controls", error);
        }
        ink = prefs.getBoolean("ink", false);
        String address = prefs.getString("instance", "");
        if (!address.isEmpty()) instance = Instance.parse(address);
        if (saved != null) exportId = saved.getString("exportId");

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        tabs = row();
        frame = new FrameLayout(this);
        footer = row();
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(footer);
        root.addView(tabs);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        if (prefs.getBoolean("offline", false)) showShelf();
        else showOnline();
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private int paper() { return ink ? Color.WHITE : 0xFFF6F5F0; }
    private int chrome() { return ink ? Color.WHITE : 0xFFFFFEFA; }
    private int accent() { return ink ? Color.BLACK : 0xFF315B46; }
    private int primaryText() { return ink ? Color.BLACK : 0xFF263B31; }

    AlertDialog.Builder dialog() {
        return ink ? new AlertDialog.Builder(this, R.style.InkDialog) : new AlertDialog.Builder(this);

    }

    private TextView label(String text, int size) {
        TextView view = new TextView(this);
        view.setTextColor(primaryText());
        view.setTextSize(size);
        view.setText(text);
        return view;
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    private Drawable surface(int color, int radius, int border) {
        return new RippleDrawable(ColorStateList.valueOf(ink ? 0x33000000 : 0x33315B46),
            shape(color, radius, border), null);
    }

    private Button button(String title, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setTextColor(new ColorStateList(new int[][] {
            new int[] {-android.R.attr.state_enabled}, new int[0]
        }, new int[] {0xFF858B85, primaryText()}));
        button.setTextSize(14);
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setBackground(surface(ink ? Color.WHITE : 0xFFFFFEFA, 8,
            ink ? Color.BLACK : 0xFFCFD8CA));
        button.setStateListAnimator(null);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private Button navigation(String title, int icon, boolean selected, Runnable click) {
        Button item = button(title, click);
        item.setTextSize(12);
        item.setTextColor(selected ? accent() : (ink ? Color.BLACK : 0xFF69766D));
        item.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        item.setPadding(dp(4), dp(6), dp(4), dp(6));
        item.setMinHeight(dp(64));
        item.setMinimumHeight(dp(64));
        item.setBackground(surface(selected ? (ink ? 0xFFE2E2E2 : 0xFFEAF0E7) : chrome(), 12, 0));
        Drawable glyph = getDrawable(icon).mutate();
        glyph.setTint(selected ? accent() : (ink ? Color.BLACK : 0xFF69766D));
        glyph.setBounds(0, 0, dp(22), dp(22));
        item.setCompoundDrawables(null, glyph, null, null);
        item.setCompoundDrawablePadding(dp(3));
        item.setSelected(selected);
        return item;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), 0, dp(8), 0);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void place(LinearLayout row, View view, float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        params.setMargins(dp(2), 0, dp(2), 0);
        row.addView(view, params);
    }

    private void drawChrome() {
        root.setBackgroundColor(paper());
        getWindow().setStatusBarColor(chrome());
        getWindow().setNavigationBarColor(chrome());
        tabs.setBackgroundColor(chrome());
        tabs.setPadding(dp(16), dp(6), dp(16), dp(6));
        footer.setBackgroundColor(chrome());
        footer.setPadding(dp(12), dp(6), dp(12), dp(6));
        tabs.removeAllViews();
        place(tabs, navigation("在线", R.drawable.ic_online, screen == Screen.ONLINE, this::showOnline), 1);
        place(tabs, navigation("离线书库", R.drawable.ic_shelf, screen != Screen.ONLINE, this::showShelf), 1);
        place(tabs, navigation("设置", R.drawable.ic_settings, false, this::settings), 1);
        drawFooter();
    }

    private void drawFooter() {
        footer.removeAllViews();
        if (screen == Screen.ONLINE && !readerMode.isEmpty()) {
            if (ink) {
                place(footer, button("上一页", () -> browser.turn(-1)), 1);
                place(footer, button("下一页", () -> browser.turn(1)), 1);
            }
            place(footer, button("下载原件", this::downloadReader), 1);
        } else if (screen == Screen.TEXT) {
            pageBack = button("上一页", () -> turnOffline(-1));
            pageNext = button("下一页", () -> turnOffline(1));
            pageNumber = label("", 14);
            pageNumber.setGravity(Gravity.CENTER);
            pageNumber.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            place(footer, pageBack, 1);
            place(footer, pageNumber, 1);
            place(footer, pageNext, 1);
            updatePageControls();
        }
        footer.setVisibility(footer.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void show(Screen next, View content) {
        if (screen == Screen.ONLINE && next != Screen.ONLINE && browser != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(browser.getWindowToken(), 0);
            browser.clearFocus();
            root.setFocusableInTouchMode(true);
            root.requestFocus();
        }
        screenVersion++;
        screen = next;
        if (next != Screen.TEXT) {
            pages = null;
            textPage = null;
            openBook = null;
        }
        for (int i = frame.getChildCount() - 1; i >= 0; i--) {
            View child = frame.getChildAt(i);
            if (child != browser && child != content) frame.removeViewAt(i);
        }
        if (browser != null) {
            browser.setVisibility(next == Screen.ONLINE ? View.VISIBLE : View.GONE);
            if (next == Screen.ONLINE) browser.onResume();
            else browser.onPause();
        }
        if (content.getParent() == null) frame.addView(content, new FrameLayout.LayoutParams(-1, -1));
        prefs.edit().putBoolean("offline", next != Screen.ONLINE).apply();
        drawChrome();
    }

    private void showOnline() {
        if (switchingInstance) return;
        if (instance == null) {
            LinearLayout welcome = column();
            welcome.setGravity(Gravity.CENTER);
            welcome.setPadding(dp(32), dp(24), dp(32), dp(24));
            ImageView mark = new ImageView(this);
            mark.setImageResource(R.drawable.ic_novels);
            mark.setContentDescription(null);
            LinearLayout.LayoutParams markSize = new LinearLayout.LayoutParams(dp(72), dp(72));
            markSize.bottomMargin = dp(24);
            welcome.addView(mark, markSize);
            TextView eyebrow = label("YOUR PERSONAL LIBRARY", 11);
            eyebrow.setTextColor(ink ? Color.BLACK : 0xFF69766D);
            eyebrow.setLetterSpacing(0.12f);
            eyebrow.setGravity(Gravity.CENTER);
            welcome.addView(eyebrow);
            TextView title = label("Novels.db", 32);
            title.setGravity(Gravity.CENTER);
            title.setTypeface(null, Typeface.BOLD);
            title.setPadding(0, dp(8), 0, 0);
            welcome.addView(title);
            TextView help = label("连接你的私人书库，随时搜索与阅读。", 15);
            help.setGravity(Gravity.CENTER);
            help.setTextColor(ink ? Color.BLACK : 0xFF69766D);
            help.setPadding(0, dp(12), 0, dp(28));
            welcome.addView(help);
            Button connect = button("连接实例", this::settings);
            connect.setTextColor(Color.WHITE);
            connect.setTypeface(null, Typeface.BOLD);
            connect.setBackground(surface(ink ? Color.BLACK : accent(), 8, 0));
            connect.setMinHeight(dp(52));
            welcome.addView(connect, new LinearLayout.LayoutParams(dp(200), -2));
            ScrollView welcomeScroll = new ScrollView(this);
            welcomeScroll.setFillViewport(true);
            welcomeScroll.addView(welcome);
            show(Screen.ONLINE, welcomeScroll);
            return;
        }
        boolean created = browser == null;
        if (created) {
            browser = new Browser(this, instance, controls, this);
            browser.setInk(ink);
        }
        show(Screen.ONLINE, browser);
        if (created) browser.loadUrl(instance.base.toString());
    }

    private void settings() {
        if (switchingInstance) return;
        LinearLayout fields = column();
        fields.setPadding(dp(24), dp(4), dp(24), dp(4));
        TextView addressLabel = label("实例地址", 14);
        fields.addView(addressLabel);
        EditText address = new EditText(this);
        address.setId(View.generateViewId());
        addressLabel.setLabelFor(address.getId());
        address.setSingleLine();
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setHint("https://example.org/library/");
        if (instance != null) address.setText(instance.base.toString());
        fields.addView(address);
        fields.addView(label("局域网 HTTP 不加密，请仅在可信网络使用。", 14));

        CheckBox mode = new CheckBox(this);
        mode.setText("墨水屏模式 · 高对比灰阶");
        mode.setChecked(ink);
        mode.setMinHeight(dp(48));
        fields.addView(mode);
        AlertDialog panel = dialog().setTitle("设置").setView(fields)
            .setNegativeButton("取消", null)
            .setNeutralButton("返回实例首页", (dialog, which) -> {
                showOnline();
                if (browser != null) browser.loadUrl(instance.base.toString());
            })
            .setPositiveButton("保存", null).create();
        panel.show();
        panel.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(instance == null ? View.GONE : View.VISIBLE);
        panel.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String entered = address.getText().toString().trim();
            Instance next = instance;
            if (!entered.isEmpty()) {
                try {
                    next = Instance.parse(entered);
                } catch (IllegalArgumentException error) {
                    address.setError("请输入完整的 HTTP 或 HTTPS 实例地址。");
                    return;
                }
            } else if (instance != null) {
                address.setError("请输入实例地址。");
                return;
            }
            boolean reconnect = next != null && (instance == null || !next.base.equals(instance.base));
            instance = next;
            ink = mode.isChecked();
            prefs.edit().putBoolean("ink", ink).apply();
            panel.dismiss();
            if (reconnect) {
                connectNewInstance();
            } else if (screen == Screen.SHELF) {
                if (browser != null) browser.setInk(ink);
                showShelf();
            } else {
                if (browser != null) browser.setInk(ink);
                if (textPage != null) {
                    textPage.setBackgroundColor(paper());
                    textPage.setTextColor(primaryText());
                }
                drawChrome();
            }
        });
    }

    private void connectNewInstance() {
        destroyBrowser();
        readerMode = "";
        switchingInstance = true;
        TextView waiting = label("正在连接实例…", 16);
        waiting.setGravity(Gravity.CENTER);
        show(Screen.ONLINE, waiting);
        // Cookie scopes do not include ports. Clear the old session before loading a different
        // instance, including one which shares the old host.
        CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(removed -> {
            switchingInstance = false;
            cookies.flush();
            prefs.edit().putString("instance", instance.base.toString()).apply();
            if (screen == Screen.ONLINE && !isDestroyed() && !isFinishing()) showOnline();
        });
    }

    private void showShelf() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout list = column();
        list.setPadding(dp(24), dp(32), dp(24), dp(32));
        list.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int inset = Math.max(dp(24), (right - left - dp(640)) / 2);
            if (view.getPaddingLeft() != inset) view.setPadding(inset, dp(32), inset, dp(32));
        });
        TextView eyebrow = label("YOUR LIBRARY", 11);
        eyebrow.setLetterSpacing(0.1f);
        eyebrow.setTextColor(ink ? Color.BLACK : 0xFF69766D);
        list.addView(eyebrow);
        TextView title = label("离线书库", 28);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(0, dp(6), 0, 0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        list.addView(title);
        try {
            List<Library.Book> books = library.list();
            TextView description = label(books.isEmpty() ? "将喜欢的书保存下来，随时阅读。" : "已下载 " + books.size() + " 本 · 保存在此设备", 14);
            description.setTextColor(ink ? Color.BLACK : 0xFF69766D);
            description.setPadding(0, dp(8), 0, dp(24));
            list.addView(description);
            if (books.isEmpty()) {
                LinearLayout empty = column();
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(24), dp(32), dp(24), dp(32));
                empty.setBackground(shape(ink ? Color.WHITE : 0xFFEEEFE6, 12, ink ? Color.BLACK : 0xFFDFE3D7));
                ImageView icon = new ImageView(this);
                icon.setImageResource(R.drawable.ic_shelf);
                icon.setColorFilter(accent());
                empty.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
                TextView emptyTitle = label("书库还是空的", 18);
                emptyTitle.setTypeface(null, Typeface.BOLD);
                emptyTitle.setGravity(Gravity.CENTER);
                emptyTitle.setPadding(0, dp(16), 0, dp(8));
                empty.addView(emptyTitle);
                TextView hint = label("打开在线书籍后，选择「下载原件」即可在这里阅读。", 14);
                hint.setTextColor(ink ? Color.BLACK : 0xFF69766D);
                hint.setGravity(Gravity.CENTER);
                empty.addView(hint);
                Button online = button("前往在线实例", this::showOnline);
                LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
                action.topMargin = dp(20);
                empty.addView(online, action);
                list.addView(empty);
            }
            for (Library.Book book : books) {
                LinearLayout item = row();
                item.setPadding(dp(16), dp(12), dp(12), dp(12));
                item.setBackground(shape(ink ? Color.WHITE : 0xFFFFFEFA, 12, ink ? Color.BLACK : 0xFFDFE3D9));
                Button open = button(book.name, () -> openOffline(book));
                open.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                open.setMaxLines(2);
                open.setEllipsize(TextUtils.TruncateAt.END);
                open.setBackground(surface(ink ? Color.WHITE : 0xFFFFFEFA, 8, 0));
                open.setContentDescription("打开 " + book.name);
                place(item, open, 1);
                Button menu = button("管理", () -> bookActions(book));
                menu.setContentDescription("管理 " + book.name);
                item.addView(menu, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
                card.bottomMargin = dp(12);
                list.addView(item, card);
            }
        } catch (IOException error) {
            list.addView(label("无法读取下载书目。", 16));
        }
        scroll.addView(list);
        show(Screen.SHELF, scroll);
    }

    private void bookActions(Library.Book book) {
        dialog().setTitle(book.name).setItems(new String[] {"使用其他应用打开", "保存原件到设备", "删除下载"},
            (dialog, index) -> {
                if (index == 0) openExternal(book);
                if (index == 1) export(book);
                if (index == 2) confirmDelete(book);
            }).show();
    }

    private void confirmDelete(Library.Book book) {
        dialog().setTitle("删除下载？").setMessage(book.name)
            .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, index) -> {
                try {
                    library.delete(book);
                    revokeUriPermission(book.uri(this), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    prefs.edit().remove("position:" + book.id).apply();
                    showShelf();
                } catch (IOException error) {
                    message("删除失败，请重试。");
                }
            }).show();
    }

    private void openOffline(Library.Book book) {
        if (!book.isText()) {
            bookActions(book);
            return;
        }
        LinearLayout document = column();
        document.setBackgroundColor(paper());
        TextView title = label(book.name, 16);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(18), dp(9), dp(18), dp(8));
        document.addView(title);
        textPage = label("正在打开文件…", 19);
        textPage.setBackgroundColor(paper());
        textPage.setLineSpacing(dp(3), 1.25f);
        textPage.setIncludeFontPadding(false);
        textPage.setFocusableInTouchMode(true);
        textPage.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        textPage.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        textPage.setPadding(dp(18), dp(6), dp(18), dp(6));
        document.addView(textPage, new LinearLayout.LayoutParams(-1, 0, 1));
        openBook = book;
        resumeOffset = prefs.getInt("position:" + book.id, 0);
        show(Screen.TEXT, document);
        textPage.requestFocus();
        TextView view = textPage;
        int request = screenVersion;
        view.addOnLayoutChangeListener((changed, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (view == textPage && pages != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                pages.measure(view, resumeOffset);
                refreshPage();
            }
        });
        IO.execute(() -> {
            try {
                String content = TextPages.read(book);
                onUi(() -> {
                    if (request != screenVersion) return;
                    pages = new TextPages(content);
                    if (view.getWidth() > 0 && view.getHeight() > 0) {
                        pages.measure(view, resumeOffset);
                        refreshPage();
                    }
                });
            } catch (IOException error) {
                onUi(() -> {
                    if (request != screenVersion) return;
                    view.setText(error instanceof Transfers.Problem ? error.getMessage()
                        : "无法读取此文本编码或文件。可从书库选择其他应用打开。");
                });
            }
        });
    }

    private void turnOffline(int direction) {
        if (pages == null) return;
        pages.turn(direction, textPage);
        resumeOffset = pages.position();
        prefs.edit().putInt("position:" + openBook.id, resumeOffset).apply();
        refreshPage();
    }

    private void refreshPage() {
        textPage.setText(pages.content(textPage));
        updatePageControls();
    }

    private void updatePageControls() {
        pageBack.setEnabled(pages != null && pages.canTurnBack());
        pageNext.setEnabled(pages != null && pages.canTurnForward(textPage));
        pageNumber.setText(pages == null ? "" : "第 " + pages.pageNumber() + " 页");
    }

    private void openExternal(Library.Book book) {
        Uri uri = book.uri(this);
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, book.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newUri(getContentResolver(), book.name, uri));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException error) {
            message("未安装可打开此格式的应用。可通过「管理」保存原件。");
        }
    }

    private void export(Library.Book book) {
        exportId = book.id;
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(book.mime)
                .putExtra(Intent.EXTRA_TITLE, book.name), EXPORT);
        } catch (ActivityNotFoundException error) {
            exportId = null;
            message("设备上没有系统文件选择器。");
        }
    }

    @Override public void pickUpload(ValueCallback<Uri[]> callback, String[] accept) {
        if (upload != null) upload.onReceiveValue(null);
        upload = callback;
        // The server's wordlist form accepts JSON.
        String type = "application/json";
        for (String item : accept) {
            if (item.contains("/")) { type = item; break; }
        }
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(type), UPLOAD);
        } catch (ActivityNotFoundException error) {
            upload.onReceiveValue(null);
            upload = null;
            message("设备上没有系统文件选择器。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (uri != null && !"content".equals(uri.getScheme())) uri = null;
        if (request == UPLOAD && upload != null) {
            upload.onReceiveValue(uri == null ? null : new Uri[] {uri});
            upload = null;
        }
        if (request == EXPORT) {
            String bookId = exportId;
            exportId = null;
            if (uri == null || bookId == null) return;
            Uri destination = uri;
            IO.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(destination, "w")) {
                    if (out == null) throw new IOException("No output stream");
                    Files.copy(library.get(bookId).file.toPath(), out);
                    onUi(() -> message("原件已保存。"));
                } catch (IOException | SecurityException error) {
                    onUi(() -> message("保存失败，请重新选择位置。"));
                }
            });
        }
    }

    @Override public void readerChanged(String mode) {
        readerMode = mode;
        if (screen == Screen.ONLINE) drawFooter();
    }

    @Override public void download(URI url) {
        Transfers transfers = transfers();
        transfer(transfers, new Transfers.Source(url, null, -1));
    }

    private Transfers transfers() {
        return new Transfers(instance, library, browser.getSettings().getUserAgentString());
    }

    private void downloadReader() {
        String url = browser.getUrl();
        if (url == null || readerMode.isEmpty()) return;
        boolean folder = "folder".equals(readerMode);
        Transfers client = transfers();
        int request = screenVersion;
        IO.execute(() -> {
            try {
                List<Transfers.Choice> files = client.readerChoices(URI.create(url), folder);
                onUi(() -> {
                    if (request != screenVersion || browser == null || !url.equals(browser.getUrl())) return;
                    if (files.isEmpty()) {
                        message("阅读清单里没有可下载的文件。");
                    } else if (folder) {
                        String[] names = new String[files.size()];
                        for (int i = 0; i < names.length; i++) names[i] = files.get(i).label();
                        dialog().setTitle("选择要下载的文件").setItems(names,
                            (dialog, index) -> transfer(client, files.get(index).source()))
                            .setNegativeButton("取消", null).show();
                    } else {
                        transfer(client, files.get(0).source());
                    }
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> transferError(error));
            }
        });
    }

    private void transfer(Transfers client, Transfers.Source source) {
        if (source == null) {
            message("这是容器内文件的只读预览。请从搜索结果下载文档。");
            return;
        }
        if (downloading) {
            message("正在下载，请完成后再试。");
            return;
        }
        downloading = true;
        message("正在下载…");
        IO.execute(() -> {
            try {
                Library.Book book = client.save(source);
                onUi(() -> {
                    message("已下载到离线书库 · " + book.name);
                    if (screen == Screen.SHELF) showShelf();
                });
            } catch (IOException | IllegalArgumentException error) {
                onUi(() -> transferError(error));
            } finally {
                onUi(() -> downloading = false);
            }
        });
    }

    private void transferError(Exception error) {
        message(error instanceof Transfers.Problem ? error.getMessage() : "下载失败，请检查会话和网络后重试。");
    }

    private void onUi(Runnable action) {
        runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) action.run(); });
    }

    @Override public void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (screen == Screen.TEXT && event.hasNoModifiers()
                && (key == KeyEvent.KEYCODE_PAGE_UP || key == KeyEvent.KEYCODE_PAGE_DOWN)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                turnOffline(key == KeyEvent.KEYCODE_PAGE_UP ? -1 : 1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // The platform callback registered above handles API 33 and later.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (screen == Screen.TEXT) showShelf();
        else if (screen == Screen.SHELF && instance != null) showOnline();
        else if (screen == Screen.ONLINE && browser != null && browser.canGoBack()) browser.goBack();
        else finish();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("exportId", exportId);
    }

    @Override protected void onStop() {
        super.onStop();
        if (browser != null) CookieManager.getInstance().flush();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        destroyBrowser();
    }

    private void destroyBrowser() {
        if (upload != null) {
            upload.onReceiveValue(null);
            upload = null;
        }
        if (browser != null) {
            browser.stopLoading();
            frame.removeView(browser);
            browser.destroy();
            browser = null;
        }
    }
}
