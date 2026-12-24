package com.lxludo.inbox;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    private static final String TARGET_URL = "https://inbox.ubaily.com/store/lx-ludo";
    private static final String MSG_CHANNEL_ID = "new_chat_messages";
    private static final String PREFS_NAME = "InboxNotifyPrefs";
    private static final String KEY_NOTIFIED_SET = "notified_signatures";

    private BackgroundWebView webView;
    private SwipeRefreshLayout swipeRefresh;
    private ProgressBar progressBar;
    private boolean isAppInForeground = true;
    private SharedPreferences prefs;
    private final Set<String> notifiedCache = new HashSet<>();

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        notifiedCache.addAll(prefs.getStringSet(KEY_NOTIFIED_SET, new HashSet<>()));

        createMessageNotificationChannel();
        requestRequiredPermissions();
        startMonitorService();

        webView = findViewById(R.id.webView);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        progressBar = findViewById(R.id.progressBar);

        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setLoadsImagesAutomatically(true);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new InboxBridge(), "AndroidInbox");

        swipeRefresh.setColorSchemeColors(0xFF10B981);
        swipeRefresh.setOnRefreshListener(() -> webView.reload());

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                } else {
                    progressBar.setVisibility(View.GONE);
                    swipeRefresh.setRefreshing(false);
                }
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString().toLowerCase(Locale.ROOT);
                if (url.contains("google-analytics.com")
                        || url.contains("googletagmanager.com")
                        || url.contains("fonts.googleapis.com")
                        || url.contains("fonts.gstatic.com")
                        || url.contains("hotjar.com")
                        || url.contains("sentry.io")
                        || url.contains("doubleclick.net")
                        || url.contains("connect.facebook.net")) {
                    return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                injectCleanLightUI();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                CookieManager.getInstance().flush();
                swipeRefresh.setRefreshing(false);
                injectCleanLightUI();
                injectLightweightObserver();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.contains("ubaily.com")) {
                    return false;
                }
                startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl()));
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });

        webView.loadUrl(TARGET_URL);
    }

    /**
     * Unread ট্যাবে উপরের আইকন বার, OFF বাটন, Unread x / 0 chats বার এবং নিচের মেনু হাইড রাখবে।
     * All ট্যাব বা চ্যাটের ভেতরে ঢুকলে সব অপশন দেখাবে।
     */
    private void injectCleanLightUI() {
        String css = "" +
                "html, body { background-color: #F8FAFC !important; -webkit-tap-highlight-color: transparent !important; }" +
                "body.lx-unread-mode [data-lx-hide='1'] { display: none !important; }" +
                "body.lx-unread-mode nav, body.lx-unread-mode footer, body.lx-unread-mode [class*='bottom-nav'], body.lx-unread-mode [class*='BottomNav'], body.lx-unread-mode [class*='tab-bar'] { display: none !important; }";

        String js = "javascript:(function() {" +
                "var style = document.getElementById('lx-clean-ui');" +
                "if (!style) {" +
                "  style = document.createElement('style');" +
                "  style.id = 'lx-clean-ui';" +
                "  document.head.appendChild(style);" +
                "}" +
                "style.innerHTML = `" + css + "`;" +

                "if (!window.__lxSelectedTab) window.__lxSelectedTab = 'all';" +
                "window.__lxLastChatState = null;" +

                "window.__isInsideChatConversation = function() {" +
                "  return document.querySelector('input[placeholder*=\"Message\"], textarea[placeholder*=\"Message\"]') !== null;" +
                "};" +

                "window.__bindTabClicks = function() {" +
                "  var tabs = document.querySelectorAll('button, a, div, span');" +
                "  for (var i = 0; i < tabs.length; i++) {" +
                "    var el = tabs[i];" +
                "    if (el.__lxBound) continue;" +
                "    var txt = (el.innerText || '').trim();" +
                "    if (txt === 'All' || /^All\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'all'; setTimeout(window.__syncUnreadUiState, 40); }, true);" +
                "    } else if (txt === 'Unread' || /^Unread\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'unread'; setTimeout(window.__syncUnreadUiState, 40); }, true);" +
                "    } else if (txt === 'Awaiting' || /^Awaiting\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'awaiting'; setTimeout(window.__syncUnreadUiState, 40); }, true);" +
                "    } else if (txt === 'Important' || /^Important\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'important'; setTimeout(window.__syncUnreadUiState, 40); }, true);" +
                "    }" +
                "  }" +
                "};" +

                "window.__markClutterElements = function() {" +
                "  /* ১. All / Unread / Awaiting / Important ট্যাব রো খুঁজে বের করে এর উপরের সব বার ও নিচের ফিল্টার বার মার্ক করা */" +
                "  var allDivs = document.querySelectorAll('div');" +
                "  for (var i = 0; i < allDivs.length; i++) {" +
                "    var box = allDivs[i];" +
                "    var t = box.innerText || '';" +
                "    if (t.indexOf('Unread') !== -1 && (t.indexOf('Awaiting') !== -1 || t.indexOf('Important') !== -1) && t.indexOf('ID:') === -1 && t.length < 90) {" +
                "      var tabRow = box;" +
                "      while (tabRow.parentElement && tabRow.parentElement.innerText && tabRow.parentElement.innerText.indexOf('ID:') === -1 && tabRow.parentElement.innerText.length < 90) {" +
                "        tabRow = tabRow.parentElement;" +
                "      }" +
                "      /* ট্যাব রো-এর আগের সব এলিমেন্ট (উপরের ..., বেল, ফিল্টার, +, OFF বার) হাইড মার্ক */" +
                "      var prev = tabRow.previousElementSibling;" +
                "      while (prev) {" +
                "        prev.setAttribute('data-lx-hide', '1');" +
                "        prev = prev.previousElementSibling;" +
                "      }" +
                "      /* যদি ট্যাব রো-এর প্যারেন্টের আগেও কোনো হেডার ব্লক থাকে সেটিও হাইড মার্ক */" +
                "      if (tabRow.parentElement) {" +
                "        var parentPrev = tabRow.parentElement.previousElementSibling;" +
                "        while (parentPrev) {" +
                "          if (!parentPrev.innerText || parentPrev.innerText.indexOf('ID:') === -1) {" +
                "            parentPrev.setAttribute('data-lx-hide', '1');" +
                "          }" +
                "          parentPrev = parentPrev.previousElementSibling;" +
                "        }" +
                "      }" +
                "      /* ট্যাব রো-এর ঠিক পরের এলিমেন্টে যদি 0 chats বা Clear থাকে সেটিও হাইড মার্ক */" +
                "      var next = tabRow.nextElementSibling;" +
                "      if (next && next.innerText && (next.innerText.indexOf('chats') !== -1 || next.innerText.indexOf('Clear') !== -1 || next.innerText.indexOf('Newest') !== -1) && next.innerText.indexOf('ID:') === -1) {" +
                "        next.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "      break;" +
                "    }" +
                "  }" +

                "  /* ২. Orders, Customers, Dashboard ও নিচের নেভিগেশন বাটন মার্ক */" +
                "  const hideTexts = ['Orders', 'Customers', 'Dashboard', 'Broadcast', 'Audience', 'Templates', 'AI Agent', 'OFF'];" +
                "  var nodes = document.querySelectorAll('button, a, span, div');" +
                "  for (var j = 0; j < nodes.length; j++) {" +
                "    var el = nodes[j];" +
                "    var txt = (el.innerText || '').trim();" +
                "    if (hideTexts.indexOf(txt) !== -1) {" +
                "      var p = el.parentElement;" +
                "      if (p && p.innerText && p.innerText.indexOf('Unread') === -1 && p.innerText.indexOf('ID:') === -1 && p.innerText.length < 80) {" +
                "        p.setAttribute('data-lx-hide', '1');" +
                "      } else if (el.innerText.indexOf('Unread') === -1 && el.innerText.indexOf('ID:') === -1) {" +
                "        el.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "  }" +
                "};" +

                "window.__syncUnreadUiState = function() {" +
                "  window.__bindTabClicks();" +
                "  var insideChat = window.__isInsideChatConversation();" +
                "  if (window.__lxLastChatState !== insideChat) {" +
                "    window.__lxLastChatState = insideChat;" +
                "    AndroidInbox.onChatStateChanged(insideChat);" +
                "  }" +
                "  var shouldHide = (!insideChat && window.__lxSelectedTab === 'unread');" +
                "  if (shouldHide) {" +
                "    window.__markClutterElements();" +
                "    document.body.classList.add('lx-unread-mode');" +
                "  } else {" +
                "    document.body.classList.remove('lx-unread-mode');" +
                "  }" +
                "};" +

                "window.__syncUnreadUiState();" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    /**
     * শুধুমাত্র নতুন আনরিড মেসেজের নোটিফিকেশন ও UI সিঙ্ক করার জন্য আল্ট্রা-লাইটওয়েট স্ক্রিপ্ট
     */
    private void injectLightweightObserver() {
        String js = "javascript:(function() {" +
                "if (window.__lxObserverInstalled) return;" +
                "window.__lxObserverInstalled = true;" +
                "window.__scannedCardTexts = new WeakMap();" +
                "var isScanning = false;" +

                "function scanUnreadOnly() {" +
                "  if (isScanning) return;" +
                "  isScanning = true;" +
                "  try {" +
                "    if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +

                "    var cards = document.querySelectorAll('div, li, a');" +
                "    for (var i = 0; i < cards.length; i++) {" +
                "      var el = cards[i];" +
                "      var text = el.innerText;" +
                "      if (!text || text.length < 15 || text.length > 260 || text.indexOf('ID:') === -1) continue;" +
                "      if (window.__scannedCardTexts.get(el) === text) continue;" +
                "      window.__scannedCardTexts.set(el, text);" +

                "      var lines = text.split('\\n');" +
                "      var cleanLines = [];" +
                "      for (var k = 0; k < lines.length; k++) {" +
                "        var s = lines[k].trim();" +
                "        if (s) cleanLines.push(s);" +
                "      }" +
                "      if (cleanLines.length >= 3) {" +
                "        var lastToken = cleanLines[cleanLines.length - 1];" +
                "        if (/^[1-9][0-9]*$/.test(lastToken)) {" +
                "          var sender = cleanLines[0];" +
                "          var idLine = '';" +
                "          var msgLine = '';" +
                "          for (var m = 1; m < cleanLines.length; m++) {" +
                "            var ln = cleanLines[m];" +
                "            if (ln.startsWith('ID:')) idLine = ln;" +
                "            else if (!msgLine && ln !== lastToken && ln.indexOf(':') === -1 && ln !== 'AI Off' && ln !== 'AI On') {" +
                "              msgLine = ln;" +
                "            }" +
                "          }" +
                "          if (idLine && msgLine && !msgLine.startsWith('You:')) {" +
                "            var sig = idLine + '|' + msgLine + '|' + lastToken;" +
                "            AndroidInbox.onNewUnreadMessage(sender, msgLine, sig);" +
                "          }" +
                "        }" +
                "      }" +
                "    }" +
                "  } catch (e) {} finally {" +
                "    isScanning = false;" +
                "  }" +
                "}" +

                "var debounceTimer = null;" +
                "var observer = new MutationObserver(function() {" +
                "  if (debounceTimer) return;" +
                "  debounceTimer = setTimeout(function() {" +
                "    debounceTimer = null;" +
                "    scanUnreadOnly();" +
                "  }, 1000);" +
                "});" +

                "observer.observe(document.body, { childList: true, subtree: true });" +
                "setInterval(scanUnreadOnly, 4500);" +
                "setTimeout(scanUnreadOnly, 1200);" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    public class InboxBridge {
        @JavascriptInterface
        public void onChatStateChanged(boolean insideChat) {
            runOnUiThread(() -> swipeRefresh.setEnabled(!insideChat));
        }

        @JavascriptInterface
        public void onNewUnreadMessage(String sender, String message, String signature) {
            synchronized (notifiedCache) {
                if (notifiedCache.contains(signature)) {
                    return;
                }
                if (notifiedCache.size() > 150) {
                    notifiedCache.clear();
                }
                notifiedCache.add(signature);
                prefs.edit().putStringSet(KEY_NOTIFIED_SET, new HashSet<>(notifiedCache)).apply();
            }

            runOnUiThread(() -> {
                triggerVibration();
                if (isAppInForeground) {
                    playInAppSoundOnly();
                } else {
                    showSystemNotification(sender, message);
                }
            });
        }
    }

    @SuppressWarnings("deprecation")
    private void triggerVibration() {
        try {
            long[] pattern = {0, 300, 150, 300};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) {
                    vm.getDefaultVibrator().vibrate(VibrationEffect.createWaveform(pattern, -1));
                }
            } else {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null && v.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        v.vibrate(VibrationEffect.createWaveform(pattern, -1));
                    } else {
                        v.vibrate(pattern, -1);
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void playInAppSoundOnly() {
        try {
            Uri soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            Ringtone ringtone = RingtoneManager.getRingtone(getApplicationContext(), soundUri);
            if (ringtone != null) {
                ringtone.play();
            }
        } catch (Exception ignored) {
        }
    }

    private void showSystemNotification(String sender, String message) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, (int) System.currentTimeMillis(), intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Uri soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MSG_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(sender)
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setSound(soundUri)
                .setVibrate(new long[]{0, 300, 150, 300})
                .setContentIntent(pendingIntent);

        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify((int) (System.currentTimeMillis() % 100000), builder.build());
        }
    }

    private void createMessageNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Uri soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .build();

            NotificationChannel channel = new NotificationChannel(
                    MSG_CHANNEL_ID,
                    "New Customer Messages",
                    NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("নতুন মেসেজ আসলে নোটিফিকেশন দিবে");
            channel.setSound(soundUri, attrs);
            channel.enableVibration(true);

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void startMonitorService() {
        Intent serviceIntent = new Intent(this, InboxMonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    @SuppressLint("BatteryLife")
    private void requestRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                try {
                    Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isAppInForeground = true;
        webView.onResume();
        webView.resumeTimers();
    }

    @Override
    protected void onPause() {
        super.onPause();
        isAppInForeground = false;
        CookieManager.getInstance().flush();
        webView.onResume();
        webView.resumeTimers();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
