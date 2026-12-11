package dev.novelsdb.android;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Message;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URI;
import java.util.function.BooleanSupplier;

final class Browser extends WebView {
    record ReaderInfo(String left, String right, String progress) {
        static final ReaderInfo EMPTY = new ReaderInfo("", "", "");
    }

    interface Host {
        void readerChanged(String mode);
        void readerInfoChanged(ReaderInfo info);
        boolean openReaderLink(URI page);
        void pageCommitted(String route, boolean signedIn);
        void download(URI url);
        void downloadReader();
        void pickUpload(ValueCallback<Uri[]> callback, String[] accept);
        void message(String text);
    }

    private final MainActivity activity;
    private final Instance instance;
    private final Host host;
    private final String controls;
    private boolean ink;
    private int navigationVersion;
    private WebMessagePort readerInfoPort;

    Browser(MainActivity activity, Instance instance, String controls, Host host) {
        super(activity);
        this.activity = activity;
        this.instance = instance;
        this.host = host;
        this.controls = controls;
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false);
        setWebViewClient(new Navigation());
        setWebChromeClient(new Chrome());
        setDownloadListener((url, agent, disposition, mime, length) -> offerDownload(url));
    }

    void setInk(boolean enabled) {
        ink = enabled;
        Paint paint = null;
        if (ink) {
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0f);
            gray.postConcat(new ColorMatrix(new float[] {
                1.3f, 0, 0, 0, -38, 0, 1.3f, 0, 0, -38,
                0, 0, 1.3f, 0, -38, 0, 0, 0, 1, 0
            }));
            paint = new Paint();
            paint.setColorFilter(new ColorMatrixColorFilter(gray));
        }
        setLayerType(ink ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, paint);
        if (getUrl() != null) applyControls(getUrl());
    }

    void turn(int direction) {
        evaluateJavascript("window.novelsAndroid?.page(" + direction + ")", null);
    }

    private void applyControls(String page) {
        URI url = parse(page);
        if (url == null || !instance.sameOrigin(url)) return;
        int navigation = navigationVersion;
        evaluateJavascript(controls + "\n", result -> {
            if (navigation != navigationVersion || !page.equals(getUrl())) return;
            evaluateJavascript("window.novelsAndroid?.setInk(" + ink + ")", null);
            try {
                Object value = new JSONTokener(result).nextValue();
                String mode = value instanceof String ? (String) value : "";
                host.readerChanged(mode);
                if (!mode.isEmpty() && readerInfoPort == null) connectReaderInfo(url);
            } catch (JSONException error) {
                host.readerChanged("");
            }
        });
    }

    private void connectReaderInfo(URI page) {
        WebMessagePort[] ports = createWebMessageChannel();
        readerInfoPort = ports[0];
        readerInfoPort.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
            @Override public void onMessage(WebMessagePort port, WebMessage message) {
                String data = message.getData();
                if (port != readerInfoPort || data == null || data.length() > 8192) return;
                try {
                    JSONObject info = new JSONObject(data);
                    host.readerInfoChanged(new ReaderInfo(info.getString("left"), info.getString("right"),
                        info.getString("progress")));
                } catch (JSONException ignored) {
                    // Ignore messages outside the three display fields.
                }
            }
        });
        postWebMessage(new WebMessage("novels-reader-info", new WebMessagePort[] {ports[1]}),
            Uri.parse(page.resolve("/").toString()));
    }

    private void closeReaderInfo() {
        if (readerInfoPort == null) return;
        readerInfoPort.close();
        readerInfoPort = null;
    }

    @Override public void destroy() {
        navigationVersion++;
        closeReaderInfo();
        super.destroy();
    }

    // Read one readiness marker on the app's pending reader page.
    // No Java interface is exposed to the WebView or its document frames.
    void awaitRenderedDocument(URI page, String document, BooleanSupplier pending, Runnable ready) {
        if (!instance.route(page).equals("/reader")) return;
        probeDocument(page.toString(), JSONObject.quote(document), pending, ready,
            navigationVersion, SystemClock.uptimeMillis() + 60_000);
    }

    private void probeDocument(String page, String document, BooleanSupplier pending, Runnable ready,
                               int navigation, long deadline) {
        if (navigation != navigationVersion || !pending.getAsBoolean() || !page.equals(getUrl())) return;
        evaluateJavascript("""
            (() => {
              const stage = document.getElementById('page-area');
              if (stage?.querySelector(':scope > .reader-error')) return null;
              return stage?.dataset.openedDocument ?? '';
            })()
            """, result -> {
            if (navigation != navigationVersion || !pending.getAsBoolean() || !page.equals(getUrl())) return;
            if (document.equals(result)) {
                ready.run();
            } else if ("\"\"".equals(result) && SystemClock.uptimeMillis() < deadline) {
                postDelayed(() -> probeDocument(page, document, pending, ready, navigation, deadline), 250);
            }
        });
    }

    private static URI parse(String value) {
        try {
            return value == null ? null : URI.create(value);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    private void offerDownload(String value) {
        URI url = parse(value);
        if (url == null || !instance.sameOrigin(url)) {
            host.message("已阻止来自其他来源的下载。");
            return;
        }
        host.download(url);
    }

    private boolean navigate(Uri link, boolean newWindow, boolean clicked) {
        URI url = parse(link.toString());
        if (url == null || !Instance.isWeb(url)) {
            host.message("无法在应用内打开此链接。");
            return true;
        }
        if (!instance.sameOrigin(url)) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, link)
                    .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException error) {
                host.message("设备上没有可打开链接的浏览器。");
            }
            return true;
        }
        String route = instance.route(url);
        if (route.matches("/download/\\d+") || route.equals("/csv") || route.equals("/json")
                || route.equals("/character-lookup/example")) {
            offerDownload(url.toString());
            return true;
        }
        if (clicked && route.equals("/reader") && host.openReaderLink(url)) return true;
        if (newWindow) loadUrl(url.toString());
        return newWindow;
    }

    private final class Navigation extends WebViewClient {
        private boolean showedLogin;

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (request.isForMainFrame()) {
                if ("novels-reader://download".equals(request.getUrl().toString())) {
                    URI current = parse(view.getUrl());
                    String route = current == null ? "" : instance.route(current);
                    if (request.hasGesture() && (route.equals("/reader") || route.matches("/s/[A-Za-z0-9_-]{64}"))) {
                        host.downloadReader();
                    }
                    return true;
                }
                return navigate(request.getUrl(), false, request.hasGesture() || request.isRedirect());
            }
            String scheme = request.getUrl().getScheme();
            return !("https".equals(scheme) || "http".equals(scheme) || "about".equals(scheme)
                || "blob".equals(scheme) || "data".equals(scheme));
        }

        @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
            navigationVersion++;
            closeReaderInfo();
            host.readerChanged("");
        }

        @Override public void onPageCommitVisible(WebView view, String url) {
            URI page = parse(url);
            String route = page == null ? "" : instance.route(page);
            boolean login = route.equals("/login");
            // Failed sign-ins stay on /login. Persist the server's cookie updates at the
            // main-page commit, before the user can switch to the offline shelf in this Activity.
            boolean signedIn = showedLogin && !route.isEmpty()
                && !login && !route.equals("/register") && !route.equals("/account/password");
            if (route.equals("/logout") || signedIn) CookieManager.getInstance().flush();
            showedLogin = login;
            if (!route.isEmpty()) host.pageCommitted(route, signedIn);
        }

        @Override public void onPageFinished(WebView view, String url) {
            applyControls(url);
        }

        @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
            host.message("实例证书无法通过系统验证。");
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) host.message("无法打开实例页面，请检查地址和网络。");
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
            if (!gesture) return false;
            WebView popup = new WebView(activity);
            popup.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView temporary, WebResourceRequest request) {
                    if (request.isForMainFrame()) {
                        navigate(request.getUrl(), true, true);
                        view.post(temporary::destroy);
                    }
                    return true;
                }

                @Override public void onPageStarted(WebView temporary, String url, android.graphics.Bitmap icon) {
                    if ("about:blank".equals(url)) return;
                    temporary.stopLoading();
                    navigate(Uri.parse(url), true, true);
                    view.post(temporary::destroy);
                }
            });
            ((WebView.WebViewTransport) result.obj).setWebView(popup);
            result.sendToTarget();
            return true;
        }

        @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                                    FileChooserParams params) {
            host.pickUpload(callback, params.getAcceptTypes());
            return true;
        }

        @Override public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            activity.dialog().setMessage(message)
                .setPositiveButton("确认", (dialog, which) -> result.confirm())
                .setNegativeButton("取消", (dialog, which) -> result.cancel())
                .setOnCancelListener(dialog -> result.cancel()).show();
            return true;
        }
    }
}
