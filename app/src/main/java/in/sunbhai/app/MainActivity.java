package in.sunbhai.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.UUID;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

public class MainActivity extends AppCompatActivity {

    private static final String HOME_URL = "https://sunbhai.in/";
    private static final String APP_HOST = "sunbhai.in";
    private static final long LOAD_TIMEOUT_MS = 18000L;

    private WebView webView;
    private SwipeRefreshLayout swipeRefresh;
    private ProgressBar progressBar;
    private FrameLayout splashView;
    private CircularLogoProgressView splashRing;
    private TextView splashPct;
    private TextView splashStatus;
    private FrameLayout navRingOverlay;
    private CircularLogoProgressView navRing;
    private TextView navPct;
    private FrameLayout offlineView;
    private TextView errorTitle;
    private TextView errorDesc;

    private boolean firstRealPageShown = false;
    private boolean hadMainError = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable timeoutRunnable;
    private Runnable navDelayRunnable;

    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingWebPermission;

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    if (data.getClipData() != null) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) {
                            results[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    } else if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            });

    private final ActivityResultLauncher<String> micPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (pendingWebPermission != null) {
                    if (granted) {
                        pendingWebPermission.grant(pendingWebPermission.getResources());
                    } else {
                        pendingWebPermission.deny();
                    }
                    pendingWebPermission = null;
                }
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        progressBar = findViewById(R.id.progressBar);
        splashView = findViewById(R.id.splashView);
        splashRing = findViewById(R.id.splashRing);
        splashPct = findViewById(R.id.splashPct);
        splashStatus = findViewById(R.id.splashStatus);
        navRingOverlay = findViewById(R.id.navRingOverlay);
        navRing = findViewById(R.id.navRing);
        navPct = findViewById(R.id.navPct);
        offlineView = findViewById(R.id.offlineView);
        LinearLayout splashContent = findViewById(R.id.splashContent);
        if (splashContent != null) {
            splashContent.setAlpha(0f);
            splashContent.setScaleX(0.94f);
            splashContent.setScaleY(0.94f);
            splashContent.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(420).start();
        }
        updateRingProgress(5);
        errorTitle = findViewById(R.id.errorTitle);
        errorDesc = findViewById(R.id.errorDesc);
        Button retryBtn = findViewById(R.id.retryBtn);
        Button openChromeBtn = findViewById(R.id.openChromeBtn);

        webView.setBackgroundColor(0xFFF7F9FC);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setVerticalScrollBarEnabled(true);
        webView.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        // Clean WebView marker (; wv / Version/x.x) so InfinityFree & mobile web behave identically to Chrome
        String defaultUa = settings.getUserAgentString();
        String cleanUa = defaultUa
                .replace("; wv", "")
                .replaceAll("Version/\\d+\\.\\d+\\s*", "")
                + " SunBhaiApp/1.0.10";
        settings.setUserAgentString(cleanUa);

        swipeRefresh.setColorSchemeColors(0xFFFF6A0D, 0xFF0C406B);
        // CRITICAL: Never hijack vertical scrolling — allow pull-to-refresh ONLY at exact top (scrollY == 0)!
        swipeRefresh.setOnChildScrollUpCallback((parent, child) -> webView.getScrollY() > 0);
        swipeRefresh.setOnRefreshListener(() -> {
            hadMainError = false;
            offlineView.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            webView.reload();
        });

        retryBtn.setOnClickListener(v -> {
            hadMainError = false;
            offlineView.setVisibility(View.GONE);
            showSplash("Reconnecting to SunBhai…");
            String current = webView.getUrl();
            String target = (current != null && current.startsWith("https://" + APP_HOST)) ? current : HOME_URL;
            webView.loadUrl(target);
            scheduleTimeout();
        });

        openChromeBtn.setOnClickListener(v -> openExternal(Uri.parse(HOME_URL)));

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "";
                String host = uri.getHost() != null ? uri.getHost().toLowerCase() : "";

                if ("tel".equals(scheme) || "mailto".equals(scheme) || "sms".equals(scheme)
                        || "whatsapp".equals(scheme) || "intent".equals(scheme)
                        || "upi".equals(scheme) || "tez".equals(scheme)
                        || "phonepe".equals(scheme) || "paytmmp".equals(scheme)) {
                    openExternal(uri);
                    return true;
                }

                if ("sunbhai".equals(scheme) && "auth".equals(host)) {
                    String tok = uri.getQueryParameter("t");
                    if (tok != null && tok.matches("^[a-fA-F0-9]{64}$")) {
                        view.loadUrl("https://" + APP_HOST + "/social-auth?app_token=" + tok.toLowerCase());
                    }
                    return true;
                }

                if ("http".equals(scheme) || "https".equals(scheme)) {
                    if (host.equals(APP_HOST) || host.equals("www." + APP_HOST)) {
                        String path = uri.getPath() != null ? uri.getPath().toLowerCase() : "";
                        String provider = uri.getQueryParameter("provider");
                        String appToken = uri.getQueryParameter("app_token");
                        // Open Google/Facebook/LinkedIn OAuth in branded in-app Custom Tab overlay (stays inside SunBhai window!)
                        if (path.endsWith("/social-auth") && provider != null && !provider.isEmpty() && (appToken == null || appToken.isEmpty())) {
                            Uri oauthLaunch = Uri.parse("https://" + APP_HOST + "/social-auth?provider=" + Uri.encode(provider) + "&app=1");
                            openInAppAuthTab(oauthLaunch);
                            return true;
                        }
                        return false;
                    }
                    openExternal(uri);
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                hadMainError = false;
                if (firstRealPageShown) {
                    progressBar.setVisibility(View.VISIBLE);
                    scheduleNavRing();
                } else {
                    updateRingProgress(15);
                }
                offlineView.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
                swipeRefresh.setRefreshing(false);
                if (hadMainError) {
                    return;
                }

                // Detect InfinityFree's blank aes.js anti-bot challenge and keep splash visible until real HTML renders!
                view.evaluateJavascript(
                        "(function(){try{" +
                        "var s=document.querySelector('script[src*=\"aes.js\"]');" +
                        "var t=(document.body&&document.body.innerText||'').trim().length;" +
                        "var h=(document.documentElement&&document.documentElement.innerHTML||'').length;" +
                        "if(s&&t<40){return 'challenge';}" +
                        "if(t>10||h>1500){return 'ready';}" +
                        "return 'loading';" +
                        "}catch(e){return 'ready';}})();",
                        value -> {
                            String state = value != null ? value.replace("\"", "") : "ready";
                            if ("ready".equals(state)) {
                                revealWebView();
                                injectNativeTelemetry(view);
                            } else if ("challenge".equals(state)) {
                                if (splashStatus != null) {
                                    splashStatus.setText("Securing connection…");
                                }
                                // Keep splash up & timeout armed while aes.js sets cookie and redirects to /?i=1
                            } else {
                                handler.postDelayed(() -> {
                                    if (!hadMainError) revealWebView();
                                }, 900);
                            }
                        }
                );
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    CharSequence msg = error.getDescription();
                    showError("Could not load SunBhai",
                            "Network issue (" + (msg != null ? msg : "offline") + "). Please check your internet and tap Retry.");
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request.isForMainFrame() && errorResponse.getStatusCode() >= 500) {
                    showError("SunBhai is updating",
                            "Server returned temporary error " + errorResponse.getStatusCode() + ". Please tap Retry in a moment.");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler sslHandler, SslError error) {
                sslHandler.cancel();
                int code = error != null ? error.getPrimaryError() : -1;
                showError("Secure connection error",
                        "Could not verify SSL certificate on this network (code " + code + "). Tap Retry or Open in Chrome.");
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                recreate();
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                updateRingProgress(newProgress);
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                    hideNavRing();
                }
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    fileChooserLauncher.launch(params.createIntent());
                } catch (ActivityNotFoundException e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                for (String res : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            request.grant(request.getResources());
                        } else {
                            pendingWebPermission = request;
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
                        }
                        return;
                    }
                }
                request.deny();
            }
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            webView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                swipeRefresh.setEnabled(scrollY == 0);
                if (scrollY > 180) {
                    AppUpdater.checkForUpdate(this);
                }
            });
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        String startUrl = resolveDeepLink(getIntent());
        if (startUrl == null) {
            startUrl = HOME_URL;
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
            revealWebView();
        } else {
            showSplash("Loading your community…");
            scheduleTimeout();
            webView.loadUrl(startUrl);
        }

        // Check GitHub Releases in background for newer app version (1-tap in-app Update popup)
        AppUpdater.checkForUpdate(this, true);
    }

    private String getOrCreateDeviceId() {
        SharedPreferences prefs = getSharedPreferences("sunbhai_prefs", MODE_PRIVATE);
        String id = prefs.getString("device_id", null);
        if (id == null || id.length() < 8) {
            id = "and_" + UUID.randomUUID().toString().replace("-", "");
            prefs.edit().putString("device_id", id).apply();
        }
        return id;
    }

    private void injectNativeTelemetry(WebView view) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("platform", "android_apk");
            obj.put("version", "1.0.10");
            obj.put("brand", Build.MANUFACTURER != null ? Build.MANUFACTURER : "");
            obj.put("model", Build.MODEL != null ? Build.MODEL : "");
            obj.put("os", "Android " + (Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : ""));
            obj.put("deviceId", getOrCreateDeviceId());
            String js = "(function(){try{window.SB_NATIVE_APP=" + obj.toString()
                    + ";if(typeof window.__sbSendAppTelemetry==='function'){window.__sbSendAppTelemetry(window.SB_NATIVE_APP);}}catch(e){}})();";
            view.evaluateJavascript(js, null);
        } catch (Exception ignored) {
        }
    }

    private void updateRingProgress(int pct) {
        int clamped = Math.max(0, Math.min(100, pct));
        if (!firstRealPageShown) {
            if (splashRing != null) splashRing.setProgress(clamped);
            if (splashPct != null) splashPct.setText(clamped + "%");
        } else {
            if (navRing != null) navRing.setProgress(clamped);
            if (navPct != null) navPct.setText(clamped + "%");
        }
    }

    private void scheduleNavRing() {
        cancelNavRing();
        navDelayRunnable = () -> {
            if (firstRealPageShown && !hadMainError && navRingOverlay != null) {
                navRingOverlay.setVisibility(View.VISIBLE);
            }
        };
        handler.postDelayed(navDelayRunnable, 350L);
    }

    private void cancelNavRing() {
        if (navDelayRunnable != null) {
            handler.removeCallbacks(navDelayRunnable);
            navDelayRunnable = null;
        }
    }

    private void hideNavRing() {
        cancelNavRing();
        if (navRingOverlay != null) {
            navRingOverlay.setVisibility(View.GONE);
        }
    }

    private void showSplash(String message) {
        if (splashStatus != null) splashStatus.setText(message);
        updateRingProgress(10);
        splashView.animate().cancel();
        splashView.setAlpha(1f);
        splashView.setVisibility(View.VISIBLE);
    }

    private void revealWebView() {
        cancelTimeout();
        updateRingProgress(100);
        hideNavRing();
        firstRealPageShown = true;
        progressBar.setVisibility(View.GONE);
        offlineView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        if (splashView.getVisibility() == View.VISIBLE) {
            splashView.animate().alpha(0f).setDuration(260).withEndAction(() -> splashView.setVisibility(View.GONE)).start();
        }
    }

    private void showError(String title, String desc) {
        cancelTimeout();
        hideNavRing();
        hadMainError = true;
        progressBar.setVisibility(View.GONE);
        swipeRefresh.setRefreshing(false);
        splashView.setVisibility(View.GONE);
        webView.setVisibility(View.GONE);
        if (errorTitle != null) errorTitle.setText(title);
        if (errorDesc != null) errorDesc.setText(desc);
        offlineView.setVisibility(View.VISIBLE);
    }

    private void scheduleTimeout() {
        cancelTimeout();
        timeoutRunnable = () -> {
            if (!firstRealPageShown && !hadMainError) {
                showError("Taking longer than expected",
                        "Slow network or hosting security check took too long. Tap Retry or Open in Chrome.");
            }
        };
        handler.postDelayed(timeoutRunnable, LOAD_TIMEOUT_MS);
    }

    private void cancelTimeout() {
        if (timeoutRunnable != null) {
            handler.removeCallbacks(timeoutRunnable);
            timeoutRunnable = null;
        }
    }

    /** Open OAuth inside a branded in-app Custom Tab overlay (zero external browser switch feel!). */
    private void openInAppAuthTab(Uri uri) {
        try {
            CustomTabColorSchemeParams colors = new CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(0xFF0C406B)
                    .setSecondaryToolbarColor(0xFF0C406B)
                    .build();
            CustomTabsIntent customTabsIntent = new CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(colors)
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(true)
                    .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                    .build();
            customTabsIntent.launchUrl(this, uri);
        } catch (Exception e) {
            openExternal(uri);
        }
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        // Re-check for app updates when returning to an already-open app (2-min throttled)
        AppUpdater.checkForUpdate(this);
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelTimeout();
        cancelNavRing();
        AppUpdater.unregisterReceiver(this);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    private String resolveDeepLink(Intent intent) {
        if (intent == null || intent.getData() == null) return null;
        Uri data = intent.getData();
        String scheme = data.getScheme() != null ? data.getScheme().toLowerCase() : "";
        String host = data.getHost() != null ? data.getHost().toLowerCase() : "";
        if ("sunbhai".equals(scheme) && "auth".equals(host)) {
            String tok = data.getQueryParameter("t");
            if (tok != null && tok.matches("^[a-fA-F0-9]{64}$")) {
                return "https://" + APP_HOST + "/social-auth?app_token=" + tok.toLowerCase();
            }
            return null;
        }
        if ("https".equals(scheme) && APP_HOST.equals(host)) {
            return data.toString();
        }
        return null;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String target = resolveDeepLink(intent);
        if (target != null && webView != null) {
            webView.loadUrl(target);
        }
    }
}
