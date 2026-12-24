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
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.HashSet;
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

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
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
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                injectCleanLightUI();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                swipeRefresh.setRefreshing(false);
                injectCleanLightUI();
                injectMessageObserver();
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
     * All ট্যাবে সব দেখাবে, এবং Unread ট্যাব সিলেক্ট থাকলে অপ্রয়োজনীয় সব বার হাইড করবে
     */
    private void injectCleanLightUI() {
        String css = "" +
                "html, body { background-color: #F8FAFC !important; scroll-behavior: smooth !important; -webkit-tap-highlight-color: transparent !important; }" +
                "body.lx-unread-mode [data-lx-hide='1'] { display: none !important; height: 0 !important; margin: 0 !important; padding: 0 !important; }" +
                "body.lx-unread-mode nav, body.lx-unread-mode footer, body.lx-unread-mode [class*='bottom-nav'], body.lx-unread-mode [class*='BottomNav'], body.lx-unread-mode [class*='tab-bar'] { display: none !important; height: 0 !important; }";

        String js = "javascript:(function() {" +
                "var style = document.getElementById('lx-clean-ui');" +
                "if (!style) {" +
                "  style = document.createElement('style');" +
                "  style.id = 'lx-clean-ui';" +
                "  document.head.appendChild(style);" +
                "}" +
                "style.innerHTML = `" + css + "`;" +

                "window.__isUnreadModeActive = function() {" +
                "  var hasClearBtn = false;" +
                "  var unreadTabGreen = false;" +
                "  var els = document.querySelectorAll('button, a, div, span');" +
                "  for (var i = 0; i < els.length; i++) {" +
                "    var txt = (els[i].innerText || '').trim();" +
                "    if (txt === 'Clear') {" +
                "      hasClearBtn = true;" +
                "    }" +
                "    if (txt === 'Unread' || txt.startsWith('Unread ')) {" +
                "      var bg = getComputedStyle(els[i]).backgroundColor;" +
                "      var m = bg.match(/rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)/);" +
                "      if (m) {" +
                "        var r = parseInt(m[1]), g = parseInt(m[2]), b = parseInt(m[3]);" +
                "        if (g > r + 10 && g > b) unreadTabGreen = true;" +
                "      }" +
                "    }" +
                "  }" +
                "  return hasClearBtn || unreadTabGreen;" +
                "};" +

                "window.__syncUnreadUiState = function() {" +
                "  var isUnread = window.__isUnreadModeActive();" +
                "  if (isUnread) {" +
                "    document.body.classList.add('lx-unread-mode');" +
                "  } else {" +
                "    document.body.classList.remove('lx-unread-mode');" +
                "  }" +

                "  const exactTargets = ['All messages', 'All message', 'Messenger', 'Instagram', 'Orders', 'Customers', 'Dashboard', 'Broadcast', 'Audience', 'Templates', 'AI Agent'];" +
                "  document.querySelectorAll('button, a, div, span, h1, h2').forEach(el => {" +
                "    const txt = (el.innerText || '').trim();" +
                "    /* ১. Chats হেডিং */" +
                "    if (txt === 'Chats' && (el.tagName === 'H1' || el.tagName === 'H2' || parseFloat(getComputedStyle(el).fontSize) >= 22)) {" +
                "      if (el.parentElement && el.parentElement.offsetHeight < 120) el.parentElement.setAttribute('data-lx-hide', '1');" +
                "      el.setAttribute('data-lx-hide', '1');" +
                "    }" +
                "    /* ২. All messages, Messenger, Instagram, Orders, Bottom bar */" +
                "    if (exactTargets.includes(txt) || txt.startsWith('Ubaily AI:')) {" +
                "      let parentRow = el.parentElement;" +
                "      if (parentRow && parentRow.offsetHeight < 95 && !parentRow.innerText.includes('Important') && !parentRow.innerText.includes('ID:')) {" +
                "        parentRow.setAttribute('data-lx-hide', '1');" +
                "      } else if (!el.innerText.includes('Important') && !el.innerText.includes('ID:')) {" +
                "        el.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "    /* ৩. Unread x | 0 chats | Newest first | Clear বার */" +
                "    if (txt === 'Clear') {" +
                "      let filterRow = el.closest('div[class*=\"flex\"]') || el.parentElement;" +
                "      if (filterRow && filterRow.offsetHeight < 75 && !filterRow.innerText.includes('Important') && !filterRow.innerText.includes('ID:')) {" +
                "        filterRow.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "  });" +

                "  /* ৪. একদম উপরের আইকন বার (..., বেল, ফিল্টার, রিফ্রেশ, +) */" +
                "  document.querySelectorAll('button').forEach(btn => {" +
                "    const rect = btn.getBoundingClientRect();" +
                "    const txt = (btn.innerText || '').trim();" +
                "    if (rect.top >= 0 && rect.top < 75 && rect.height > 25 && rect.height < 65 && !txt.includes('All') && !txt.includes('Unread') && !txt.includes('Important')) {" +
                "      let topRow = btn.parentElement;" +
                "      while (topRow && topRow.parentElement && topRow.parentElement.offsetHeight < 85 && !topRow.parentElement.innerText.includes('Important')) {" +
                "        topRow = topRow.parentElement;" +
                "      }" +
                "      if (topRow && topRow.offsetHeight < 85 && !topRow.innerText.includes('Important')) {" +
                "        topRow.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "  });" +

                "  /* ৫. সার্চ বার */" +
                "  document.querySelectorAll('input').forEach(inp => {" +
                "    if ((inp.placeholder || '').toLowerCase().includes('name, number')) {" +
                "      let box = inp.closest('div');" +
                "      if (box) box.setAttribute('data-lx-hide', '1');" +
                "    }" +
                "  });" +
                "};" +

                "if (!window.__lxClickBound) {" +
                "  window.__lxClickBound = true;" +
                "  document.addEventListener('click', function() {" +
                "    setTimeout(window.__syncUnreadUiState, 60);" +
                "    setTimeout(window.__syncUnreadUiState, 300);" +
                "  }, true);" +
                "}" +

                "window.__syncUnreadUiState();" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    private void injectMessageObserver() {
        String js = "javascript:(function() {" +
                "if (window.__lxObserverInstalled) return;" +
                "window.__lxObserverInstalled = true;" +

                "function scanUnreadChats() {" +
                "  try {" +
                "    if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +
                "    const cards = document.querySelectorAll('div, li, a');" +
                "    for (let i = 0; i < cards.length; i++) {" +
                "      const el = cards[i];" +
                "      const text = el.innerText || '';" +
                "      if (text.includes('ID:') && el.offsetHeight > 45 && el.offsetHeight < 145) {" +
                "        const lines = text.split('\\n').map(s => s.trim()).filter(Boolean);" +
                "        if (lines.length >= 3) {" +
                "          const lastToken = lines[lines.length - 1];" +
                "          if (/^[1-9][0-9]*$/.test(lastToken)) {" +
                "            const sender = lines[0];" +
                "            const idLine = lines.find(l => l.startsWith('ID:')) || '';" +
                "            const msgLine = lines.find(l => l !== sender && !l.startsWith('ID:') && l !== lastToken && !l.includes(':') && l !== 'AI Off' && l !== 'AI On') || 'নতুন মেসেজ এসেছে';" +
                "            if (!msgLine.startsWith('You:')) {" +
                "              const sig = idLine + '|' + msgLine + '|' + lastToken;" +
                "              AndroidInbox.onNewUnreadMessage(sender, msgLine, sig);" +
                "            }" +
                "          }" +
                "        }" +
                "      }" +
                "    }" +
                "  } catch (e) {}" +
                "}" +

                "let debounceTimer = null;" +
                "const observer = new MutationObserver(() => {" +
                "  clearTimeout(debounceTimer);" +
                "  debounceTimer = setTimeout(() => {" +
                "    scanUnreadChats();" +
                "  }, 350);" +
                "});" +

                "observer.observe(document.body, { childList: true, subtree: true, characterData: true });" +
                "setInterval(scanUnreadChats, 3500);" +
                "setTimeout(scanUnreadChats, 1000);" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    public class InboxBridge {
        @JavascriptInterface
        public void onNewUnreadMessage(String sender, String message, String signature) {
            Set<String> notified = new HashSet<>(prefs.getStringSet(KEY_NOTIFIED_SET, new HashSet<>()));
            if (notified.contains(signature)) {
                return;
            }

            if (notified.size() > 150) {
                notified.clear();
            }
            notified.add(signature);
            prefs.edit().putStringSet(KEY_NOTIFIED_SET, notified).apply();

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
