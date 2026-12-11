package dev.novelsdb.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.LinearLayout;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
    private volatile Instance instance;
    private Browser browser;
    private String readerMode = "";
    private String controls;
    private boolean ink;
    private boolean volumePageKeys;
    private boolean readingLayout;
    private boolean downloading;
    private boolean switchingInstance;
    private enum Screen { DISCOVER, FILES, LEADERBOARD, SHELF, HISTORY, MORE, ANALYSIS, WEB, TEXT }
    private Screen screen = Screen.DISCOVER;
    private Screen readerReturn = Screen.SHELF;
    private Screen webReturn = Screen.MORE;
    private int leaderboardHistoryStart;
    private boolean enteringLeaderboard;

    private NshView shell;
    private FrameLayout root;
    private FrameLayout frame;
    private ReaderStatusBar readerStatus;
    private boolean shellStarted;
    private boolean settingsOpen;
    private boolean loginRequired;
    private boolean signingIn;
    private record OnlineRead(Library.Book book, URI page) {}
    private OnlineRead webRead;
    private OnlineRead watchedWebRead;
    private ReadingLog reading;
    private List<Library.Book> shelfBooks = Collections.emptyList();
    private boolean shelfError;
    private boolean recoveringFolders;

    private String searchQuery = "";
    private String searchId = "";
    private int nextSearchPage;
    private int searchVersion;
    private boolean searchLoading;
    private boolean searchSubmitted;
    private String searchError = "";
    private List<Map<String, Object>> searchItems = new ArrayList<>();

    private String directoryPath = "";
    private int directoryVersion;
    private boolean directoryLoading;
    private String directoryError = "";
    private Catalog.Directory directory;
    private String opening = "";

    private Library.Book openBook;
    private TextPages pages;
    private ReaderPageView textPage;
    private int resumeOffset;
    private int screenVersion;
    private ValueCallback<Uri[]> upload;
    private String exportId;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("reader", MODE_PRIVATE);
        reading = new ReadingLog(prefs);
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
        volumePageKeys = prefs.getBoolean("volumePageKeys", false);
        String address = prefs.getString("instance", "");
        if (!address.isEmpty()) instance = Instance.parse(address);
        if (saved != null) exportId = saved.getString("exportId");

        root = new FrameLayout(this);
        root.setFocusableInTouchMode(true);
        frame = new FrameLayout(this);
        readerStatus = new ReaderStatusBar(this);
        shell = new NshView(this);
        shell.setErrorListener(error -> {
            Log.e("NovelsShell", error);
            message("无法打开应用界面。");
        });
        shell.registerComponent("novels.document", context -> new DocumentSurface());
        registerShellActions();
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            if (Build.VERSION.SDK_INT < 35) {
                WindowManager.LayoutParams attributes = getWindow().getAttributes();
                attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(attributes);
            }
            root.setClipToPadding(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                if (readingLayout) positionReaderStatus(insets);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        String initial = prefs.getString("tab", prefs.getBoolean("offline", false) ? "shelf" : "discover");
        navigate(initial);
        if (screen == Screen.DISCOVER && instance != null) checkSession();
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
            if (data instanceof String target) navigate(target);
            reply.resolve(null);
        });
        shell.handle("novels.saveSettings", (data, reply) -> {
            if (!(data instanceof Map<?, ?> fields) || !(fields.get("address") instanceof String entered)
                    || !(fields.get("ink") instanceof Boolean enabled)
                    || !(fields.get("volumePageKeys") instanceof Boolean useVolume)) {
                reply.reject("无法读取设置。");
                return;
            }
            try {
                saveSettings(entered, enabled, useVolume);
                reply.resolve(null);
            } catch (IllegalArgumentException error) {
                reply.reject(error.getMessage());
            }
        });
        shell.handle("novels.web", (data, reply) -> {
            if (data instanceof String destination) openWebTool(destination);
            reply.resolve(null);
        });
        shell.handle("novels.search", (data, reply) -> {
            if (data instanceof String query) search(query, 1);
            reply.resolve(null);
        });
        shell.handle("novels.moreSearch", (data, reply) -> {
            if (nextSearchPage > 0) search(searchQuery, nextSearchPage);
            reply.resolve(null);
        });
        shell.handle("novels.directory", (data, reply) -> {
            if (data instanceof String target) loadDirectory(target, "");
            reply.resolve(null);
        });
        shell.handle("novels.moreFiles", (data, reply) -> {
            if (directory != null && !directory.cursor().isEmpty()) {
                loadDirectory(directory.path(), directory.cursor());
            }
            reply.resolve(null);
        });
        shell.handle("novels.openDiscovery", (data, reply) -> {
            if (screen == Screen.DISCOVER && data instanceof String entry && instance != null) {
                if (Catalog.isDocument(entry)) {
                    URI page = Catalog.readerPage(instance, entry);
                    downloadAndOpen(() -> page);
                } else {
                    try {
                        URI preview = instance.base.resolve(entry);
                        if (instance.route(preview).equals("/reader")) showWeb(preview, Screen.DISCOVER);
                    } catch (IllegalArgumentException error) {
                        reply.reject("实例返回的预览地址无效。");
                        return;
                    }
                }
            }
            reply.resolve(null);
        });
        shell.handle("novels.openFile", (data, reply) -> {
            if (screen == Screen.FILES && data instanceof String path && instance != null) {
                Catalog client = catalog();
                downloadAndOpen(() -> client.openFile(path));
            }
            reply.resolve(null);
        });
        shell.handle("novels.openBook", (data, reply) -> {
            withBook(data, this::openSaved);
            reply.resolve(null);
        });
        shell.handle("novels.manageBook", (data, reply) -> {
            withBook(data, this::bookActions);
            reply.resolve(null);
        });
    }

    private void navigate(String target) {
        switch (target) {
            case "discover" -> showNative(Screen.DISCOVER);
            case "files" -> showNative(Screen.FILES);
            case "leaderboard" -> showLeaderboard();
            case "shelf" -> showNative(Screen.SHELF);
            case "history" -> showNative(Screen.HISTORY);
            case "more" -> showNative(Screen.MORE);
            case "analysis" -> showNative(Screen.ANALYSIS);
            case "settings" -> openSettings();
            case "cancelSettings" -> closeSettings();
            default -> { }
        }
    }

    private void showNative(Screen next) {
        if (next == Screen.SHELF || next == Screen.HISTORY || next == Screen.ANALYSIS) loadShelf();
        show(next, null);
        if (next == Screen.SHELF) recoverShelfFolders();
        if (next == Screen.FILES && directory == null && !directoryLoading && directoryError.isEmpty()) {
            loadDirectory(directoryPath, "");
        }
    }

    private void showLeaderboard() {
        if (instance == null) {
            showNative(Screen.LEADERBOARD);
        } else if (!switchingInstance && !(screen == Screen.WEB && webReturn == Screen.LEADERBOARD)) {
            showWeb(instance.base.resolve("leaderboard"), Screen.LEADERBOARD);
            enteringLeaderboard = true;
            prefs.edit().putString("tab", "leaderboard").apply();
        }
    }

    private void openWebTool(String destination) {
        if (instance == null) {
            openSettings();
            return;
        }
        switch (destination) {
            case "signIn" -> {
                showWeb(instance.base.resolve("login"), activeTab());
                signingIn = true;
            }
            case "online" -> showWeb(null, activeTab());
            case "home" -> showWeb(instance.base, activeTab());
            case "words" -> showWeb(instance.base.resolve("character-lookup"), Screen.MORE);
            case "account" -> showWeb(instance.base.resolve("account"), Screen.MORE);
            default -> { }
        }
    }

    private void withBook(Object id, Consumer<Library.Book> action) {
        if (settingsOpen || !(id instanceof String key)) return;
        if (screen != Screen.SHELF && screen != Screen.HISTORY && screen != Screen.ANALYSIS) return;
        try {
            action.accept(library.get(key));
        } catch (IOException error) {
            message("无法读取此书目。");
            loadShelf();
            publish();
        }
    }

    private Screen activeTab() {
        if (settingsOpen || screen == Screen.ANALYSIS) return Screen.MORE;
        if (screen == Screen.WEB) return webReturn;
        if (screen == Screen.TEXT) return readerReturn;
        return screen;
    }

    private List<Map<String, Object>> bookRows(List<Library.Book> books) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Library.Book book : books) {
            Map<String, Object> row = new HashMap<>();
            row.put("id", book.id);
            row.put("name", book.name);
            row.put("opened", reading.lastOpened(book));
            row.put("reads", reading.count(book));
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> shelfFolderRows() {
        Map<Library.Folder, List<Library.Book>> groups = new LinkedHashMap<>();
        for (Library.Book book : shelfBooks) {
            groups.computeIfAbsent(book.folder, key -> new ArrayList<>()).add(book);
        }
        Comparator<Library.Book> byName = Library.bookOrder();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            Library.Folder folder = entry.getKey();
            List<Library.Book> books = entry.getValue();
            books.sort(byName);
            String path = folder == null ? "" : folder.path();
            Map<String, Object> row = new HashMap<>();
            row.put("id", folder == null ? "" : Uri.encode(folder.instance()) + ":" + path);
            row.put("name", folder == null ? "未归类" : path.equals("/") ? path : path.substring(path.lastIndexOf('/') + 1));
            row.put("detail", path);
            row.put("books", bookRows(books));
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> shellState() {
        Map<String, Object> state = new HashMap<>();
        state.put("screen", settingsOpen ? "settings" : screen.name().toLowerCase(Locale.ROOT));
        state.put("tab", activeTab().name().toLowerCase(Locale.ROOT));
        state.put("address", instance == null ? "" : instance.base.toString());
        state.put("ink", ink);
        state.put("volumePageKeys", volumePageKeys);
        state.put("switching", switchingInstance);
        state.put("loginRequired", loginRequired);
        state.put("opening", opening);
        state.put("readingOnline", screen == Screen.WEB && browser != null && !readerMode.isEmpty());
        switch (screen) {
            case DISCOVER -> {
                state.put("searchQuery", searchQuery);
                state.put("searchItems", searchItems);
                state.put("searchLoading", searchLoading);
                state.put("searchSubmitted", searchSubmitted);
                state.put("searchError", searchError);
                state.put("searchMore", nextSearchPage > 0);
            }
            case FILES -> {
                state.put("directoryLoading", directoryLoading);
                state.put("directoryError", directoryError);
                state.put("directoryPath", directoryPath);
                if (directory != null) {
                    state.put("directoryTitle", directory.title());
                    state.put("directoryCrumbs", directory.breadcrumbs());
                    state.put("directoryItems", directory.items());
                    state.put("directoryMore", !directory.cursor().isEmpty());
                }
            }
            case SHELF -> {
                state.put("shelfFolders", shelfFolderRows());
                state.put("shelfError", shelfError);
            }
            case HISTORY, ANALYSIS -> {
                List<Library.Book> history = reading.recent(shelfBooks);
                state.put("history", bookRows(history));
                state.put("readingTotal", reading.total());
                state.put("downloadTotal", shelfBooks.size());
                state.put("shelfError", shelfError);
            }
            case TEXT -> {
                state.put("page", pages == null ? 0 : pages.pageNumber());
                state.put("percent", pages == null ? 0 : pages.progress(textPage.current));
            }
            default -> { }
        }
        return state;
    }

    private boolean isReading() {
        return !settingsOpen && (screen == Screen.TEXT || (screen == Screen.WEB && browser != null && !readerMode.isEmpty()));
    }

    @android.annotation.TargetApi(30)
    private void positionReaderStatus(WindowInsets insets) {
        int systemHeight = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
        int height = Math.max(systemHeight, readerStatus.height());
        FrameLayout.LayoutParams statusLayout = (FrameLayout.LayoutParams) readerStatus.getLayoutParams();
        if (statusLayout.height != height) {
            statusLayout.height = height;
            readerStatus.setLayoutParams(statusLayout);
        }
        int safeTop = root.getPaddingTop();
        readerStatus.setTranslationY(-safeTop);
        setReaderTopMargin(Math.max(0, height - safeTop));

        Rect camera = insets.getDisplayCutout() == null ? new Rect() : insets.getDisplayCutout().getBoundingRectTop();
        int left = camera.left < dp(70) ? Math.max(0, camera.right - root.getPaddingLeft()) : 0;
        int rightEdge = root.getWidth() - root.getPaddingRight();
        int right = !camera.isEmpty() && camera.right > rightEdge - dp(110)
            ? Math.max(0, rightEdge - camera.left) : 0;
        readerStatus.setSideClearance(left, right);
    }

    private void setReaderTopMargin(int margin) {
        FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) shell.getLayoutParams();
        if (layout.topMargin == margin) return;
        layout.topMargin = margin;
        shell.setLayoutParams(layout);
    }

    private void updateReadingSystemBars() {
        boolean readingNow = isReading();
        if (readingNow == readingLayout) return;
        readingLayout = readingNow;
        setReaderTopMargin(readingNow ? readerStatus.height() : 0);
        if (readingNow) root.addView(readerStatus, new FrameLayout.LayoutParams(-1, readerStatus.height()));
        else root.removeView(readerStatus);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsets insets = root.getRootWindowInsets();
            if (readingNow && insets != null) positionReaderStatus(insets);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (readingNow) controller.hide(WindowInsets.Type.systemBars());
                else controller.show(WindowInsets.Type.systemBars());
            }
            root.requestApplyInsets();
        } else {
            int appearance = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if (readingNow) appearance |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(appearance);
        }
    }

    private void publish() {
        updateReadingSystemBars();
        root.setBackgroundColor(paper());
        readerStatus.setColors(paper(), primaryText());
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
        boolean visible = screen == Screen.WEB && !settingsOpen;
        browser.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) browser.onResume();
        else {
            browser.clearFocus();
            browser.onPause();
        }
    }

    private void show(Screen next, View content) {
        if (next != Screen.TEXT && textPage != null) textPage.finishMotion();
        if (settingsOpen || (screen == Screen.WEB && next != Screen.WEB && browser != null)) {
            hideKeyboard();
        }
        settingsOpen = false;
        screenVersion++;
        screen = next;
        if (next != Screen.WEB) {
            signingIn = false;
            webRead = null;
            watchedWebRead = null;
        }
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
        if (next != Screen.WEB && next != Screen.TEXT && next != Screen.ANALYSIS) {
            prefs.edit().putString("tab", next.name().toLowerCase(Locale.ROOT)).apply();
        } else if (next == Screen.TEXT) {
            prefs.edit().putString("tab", "shelf").apply();
        }
        publish();
    }

    private void showWeb(URI page, Screen back) {
        if (switchingInstance || instance == null) return;
        boolean created = browser == null;
        if (created) {
            browser = new Browser(this, instance, controls, this);
            browser.setInk(ink);
        }
        if (page != null) readerMode = "";
        signingIn = false;
        webRead = null;
        watchedWebRead = null;
        webReturn = back;
        enteringLeaderboard = false;
        show(Screen.WEB, browser);
        if (page != null || created) browser.loadUrl((page == null ? instance.base : page).toString());
    }

    private void openSettings() {
        if (settingsOpen || switchingInstance) return;
        if (textPage != null) textPage.finishMotion();
        if (screen == Screen.WEB && browser != null) hideKeyboard();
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

    private void saveSettings(String entered, boolean enabled, boolean useVolume) {
        if (!settingsOpen || switchingInstance) return;
        entered = entered.trim();
        if (entered.isEmpty() && instance != null) throw new IllegalArgumentException("请输入实例地址。");
        Instance next = entered.isEmpty() ? null : Instance.parse(entered);
        boolean reconnect = next != null && (instance == null || !next.base.equals(instance.base));
        if (reconnect) instance = next;
        ink = enabled;
        volumePageKeys = useVolume;
        prefs.edit().putBoolean("ink", ink).putBoolean("volumePageKeys", volumePageKeys).apply();
        if (reconnect) {
            connectNewInstance();
        } else {
            if (browser != null) browser.setInk(ink);
            if (textPage != null) textPage.updateColors();
            closeSettings();
        }
    }

    private void connectNewInstance() {
        destroyBrowser();
        readerMode = "";
        switchingInstance = true;
        loginRequired = false;
        resetCatalog();
        show(Screen.DISCOVER, null);
        // Cookies are shared across ports. Clear the old session before loading the new instance.
        CookieManager cookies = CookieManager.getInstance();
        String address = instance.base.toString();
        cookies.removeAllCookies(removed -> {
            cookies.flush();
            prefs.edit().putString("instance", address).apply();
            onUi(() -> {
                switchingInstance = false;
                publish();
                if (screen == Screen.FILES) loadDirectory("", "");
                else if (screen == Screen.DISCOVER) checkSession();
            });
        });
    }

    private void resetCatalog() {
        searchVersion++;
        searchQuery = "";
        searchId = "";
        nextSearchPage = 0;
        searchLoading = false;
        searchSubmitted = false;
        searchError = "";
        searchItems = new ArrayList<>();
        directoryVersion++;
        directoryPath = "";
        directory = null;
        directoryLoading = false;
        directoryError = "";
    }

    private Catalog catalog() { return new Catalog(instance, transfers()); }

    private void checkSession() {
        if (instance == null || switchingInstance) return;
        Instance requested = instance;
        Transfers client = transfers();
        IO.execute(() -> {
            try {
                client.readJson(requested.base.resolve("api/account"));
                onUi(() -> { if (requested == instance) { loginRequired = false; publish(); } });
            } catch (IOException | JSONException error) {
                onUi(() -> {
                    if (requested == instance && status(error) == 401) { loginRequired = true; publish(); }
                });
            }
        });
    }

    private static int status(Exception error) {
        return error instanceof Transfers.Problem problem ? problem.status : 0;
    }

    private String catalogError(Exception error, boolean search) {
        int code = status(error);
        if (code == 401 || code == 302 || code == 303) {
            loginRequired = true;
            return "请登录实例后继续。";
        }
        if (code == 404 && search) return "此实例需要更新服务端才能在 App 内搜索。";
        if (code == 409 && !search) return "目录分页已过期，请刷新此目录。";
        if (code == 400 && search) return "检索词无效，请检查后重试。";
        if (code == 403) return "实例拒绝了请求，请检查账号权限。";
        return search ? "搜索失败，请检查网络后重试。" : "无法读取目录，请检查网络后重试。";
    }

    private void search(String query, int page) {
        if (instance == null || switchingInstance || searchLoading) return;
        query = query.trim();
        if (query.isEmpty()) {
            searchQuery = "";
            searchItems = new ArrayList<>();
            searchSubmitted = false;
            nextSearchPage = 0;
            searchId = "";
            searchError = "";
            publish();
            return;
        }
        searchQuery = query;
        if (page == 1) {
            searchItems = new ArrayList<>();
            nextSearchPage = 0;
            searchId = "";
        }
        searchLoading = true;
        searchSubmitted = true;
        searchError = "";
        publish();
        int request = ++searchVersion;
        String expression = query;
        String event = searchId;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Catalog.SearchPage result = client.search(expression, page, event);
                onUi(() -> {
                    if (request != searchVersion) return;
                    searchItems.addAll(result.items());
                    searchId = result.searchId();
                    nextSearchPage = result.nextPage();
                    searchLoading = false;
                    loginRequired = false;
                    publish();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    if (request != searchVersion) return;
                    searchLoading = false;
                    searchError = catalogError(error, true);
                    if (loginRequired) searchItems = new ArrayList<>();
                    publish();
                });
            }
        });
    }

    private void loadDirectory(String path, String cursor) {
        if (instance == null || switchingInstance) return;
        if (!cursor.isEmpty() && directoryLoading) return;
        directoryPath = path;
        directoryLoading = true;
        directoryError = "";
        if (cursor.isEmpty()) directory = null;
        publish();
        int request = ++directoryVersion;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Catalog.Directory result = client.list(path, cursor);
                onUi(() -> {
                    if (request != directoryVersion) return;
                    if (!cursor.isEmpty() && directory != null) {
                        List<Map<String, Object>> rows = new ArrayList<>(directory.items());
                        rows.addAll(result.items());
                        directory = new Catalog.Directory(result.path(), result.title(), result.breadcrumbs(),
                            rows, result.cursor());
                    } else {
                        directory = result;
                    }
                    directoryLoading = false;
                    loginRequired = false;
                    publish();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    if (request != directoryVersion) return;
                    directoryLoading = false;
                    directoryError = catalogError(error, false);
                    if (loginRequired) directory = null;
                    publish();
                });
            }
        });
    }

    private void loadShelf() {
        try {
            shelfBooks = library.list();
            shelfError = false;
        } catch (IOException error) {
            shelfBooks = Collections.emptyList();
            shelfError = true;
        }
    }

    private void recoverShelfFolders() {
        if (instance == null || switchingInstance || loginRequired || recoveringFolders || !hasNetwork()) return;
        List<Library.Book> missing = new ArrayList<>();
        for (Library.Book book : shelfBooks) {
            if (book.folder == null && canReadOnline(book)) missing.add(book);
        }
        if (missing.isEmpty()) return;
        Instance requested = instance;
        Transfers client = transfers();
        recoveringFolders = true;
        IO.execute(() -> {
            for (Library.Book book : missing) {
                if (requested != instance) break;
                try {
                    client.recoverFolder(book);
                } catch (IOException | JSONException error) {
                    int code = status(error);
                    Log.d("NovelsReader", "未能补全目录 (" + error.getClass().getSimpleName() + ", " + code + ")");
                    if (code != 403 && code != 404) break;
                }
            }
            onUi(() -> {
                recoveringFolders = false;
                if (screen == Screen.SHELF) {
                    loadShelf();
                    publish();
                }
            });
        });
    }

    private boolean hasNetwork() {
        ConnectivityManager network = getSystemService(ConnectivityManager.class);
        return network != null && network.getActiveNetwork() != null;
    }

    private interface ReaderPage {
        URI resolve() throws IOException;
    }

    private void downloadAndOpen(ReaderPage requestPage) {
        if (instance == null || switchingInstance || downloading) return;
        Instance requested = instance;
        Transfers client = transfers();
        int request = screenVersion;
        Screen back = activeTab();
        downloading = true;
        opening = "正在下载并打开…";
        publish();
        IO.execute(() -> {
            try {
                URI page = requestPage.resolve();
                String id = Uri.parse(page.toString()).getQueryParameter("document_id");
                Library.Book cached = Catalog.isDocument(id)
                    ? library.find(new Library.Origin(requested.libraryKey(), id)) : null;
                Transfers.Source source = cached == null ? client.readerChoices(page, false).get(0).source() : null;
                Library.Book book = cached != null ? cached : source != null ? client.save(source) : null;
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    if (book != null) loadShelf();
                    if (requested == instance && request == screenVersion && !settingsOpen) {
                        if (book != null) openSaved(book);
                        else showWeb(page, back);
                    }
                    publish();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    if (requested == instance && request == screenVersion) {
                        if (status(error) == 401) loginRequired = true;
                        transferError(error);
                    }
                    publish();
                });
            }
        });
    }

    @Override public boolean openReaderLink(URI page) {
        if (screen != Screen.WEB) return false;
        Uri url = Uri.parse(page.toString());
        if ("folder".equals(url.getQueryParameter("mode"))) return false;
        Set<String> parameters = url.getQueryParameterNames();
        if (parameters.contains("reader_search") || parameters.contains("reader_term")
                || parameters.contains("reader_page")) return false;
        if (!Catalog.isDocument(url.getQueryParameter("document_id"))
                && url.getQueryParameter("resnum") == null && url.getQueryParameter("rcludi") == null) return false;
        downloadAndOpen(() -> page);
        return true;
    }

    @Override public void pageCommitted(String route, boolean signedIn) {
        if (screen != Screen.WEB) return;
        if (enteringLeaderboard) {
            leaderboardHistoryStart = browser.copyBackForwardList().getCurrentIndex();
            enteringLeaderboard = false;
        }
        if (route.equals("/login") && !signingIn && !loginRequired) {
            resetCatalog();
            loginRequired = true;
            publish();
        }
        if (!signingIn) {
            if (signedIn) {
                loginRequired = false;
                publish();
            }
            return;
        }
        if (route.equals("/login") || route.equals("/register") || route.equals("/account/password")) return;
        Screen back = webReturn;
        String query = searchQuery;
        resetCatalog();
        loginRequired = false;
        showNative(back);
        if (back == Screen.DISCOVER && !query.isEmpty()) search(query, 1);
    }

    private void openSaved(Library.Book book) {
        if (book.isText()) {
            openOffline(book);
        } else if (tryOpenExternal(book)) {
            recordNativeOpen(book);
            publish();
        } else if (canReadOnline(book)) {
            openOnline(book);
        } else {
            bookActions(book);
        }
    }

    private boolean canReadOnline(Library.Book book) {
        return instance != null && !switchingInstance && book.origin != null
            && instance.libraryKey().equals(book.origin.instance());
    }

    private void openOnline(Library.Book book) {
        URI page = Catalog.readerPage(instance, book.origin.document());
        showWeb(page, activeTab());
        webRead = new OnlineRead(book, page);
    }

    private void bookActions(Library.Book book) {
        String[] actions = canReadOnline(book)
            ? new String[] {"使用其他应用打开", "保存原件到设备", "删除下载", "在线阅读"}
            : new String[] {"使用其他应用打开", "保存原件到设备", "删除下载"};
        dialog().setTitle(book.name).setItems(actions, (dialog, index) -> {
            switch (index) {
                case 0 -> openExternal(book);
                case 1 -> export(book);
                case 2 -> confirmDelete(book);
                case 3 -> openOnline(book);
                default -> { }
            }
        }).show();
    }

    private void confirmDelete(Library.Book book) {
        dialog().setTitle("删除下载？").setMessage(book.name)
            .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, index) -> {
                try {
                    library.delete(book);
                    revokeUriPermission(book.uri(this), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    prefs.edit().remove("position:" + book.id).apply();
                    reading.remove(book);
                    loadShelf();
                    publish();
                } catch (IOException error) {
                    message("删除失败，请重试。");
                }
            }).show();
    }

    private void openOffline(Library.Book book) {
        if (textPage != null) textPage.finishMotion();
        readerReturn = activeTab();
        pages = null;
        textPage = new ReaderPageView(book.name);
        textPage.current.setText("正在打开文件…");
        openBook = book;
        resumeOffset = prefs.getInt("position:" + book.id, 0);
        show(Screen.TEXT, textPage);
        textPage.requestFocus();
        ReaderPageView surface = textPage;
        TextView view = surface.current;
        int request = screenVersion;
        view.addOnLayoutChangeListener((changed, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (surface == textPage && pages != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                surface.finishMotion();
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
                    recordNativeOpen(book);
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

    private final class ReaderPageView extends FrameLayout {
        private final TextView current = newPage();
        private final TextView adjacent = newPage();
        private final View edgeShadow = new View(getContext());
        private final LinearLayout topMenu = new LinearLayout(getContext());
        private final LinearLayout bottomMenu = new LinearLayout(getContext());
        private final TextView bookTitle = new TextView(getContext());
        private final Button exit = menuButton("←", () -> {
            closeMenu();
            goBack();
        });
        private final Button previous = menuButton("上一页", () -> requestTurn(-1));
        private final Button next = menuButton("下一页", () -> requestTurn(1));
        private final Button settings = menuButton("阅读设置", () -> {
            closeMenu();
            openSettings();
        });
        private final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float startX;
        private float startY;
        private long downTime;
        private boolean moved;
        private boolean dragging;
        private boolean tracking;
        private VelocityTracker velocity;
        private int adjacentDirection;
        private ValueAnimator slide;

        ReaderPageView(String title) {
            super(MainActivity.this);
            setClickable(true);
            setFocusableInTouchMode(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            addView(current, new LayoutParams(-1, -1));
            addView(adjacent, new LayoutParams(-1, -1));
            adjacent.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            adjacent.setVisibility(INVISIBLE);
            edgeShadow.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0x32000000, 0x00000000}));
            edgeShadow.setTranslationZ(dp(2));
            edgeShadow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            edgeShadow.setVisibility(INVISIBLE);
            addView(edgeShadow, new LayoutParams(dp(14), -1));
            addMenus(title);
            updateColors();
        }

        private void addMenus(String title) {
            for (LinearLayout menu : new LinearLayout[] {topMenu, bottomMenu}) {
                menu.setGravity(Gravity.CENTER_VERTICAL);
                menu.setClickable(true);
                menu.setVisibility(GONE);
            }
            exit.setContentDescription("退出阅读");
            exit.setTextSize(23);
            topMenu.addView(exit, dp(52), -1);
            bookTitle.setText(title);
            bookTitle.setTextSize(16);
            bookTitle.setSingleLine();
            bookTitle.setEllipsize(TextUtils.TruncateAt.END);
            topMenu.addView(bookTitle, new LinearLayout.LayoutParams(0, -2, 1));
            topMenu.setPadding(0, 0, dp(18), 0);
            addView(topMenu, new LayoutParams(-1, dp(52), Gravity.TOP));

            for (Button action : new Button[] {previous, next, settings}) {
                bottomMenu.addView(action, new LinearLayout.LayoutParams(0, -1, 1));
            }
            addView(bottomMenu, new LayoutParams(-1, dp(52), Gravity.BOTTOM));
        }

        private Button menuButton(String label, Runnable action) {
            Button button = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
            button.setAllCaps(false);
            button.setText(label);
            button.setOnClickListener(view -> action.run());
            return button;
        }

        void updateMenuActions() {
            previous.setEnabled(pages != null && pages.canTurn(-1, current));
            boolean lastPage = pages != null && !pages.canTurn(1, current);
            next.setText(lastPage ? "下一本" : "下一页");
            next.setEnabled(pages != null && (!lastPage || !downloading && canFindNextBook()));
        }

        boolean closeMenu() {
            if (topMenu.getVisibility() != VISIBLE) return false;
            topMenu.setVisibility(GONE);
            bottomMenu.setVisibility(GONE);
            return true;
        }

        private TextView newPage() {
            TextView view = new TextView(getContext());
            view.setOutlineProvider(null);
            view.setTextSize(19);
            view.setLineSpacing(dp(3), 1.25f);
            view.setIncludeFontPadding(false);
            view.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
            view.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
            view.setPadding(dp(18), dp(12), dp(18), dp(6));
            return view;
        }

        void updateColors() {
            current.setBackgroundColor(paper());
            adjacent.setBackgroundColor(paper());
            current.setTextColor(primaryText());
            adjacent.setTextColor(primaryText());
            bookTitle.setTextColor(primaryText());
            for (Button action : new Button[] {exit, previous, next, settings}) {
                action.setTextColor(new android.content.res.ColorStateList(
                    new int[][] {{-android.R.attr.state_enabled}, {}},
                    new int[] {ink ? 0xFF666666 : 0xFF627267, primaryText()}));
            }
            for (LinearLayout menu : new LinearLayout[] {topMenu, bottomMenu}) {
                menu.setBackgroundColor(chrome());
                menu.setElevation(ink ? 0 : dp(3));
            }
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float dx = event.getX() - startX;
            float dy = event.getY() - startY;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    finishMotion();
                    startX = event.getX();
                    startY = event.getY();
                    downTime = event.getEventTime();
                    moved = false;
                    dragging = false;
                    tracking = true;
                    if (!ink) {
                        velocity = VelocityTracker.obtain();
                        velocity.addMovement(event);
                    }
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!tracking) break;
                    if (velocity != null) velocity.addMovement(event);
                    if (!moved && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop) {
                        moved = true;
                        dragging = Math.abs(dx) > Math.abs(dy) * 1.3f;
                    }
                    if (dragging && !ink && topMenu.getVisibility() != VISIBLE) preview(dx);
                }
                case MotionEvent.ACTION_UP -> {
                    if (!tracking) break;
                    float speed = 0;
                    if (velocity != null) {
                        velocity.addMovement(event);
                        velocity.computeCurrentVelocity(1000);
                        speed = dx < 0 ? -velocity.getXVelocity() : velocity.getXVelocity();
                    }
                    stopTracking();
                    if (topMenu.getVisibility() == VISIBLE) {
                        closeMenu();
                        break;
                    }
                    if (dragging) {
                        int direction = dx < 0 ? 1 : -1;
                        boolean commit = Math.abs(dx) >= Math.max(dp(48), getWidth() * 0.12f);
                        if (!ink) {
                            commit |= Math.abs(dx) >= Math.max(dp(24), touchSlop * 2)
                                && Math.abs(dx) > Math.abs(dy) * 1.3f && speed >= dp(900);
                            preview(dx);
                        }
                        if (adjacentDirection != 0) settle(commit, speed);
                        else if (commit) commitTurn(direction);
                    } else if (!moved && Math.max(Math.abs(dx), Math.abs(dy)) <= touchSlop
                            && event.getEventTime() - downTime <= ViewConfiguration.getLongPressTimeout()) {
                        float x = event.getX() / getWidth();
                        if (x >= 0.35f && x <= 0.65f) performClick();
                        else requestTurn(x < 0.25f ? -1 : 1);
                    }
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!tracking) break;
                    stopTracking();
                    settle(false, 0);
                }
                default -> { }
            }
            return true;
        }

        private void preview(float offset) {
            int direction = offset < 0 ? 1 : -1;
            if (offset == 0 || !prepareAdjacent(direction)) {
                resetPreview();
                return;
            }
            positionPages(Math.max(-getWidth(), Math.min(getWidth(), offset)));
        }

        private boolean prepareAdjacent(int direction) {
            if (pages == null || getWidth() == 0 || !pages.canTurn(direction, current)) return false;
            if (adjacentDirection != direction) {
                adjacent.setText(pages.adjacentContent(direction, current));
                adjacent.setVisibility(VISIBLE);
                adjacentDirection = direction;
                current.setTranslationZ(direction > 0 ? dp(1) : 0);
                adjacent.setTranslationZ(direction < 0 ? dp(1) : 0);
            }
            return true;
        }

        private void positionPages(float offset) {
            boolean forward = adjacentDirection > 0;
            // The page underneath stays in place. Only the cover and its edge move.
            current.setTranslationX(forward ? offset : 0);
            adjacent.setTranslationX(forward ? 0 : offset - getWidth());
            edgeShadow.setTranslationX(forward ? getWidth() + offset : offset);
            edgeShadow.setVisibility(offset == 0 ? INVISIBLE : VISIBLE);
        }

        private void requestTurn(int direction) {
            if (textPage != this || !isReading()) return;
            finishMotion();
            if (ink || !prepareAdjacent(direction)) {
                commitTurn(direction);
                return;
            }
            positionPages(0);
            settle(true, 0);
        }

        private void settle(boolean commit, float releaseSpeed) {
            int direction = adjacentDirection;
            if (direction == 0) return;
            float start = direction > 0 ? current.getTranslationX() : getWidth() + adjacent.getTranslationX();
            float end = commit ? -direction * getWidth() : 0;
            float distance = Math.abs(end - start);
            if (distance == 0) {
                resetPreview();
                if (commit) commitTurn(direction);
                return;
            }
            float speedFactor = commit ? Math.max(0, Math.min(1, releaseSpeed / dp(2500))) : 0;
            float duration = 130 + 190 * distance / getWidth();
            slide = ValueAnimator.ofFloat(start, end);
            slide.setDuration(Math.max(95, Math.round(duration / (1 + 0.65f * speedFactor))));
            slide.setInterpolator(new DecelerateInterpolator(1.5f));
            slide.addUpdateListener(animation -> positionPages((float) animation.getAnimatedValue()));
            slide.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (slide != animation) return;
                    slide = null;
                    resetPreview();
                    if (commit) commitTurn(direction);
                }
            });
            slide.start();
        }

        private void resetPreview() {
            adjacentDirection = 0;
            current.setTranslationX(0);
            current.setTranslationZ(0);
            adjacent.setTranslationX(0);
            adjacent.setTranslationZ(0);
            adjacent.setVisibility(INVISIBLE);
            edgeShadow.setTranslationX(0);
            edgeShadow.setVisibility(INVISIBLE);
        }

        private void stopTracking() {
            tracking = false;
            if (velocity != null) {
                velocity.recycle();
                velocity = null;
            }
        }

        void finishMotion() {
            stopTracking();
            if (slide != null) slide.end();
            resetPreview();
        }

        private void commitTurn(int direction) {
            if (textPage == this && screen == Screen.TEXT) turnOffline(direction);
        }

        @Override protected void onDetachedFromWindow() {
            stopTracking();
            ValueAnimator animation = slide;
            slide = null;
            if (animation != null) animation.cancel();
            resetPreview();
            super.onDetachedFromWindow();
        }

        @Override public boolean performClick() {
            super.performClick();
            if (openBook != null && isReading() && !closeMenu()) {
                updateMenuActions();
                topMenu.setVisibility(VISIBLE);
                bottomMenu.setVisibility(VISIBLE);
            }
            return true;
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "向后翻页"));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, "向前翻页"));
        }

        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                requestTurn(action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -1 : 1);
                return true;
            }
            return super.performAccessibilityAction(action, arguments);
        }
    }

    private void turnOffline(int direction) {
        if (pages == null) return;
        if (!pages.turn(direction, textPage.current)) {
            if (direction > 0 && canFindNextBook()) openNextBook();
            return;
        }
        resumeOffset = pages.position();
        prefs.edit().putInt("position:" + openBook.id, resumeOffset).apply();
        refreshPage();
    }

    private boolean canFindNextBook() {
        return openBook != null && (openBook.folder != null || canReadOnline(openBook));
    }

    private void openNextBook() {
        if (downloading) return;
        Library.Book book = openBook;
        Transfers client = canReadOnline(book) && hasNetwork() ? transfers() : null;
        int request = screenVersion;
        downloading = true;
        textPage.updateMenuActions();
        IO.execute(() -> {
            try {
                Library.Book next;
                boolean offlineFallback = false;
                if (client == null) {
                    Library.Book current = library.get(book.id);
                    if (current.folder == null) throw new Transfers.Problem("联网后可获取此书的文件夹信息。");
                    next = library.next(current);
                } else {
                    Transfers.Source source = null;
                    Library.Book cached = null;
                    try {
                        source = client.following(book);
                    } catch (IOException | JSONException error) {
                        cached = library.next(library.get(book.id));
                        if (cached == null) throw error;
                        offlineFallback = true;
                    }
                    next = source == null ? cached : client.save(source);
                }
                Library.Book following = next;
                boolean reportFallback = offlineFallback;
                onUi(() -> {
                    downloading = false;
                    if (request != screenVersion || settingsOpen) return;
                    if (following == null) message("已到此文件夹末尾。");
                    else {
                        if (reportFallback) message("无法读取实例目录，正在打开下一本已下载的书。");
                        openSaved(following);
                    }
                    if (textPage != null) textPage.updateMenuActions();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    if (request != screenVersion || settingsOpen) return;
                    textPage.updateMenuActions();
                    message(error instanceof Transfers.Problem ? error.getMessage() : "无法打开下一本，请重试。");
                });
            }
        });
    }

    private void refreshPage() {
        textPage.current.setText(pages.content(textPage.current));
        if (textPage.topMenu.getVisibility() == View.VISIBLE) textPage.updateMenuActions();
        publish();
    }

    private void openExternal(Library.Book book) {
        if (tryOpenExternal(book)) {
            recordNativeOpen(book);
            publish();
        } else {
            message("未安装可打开此格式的应用。可通过「管理」保存原件。");
        }
    }

    private void recordNativeOpen(Library.Book book) {
        reading.opened(book);
        if (!canReadOnline(book)) return;
        Instance openedOn = instance;
        Transfers client = transfers();
        String readId = UUID.randomUUID().toString();
        IO.execute(() -> {
            try {
                if (openedOn != instance) return;
                String csrf = client.readJson(openedOn.base.resolve("api/account")).getString("csrf");
                if (openedOn == instance) client.recordReadingOpen(book.origin.document(), readId, csrf);
            } catch (IOException | JSONException error) {
                Log.d("NovelsReader", "共享读次未确认，保留本机阅读记录 ("
                    + error.getClass().getSimpleName() + ", " + status(error) + ")");
            }
        });
    }

    private boolean tryOpenExternal(Library.Book book) {
        Uri uri = book.uri(this);
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, book.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newUri(getContentResolver(), book.name, uri));
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException error) {
            return false;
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
        OnlineRead read = webRead;
        Browser view = browser;
        if ("book".equals(mode) && read != null && watchedWebRead != read && view != null
                && read.page().toString().equals(view.getUrl())) {
            watchedWebRead = read;
            view.awaitRenderedDocument(read.page(), read.book().origin.document(),
                () -> webRead == read && browser == view && screen == Screen.WEB
                    && !isFinishing() && !isDestroyed(),
                () -> {
                    webRead = null;
                    watchedWebRead = null;
                    reading.opened(read.book());
                });
        }
        if (readerMode.equals(mode)) return;
        readerMode = mode;
        if (screen == Screen.WEB) publish();
    }

    @Override public void download(URI url) {
        Transfers transfers = transfers();
        transfer(transfers, new Transfers.Source(url, null, -1));
    }

    private Transfers transfers() {
        String agent = browser == null ? WebSettings.getDefaultUserAgent(this) : browser.getSettings().getUserAgentString();
        return new Transfers(instance, library, agent);
    }

    @Override public void downloadReader() {
        if (!isReading() || screen != Screen.WEB) return;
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
                    if (screen == Screen.SHELF || screen == Screen.HISTORY || screen == Screen.ANALYSIS) {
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
        if (isReading() && event.hasNoModifiers()) {
            int direction = switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> -1;
                case KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> 1;
                case KeyEvent.KEYCODE_VOLUME_UP -> volumePageKeys ? -1 : 0;
                case KeyEvent.KEYCODE_VOLUME_DOWN -> volumePageKeys ? 1 : 0;
                default -> 0;
            };
            if (direction != 0) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (screen == Screen.TEXT) textPage.requestTurn(direction);
                    else browser.turn(direction);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // The platform callback registered above handles API 33 and later.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (settingsOpen) closeSettings();
        else if (screen == Screen.TEXT && textPage != null && textPage.closeMenu()) return;
        else if (screen == Screen.TEXT && readerReturn == Screen.LEADERBOARD) {
            showWeb(null, Screen.LEADERBOARD);
            browser.reload();
        } else if (screen == Screen.TEXT) showNative(readerReturn);
        else if (screen == Screen.WEB && webReturn == Screen.LEADERBOARD) {
            if (!enteringLeaderboard && browser.canGoBack()
                    && browser.copyBackForwardList().getCurrentIndex() > leaderboardHistoryStart) {
                browser.goBack();
            } else {
                showNative(Screen.DISCOVER);
            }
        } else if (screen == Screen.WEB && signingIn) showNative(webReturn);
        else if (screen == Screen.WEB && browser != null && browser.canGoBack()) browser.goBack();
        else if (screen == Screen.WEB) showNative(webReturn);
        else if (screen == Screen.ANALYSIS) showNative(Screen.MORE);
        else if (screen == Screen.FILES && directory != null && directory.breadcrumbs().size() > 1) {
            List<Map<String, String>> crumbs = directory.breadcrumbs();
            loadDirectory(crumbs.get(crumbs.size() - 2).get("path"), "");
        } else if (screen != Screen.DISCOVER) showNative(Screen.DISCOVER);
        else finish();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("exportId", exportId);
    }

    @Override protected void onStop() {
        if (textPage != null) textPage.finishMotion();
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
