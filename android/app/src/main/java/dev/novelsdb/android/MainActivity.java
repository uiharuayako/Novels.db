package dev.novelsdb.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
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
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class MainActivity extends Activity implements Browser.Host {
    private static final int UPLOAD = 1;
    private static final int EXPORT = 2;
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static final ExecutorService TEXT_WORK = Executors.newSingleThreadExecutor();
    private static boolean libraryInitialized;

    private SharedPreferences prefs;
    private Library library;
    private volatile Instance instance;
    private Browser browser;
    private String readerMode = "";
    private Browser.ReaderInfo onlineReadingInfo = Browser.ReaderInfo.EMPTY;
    private String lastCountedOnlineDocument = "";
    private String controls;
    private boolean ink;
    private boolean volumePageKeys;
    private boolean readingLayout;
    private boolean downloading;
    private boolean switchingInstance;
    private enum Screen { TODAY, DISCOVER, FILES, LEADERBOARD, SHELF, HISTORY, SEARCH_HISTORY, MORE, ANALYSIS, WEB, TEXT }
    private Screen screen = Screen.TODAY;
    private Screen readerReturn = Screen.SHELF;
    private Screen webReturn = Screen.MORE;

    private NshView shell;
    private FrameLayout root;
    private FrameLayout frame;
    private ReaderStatusBar readerStatus;
    private boolean shellStarted;
    private boolean settingsOpen;
    private boolean checkingUpdates;
    private String updateNotice = "";
    private boolean loginRequired;
    private boolean signingIn;
    private record OnlineRead(Library.Book book, URI page) {}
    private OnlineRead webRead;
    private boolean resumed;
    private ReadingLog reading;
    private ShelfGroups shelfGroups;
    private String currentShelfGroupId;
    private List<Library.Book> shelfBooks = Collections.emptyList();
    private Map<Library.Origin, Catalog.ShelfBook> accountShelf = Collections.emptyMap();
    private boolean shelfLoading;
    private boolean shelfLoaded;
    private String shelfNotice = "";
    private boolean shelfError;
    private boolean recoveringFolders;

    private Map<String, Object> today;
    private String todayError = "";
    private Map<String, String> searchParams = Collections.emptyMap();
    private Catalog.SearchPage searchPage;
    private boolean searchFromHistory;
    private int searchVersion;
    private boolean searchLoading;
    private String searchError = "";

    private String directoryPath = "";
    private int directoryVersion;
    private boolean directoryLoading;
    private String directoryError = "";
    private Catalog.Directory directory;
    private String opening = "";

    private Library.Book openBook;
    private String rawBookText;
    private boolean openBookMarkdown;
    private TextFormatter.Formatted formattedText;
    private TextPages pages;
    private ReaderPageView textPage;
    private ReaderPanel readerPanel;
    private ReaderStyle readerStyle;
    private ReaderMenuOverlay readerOverlay;
    private View eyeCareOverlay;
    private List<ReaderText.Row> bookOutline = Collections.emptyList();
    private String bookOutlineStatus = "";
    private String outlineBookId = "";
    private Future<?> outlineWork;
    private Future<?> formatWork;
    private int formatVersion;
    private List<FolderEntry> cachedFolderEntries = Collections.emptyList();
    private int folderRequest;
    private int systemTopInset;
    private int systemBottomInset;
    private int resumeOffset;
    private int screenVersion;
    private ValueCallback<Uri[]> upload;
    private String exportId;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("reader", MODE_PRIVATE);
        readerStyle = new ReaderStyle(prefs);
        reading = new ReadingLog(prefs);
        shelfGroups = new ShelfGroups(this);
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
        eyeCareOverlay = new View(this);
        eyeCareOverlay.setBackgroundColor(0x1FE8A838);
        eyeCareOverlay.setClickable(false);
        eyeCareOverlay.setFocusable(false);
        eyeCareOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        readerOverlay = createReaderOverlay();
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
                    | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                Insets barTop = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
                Insets barBottom = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars());
                systemTopInset = barTop.top;
                systemBottomInset = barBottom.bottom;
                if (readingLayout) {
                    view.setPadding(safe.left, 0, safe.right, ime.bottom);
                    positionReaderStatus(insets);
                } else {
                    view.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, ime.bottom));
                }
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
        String initial = prefs.getString("tab", prefs.getBoolean("offline", false) ? "shelf" : "today");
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
        if (ink) return new AlertDialog.Builder(this, R.style.InkDialog);
        if (screen == Screen.TEXT && readerStyle.isDark(false)) {
            return new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert);
        }
        return new AlertDialog.Builder(this);
    }

    private static void resolveOnce(com.longbridge.nsh.NshHostReply reply, boolean[] resolved, boolean value) {
        if (reply != null && !resolved[0]) {
            resolved[0] = true;
            reply.resolve(value);
        }
    }

    private static void bindDialogReply(AlertDialog dialog, com.longbridge.nsh.NshHostReply reply, boolean[] resolved) {
        dialog.setOnCancelListener(d -> resolveOnce(reply, resolved, false));
        dialog.setOnDismissListener(d -> resolveOnce(reply, resolved, false));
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
        shell.handle("novels.checkUpdates", (data, reply) -> {
            checkUpdates(true);
            reply.resolve(null);
        });
        shell.handle("novels.web", (data, reply) -> {
            if (data instanceof String destination) openWebTool(destination);
            reply.resolve(null);
        });
        shell.handle("novels.searchOptions", (data, reply) -> loadSearchData(null, reply));
        shell.handle("novels.searchHistory", (data, reply) ->
            loadSearchData(data instanceof String cursor ? cursor : "", reply));
        shell.handle("novels.search", (data, reply) -> {
            if (data instanceof Map<?, ?> fields && fields.get("query") instanceof String query) {
                Map<String, String> params = new HashMap<>();
                params.put("query", query.trim());
                for (String key : new String[]{"dir", "after", "before", "sort", "ascending", "stem", "collapsedups", "perpage"}) {
                    if (fields.get(key) instanceof String value && !value.isEmpty()) params.put(key, value);
                }
                search(params, 1, null);
            }
            reply.resolve(null);
        });
        shell.handle("novels.searchPage", (data, reply) -> {
            if (searchPage != null && data instanceof Number number) {
                int page = number.intValue();
                if (page > 0 && page != searchPage.page()) search(searchParams, page, searchPage.searchId());
            }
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
            if ((screen == Screen.DISCOVER || screen == Screen.TODAY) && data instanceof String entry && instance != null) {
                if (Catalog.isDocument(entry)) {
                    URI page = Catalog.readerPage(instance, entry);
                    downloadAndOpen(() -> page);
                } else if (screen == Screen.DISCOVER) {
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
            if (screen == Screen.SHELF && data instanceof String id && Catalog.isDocument(id)) {
                openAccountBook(id);
            } else {
                withBook(data, this::openSaved);
            }
            reply.resolve(null);
        });
        shell.handle("novels.manageBook", (data, reply) -> {
            withBook(data, this::bookActions);
            reply.resolve(null);
        });
        shell.handle("novels.openShelfGroup", (data, reply) -> {
            if (data instanceof String id) {
                currentShelfGroupId = id.isEmpty() ? null : id;
                publish();
            }
            reply.resolve(null);
        });
        shell.handle("novels.createShelfGroup", (data, reply) -> {
            promptCreateShelfGroup(currentShelfGroupId, null, null, null);
            reply.resolve(null);
        });
        shell.handle("novels.shelfSort", (data, reply) -> {
            showShelfSortDialog();
            reply.resolve(null);
        });
        shell.handle("novels.shelfItemMenu", (data, reply) -> {
            handleShelfItemMenu(data);
            reply.resolve(null);
        });
        shell.handle("novels.shelfGroupMenu", (data, reply) -> {
            if (currentShelfGroupId != null) showGroupMenu(currentShelfGroupId);
            reply.resolve(null);
        });
        shell.handle("novels.shelfBatchAction", (data, reply) -> handleShelfBatchAction(data, reply));
    }

    private void navigate(String target) {
        switch (target) {
            case "today" -> showNative(Screen.TODAY);
            case "nextRandom" -> {
                if (screen == Screen.TODAY && today != null) {
                    today = null;
                    todayError = "";
                    screenVersion++;
                    publish();
                    loadToday(true);
                }
            }
            case "discover" -> {
                searchFromHistory = false;
                showNative(Screen.DISCOVER);
            }
            case "files" -> showNative(Screen.FILES);
            case "leaderboard" -> showLeaderboard();
            case "shelf" -> showNative(Screen.SHELF);
            case "history" -> showNative(Screen.HISTORY);
            case "search_history" -> showNative(Screen.SEARCH_HISTORY);
            case "more" -> showNative(Screen.MORE);
            case "analysis" -> showNative(Screen.ANALYSIS);
            case "settings" -> openSettings();
            case "cancelSettings" -> closeSettings();
            default -> { }
        }
    }

    private void showNative(Screen next) {
        boolean needsShelf = next == Screen.SHELF || next == Screen.ANALYSIS;
        if (needsShelf || next == Screen.HISTORY) loadShelf();
        if (needsShelf) {
            shelfLoading = instance != null && !switchingInstance && hasNetwork();
            if (screen != Screen.TEXT || !shelfLoading) accountShelf = Collections.emptyMap();
            shelfNotice = "";
        }
        boolean refreshToday = next == Screen.TODAY && !(screen == Screen.TEXT && today != null);
        if (refreshToday) {
            today = null;
            todayError = "";
        }
        show(next, null);
        if (refreshToday) loadToday();
        if (needsShelf && shelfLoading) {
            loadAccountShelf();
            if (next == Screen.SHELF) recoverShelfFolders();
        }
        if (next == Screen.FILES && directory == null && !directoryLoading && directoryError.isEmpty()) {
            loadDirectory(directoryPath, "");
        }
    }

    private void showLeaderboard() {
        if (instance == null) {
            showNative(Screen.LEADERBOARD);
        } else if (!switchingInstance && !(screen == Screen.WEB && webReturn == Screen.LEADERBOARD)) {
            showWeb(instance.base.resolve("leaderboard"), Screen.LEADERBOARD);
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
                showWeb(instance.base.resolve("login"), returnScreen());
                signingIn = true;
            }
            case "online" -> showWeb(null, returnScreen());
            case "home" -> showWeb(instance.base, returnScreen());
            case "searchSettings" -> showWeb(instance.base.resolve("settings"), Screen.DISCOVER);
            case "searchHistory" -> showWeb(instance.base.resolve("history?tab=search"), Screen.SEARCH_HISTORY);
            case "words" -> showWeb(instance.base.resolve("character-lookup"), Screen.MORE);
            case "account" -> showWeb(instance.base.resolve("account"), Screen.MORE);
            default -> { }
        }
    }

    private void withBook(Object id, Consumer<Library.Book> action) {
        if (settingsOpen || !(id instanceof String key)) return;
        if (screen != Screen.SHELF && screen != Screen.HISTORY) return;
        try {
            action.accept(library.get(key));
        } catch (IOException error) {
            message("无法读取此书目。");
            loadShelf();
            publish();
        }
    }

    private static Screen tabFor(Screen page) {
        return switch (page) {
            case FILES, HISTORY, SEARCH_HISTORY, ANALYSIS -> Screen.MORE;
            default -> page;
        };
    }

    // Keep the originating subpage when leaving a reader or a login flow.
    private Screen returnScreen() {
        if (settingsOpen || screen == Screen.ANALYSIS) return Screen.MORE;
        if (screen == Screen.WEB) return webReturn == Screen.TEXT ? readerReturn : webReturn;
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

    private record ShelfItem(String key, Library.Folder folder, List<Library.Book> books,
                             Library.Book lastBook, String folderName, String folderPath,
                             String lastFileName, String title, String format,
                             float progress, long opened) {}

    private Map<String, ShelfItem> buildShelfItems() {
        Map<String, List<Library.Book>> grouped = new LinkedHashMap<>();
        Map<String, Library.Folder> folderByKey = new HashMap<>();
        for (Library.Book book : shelfBooks) {
            String key = book.folder != null
                ? "folder:" + Uri.encode(book.folder.instance()) + ":" + book.folder.path()
                : "book:" + book.id;
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(book);
            if (book.folder != null) folderByKey.putIfAbsent(key, book.folder);
        }
        Comparator<Library.Book> byName = Library.bookOrder();
        Map<String, ShelfItem> items = new LinkedHashMap<>();
        for (Map.Entry<String, List<Library.Book>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            List<Library.Book> books = entry.getValue();
            books.sort(byName);
            Library.Folder folder = folderByKey.get(key);
            Library.Book lastBook = books.get(0);
            long maxOpened = reading.lastOpened(lastBook);
            for (Library.Book b : books) {
                long t = reading.lastOpened(b);
                if (t > maxOpened) {
                    maxOpened = t;
                    lastBook = b;
                }
            }
            String folderName = folder == null ? "未归类" : folder.name();
            String folderPath = folder == null ? "" : folder.path();
            Catalog.ShelfBook saved = accountShelf.get(lastBook.origin);
            String title = books.size() > 1 ? folderName : saved != null ? saved.title() : lastBook.name;
            String ext = Library.extension(lastBook.name).toUpperCase(Locale.ROOT);
            String format = ext.isEmpty() ? "DOC" : ext;
            float progress = prefs.getFloat("progress:" + lastBook.id, -1f);
            items.put(key, new ShelfItem(key, folder, books, lastBook, folderName, folderPath,
                lastBook.name, title, format, progress, maxOpened));
        }
        return items;
    }

    private List<Map<String, Object>> shelfEntriesState(Map<String, ShelfItem> itemsMap,
                                                       Map<Library.Origin, Catalog.ShelfBook> onlineOnly) {
        if (currentShelfGroupId != null && shelfGroups.get(currentShelfGroupId) == null) {
            currentShelfGroupId = null;
        }
        Map<String, ShelfGroups.PreviewTile> itemPreviews = new LinkedHashMap<>();
        for (ShelfItem item : itemsMap.values()) {
            itemPreviews.put(item.key(), new ShelfGroups.PreviewTile(
                "book", item.title(), item.format()));
        }

        String sortMode = shelfGroups.sortMode();
        Comparator<String> nameOrder = Library.filenameOrder();
        List<ShelfGroups.Group> childGroups = shelfGroups.childGroups(currentShelfGroupId);
        List<String> directItemKeys = shelfGroups.directItemKeys(currentShelfGroupId, itemsMap.keySet());

        record SortEntry(boolean isGroup, boolean pinned, long recency, String title, Map<String, Object> payload) {}
        List<SortEntry> combined = new ArrayList<>();

        for (ShelfGroups.Group g : childGroups) {
            boolean pinned = shelfGroups.isPinned("group:" + g.id());
            int count = shelfGroups.countRecursiveItems(g.id(), itemsMap.keySet());
            int subCount = shelfGroups.countDirectSubgroups(g.id());
            List<ShelfGroups.PreviewTile> previews = shelfGroups.collectPreviews(g.id(), itemPreviews, 4);
            List<Map<String, Object>> previewList = new ArrayList<>();
            for (ShelfGroups.PreviewTile tile : previews) {
                Map<String, Object> pm = new HashMap<>();
                pm.put("kind", tile.kind());
                pm.put("title", tile.title());
                pm.put("format", tile.format());
                previewList.add(pm);
            }
            Map<String, Object> row = new HashMap<>();
            row.put("kind", "group");
            row.put("id", g.id());
            row.put("name", g.name());
            row.put("pinned", pinned);
            row.put("itemCount", count);
            row.put("subgroupCount", subCount);
            row.put("previews", previewList);
            combined.add(new SortEntry(true, pinned, g.createdAt(), g.name(), row));
        }

        for (String key : directItemKeys) {
            ShelfItem item = itemsMap.get(key);
            if (item == null) continue;
            boolean pinned = shelfGroups.isPinned("item:" + item.key());
            Map<String, Object> row = new HashMap<>();
            row.put("kind", "book");
            row.put("key", item.key());
            row.put("openBookId", item.lastBook().id);
            row.put("downloaded", true);
            row.put("title", item.title());
            row.put("folderName", item.folderName());
            row.put("lastFileName", item.lastFileName());
            row.put("format", item.format());
            row.put("bookCount", item.books().size());
            row.put("progress", item.progress());
            row.put("opened", item.opened());
            row.put("pinned", pinned);
            combined.add(new SortEntry(false, pinned, item.opened(), item.title(), row));
        }

        if (currentShelfGroupId == null) {
            for (Map.Entry<Library.Origin, Catalog.ShelfBook> entry : onlineOnly.entrySet()) {
                String document = entry.getKey().document();
                Catalog.ShelfBook book = entry.getValue();
                Map<String, Object> row = new HashMap<>();
                row.put("kind", "book");
                row.put("key", "online:" + document);
                row.put("openBookId", document);
                row.put("downloaded", false);
                row.put("title", book.title());
                row.put("folderName", book.folderName());
                row.put("lastFileName", book.title());
                row.put("format", book.format().isEmpty() ? "DOC" : book.format().toUpperCase(Locale.ROOT));
                row.put("bookCount", 1);
                row.put("progress", -1);
                row.put("opened", 0);
                row.put("pinned", false);
                combined.add(new SortEntry(false, false, 0, book.title(), row));
            }
        }

        combined.sort((a, b) -> {
            if (a.pinned() != b.pinned()) return a.pinned() ? -1 : 1;
            if (a.isGroup() != b.isGroup()) return a.isGroup() ? -1 : 1;
            if ("name".equals(sortMode)) {
                return nameOrder.compare(a.title(), b.title());
            }
            int cmp = Long.compare(b.recency(), a.recency());
            return cmp != 0 ? cmp : nameOrder.compare(a.title(), b.title());
        });

        List<Map<String, Object>> result = new ArrayList<>(combined.size());
        for (SortEntry entry : combined) result.add(entry.payload());
        return result;
    }

    private List<Map<String, String>> shelfCrumbRows() {
        List<Map<String, String>> rows = new ArrayList<>();
        for (ShelfGroups.Crumb crumb : shelfGroups.breadcrumbs(currentShelfGroupId)) {
            Map<String, String> row = new HashMap<>();
            row.put("id", crumb.id());
            row.put("name", crumb.name());
            rows.add(row);
        }
        return rows;
    }

    private void promptCreateShelfGroup(String parentId, List<String> moveGroupIds,
                                        List<String> moveItemKeys, com.longbridge.nsh.NshHostReply reply) {
        EditText input = new EditText(this);
        input.setHint("输入文件夹名称");
        input.setSingleLine(true);
        int pad = dp(20);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(pad, dp(10), pad, 0);
        box.addView(input, new FrameLayout.LayoutParams(-1, -2));

        boolean[] resolved = {false};
        AlertDialog dialog = dialog().setTitle("新建文件夹")
            .setView(box)
            .setNegativeButton("取消", (d, w) -> resolveOnce(reply, resolved, false))
            .setPositiveButton("确定", (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    message("请输入文件夹名称。");
                    resolveOnce(reply, resolved, false);
                    return;
                }
                ShelfGroups.Group created = shelfGroups.createGroup(name, parentId);
                if (created != null && ((moveGroupIds != null && !moveGroupIds.isEmpty())
                        || (moveItemKeys != null && !moveItemKeys.isEmpty()))) {
                    shelfGroups.moveBatch(moveGroupIds, moveItemKeys, created.id());
                }
                publish();
                resolveOnce(reply, resolved, created != null);
            })
            .create();
        bindDialogReply(dialog, reply, resolved);
        dialog.show();
    }

    private void promptRenameGroup(String groupId, com.longbridge.nsh.NshHostReply reply) {
        ShelfGroups.Group group = shelfGroups.get(groupId);
        if (group == null) {
            if (reply != null) reply.resolve(false);
            return;
        }
        EditText input = new EditText(this);
        input.setText(group.name());
        input.setSelection(group.name().length());
        input.setSingleLine(true);
        int pad = dp(20);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(pad, dp(10), pad, 0);
        box.addView(input, new FrameLayout.LayoutParams(-1, -2));

        boolean[] resolved = {false};
        AlertDialog dialog = dialog().setTitle("重命名文件夹")
            .setView(box)
            .setNegativeButton("取消", (d, w) -> resolveOnce(reply, resolved, false))
            .setPositiveButton("确定", (d, w) -> {
                boolean ok = shelfGroups.renameGroup(groupId, input.getText().toString());
                if (!ok) message("文件夹名称不能为空。");
                publish();
                resolveOnce(reply, resolved, ok);
            })
            .create();
        bindDialogReply(dialog, reply, resolved);
        dialog.show();
    }

    private void showMoveToFolderDialog(List<String> groupIds, List<String> itemKeys,
                                        com.longbridge.nsh.NshHostReply reply) {
        Set<String> excluded = groupIds == null ? Collections.emptySet() : new HashSet<>(groupIds);
        List<ShelfGroups.TreeOption> options = shelfGroups.treeOptions(excluded);
        String[] labels = new String[options.size()];
        for (int i = 0; i < options.size(); i++) {
            ShelfGroups.TreeOption opt = options.get(i);
            if (opt.depth() == 0) {
                labels[i] = opt.name();
            } else {
                StringBuilder sb = new StringBuilder();
                for (int d = 1; d < opt.depth(); d++) sb.append("    ");
                sb.append("└─ ").append(opt.name());
                labels[i] = sb.toString();
            }
        }
        boolean[] resolved = {false};
        AlertDialog dialog = dialog().setTitle("移动至本地文件夹")
            .setItems(labels, (d, idx) -> {
                shelfGroups.moveBatch(groupIds, itemKeys, options.get(idx).id());
                publish();
                resolveOnce(reply, resolved, true);
            })
            .setNeutralButton("+ 新建文件夹", (d, w) -> {
                resolved[0] = true;
                String targetParent = currentShelfGroupId;
                if (groupIds != null && currentShelfGroupId != null && groupIds.contains(currentShelfGroupId)) {
                    ShelfGroups.Group cur = shelfGroups.get(currentShelfGroupId);
                    targetParent = cur == null ? null : cur.parentId();
                }
                promptCreateShelfGroup(targetParent, groupIds, itemKeys, reply);
            })
            .setNegativeButton("取消", (d, w) -> resolveOnce(reply, resolved, false))
            .create();
        bindDialogReply(dialog, reply, resolved);
        dialog.show();
    }

    private void showShelfSortDialog() {
        String[] labels = {"最近阅读", "按名称排序"};
        int checked = "name".equals(shelfGroups.sortMode()) ? 1 : 0;
        dialog().setTitle("书架排序")
            .setSingleChoiceItems(labels, checked, (d, idx) -> {
                shelfGroups.setSortMode(idx == 1 ? "name" : "recent");
                d.dismiss();
                publish();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void handleShelfItemMenu(Object data) {
        if (!(data instanceof Map<?, ?> map)) return;
        Object kindObj = map.get("kind");
        if (!(kindObj instanceof String kind)) return;
        if ("group".equals(kind) && map.get("id") instanceof String gid) {
            showGroupMenu(gid);
        } else if ("book".equals(kind) && map.get("key") instanceof String key) {
            ShelfItem item = buildShelfItems().get(key);
            if (item == null) return;
            boolean isPinned = shelfGroups.isPinned("item:" + key);
            String[] actions = {
                "继续阅读 (" + item.lastFileName() + ")",
                "查看文件夹内文件 (" + item.books().size() + "本)",
                "移动至本地文件夹",
                isPinned ? "取消置顶" : "置顶",
                "管理当前文件"
            };
            dialog().setTitle(item.title()).setItems(actions, (d, idx) -> {
                switch (idx) {
                    case 0 -> openSaved(item.lastBook());
                    case 1 -> showShelfFolderBooksDialog(item);
                    case 2 -> showMoveToFolderDialog(null, Collections.singletonList(key), null);
                    case 3 -> { shelfGroups.togglePin("item:" + key); publish(); }
                    case 4 -> bookActions(item.lastBook());
                    default -> { }
                }
            }).setNegativeButton("关闭", null).show();
        }
    }

    private void showShelfFolderBooksDialog(ShelfItem item) {
        List<Library.Book> books = item.books();
        String[] labels = new String[books.size()];
        for (int i = 0; i < books.size(); i++) {
            Library.Book b = books.get(i);
            float p = prefs.getFloat("progress:" + b.id, -1f);
            String tag = b.id.equals(item.lastBook().id) ? " [上次阅读]" : "";
            String prog = p >= 0f ? String.format(Locale.US, " · %.1f%%", p) : "";
            labels[i] = b.name + " · 已下载" + tag + prog;
        }
        dialog().setTitle(item.title())
            .setItems(labels, (d, idx) -> openSaved(books.get(idx)))
            .setNeutralButton("管理文件", (d, w) -> {
                dialog().setTitle("选择要管理的文件")
                    .setItems(labels, (d2, idx2) -> bookActions(books.get(idx2)))
                    .setNegativeButton("取消", null)
                    .show();
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private void showGroupMenu(String groupId) {
        ShelfGroups.Group group = shelfGroups.get(groupId);
        if (group == null) return;
        boolean inside = groupId.equals(currentShelfGroupId);
        boolean isPinned = shelfGroups.isPinned("group:" + groupId);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!inside) {
            labels.add("打开文件夹");
            actions.add(() -> { currentShelfGroupId = groupId; publish(); });
        }
        labels.add("在此新建子文件夹");
        actions.add(() -> promptCreateShelfGroup(groupId, null, null, null));
        labels.add("重命名文件夹");
        actions.add(() -> promptRenameGroup(groupId, null));
        labels.add("移动至其他文件夹");
        actions.add(() -> showMoveToFolderDialog(Collections.singletonList(groupId), null, null));
        if (!inside) {
            labels.add(isPinned ? "取消置顶" : "置顶");
            actions.add(() -> { shelfGroups.togglePin("group:" + groupId); publish(); });
        }
        labels.add("解散文件夹（保留书籍）");
        actions.add(() -> confirmDissolveGroups(Collections.singletonList(groupId), null));

        dialog().setTitle(group.name())
            .setItems(labels.toArray(new String[0]), (d, idx) -> actions.get(idx).run())
            .setNegativeButton("关闭", null)
            .show();
    }

    private void confirmDissolveGroups(List<String> groupIds, com.longbridge.nsh.NshHostReply reply) {
        boolean[] resolved = {false};
        AlertDialog dialog = dialog().setTitle("解散文件夹？")
            .setMessage("仅移除本地文件夹分组，文件夹内的书籍和子分组会保留并移至上一级。")
            .setNegativeButton("取消", (d, w) -> resolveOnce(reply, resolved, false))
            .setPositiveButton("解散", (d, w) -> {
                for (String gid : groupIds) {
                    if (gid.equals(currentShelfGroupId)) {
                        ShelfGroups.Group g = shelfGroups.get(gid);
                        currentShelfGroupId = g == null ? null : g.parentId();
                    }
                }
                shelfGroups.deleteGroups(groupIds);
                publish();
                resolveOnce(reply, resolved, true);
            })
            .create();
        bindDialogReply(dialog, reply, resolved);
        dialog.show();
    }

    private static List<String> stringListFromMap(Map<?, ?> map, String key) {
        List<String> out = new ArrayList<>();
        Object raw = map.get(key);
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String s && !s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    private void handleShelfBatchAction(Object data, com.longbridge.nsh.NshHostReply reply) {
        if (!(data instanceof Map<?, ?> map) || !(map.get("action") instanceof String action)) {
            reply.resolve(false);
            return;
        }
        List<String> groupIds = stringListFromMap(map, "groupIds");
        List<String> itemKeys = stringListFromMap(map, "itemKeys");
        switch (action) {
            case "pin" -> {
                List<String> keys = new ArrayList<>(groupIds.size() + itemKeys.size());
                for (String gid : groupIds) keys.add("group:" + gid);
                for (String key : itemKeys) keys.add("item:" + key);
                shelfGroups.togglePinBatch(keys);
                publish();
                reply.resolve(true);
            }
            case "move" -> showMoveToFolderDialog(groupIds, itemKeys, reply);
            case "newGroup" -> promptCreateShelfGroup(currentShelfGroupId, groupIds, itemKeys, reply);
            case "rename" -> {
                if (groupIds.size() == 1 && itemKeys.isEmpty()) {
                    promptRenameGroup(groupIds.get(0), reply);
                } else {
                    reply.resolve(false);
                }
            }
            case "delete" -> {
                if (itemKeys.isEmpty() && !groupIds.isEmpty()) {
                    confirmDissolveGroups(groupIds, reply);
                } else if (!itemKeys.isEmpty()) {
                    Map<String, ShelfItem> items = buildShelfItems();
                    List<Library.Book> toDelete = new ArrayList<>();
                    for (String key : itemKeys) {
                        ShelfItem item = items.get(key);
                        if (item != null) toDelete.addAll(item.books());
                    }
                    if (toDelete.isEmpty()) {
                        shelfGroups.deleteGroups(groupIds);
                        publish();
                        reply.resolve(true);
                        return;
                    }
                    String msg = "将删除选中的 " + toDelete.size() + " 个已下载原件"
                        + (groupIds.isEmpty() ? "。" : "，并解散选中的 " + groupIds.size() + " 个本地文件夹。");
                    boolean[] resolved = {false};
                    AlertDialog dialog = dialog().setTitle("删除下载？")
                        .setMessage(msg)
                        .setNegativeButton("取消", (d, w) -> resolveOnce(reply, resolved, false))
                        .setPositiveButton("删除", (d, w) -> {
                            for (Library.Book book : toDelete) {
                                try {
                                    library.delete(book);
                                    revokeUriPermission(book.uri(this), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    prefs.edit().remove("position:" + book.id)
                                        .remove("progress:" + book.id)
                                        .remove("bookmarks:" + book.id).apply();
                                    reading.remove(book);
                                } catch (IOException ignored) { }
                            }
                            shelfGroups.deleteGroups(groupIds);
                            loadShelf();
                            Set<String> liveKeys = buildShelfItems().keySet();
                            List<String> staleKeys = new ArrayList<>();
                            for (String key : itemKeys) {
                                if (!liveKeys.contains(key)) staleKeys.add(key);
                            }
                            shelfGroups.removeItems(staleKeys);
                            publish();
                            resolveOnce(reply, resolved, true);
                        })
                        .create();
                    bindDialogReply(dialog, reply, resolved);
                    dialog.show();
                } else {
                    reply.resolve(false);
                }
            }
            default -> reply.resolve(false);
        }
    }

    private Map<String, Object> shellState() {
        Map<String, Object> state = new HashMap<>();
        state.put("screen", settingsOpen ? "settings" : screen.name().toLowerCase(Locale.ROOT));
        state.put("tab", tabFor(returnScreen()).name().toLowerCase(Locale.ROOT));
        state.put("address", instance == null ? "" : instance.base.toString());
        state.put("appVersion", BuildConfig.VERSION_NAME);
        state.put("checkingUpdates", checkingUpdates);
        state.put("updateNotice", updateNotice);
        state.put("ink", ink);
        state.put("volumePageKeys", volumePageKeys);
        state.put("switching", switchingInstance);
        state.put("loginRequired", loginRequired);
        state.put("opening", opening);
        state.put("readingOnline", screen == Screen.WEB && browser != null && !readerMode.isEmpty());
        switch (screen) {
            case TODAY -> {
                if (today != null) state.put("today", today);
                state.put("todayError", todayError);
            }
            case DISCOVER -> {
                state.put("searchParams", searchParams);
                state.put("searchLoading", searchLoading);
                state.put("searchError", searchError);
                if (searchPage != null) {
                    state.put("searchItems", searchPage.items());
                    state.put("searchPage", searchPage.page());
                    state.put("searchPageSize", searchPage.pageSize());
                    state.put("searchTotal", searchPage.total());
                    state.put("searchNext", searchPage.nextPage());
                }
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
            case SHELF, ANALYSIS -> {
                Map<Library.Origin, Catalog.ShelfBook> onlineOnly = new HashMap<>(accountShelf);
                for (Library.Book book : shelfBooks) onlineOnly.remove(book.origin);
                state.put("shelfLoading", shelfLoading);
                state.put("shelfNotice", shelfNotice);
                state.put("readingTotal", reading.total());
                state.put("shelfError", shelfError);
                if (screen == Screen.ANALYSIS) {
                    int opened = 0;
                    for (Library.Book book : shelfBooks) if (reading.lastOpened(book) != 0) opened++;
                    int folders = 0;
                    for (Catalog.ShelfBook book : onlineOnly.values()) if (book.isFolder()) folders++;
                    state.put("readingSeconds", reading.durationMillis() / 1000);
                    state.put("downloadTotal", shelfBooks.size());
                    state.put("openedDownloads", opened);
                    state.put("shelfTotalBooks", shelfBooks.size() + onlineOnly.size() - folders);
                    state.put("shelfFolders", folders);
                    state.put("localShelfOnly", !shelfLoading && (instance == null || switchingInstance || !shelfLoaded || !shelfNotice.isEmpty() || !hasNetwork()));
                    break;
                }
                Map<String, ShelfItem> items = buildShelfItems();
                ShelfGroups.Group current = currentShelfGroupId == null ? null : shelfGroups.get(currentShelfGroupId);
                if (currentShelfGroupId != null && current == null) currentShelfGroupId = null;
                state.put("shelfGroupId", currentShelfGroupId == null ? "" : currentShelfGroupId);
                state.put("shelfGroupName", current == null ? "" : current.name());
                state.put("shelfCrumbs", shelfCrumbRows());
                state.put("shelfSort", shelfGroups.sortMode());
                state.put("shelfEntries", shelfEntriesState(items, onlineOnly));
                state.put("shelfTotalBooks", shelfBooks.size() + onlineOnly.size());
            }
            case HISTORY -> {
                state.put("history", bookRows(reading.recent(shelfBooks)));
                state.put("shelfError", shelfError);
            }
            case SEARCH_HISTORY -> state.put("searchLoading", searchLoading);
            default -> { }
        }
        return state;
    }

    private boolean isReading() {
        return !settingsOpen && (screen == Screen.TEXT || (screen == Screen.WEB && browser != null && !readerMode.isEmpty()));
    }

    private void updateReadingTime() {
        boolean ready = screen == Screen.TEXT ? pages != null && pages.isMeasured() && !readerOverlay.isOpen()
            : !onlineReadingInfo.document().isEmpty();
        reading.setActive(resumed && hasWindowFocus() && isReading() && ready);
    }

    private void positionReaderStatus(WindowInsets insets) {
        readerStatus.setSystemInsets(systemTopInset, systemBottomInset);
        readerOverlay.setSystemInsets(systemTopInset, systemBottomInset);

        int topHeight = readerStatus.totalHeight();
        FrameLayout.LayoutParams statusLayout = (FrameLayout.LayoutParams) readerStatus.getLayoutParams();
        if (statusLayout != null && statusLayout.height != topHeight) {
            statusLayout.height = topHeight;
            readerStatus.setLayoutParams(statusLayout);
        }
        int bottomHeight = readerStatus.footerTotalHeight();
        FrameLayout.LayoutParams footerLayout = (FrameLayout.LayoutParams) readerStatus.footer().getLayoutParams();
        if (footerLayout != null && footerLayout.height != bottomHeight) {
            footerLayout.height = bottomHeight;
            readerStatus.footer().setLayoutParams(footerLayout);
        }
        updateReaderBars();
        Rect camera = Build.VERSION.SDK_INT >= 29 && insets.getDisplayCutout() != null
            ? insets.getDisplayCutout().getBoundingRectTop() : new Rect();
        int leftEdge = root.getPaddingLeft();
        int width = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int rightEdge = width - root.getPaddingRight();
        int left = 0, right = 0, gap = 0;
        if (!camera.isEmpty() && camera.left < rightEdge && camera.right > leftEdge) {
            int center = (leftEdge + rightEdge) / 2;
            if (camera.right <= center - dp(32)) left = camera.right - leftEdge;
            else if (camera.left >= center + dp(32)) right = rightEdge - camera.left;
            else gap = 2 * Math.max(center - camera.left, camera.right - center) + dp(8);
        }
        readerStatus.setTitleClearance(left, right, gap);
    }

    private void updateReaderBars() {
        boolean showTop = screen != Screen.TEXT || readerStyle.showTopBar();
        boolean showBottom = screen != Screen.TEXT || readerStyle.showBottomBar();
        readerStatus.setVisibility(showTop ? View.VISIBLE : View.GONE);
        readerStatus.footer().setVisibility(showBottom ? View.VISIBLE : View.GONE);
        setReaderMargins(showTop ? readerStatus.totalHeight() : systemTopInset,
            showBottom ? readerStatus.footerTotalHeight() : systemBottomInset);
    }

    private void setReaderMargins(int top, int bottom) {
        FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) shell.getLayoutParams();
        int targetTop = readingLayout ? top : 0;
        int targetBottom = readingLayout ? bottom : 0;
        if (layout.topMargin == targetTop && layout.bottomMargin == targetBottom) return;
        layout.topMargin = targetTop;
        layout.bottomMargin = targetBottom;
        shell.setLayoutParams(layout);
    }

    private void updateReadingSystemBars() {
        boolean readingNow = isReading();
        if (readingNow != readingLayout) {
            readingLayout = readingNow;
            if (readingNow) {
                readerStatus.setSystemInsets(systemTopInset, systemBottomInset);
                readerOverlay.setSystemInsets(systemTopInset, systemBottomInset);
                root.addView(readerStatus, new FrameLayout.LayoutParams(-1, readerStatus.totalHeight(), Gravity.TOP));
                root.addView(readerStatus.footer(), new FrameLayout.LayoutParams(-1, readerStatus.footerTotalHeight(), Gravity.BOTTOM));
                root.addView(eyeCareOverlay, new FrameLayout.LayoutParams(-1, -1));
                root.addView(readerOverlay.view(), new FrameLayout.LayoutParams(-1, -1));
            } else {
                readerOverlay.closeAll();
                setReaderMargins(0, 0);
                root.removeView(readerStatus);
                root.removeView(readerStatus.footer());
                root.removeView(eyeCareOverlay);
                root.removeView(readerOverlay.view());
            }
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsets insets = root.getRootWindowInsets();
                if (readingNow && insets != null) positionReaderStatus(insets);
                root.requestApplyInsets();
            }
        }
        updateReadingOverlayState();
    }

    private void updateReadingOverlayState() {
        updateReadingTime();
        boolean textReading = !settingsOpen && screen == Screen.TEXT;
        eyeCareOverlay.setVisibility(textReading && !ink && readerStyle.eyeCare() ? View.VISIBLE : View.GONE);
        if (readingLayout) updateReaderBars();
        applyReaderBrightness();

        boolean lightBar = !textReading || !readerStyle.isDark(ink);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (readingLayout) {
                    if (textReading && readerOverlay.isOpen()) {
                        controller.show(WindowInsets.Type.statusBars());
                        controller.hide(WindowInsets.Type.navigationBars());
                    } else {
                        controller.hide(WindowInsets.Type.systemBars());
                    }
                } else {
                    controller.show(WindowInsets.Type.systemBars());
                }
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                int flags = lightBar ? mask : 0;
                controller.setSystemBarsAppearance(flags, mask);
            }
        } else {
            int appearance = lightBar
                ? (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : 0;
            if (readingLayout && !(textReading && readerOverlay.isOpen())) {
                appearance |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            }
            getWindow().getDecorView().setSystemUiVisibility(appearance);
        }
    }

    private void applyReaderBrightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        float target = (!settingsOpen && screen == Screen.TEXT && !readerStyle.systemBrightness())
            ? readerStyle.brightness()
            : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (Float.compare(lp.screenBrightness, target) != 0) {
            lp.screenBrightness = target;
            getWindow().setAttributes(lp);
        }
    }

    private void publish() {
        updateReadingSystemBars();
        updateReadingInfo();
        boolean textActive = screen == Screen.TEXT && !settingsOpen;
        int rootBg = textActive ? readerStyle.pageBg(ink) : paper();
        root.setBackgroundColor(rootBg);
        if (screen == Screen.TEXT) {
            readerStatus.setColors(readerStyle.pageBg(ink), readerStyle.pageMuted(ink), ink);
            int barBg = readerOverlay.isOpen() ? readerStyle.chromeBg(ink) : readerStyle.pageBg(ink);
            getWindow().setStatusBarColor(barBg);
            getWindow().setNavigationBarColor(barBg);
        } else {
            readerStatus.setColors(paper(), primaryText(), ink);
            getWindow().setStatusBarColor(chrome());
            getWindow().setNavigationBarColor(chrome());
        }
        if (shellStarted) shell.send("novels.state", shellState());
    }

    private void updateReadingInfo() {
        if (!readingLayout) return;
        if (screen == Screen.TEXT && openBook != null) {
            String left = openBook.folder == null ? "未归类" : openBook.folder.name();
            if (pages != null && pages.isMeasured() && !bookOutline.isEmpty()) {
                int idx = ReaderText.currentChapterIndex(bookOutline, pages.position());
                if (idx >= 0) left = bookOutline.get(idx).title();
            }
            String progress = pages == null || !pages.isMeasured() ? "" : pages.progressText();
            readerStatus.setReadingInfo(left, openBook.name, progress);
        } else {
            readerStatus.setReadingInfo(onlineReadingInfo.left(), onlineReadingInfo.right(), onlineReadingInfo.progress());
        }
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
        if (readerPanel != null) readerPanel.dismiss();
        if (next != Screen.TEXT && textPage != null) {
            textPage.finishMotion();
            textPage.cancelPagination();
        }
        if (settingsOpen || (screen == Screen.WEB && next != Screen.WEB && browser != null)) {
            hideKeyboard();
        }
        settingsOpen = false;
        screenVersion++;
        screen = next;
        if (next != Screen.WEB) {
            signingIn = false;
            webRead = null;
        }
        if (next != Screen.TEXT && !(next == Screen.WEB && webReturn == Screen.TEXT)) {
            if (outlineWork != null) { outlineWork.cancel(false); outlineWork = null; }
            if (formatWork != null) { formatWork.cancel(false); formatWork = null; }
            formatVersion++;
            pages = null;
            rawBookText = null;
            openBookMarkdown = false;
            formattedText = null;
            textPage = null;
            openBook = null;
            bookOutline = Collections.emptyList();
            bookOutlineStatus = "";
            outlineBookId = "";
            cachedFolderEntries = Collections.emptyList();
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
            prefs.edit().putString("tab", tabFor(next).name().toLowerCase(Locale.ROOT)).apply();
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
        if (page != null) {
            readerMode = "";
            onlineReadingInfo = Browser.ReaderInfo.EMPTY;
            lastCountedOnlineDocument = "";
        }
        signingIn = false;
        webRead = null;
        webReturn = back;
        show(Screen.WEB, browser);
        if (page != null || created) browser.open(page == null ? instance.base : page);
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

    private void checkUpdates(boolean manual) {
        if (checkingUpdates) return;
        long now = System.currentTimeMillis();
        if (!manual && (isReading() || now - prefs.getLong("lastUpdateCheck", 0) < DateUtils.DAY_IN_MILLIS)) return;
        if (!hasNetwork()) {
            if (manual) {
                updateNotice = "当前无网络连接，请联网后重试。";
                publish();
            }
            return;
        }
        checkingUpdates = true;
        updateNotice = "";
        prefs.edit().putLong("lastUpdateCheck", now).apply();
        if (settingsOpen || screen == Screen.MORE) publish();
        IO.execute(() -> {
            try {
                AppRelease release = AppRelease.latest();
                onUi(() -> finishUpdateCheck(release, manual));
            } catch (IOException | JSONException error) {
                Log.w("NovelsUpdates", "GitHub release check failed", error);
                onUi(() -> finishUpdateCheck(null, manual));
            }
        });
    }

    private void finishUpdateCheck(AppRelease release, boolean manual) {
        checkingUpdates = false;
        boolean newer = release != null && release.newerThan(BuildConfig.VERSION_NAME);
        if (release == null) updateNotice = "无法从 GitHub 获取更新，请稍后重试。";
        else if (newer) updateNotice = "发现新版本 " + release.version();
        else updateNotice = "已是最新版本。";
        if (settingsOpen || screen == Screen.MORE) publish();
        if (!newer || !resumed || isReading() || (manual && !settingsOpen && screen != Screen.MORE)) return;
        dialog().setTitle("发现新版本 " + release.version())
            .setMessage("当前版本 " + BuildConfig.VERSION_NAME + "。从 GitHub 下载后，打开 APK 即可更新。")
            .setNegativeButton("稍后再说", null)
            .setPositiveButton("下载 APK", (dialog, which) -> downloadUpdate(release)).show();
    }

    private void downloadUpdate(AppRelease release) {
        Uri url = Uri.parse(release.downloadUrl());
        // Android 8 and 9 require storage permission for public Downloads.
        if (Build.VERSION.SDK_INT < 29) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, url));
            } catch (ActivityNotFoundException error) {
                message("未找到可打开下载链接的浏览器。");
            }
            return;
        }
        try {
            DownloadManager.Request request = new DownloadManager.Request(url)
                .setTitle(release.apkName())
                .setMimeType("application/vnd.android.package-archive")
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, release.apkName())
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            getSystemService(DownloadManager.class).enqueue(request);
            message("已开始下载，请在系统下载列表中查看。");
        } catch (IllegalStateException | SecurityException error) {
            Log.w("NovelsUpdates", "Cannot enqueue APK download", error);
            message("无法启动下载，请检查系统下载管理器和存储空间。");
        }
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
            if (readerOverlay != null) readerOverlay.refreshTheme();
            closeSettings();
        }
    }

    private void connectNewInstance() {
        destroyBrowser();
        readerMode = "";
        lastCountedOnlineDocument = "";
        switchingInstance = true;
        loginRequired = false;
        resetCatalog();
        show(Screen.TODAY, null);
        // Cookies are shared across ports. Clear the old session before loading the new instance.
        CookieManager cookies = CookieManager.getInstance();
        String address = instance.base.toString();
        cookies.removeAllCookies(removed -> {
            cookies.flush();
            prefs.edit().putString("instance", address).apply();
            onUi(() -> {
                switchingInstance = false;
                if (screen == Screen.SHELF || screen == Screen.ANALYSIS) {
                    shelfLoading = hasNetwork();
                }
                publish();
                if (screen == Screen.TODAY) loadToday();
                else if (screen == Screen.FILES) loadDirectory("", "");
                else if (screen == Screen.DISCOVER) checkSession();
                else if ((screen == Screen.SHELF || screen == Screen.ANALYSIS) && shelfLoading) {
                    loadAccountShelf();
                    if (screen == Screen.SHELF) recoverShelfFolders();
                }
            });
        });
    }

    private void resetCatalog() {
        accountShelf = Collections.emptyMap();
        shelfNotice = "";
        shelfLoading = false;
        shelfLoaded = false;
        today = null;
        todayError = "";
        searchVersion++;
        searchParams = Collections.emptyMap();
        searchPage = null;
        searchLoading = false;
        searchError = "";
        directoryVersion++;
        directoryPath = "";
        directory = null;
        directoryLoading = false;
        directoryError = "";
    }

    private Catalog catalog() { return new Catalog(instance, transfers()); }

    private void loadToday() {
        loadToday(false);
    }

    private void loadToday(boolean advance) {
        if (instance == null || switchingInstance) return;
        int request = screenVersion;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Map<String, Object> result = client.today(advance);
                onUi(() -> {
                    if (request != screenVersion) return;
                    today = result;
                    loginRequired = false;
                    publish();
                });
            } catch (IOException | JSONException error) {
                onUi(() -> {
                    if (request != screenVersion) return;
                    int code = status(error);
                    loginRequired = isLoginError(error);
                    todayError = loginRequired ? "登录实例后即可查看每日推荐。"
                        : code == 404 ? "此实例尚未支持 Today，请更新服务端或打开网页发现。"
                        : "暂时无法加载每日推荐，请检查网络后重试。";
                    publish();
                });
            }
        });
    }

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
                    if (requested == instance && isLoginError(error)) { loginRequired = true; publish(); }
                });
            }
        });
    }

    private static int status(Exception error) {
        return error instanceof Transfers.Problem problem ? problem.status : 0;
    }

    private String catalogError(Exception error, boolean search) {
        int code = status(error);
        if (isLoginError(error)) {
            loginRequired = true;
            return "请登录实例后继续。";
        }
        if (code == 404 && search) return "此实例需要更新服务端才能在 App 内搜索。";
        if (code == 409 && !search) return "目录分页已过期，请刷新此目录。";
        if (code == 400 && search) return "请检查检索词、日期和筛选条件后重试。";
        if (code == 403) return "实例拒绝了请求，请检查账号权限。";
        return search ? "搜索失败，请检查网络后重试。" : "无法读取目录，请检查网络后重试。";
    }

    private void loadSearchData(String historyCursor, com.longbridge.nsh.NshHostReply reply) {
        if (instance == null || switchingInstance) {
            reply.reject("请先连接实例。");
            return;
        }
        int request = screenVersion;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Map<String, Object> result = historyCursor == null
                    ? client.searchOptions() : client.searchHistory(historyCursor);
                onUi(() -> {
                    if (request != screenVersion) {
                        reply.reject("页面已切换。");
                        return;
                    }
                    if (loginRequired) {
                        loginRequired = false;
                        publish();
                    }
                    reply.resolve(result);
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    if (request != screenVersion) {
                        reply.reject("页面已切换。");
                        return;
                    }
                    loginRequired = isLoginError(error);
                    if (status(error) == 404) {
                        reply.reject(historyCursor == null ? "此实例需更新服务端才能使用高级筛选。"
                            : "此实例暂不支持应用内搜索历史，可打开网页查看。");
                    } else if (historyCursor != null && !loginRequired) {
                        reply.reject(hasNetwork() ? "无法读取搜索历史，请稍后重试。" : "当前离线，联网后可查看账号搜索历史。");
                    } else {
                        reply.reject(catalogError(error, true));
                    }
                    publish();
                });
            }
        });
    }

    private void search(Map<String, String> params, int page, String searchId) {
        if (instance == null || switchingInstance || searchLoading) return;
        searchParams = params;
        searchError = "";
        if (searchId == null) {
            searchPage = null;
            searchFromHistory = screen == Screen.SEARCH_HISTORY;
        }
        if (params.get("query").isEmpty() && !params.containsKey("dir")
                && !params.containsKey("before") && !params.containsKey("after")) {
            publish();
            return;
        }
        searchLoading = true;
        if (screen == Screen.SEARCH_HISTORY) showNative(Screen.DISCOVER);
        else publish();
        int request = ++searchVersion;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Catalog.SearchPage result = client.search(params, page, searchId);
                onUi(() -> {
                    if (request != searchVersion) return;
                    searchPage = result;
                    searchLoading = false;
                    loginRequired = false;
                    publish();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    if (request != searchVersion) return;
                    searchLoading = false;
                    searchError = catalogError(error, true);
                    if (loginRequired) searchPage = null;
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

    private void loadAccountShelf() {
        int request = screenVersion;
        Catalog client = catalog();
        IO.execute(() -> {
            try {
                Map<Library.Origin, Catalog.ShelfBook> books = client.bookshelf();
                onUi(() -> {
                    if (request != screenVersion) return;
                    accountShelf = books;
                    shelfLoading = false;
                    shelfLoaded = true;
                    loginRequired = false;
                    publish();
                });
            } catch (IOException | JSONException error) {
                onUi(() -> {
                    if (request != screenVersion) return;
                    shelfLoading = false;
                    shelfLoaded = true;
                    accountShelf = Collections.emptyMap();
                    loginRequired = isLoginError(error);
                    shelfNotice = loginRequired ? "登录实例后可查看账号收藏。"
                        : status(error) == 404 ? "更新服务端后可在这里查看账号收藏。"
                        : "暂时无法加载账号收藏，点「书架」重试。";
                    publish();
                });
            }
        });
    }

    private static boolean isLoginError(Exception error) {
        int code = status(error);
        return code == 401 || code == 302 || code == 303;
    }

    private void reportOpenError(Exception error) {
        if (isLoginError(error)) {
            loginRequired = true;
            if (screen == Screen.SHELF) {
                accountShelf = Collections.emptyMap();
                shelfNotice = "请重新登录实例查看账号收藏。";
                return;
            }
        }
        transferError(error);
    }

    private void openAccountBook(String document) {
        if (instance == null || switchingInstance || settingsOpen || downloading) return;
        Catalog.ShelfBook entry = accountShelf.get(new Library.Origin(instance.libraryKey(), document));
        if (entry == null) return;
        if (!entry.isFolder()) {
            URI page = Catalog.readerPage(instance, document);
            downloadAndOpen(() -> page);
            return;
        }
        Transfers client = transfers();
        int request = screenVersion;
        downloading = true;
        opening = "正在读取文件夹…";
        publish();
        IO.execute(() -> {
            try {
                Transfers.ShelfFolder folder = client.shelfFolder(document);
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    publish();
                    if (request == screenVersion && !settingsOpen) showAccountFolder(entry.title(), folder, client);
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    if (request == screenVersion) reportOpenError(error);
                    publish();
                });
            }
        });
    }

    private void showAccountFolder(String title, Transfers.ShelfFolder folder, Transfers client) {
        Map<Library.Origin, Library.Book> local = new HashMap<>();
        for (Library.Book book : shelfBooks) {
            if (book.origin != null) local.put(book.origin, book);
        }
        List<Transfers.Choice> files = folder.files();
        String[] labels = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            Transfers.Choice file = files.get(i);
            labels[i] = file.label() + (local.containsKey(file.source().origin()) ? " · 已下载" : " · 在线");
        }
        dialog().setTitle(folder.truncated() ? title + "（仅显示部分文件）" : title)
            .setItems(labels, (d, index) -> {
                Transfers.Source source = files.get(index).source();
                Library.Book book = local.get(source.origin());
                if (book != null) openSaved(book);
                else downloadFolderBook(client, source);
            }).setNegativeButton("取消", null).show();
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
        saveReaderBook(requestPage, true);
    }

    private void saveReaderBook(ReaderPage requestPage, boolean openAfterSave) {
        if (instance == null || switchingInstance) return;
        if (downloading) {
            message("正在下载，请稍候。");
            return;
        }
        Instance requested = instance;
        Transfers client = transfers();
        int request = screenVersion;
        Screen back = returnScreen();
        downloading = true;
        opening = openAfterSave ? "正在下载并打开…" : "正在下载…";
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
                    if (!openAfterSave && book != null) {
                        message("已下载到书架 · " + book.name);
                    } else if (requested == instance && request == screenVersion && !settingsOpen) {
                        if (book != null) openSaved(book);
                        else if (openAfterSave) showWeb(page, back);
                        else message("此预览没有可下载的原件。");
                    }
                    publish();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    if (requested == instance && request == screenVersion) reportOpenError(error);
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
        Map<String, String> params = searchParams;
        resetCatalog();
        loginRequired = false;
        showNative(back);
        if (back == Screen.DISCOVER && !params.isEmpty()) search(params, 1, null);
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
            && Catalog.isDocument(book.origin.document())
            && instance.libraryKey().equals(book.origin.instance());
    }

    private void openOnline(Library.Book book) {
        URI page = Catalog.readerPage(instance, book.origin.document());
        showWeb(page, returnScreen());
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
                    prefs.edit().remove("position:" + book.id)
                        .remove("progress:" + book.id)
                        .remove("bookmarks:" + book.id).apply();
                    reading.remove(book);
                    String itemKey = book.folder != null
                        ? "folder:" + Uri.encode(book.folder.instance()) + ":" + book.folder.path()
                        : "book:" + book.id;
                    loadShelf();
                    if (!buildShelfItems().containsKey(itemKey)) {
                        shelfGroups.removeItems(Collections.singletonList(itemKey));
                    }
                    publish();
                } catch (IOException error) {
                    message("删除失败，请重试。");
                }
            }).show();
    }

    private void openOffline(Library.Book book) {
        if (outlineWork != null) { outlineWork.cancel(false); outlineWork = null; }
        if (formatWork != null) { formatWork.cancel(false); formatWork = null; }
        final int version = ++formatVersion;
        if (textPage != null) {
            textPage.finishMotion();
            textPage.cancelPagination();
        }
        readerReturn = returnScreen();
        pages = null;
        rawBookText = null;
        openBookMarkdown = false;
        formattedText = null;
        bookOutline = Collections.emptyList();
        bookOutlineStatus = "";
        outlineBookId = book.id;
        cachedFolderEntries = Collections.emptyList();
        textPage = new ReaderPageView();
        textPage.current.setText("正在打开文件…");
        openBook = book;
        int savedRawOffset = prefs.getInt("position:" + book.id, 0);
        resumeOffset = savedRawOffset;
        show(Screen.TEXT, textPage);
        textPage.requestFocus();
        ReaderPageView surface = textPage;
        TextView view = surface.current;
        view.addOnLayoutChangeListener((changed, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (surface == textPage && screen == Screen.TEXT && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                surface.finishMotion();
                surface.measurePosition();
            }
        });
        String extension = Library.extension(book.name);
        boolean markdown = extension.equals("md") || extension.equals("markdown");
        IO.execute(() -> {
            try {
                String raw = TextPages.read(book);
                TextFormatter.Formatted fmt = TextFormatter.format(
                    raw, markdown, readerStyle.autoFormat(), readerStyle.indentMode());
                onUi(() -> {
                    if (surface != textPage || version != formatVersion) return;
                    rawBookText = raw;
                    openBookMarkdown = markdown;
                    formattedText = fmt;
                    resumeOffset = fmt.toDisplayOffset(savedRawOffset);
                    pages = new TextPages(fmt.text);
                    if (screen == Screen.TEXT) {
                        surface.applyTypography();
                        surface.measurePosition();
                    }
                    outlineWork = TEXT_WORK.submit(() -> {
                        ReaderText.Results results = ReaderText.outline(fmt.text, markdown);
                        if (results != null) onUi(() -> {
                            if (version != formatVersion || openBook != book || !outlineBookId.equals(book.id)) return;
                            bookOutline = results.rows();
                            bookOutlineStatus = results.status();
                            updateReadingInfo();
                            if (readerOverlay.isTocOpen()) {
                                int offset = pages != null && pages.isMeasured() ? pages.position() : resumeOffset;
                                readerOverlay.tocSheet().updateChapters(bookOutline, bookOutlineStatus, offset);
                            }
                            syncOverlayControls();
                        });
                    });
                });
            } catch (IOException error) {
                onUi(() -> {
                    if (surface != textPage) return;
                    view.setText(error instanceof Transfers.Problem ? error.getMessage()
                        : "无法读取此文本编码或文件。可从书库选择其他应用打开。");
                });
            }
        });
    }

    private ReaderMenuOverlay createReaderOverlay() {
        ReaderMenuOverlay.Host menuHost = new ReaderMenuOverlay.Host() {
            @Override public void onExitReader() {
                readerOverlay.closeAll();
                updateReadingOverlayState();
                goBack();
            }

            @Override public void onStepChapter(int direction) {
                if (pages == null || textPage == null || !pages.isMeasured()) return;
                ReaderText.Row row = ReaderText.adjacentChapter(bookOutline, pages.position(), direction);
                if (row != null) {
                    textPage.jump(row.position());
                    return;
                }
                if (direction > 0 && !pages.canTurn(1) && canFindNextBook()) {
                    readerOverlay.closeAll();
                    updateReadingOverlayState();
                    openNextBook();
                    return;
                }
                float nextFraction = Math.max(0f, Math.min(1f, pages.progressFraction() + direction * 0.1f));
                textPage.jump(new ReaderText.Position(pages.offsetForFraction(nextFraction), 0));
            }

            @Override public void onCommitProgress(float fraction) {
                if (pages == null || textPage == null) return;
                textPage.jump(new ReaderText.Position(pages.offsetForFraction(fraction), 0));
            }

            @Override public String previewChapterForFraction(float fraction) {
                if (pages == null) return "";
                int offset = pages.offsetForFraction(fraction);
                int idx = ReaderText.currentChapterIndex(bookOutline, offset);
                if (idx >= 0) return bookOutline.get(idx).title();
                return openBook == null ? "" : openBook.name;
            }

            @Override public void onTypographyChanged() {
                if (textPage != null) {
                    if (pages != null && pages.isMeasured()) {
                        resumeOffset = pages.position();
                    }
                    textPage.applyTypography();
                    textPage.measurePosition();
                }
            }

            @Override public void onTextFormatChanged() {
                if (openBook == null || rawBookText == null || textPage == null) return;
                Library.Book book = openBook;
                ReaderPageView surface = textPage;
                String raw = rawBookText;
                boolean markdown = openBookMarkdown;
                int rawOffset = (formattedText != null && pages != null && pages.isMeasured())
                    ? formattedText.toRawOffset(pages.position())
                    : prefs.getInt("position:" + book.id, 0);
                boolean autoFmt = readerStyle.autoFormat();
                ReaderStyle.IndentMode indentMode = readerStyle.indentMode();
                if (outlineWork != null) { outlineWork.cancel(false); outlineWork = null; }
                if (formatWork != null) { formatWork.cancel(false); formatWork = null; }
                final int version = ++formatVersion;
                formatWork = TEXT_WORK.submit(() -> {
                    TextFormatter.Formatted fmt = TextFormatter.format(raw, markdown, autoFmt, indentMode);
                    ReaderText.Results results = ReaderText.outline(fmt.text, markdown);
                    onUi(() -> {
                        if (version != formatVersion || surface != textPage || openBook != book || screen != Screen.TEXT) return;
                        formattedText = fmt;
                        pages = new TextPages(fmt.text);
                        resumeOffset = fmt.toDisplayOffset(rawOffset);
                        if (results != null) {
                            bookOutline = results.rows();
                            bookOutlineStatus = results.status();
                        }
                        surface.finishMotion();
                        surface.applyTypography();
                        surface.measurePosition();
                        updateReadingInfo();
                        syncOverlayControls();
                    });
                });
            }

            @Override public void onReaderChromeChanged() {
                publish();
                if (textPage != null) textPage.measurePosition();
            }

            @Override public void onAppearanceChanged() {
                if (textPage != null) textPage.updateColors();
                publish();
            }

            @Override public void onBrightnessChanged() {
                applyReaderBrightness();
            }

            @Override public void onToggleNightMode() {
                if (textPage != null) textPage.updateColors();
                publish();
            }

            @Override public void onToggleInk() {
                ink = !ink;
                prefs.edit().putBoolean("ink", ink).apply();
                if (browser != null) browser.setInk(ink);
                if (textPage != null) textPage.updateColors();
                publish();
            }

            @Override public void onToggleVolumeKeys() {
                volumePageKeys = !volumePageKeys;
                prefs.edit().putBoolean("volumePageKeys", volumePageKeys).apply();
                publish();
            }

            @Override public void onOpenGlobalSettings() { openSettings(); }

            @Override public void onOpenSearch() { showTextSearch(); }

            @Override public void onToggleBookmark() {
                if (openBook == null || pages == null || !pages.isMeasured()) return;
                int idx = ReaderText.currentChapterIndex(bookOutline, pages.position());
                String chapter = idx >= 0 ? bookOutline.get(idx).title() : openBook.name;
                int rawPos = formattedText != null ? formattedText.toRawOffset(pages.position()) : pages.position();
                int rawEnd = formattedText != null ? formattedText.toRawOffset(pages.endOffset()) : pages.endOffset();
                boolean added = readerStyle.toggleBookmark(openBook.id, rawPos, chapter,
                    pages.currentExcerpt(), rawPos, rawEnd);
                message(added ? "已添加书签" : "已移除书签");
                readerOverlay.tocSheet().setBookmarks(readerStyle.bookmarks(openBook.id));
                readerOverlay.refreshTheme();
            }

            @Override public boolean isCurrentPageBookmarked() {
                if (openBook == null || pages == null || !pages.isMeasured()) return false;
                int rawPos = formattedText != null ? formattedText.toRawOffset(pages.position()) : pages.position();
                int rawEnd = formattedText != null ? formattedText.toRawOffset(pages.endOffset()) : pages.endOffset();
                return readerStyle.hasBookmarkNear(openBook.id, rawPos, rawEnd);
            }

            @Override public void onShareBook() { showReaderShare(); }

            @Override public void onOpenToc(ReaderTocSheet sheet) {
                if (openBook == null) return;
                int offset = pages != null && pages.isMeasured() ? pages.position() : resumeOffset;
                String status = bookOutline.isEmpty() && bookOutlineStatus.isEmpty()
                    ? "正在读取章节…" : bookOutlineStatus;
                sheet.show(openBook.name, bookOutline, status, offset, readerStyle.bookmarks(openBook.id));
            }

            @Override public void onMenuClosed() {
                updateReadingOverlayState();
                if (screen == Screen.TEXT) {
                    int barBg = readerStyle.pageBg(ink);
                    getWindow().setStatusBarColor(barBg);
                    getWindow().setNavigationBarColor(barBg);
                }
            }

            @Override public boolean isInk() { return ink; }
            @Override public boolean isVolumePageKeys() { return volumePageKeys; }

            @Override public boolean canGoNextChapterOrBook() {
                if (pages == null || !pages.isMeasured()) return false;
                if (ReaderText.adjacentChapter(bookOutline, pages.position(), 1) != null) return true;
                return pages.canTurn(1) || canFindNextBook();
            }

            @Override public boolean canGoPrevChapter() {
                return pages != null && pages.isMeasured()
                    && (ReaderText.adjacentChapter(bookOutline, pages.position(), -1) != null || pages.canTurn(-1));
            }
        };

        ReaderTocSheet.Listener tocListener = new ReaderTocSheet.Listener() {
            @Override public void onSelectChapter(ReaderText.Position position) {
                readerOverlay.closeAll();
                updateReadingOverlayState();
                if (textPage != null) textPage.jump(position);
            }

            @Override public void onSelectFolderBook(int originalIndex) {
                if (originalIndex < 0 || originalIndex >= cachedFolderEntries.size()) return;
                FolderEntry entry = cachedFolderEntries.get(originalIndex);
                Transfers client = openBook != null && canReadOnline(openBook) && hasNetwork() ? transfers() : null;
                if (entry.cached() == null && client == null) {
                    message("请联网后下载这本书。");
                    return;
                }
                readerOverlay.closeAll();
                updateReadingOverlayState();
                if (entry.cached() == null) downloadFolderBook(client, entry.remote());
                else if (entry.cached() != null && openBook != null && !entry.cached().id.equals(openBook.id)) {
                    openSaved(entry.cached());
                }
            }

            @Override public void onSelectBookmark(ReaderStyle.Bookmark bookmark) {
                readerOverlay.closeAll();
                updateReadingOverlayState();
                int displayOffset = formattedText != null
                    ? formattedText.toDisplayOffset(bookmark.offset()) : bookmark.offset();
                if (textPage != null) textPage.jump(new ReaderText.Position(displayOffset, 0));
            }

            @Override public void onAddCurrentBookmark() {
                if (openBook == null || pages == null || !pages.isMeasured()) return;
                int idx = ReaderText.currentChapterIndex(bookOutline, pages.position());
                String chapter = idx >= 0 ? bookOutline.get(idx).title() : openBook.name;
                int rawPos = formattedText != null ? formattedText.toRawOffset(pages.position()) : pages.position();
                int rawEnd = formattedText != null ? formattedText.toRawOffset(pages.endOffset()) : pages.endOffset();
                if (!readerStyle.hasBookmarkNear(openBook.id, rawPos, rawEnd)) {
                    readerStyle.toggleBookmark(openBook.id, rawPos, chapter,
                        pages.currentExcerpt(), rawPos, rawEnd);
                    message("已添加书签");
                } else {
                    message("当前页已有书签");
                }
                readerOverlay.tocSheet().setBookmarks(readerStyle.bookmarks(openBook.id));
                readerOverlay.refreshTheme();
            }

            @Override public void onDeleteBookmark(ReaderStyle.Bookmark bookmark) {
                if (openBook == null) return;
                readerStyle.removeBookmark(openBook.id, bookmark.offset());
                readerOverlay.tocSheet().setBookmarks(readerStyle.bookmarks(openBook.id));
                readerOverlay.refreshTheme();
            }

            @Override public void onRequestFolderEntries(String before, String after) {
                loadTocFolderEntries(before, after);
            }

            @Override public void onDismissed() {
                updateReadingOverlayState();
            }
        };

        return new ReaderMenuOverlay(this, readerStyle, menuHost, tocListener);
    }

    private void syncOverlayControls() {
        if (readerOverlay != null && readerOverlay.isOpen()) {
            float fraction = pages != null && pages.isMeasured() ? pages.progressFraction() : 0f;
            readerOverlay.syncControls(fraction);
        }
    }

    private ReaderPanel openReaderPanel(String title) {
        readerOverlay.closeAll();
        updateReadingOverlayState();
        readerPanel = new ReaderPanel(this, readerStyle, ink, title, closed -> {
            if (readerPanel == closed) readerPanel = null;
        });
        return readerPanel;
    }

    private void showTextSearch() {
        if (pages == null) return;
        ReaderPageView surface = textPage;
        String text = pages.text();
        ReaderPanel panel = openReaderPanel("全文搜索");
        panel.addSearch(query -> {
            int request = panel.resetRequest();
            panel.clearRows();
            if (query.isEmpty()) {
                panel.setStatus("输入要查找的文字。");
                return;
            }
            panel.setStatus("正在搜索全书…");
            panel.track(TEXT_WORK.submit(() -> {
                ReaderText.Results results = ReaderText.search(text, query);
                if (results != null) onUi(() -> {
                    if (panel.accepts(request)) showTextResults(panel, surface, results);
                });
            }));
        });
        panel.setStatus("输入要查找的文字。");
        panel.show();
    }

    private void showTextResults(ReaderPanel panel, ReaderPageView surface, ReaderText.Results results) {
        if (!panel.isShowing() || textPage != surface || screen != Screen.TEXT) return;
        List<String> labels = new ArrayList<>();
        for (ReaderText.Row row : results.rows()) labels.add(row.title());
        panel.setStatus(results.status());
        panel.setRows(labels, index -> {
            panel.dismiss();
            surface.jump(results.rows().get(index).position());
        });
    }

    private record FolderEntry(Library.Book cached, Transfers.Source remote) {
        String name() { return cached == null ? remote.name() : cached.name; }
        String key() {
            Library.Origin origin = cached == null ? remote.origin() : cached.origin;
            return origin == null ? cached.id : origin.document();
        }
    }

    private List<Library.Book> downloadedSiblings(Library.Book book) throws IOException {
        Library.Book current = library.get(book.id);
        if (current.folder == null) return Collections.singletonList(current);
        List<Library.Book> local = library.list();
        local.removeIf(saved -> saved.id.equals(current.id) || !current.folder.equals(saved.folder));
        local.add(current);
        return local;
    }

    private void loadTocFolderEntries(String before, String after) {
        Library.Book book = openBook;
        ReaderPageView surface = textPage;
        if (book == null || surface == null) return;
        Transfers client = canReadOnline(book) && hasNetwork() ? transfers() : null;
        ReaderTocSheet sheet = readerOverlay.tocSheet();
        int request = ++folderRequest;
        sheet.setFolderEntries("正在读取书目…", Collections.emptyList(), null, null);
        IO.execute(() -> {
            List<Library.Book> initial;
            try {
                initial = downloadedSiblings(book);
            } catch (IOException error) {
                onUi(() -> updateTocFolderEntries(request, sheet, surface, book, Collections.singletonList(book),
                    null, "无法读取本机书架，仅显示当前书。"));
                return;
            }
            String scope = client != null ? "正在加载实例目录，当前显示已下载书目。"
                : initial.get(0).folder == null ? "此书暂无文件夹信息，仅显示当前书。" : "已下载的同文件夹书目";
            if (client == null || (before == null && after == null)) {
                onUi(() -> updateTocFolderEntries(request, sheet, surface, book, initial, null, scope));
            }
            if (client == null || Thread.currentThread().isInterrupted()) return;
            try {
                Transfers.SiblingPage page = client.siblings(book, before, after);
                List<Library.Book> downloaded = downloadedSiblings(book);
                onUi(() -> updateTocFolderEntries(request, sheet, surface, book, downloaded, page, null));
            } catch (IOException | JSONException | IllegalArgumentException error) {
                if (Thread.currentThread().isInterrupted()) return;
                String reason = error instanceof Transfers.Problem ? error.getMessage() : "无法读取实例目录。";
                onUi(() -> updateTocFolderEntries(request, sheet, surface, book, initial, null,
                    reason + " 当前仅显示已下载书目。"));
            }
        });
    }

    private void updateTocFolderEntries(int request, ReaderTocSheet sheet, ReaderPageView surface, Library.Book book,
                                        List<Library.Book> downloaded, Transfers.SiblingPage page, String status) {
        if (request != folderRequest || textPage != surface || screen != Screen.TEXT) return;
        boolean paged = page != null && (page.before() != null || page.after() != null);
        Map<String, FolderEntry> merged = new LinkedHashMap<>();
        if (page != null) {
            for (Transfers.Source source : page.items()) {
                FolderEntry entry = new FolderEntry(null, source);
                merged.put(entry.key(), entry);
            }
        }
        for (Library.Book cached : downloaded) {
            FolderEntry entry = new FolderEntry(cached, null);
            if (!paged || merged.containsKey(entry.key())) merged.put(entry.key(), entry);
        }
        List<FolderEntry> entries = new ArrayList<>(merged.values());
        if (page == null || entries.size() != page.items().size()) {
            entries.sort(Comparator.comparing(FolderEntry::name, Library.filenameOrder()).thenComparing(FolderEntry::key));
        }
        if (page != null) status = (paged ? "本页 " : "同文件夹共 ") + entries.size() + " 本";
        cachedFolderEntries = entries;
        List<ReaderTocSheet.FolderRow> rows = new ArrayList<>();
        for (FolderEntry entry : entries) {
            boolean active = entry.cached() != null && entry.cached().id.equals(book.id);
            rows.add(new ReaderTocSheet.FolderRow(entry.name(), active, entry.cached() != null));
        }
        sheet.setFolderEntries(status, rows, page == null ? null : page.before(), page == null ? null : page.after());
    }

    private void downloadFolderBook(Transfers client, Transfers.Source source) {
        if (downloading) {
            message("正在下载，请稍候。");
            return;
        }
        int request = screenVersion;
        Instance requested = instance;
        downloading = true;
        opening = "正在下载并打开…";
        publish();
        syncOverlayControls();
        message("正在下载并打开 " + source.name());
        IO.execute(() -> {
            try {
                Library.Book book = client.save(source);
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    loadShelf();
                    if (requested == instance && request == screenVersion && !settingsOpen) openSaved(book);
                    syncOverlayControls();
                    publish();
                });
            } catch (IOException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    opening = "";
                    if (requested == instance && request == screenVersion && !settingsOpen) {
                        syncOverlayControls();
                        reportOpenError(error);
                    }
                    publish();
                });
            }
        });
    }

    private void showReaderShare() {
        Library.Book book = openBook;
        readerOverlay.closeAll();
        updateReadingOverlayState();
        String[] actions = hasNetwork() && canReadOnline(book)
            ? new String[] {"分享原件", "在实例中创建分享"}
            : new String[] {"分享原件"};
        dialog().setTitle("分享此书").setItems(actions, (dialog, index) -> {
            if (screen != Screen.TEXT || openBook != book || settingsOpen) return;
            if (index == 0) shareOriginal(book);
            else if (hasNetwork() && canReadOnline(book)) {
                showWeb(instance.base.resolve("shares/new?document_id=" + book.origin.document()), Screen.TEXT);
            } else {
                message("连接此书的原实例后可创建分享。");
            }
        }).setNegativeButton("关闭", null).show();
    }

    private void shareOriginal(Library.Book book) {
        Uri uri = book.uri(this);
        Intent send = new Intent(Intent.ACTION_SEND).setType(book.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newUri(getContentResolver(), book.name, uri));
        try {
            startActivity(Intent.createChooser(send, "分享原件"));
        } catch (ActivityNotFoundException error) {
            message("设备上没有可分享此文件的应用。");
        }
    }

    private final class ReaderPageView extends FrameLayout implements PageTurnAnimator.Host {
        private boolean openRecorded;
        private final TextView current = newPage();
        private final TextView adjacent = newPage();
        private final PageTurnAnimator animator;
        private final ProgressBar locating = new ProgressBar(getContext(), null,
            android.R.attr.progressBarStyleHorizontal);
        private final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float startX;
        private float startY;
        private long downTime;
        private boolean moved;
        private boolean dragging;
        private boolean tracking;
        private VelocityTracker velocity;
        private Future<?> pagination;
        private int paginationVersion;
        private ReaderText.Position pendingJump;
        private ReaderText.Position highlight;

        ReaderPageView() {
            super(MainActivity.this);
            setClickable(true);
            setFocusableInTouchMode(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            addView(current, new LayoutParams(-1, -1));
            addView(adjacent, new LayoutParams(-1, -1));
            adjacent.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            adjacent.setVisibility(INVISIBLE);
            animator = new PageTurnAnimator(this, current, adjacent, this);
            locating.setIndeterminate(true);
            locating.setContentDescription("正在定位");
            locating.setVisibility(GONE);
            addView(locating, new LayoutParams(-1, dp(4), Gravity.TOP));
            applyTypography();
            updateColors();
        }

        @Override public boolean canTurn(int direction) {
            return canTurnPages() && pages.canTurn(direction);
        }

        @Override public CharSequence adjacentContent(int direction) {
            return pages.adjacentContent(direction);
        }

        @Override public ReaderStyle.FlipMode flipMode() { return readerStyle.flipMode(); }
        @Override public boolean isInk() { return ink; }
        @Override public boolean isDark() { return readerStyle.isDark(ink); }
        @Override public int paperColor() { return readerStyle.pageBg(ink); }

        boolean canTurnPages() {
            return pages != null
                && pages.matches(current, dp(readerStyle.paragraphSpacingDp()))
                && pagination == null;
        }

        private TextView newPage() {
            TextView view = new TextView(getContext());
            view.setOutlineProvider(null);
            view.setIncludeFontPadding(false);
            view.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
            view.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
            return view;
        }

        void applyTypography() {
            int hPad = dp(readerStyle.horizontalMarginDp());
            int topPad = dp(readerStyle.topMarginDp());
            int bottomPad = dp(readerStyle.bottomMarginDp());
            int justify = readerStyle.autoFormat()
                ? android.graphics.text.LineBreaker.JUSTIFICATION_MODE_INTER_WORD
                : android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE;
            for (TextView view : new TextView[] {current, adjacent}) {
                view.setTextSize(readerStyle.fontSize());
                view.setTypeface(readerStyle.fontChoice().typeface);
                view.setLineSpacing(0f, readerStyle.lineSpacingMult());
                view.setPadding(hPad, topPad, hPad, bottomPad);
                view.setJustificationMode(justify);
            }
        }

        void updateColors() {
            int bg = readerStyle.pageBg(ink);
            int fg = readerStyle.pageText(ink);
            current.setBackgroundColor(bg);
            adjacent.setBackgroundColor(bg);
            current.setTextColor(fg);
            adjacent.setTextColor(fg);
            locating.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(fg));
            if (this == textPage && pages != null && pages.isMeasured()) showCurrentPage();
        }

        void showCurrentPage() {
            CharSequence content = pages.content();
            if (highlight != null && highlight.matchLength() > 0) {
                int first = Math.max(0, highlight.offset() - pages.position());
                int last = Math.min(content.length(), highlight.offset() + highlight.matchLength() - pages.position());
                if (first < last) {
                    SpannableString marked = SpannableString.valueOf(content);
                    marked.setSpan(new BackgroundColorSpan(readerStyle.highlightBg(ink)), first, last,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    marked.setSpan(new ForegroundColorSpan(readerStyle.highlightText(ink)), first, last,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    current.setText(marked);
                    return;
                }
            }
            current.setText(content);
        }

        void measurePosition() {
            if (pages == null) return;
            float paraPx = dp(readerStyle.paragraphSpacingDp());
            if (pendingJump == null && pages.matches(current, paraPx)) {
                if (pagination != null) {
                    cancelPagination();
                    syncOverlayControls();
                }
                return;
            }
            TextPages measured = pages.forViewport(current, paraPx);
            if (pagination != null) pagination.cancel(true);
            int version = ++paginationVersion;
            pagination = null;
            if (measured == null) {
                locating.setVisibility(GONE);
                return;
            }
            ReaderText.Position target = pendingJump;
            int offset = target == null ? resumeOffset : target.offset();
            locating.setVisibility(VISIBLE);
            pagination = TEXT_WORK.submit(() -> {
                if (!measured.locate(offset)) return;
                onUi(() -> {
                    if (textPage != this || screen != Screen.TEXT || version != paginationVersion) return;
                    pagination = null;
                    pendingJump = null;
                    locating.setVisibility(GONE);
                    pages = measured;
                    if (!openRecorded) {
                        openRecorded = true;
                        recordNativeOpen(openBook);
                    }
                    if (target != null) {
                        highlight = target;
                        saveTextPosition(offset);
                    }
                    refreshPage();
                });
            });
            syncOverlayControls();
        }

        void jump(ReaderText.Position target) {
            finishMotion();
            pendingJump = target;
            measurePosition();
        }

        void cancelPagination() {
            if (pagination != null) pagination.cancel(true);
            pagination = null;
            pendingJump = null;
            paginationVersion++;
            locating.setVisibility(GONE);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float dx = event.getX() - startX;
            float dy = event.getY() - startY;
            boolean scrollMode = !ink && readerStyle.flipMode() == ReaderStyle.FlipMode.SCROLL;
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
                        dragging = scrollMode ? Math.abs(dy) > Math.abs(dx) * 1.15f
                            : Math.abs(dx) > Math.abs(dy) * 1.25f;
                    }
                    if (dragging && !ink && !readerOverlay.isOpen()) {
                        animator.updateDrag(dx, dy, event.getX(), event.getY(), startY);
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    if (!tracking) break;
                    float speed = 0;
                    if (velocity != null) {
                        velocity.addMovement(event);
                        velocity.computeCurrentVelocity(1000);
                        if (scrollMode) speed = dy < 0 ? -velocity.getYVelocity() : velocity.getYVelocity();
                        else speed = dx < 0 ? -velocity.getXVelocity() : velocity.getXVelocity();
                    }
                    stopTracking();
                    if (readerOverlay.isOpen()) {
                        readerOverlay.closeAll();
                        updateReadingOverlayState();
                        break;
                    }
                    if (dragging) {
                        float delta = scrollMode ? dy : dx;
                        int extent = scrollMode ? getHeight() : getWidth();
                        int direction = delta < 0 ? 1 : -1;
                        boolean commit = Math.abs(delta) >= Math.max(dp(48), extent * (scrollMode ? 0.10f : 0.12f));
                        if (!ink) {
                            commit |= Math.abs(delta) >= Math.max(dp(24), touchSlop * 2) && speed >= dp(900);
                            animator.updateDrag(dx, dy, event.getX(), event.getY(), startY);
                        }
                        if (animator.activeDirection() != 0) animator.endDrag(commit, speed);
                        else if (commit) commitTurn(direction);
                    } else if (!moved && Math.max(Math.abs(dx), Math.abs(dy)) <= touchSlop
                            && event.getEventTime() - downTime <= ViewConfiguration.getLongPressTimeout()) {
                        float x = event.getX() / Math.max(1, getWidth());
                        if (x >= 0.30f && x <= 0.70f) performClick();
                        else if (x < 0.30f) requestTurn(!scrollMode && readerStyle.leftTapNext() ? 1 : -1);
                        else requestTurn(1);
                    }
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!tracking) break;
                    stopTracking();
                    animator.endDrag(false, 0);
                }
                default -> { }
            }
            return true;
        }

        private void requestTurn(int direction) {
            if (textPage != this || !isReading()) return;
            finishMotion();
            animator.animateTapTurn(direction);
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
            animator.finishMotion();
        }

        @Override public void commitTurn(int direction) {
            if (textPage == this && screen == Screen.TEXT) turnOffline(direction);
        }

        @Override protected void onDetachedFromWindow() {
            stopTracking();
            animator.release();
            super.onDetachedFromWindow();
        }

        @Override public boolean performClick() {
            super.performClick();
            if (openBook != null && isReading()) {
                if (readerOverlay.isOpen()) {
                    readerOverlay.closeAll();
                } else {
                    float frac = pages != null && pages.isMeasured() ? pages.progressFraction() : 0f;
                    readerOverlay.open(openBook.name, frac);
                }
                updateReadingOverlayState();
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
        if (!textPage.canTurnPages()) return;
        if (!pages.turn(direction)) {
            if (direction > 0 && canFindNextBook()) openNextBook();
            return;
        }
        textPage.highlight = null;
        saveTextPosition(pages.position());
        // A page turn changes neither the shell screen nor the system bars.
        textPage.showCurrentPage();
        syncOverlayControls();
        updateReadingInfo();
    }

    private void saveTextPosition(int offset) {
        resumeOffset = offset;
        int rawOffset = formattedText != null ? formattedText.toRawOffset(offset) : offset;
        SharedPreferences.Editor editor = prefs.edit().putInt("position:" + openBook.id, rawOffset);
        if (pages != null && pages.isMeasured()) {
            editor.putFloat("progress:" + openBook.id, pages.progressFraction() * 100f);
        }
        editor.apply();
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
        syncOverlayControls();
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
                    syncOverlayControls();
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                onUi(() -> {
                    downloading = false;
                    if (request != screenVersion || settingsOpen) return;
                    syncOverlayControls();
                    message(error instanceof Transfers.Problem ? error.getMessage() : "无法打开下一本，请重试。");
                });
            }
        });
    }

    private void refreshPage() {
        textPage.showCurrentPage();
        syncOverlayControls();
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
        if (!canReadOnline(book) || !hasNetwork()) return;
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
        if (mode.isEmpty()) {
            onlineReadingInfo = Browser.ReaderInfo.EMPTY;
            lastCountedOnlineDocument = "";
        }
        if (readerMode.equals(mode)) return;
        readerMode = mode;
        if (screen == Screen.WEB) publish();
    }

    @Override public void readerInfoChanged(Browser.ReaderInfo info) {
        if (screen == Screen.WEB && !settingsOpen && !readerMode.isEmpty() && !info.document().isEmpty()
                && !info.document().equals(lastCountedOnlineDocument)) {
            boolean local = webRead != null && "book".equals(readerMode)
                && webRead.page().toString().equals(browser.getUrl())
                && info.document().equals(webRead.book().origin.document());
            reading.opened(local ? webRead.book() : null);
            lastCountedOnlineDocument = info.document();
            webRead = null;
        }
        onlineReadingInfo = info;
        if (screen == Screen.WEB) {
            updateReadingTime();
            updateReadingInfo();
        }
    }

    @Override public void download(URI url) {
        // Web attachments for books must retain the same origin and folder as
        // a native open, even when WebView sends them via DownloadListener.
        String route = instance.route(url);
        if (route.startsWith("/download/book/")) {
            String id = route.substring("/download/book/".length());
            if (!Catalog.isDocument(id)) {
                message("无效的书目编号。");
                return;
            }
            URI page = Catalog.readerPage(instance, id);
            saveReaderBook(() -> page, false);
        } else if (route.equals("/download/file")) {
            Uri file = Uri.parse(url.toString());
            if (file.getQueryParameters("path").size() != 1) {
                message("请选择单个文件。");
                return;
            }
            Catalog client = catalog();
            saveReaderBook(() -> client.openFile(file.getQueryParameter("path")), false);
        } else {
            transfer(transfers(), new Transfers.Source(url, null, -1));
        }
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
                    message("已下载到书架 · " + book.name);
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

    @Override public void goBack() {
        if (settingsOpen) closeSettings();
        else if (readerPanel != null && readerPanel.isShowing()) readerPanel.dismiss();
        else if (screen == Screen.TEXT && readerOverlay.handleBack()) {
            updateReadingOverlayState();
            return;
        }
        else if (screen == Screen.TEXT && readerReturn == Screen.LEADERBOARD) {
            showWeb(null, Screen.LEADERBOARD);
            browser.reload();
        } else if (screen == Screen.TEXT) showNative(readerReturn);
        else if (screen == Screen.WEB && webReturn == Screen.TEXT) {
            show(Screen.TEXT, textPage);
            textPage.measurePosition();
        } else if (screen == Screen.WEB && (signingIn || webReturn == Screen.HISTORY
                || webReturn == Screen.SEARCH_HISTORY)) showNative(webReturn);
        else if (screen == Screen.WEB) {
            if (browser.canGoBackWithinEntry()) {
                browser.goBack();
            } else {
                showNative(webReturn == Screen.LEADERBOARD ? Screen.TODAY : webReturn);
            }
        }
        else if (screen == Screen.DISCOVER && searchFromHistory) showNative(Screen.SEARCH_HISTORY);
        else if (screen == Screen.SHELF && currentShelfGroupId != null) {
            ShelfGroups.Group g = shelfGroups.get(currentShelfGroupId);
            currentShelfGroupId = g == null ? null : g.parentId();
            publish();
        }
        else if (screen == Screen.FILES && directory != null && directory.breadcrumbs().size() > 1) {
            List<Map<String, String>> crumbs = directory.breadcrumbs();
            loadDirectory(crumbs.get(crumbs.size() - 2).get("path"), "");
        } else if (tabFor(screen) != screen) showNative(tabFor(screen));
        else if (screen != Screen.TODAY) showNative(Screen.TODAY);
        else finish();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("exportId", exportId);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        updateReadingTime();
        checkUpdates(false);
    }

    @Override protected void onPause() {
        resumed = false;
        updateReadingTime();
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        updateReadingTime();
    }

    @Override protected void onStop() {
        if (textPage != null) textPage.finishMotion();
        super.onStop();
        if (browser != null) CookieManager.getInstance().flush();
    }

    @Override protected void onDestroy() {
        shellStarted = false;
        if (outlineWork != null) { outlineWork.cancel(false); outlineWork = null; }
        if (formatWork != null) { formatWork.cancel(false); formatWork = null; }
        if (readerPanel != null) readerPanel.dismiss();
        if (textPage != null) textPage.cancelPagination();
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
