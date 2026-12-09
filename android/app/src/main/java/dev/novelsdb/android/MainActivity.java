package dev.novelsdb.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.longbridge.nsh.NshComponent;
import com.longbridge.nsh.NshView;

import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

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

    private NshView shell;
    private FrameLayout root;
    private FrameLayout frame;
    private boolean shellStarted;
    private boolean settingsOpen;
    private List<Map<String, String>> shelfBooks = Collections.emptyList();
    private boolean shelfError;
    private Library.Book openBook;
    private TextPages pages;
    private TextView textPage;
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

        root = new FrameLayout(this);
        root.setFocusableInTouchMode(true);
        frame = new FrameLayout(this);
        shell = new NshView(this);
        shell.setErrorListener(error -> {
            Log.e("NovelsShell", error);
            message("无法打开应用界面。");
        });
        shell.registerComponent("novels.document", context -> new DocumentSurface());
        registerShellActions();
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));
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
        shell.setParams(shellState());
        shellStarted = shell.loadAssetBundle("nsh");
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private int paper() { return ink ? Color.WHITE : 0xFFF6F5F0; }
    private int chrome() { return ink ? Color.WHITE : 0xFFFFFEFA; }
    private int primaryText() { return ink ? Color.BLACK : 0xFF263B31; }

    AlertDialog.Builder dialog() {
        return ink ? new AlertDialog.Builder(this, R.style.InkDialog) : new AlertDialog.Builder(this);
    }

    // The trusted bundle mounts this slot for the session WebView or the measured text page.
    // Reparent the frame instead of rebuilding either document when the shell changes routes.
    private final class DocumentSurface implements NshComponent {
        private final FrameLayout container = new FrameLayout(MainActivity.this);

        DocumentSurface() {
            if (frame.getParent() instanceof ViewGroup parent) parent.removeView(frame);
            container.addView(frame, new FrameLayout.LayoutParams(-1, -1));
            if (textPage != null) textPage.requestFocus();
        }

        @Override public View view() { return container; }
        @Override public void setProp(String name, Object value) {}
        @Override public void destroy() { container.removeView(frame); }
    }

    private void registerShellActions() {
        shell.handle("novels.navigate", (data, reply) -> {
            if ("online".equals(data)) showOnline();
            else if ("shelf".equals(data)) showShelf();
            else if ("settings".equals(data)) openSettings();
            else if ("cancelSettings".equals(data)) closeSettings();
            else {
                reply.reject("未知页面。");
                return;
            }
            reply.resolve(null);
        });
        shell.handle("novels.saveSettings", (data, reply) -> {
            if (!(data instanceof Map<?, ?> fields) || !(fields.get("address") instanceof String entered)
                    || !(fields.get("ink") instanceof Boolean enabled)) {
                reply.reject("无法读取设置。");
                return;
            }
            try {
                saveSettings(entered, enabled);
                reply.resolve(null);
            } catch (IllegalArgumentException error) {
                reply.reject(error.getMessage());
            }
        });
        shell.handle("novels.instanceHome", (data, reply) -> {
            if (instance != null && !switchingInstance) {
                showOnline();
                browser.loadUrl(instance.base.toString());
            }
            reply.resolve(null);
        });
        shell.handle("novels.openBook", (data, reply) -> {
            withBook(data, this::openOffline);
            reply.resolve(null);
        });
        shell.handle("novels.manageBook", (data, reply) -> {
            withBook(data, this::bookActions);
            reply.resolve(null);
        });
        shell.handle("novels.turn", (data, reply) -> {
            if (!settingsOpen && data instanceof Number value) {
                int direction = value.intValue();
                if (direction == -1 || direction == 1) {
                    if (screen == Screen.TEXT) turnOffline(direction);
                    else if (screen == Screen.ONLINE && browser != null && ink && !readerMode.isEmpty()) {
                        browser.turn(direction);
                    }
                }
            }
            reply.resolve(null);
        });
        shell.handle("novels.download", (data, reply) -> {
            if (!settingsOpen && screen == Screen.ONLINE && browser != null) downloadReader();
            reply.resolve(null);
        });
    }

    private void withBook(Object id, Consumer<Library.Book> action) {
        if (settingsOpen || screen != Screen.SHELF || !(id instanceof String key)) return;
        try {
            action.accept(library.get(key));
        } catch (IOException error) {
            message("无法读取此书目。");
            showShelf();
        }
    }

    private Map<String, Object> shellState() {
        Map<String, Object> state = new HashMap<>();
        state.put("screen", settingsOpen ? "settings" : screen.name().toLowerCase(Locale.ROOT));
        state.put("address", instance == null ? "" : instance.base.toString());
        state.put("switching", switchingInstance);
        state.put("ink", ink);
        state.put("readingOnline", browser != null && !readerMode.isEmpty());
        if (screen == Screen.SHELF) {
            state.put("books", shelfBooks);
            state.put("shelfError", shelfError);
        } else if (openBook != null) {
            state.put("title", openBook.name);
            state.put("page", pages == null ? 0 : pages.pageNumber());
            state.put("canTurnBack", pages != null && pages.canTurnBack());
            state.put("canTurnForward", pages != null && pages.canTurnForward(textPage));
        }
        return state;
    }

    private void publish() {
        root.setBackgroundColor(paper());
        getWindow().setStatusBarColor(chrome());
        getWindow().setNavigationBarColor(chrome());
        if (shellStarted) shell.send("novels.state", shellState());
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
        root.requestFocus();
    }

    private void updateBrowserVisibility() {
        if (browser == null) return;
        boolean visible = screen == Screen.ONLINE && !settingsOpen;
        browser.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) browser.onResume();
        else {
            browser.clearFocus();
            browser.onPause();
        }
    }

    private void show(Screen next, View content) {
        if (settingsOpen || (screen == Screen.ONLINE && next != Screen.ONLINE && browser != null)) {
            hideKeyboard();
        }
        settingsOpen = false;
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
        updateBrowserVisibility();
        if (content != null && content.getParent() == null) {
            frame.addView(content, new FrameLayout.LayoutParams(-1, -1));
        }
        prefs.edit().putBoolean("offline", next != Screen.ONLINE).apply();
        publish();
    }

    private void showOnline() {
        if (switchingInstance) return;
        boolean created = instance != null && browser == null;
        if (created) {
            browser = new Browser(this, instance, controls, this);
            browser.setInk(ink);
        }
        show(Screen.ONLINE, browser);
        if (created) browser.loadUrl(instance.base.toString());
    }

    private void openSettings() {
        if (settingsOpen || switchingInstance) return;
        if (screen == Screen.ONLINE && browser != null) hideKeyboard();
        settingsOpen = true;
        updateBrowserVisibility();
        publish();
    }

    private void closeSettings() {
        if (!settingsOpen) return;
        hideKeyboard();
        settingsOpen = false;
        updateBrowserVisibility();
        publish();
    }

    private void saveSettings(String entered, boolean enabled) {
        if (!settingsOpen || switchingInstance) return;
        entered = entered.trim();
        if (entered.isEmpty() && instance != null) throw new IllegalArgumentException("请输入实例地址。");
        Instance next = entered.isEmpty() ? null : Instance.parse(entered);
        boolean reconnect = next != null && (instance == null || !next.base.equals(instance.base));
        instance = next;
        ink = enabled;
        prefs.edit().putBoolean("ink", ink).apply();
        if (reconnect) {
            connectNewInstance();
        } else {
            if (browser != null) browser.setInk(ink);
            if (textPage != null) {
                textPage.setBackgroundColor(paper());
                textPage.setTextColor(primaryText());
            }
            closeSettings();
        }
    }

    private void connectNewInstance() {
        destroyBrowser();
        readerMode = "";
        switchingInstance = true;
        show(Screen.ONLINE, null);
        // Cookies are shared across ports. Clear the old session before loading the new instance.
        CookieManager cookies = CookieManager.getInstance();
        String address = instance.base.toString();
        cookies.removeAllCookies(removed -> {
            cookies.flush();
            prefs.edit().putString("instance", address).apply();
            onUi(() -> {
                switchingInstance = false;
                if (screen == Screen.ONLINE) showOnline();
                else publish();
            });
        });
    }

    private void loadShelf() {
        List<Map<String, String>> books = new ArrayList<>();
        try {
            for (Library.Book book : library.list()) {
                Map<String, String> entry = new HashMap<>();
                entry.put("id", book.id);
                entry.put("name", book.name);
                books.add(entry);
            }
            shelfError = false;
        } catch (IOException error) {
            shelfError = true;
        }
        shelfBooks = books;
    }

    private void showShelf() {
        loadShelf();
        show(Screen.SHELF, null);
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
        textPage = new TextView(this);
        textPage.setText("正在打开文件…");
        textPage.setTextSize(19);
        textPage.setTextColor(primaryText());
        textPage.setBackgroundColor(paper());
        textPage.setLineSpacing(dp(3), 1.25f);
        textPage.setIncludeFontPadding(false);
        textPage.setFocusableInTouchMode(true);
        textPage.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        textPage.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        textPage.setPadding(dp(18), dp(6), dp(18), dp(6));
        openBook = book;
        resumeOffset = prefs.getInt("position:" + book.id, 0);
        show(Screen.TEXT, textPage);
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
        publish();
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
        if (readerMode.equals(mode)) return;
        readerMode = mode;
        if (screen == Screen.ONLINE) publish();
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
                    if (request != screenVersion || settingsOpen || browser == null || !url.equals(browser.getUrl())) return;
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
                    if (screen == Screen.SHELF) {
                        loadShelf();
                        publish();
                    }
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
        if (!settingsOpen && screen == Screen.TEXT && event.hasNoModifiers()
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
        if (settingsOpen) closeSettings();
        else if (screen == Screen.TEXT) showShelf();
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
        shellStarted = false;
        shell.destroy();
        destroyBrowser();
        super.onDestroy();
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
