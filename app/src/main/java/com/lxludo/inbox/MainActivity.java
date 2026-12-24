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
                String url = request.getUrl().toString().toLowerCase();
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
     * চ্যাটের ভেতরে ঢুকলে সব অপশন দেখাবে, শুধু Unread লিস্ট ভিউতে অপ্রয়োজনীয় বার হাইড করবে
     */
    private void injectCleanLightUI() {
        String css = "" +
                "html, body { background-color: #F8FAFC !important; -webkit-tap-highlight-color: transparent !important; }" +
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

                "window.__isInsideChatConversation = function() {" +
                "  var inputs = document.querySelectorAll('input, textarea');" +
                "  for (var i = 0; i < inputs.length; i++) {" +
                "    var ph = (inputs[i].placeholder || '').toLowerCase();" +
                "    if (ph.includes('message') && !ph.includes('name, number') && inputs[i].offsetParent !== null) {" +
                "      return true;" +
                "    }" +
                "  }" +
                "  return false;" +
                "};" +

                "window.__isUnreadModeActive = function() {" +
                "  if (window.__isInsideChatConversation()) return false;" +
                "  var btns = document.querySelectorAll('button, a');" +
                "  for (var i = 0; i < btns.length; i++) {" +
                "    if (btns[i].offsetParent === null) continue;" +
                "    var txt = (btns[i].innerText || '').trim();" +
                "    if (txt === 'Clear') return true;" +
                "    if (txt === 'Unread' || txt.startsWith('Unread ')) {" +
                "      var cls = (btns[i].className || '').toLowerCase();" +
                "      if (cls.includes('green') || cls.includes('emerald') || cls.includes('active')) return true;" +
                "      var bg = getComputedStyle(btns[i]).backgroundColor;" +
                "      var m = bg.match(/rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)/);" +
                "      if (m && parseInt(m[2]) > parseInt(m[1]) + 10) return true;" +
                "    }" +
                "  }" +
                "  return false;" +
                "};" +

                "window.__syncUnreadUiState = function() {" +
                "  var isUnread = window.__isUnreadModeActive();" +
                "  document.body.classList.toggle('lx-unread-mode', isUnread);" +

                "  if (!isUnread) {" +
                "    document.querySelectorAll('[data-lx-hide]').forEach(function(el) {" +
                "      el.removeAttribute('data-lx-hide');" +
                "    });" +
                "    return;" +
                "  }" +

                "  const exactTargets = ['All messages', 'All message', 'Messenger', 'Instagram', 'Orders', 'Customers', 'Dashboard', 'Broadcast', 'Audience', 'Templates', 'AI Agent'];" +
                "  document.querySelectorAll('button, a, h1, h2, span').forEach(el => {" +
                "    if (el.getAttribute('data-lx-hide') === '1') return;" +
                "    const txt = (el.innerText || '').trim();" +
                "    if (txt === 'Chats' && (el.tagName === 'H1' || el.tagName === 'H2')) {" +
                "      if (el.parentElement && el.parentElement.offsetHeight < 120) el.parentElement.setAttribute('data-lx-hide', '1');" +
                "      el.setAttribute('data-lx-hide', '1');" +
                "    }" +
                "    if (exactTargets.includes(txt) || txt.startsWith('Ubaily AI:')) {" +
                "      let parentRow = el.parentElement;" +
                "      if (parentRow && parentRow.offsetHeight < 95 && !parentRow.innerText.includes('Important') && !parentRow.innerText.includes('ID:')) {" +
                "        parentRow.setAttribute('data-lx-hide', '1');" +
                "      } else if (!el.innerText.includes('Important') && !el.innerText.includes('ID:')) {" +
                "        el.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "    if (txt === 'Clear') {" +
                "      let filterRow = el.closest('div[class*=\"flex\"]') || el.parentElement;" +
                "      if (filterRow && filterRow.offsetHeight < 75 && !filterRow.innerText.includes('Important')) {" +
                "        filterRow.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "  });" +

                "  document.querySelectorAll('button').forEach(btn => {" +
                "    if (btn.getAttribute('data-lx-hide') === '1') return;" +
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
                "    setTimeout(window.__syncUnreadUiState, 50);" +
                "    setTimeout(window.__syncUnreadUiState, 250);" +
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
                "  if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +
                "  clearTimeout(debounceTimer);" +
                "  debounceTimer = setTimeout(() => {" +
                "    scanUnreadChats();" +
                "  }, 600);" +
                "});" +

                "observer.observe(document.body, { childList: true, subtree: true });" +
                "setInterval(scanUnreadChats, 4000);" +
                "setTimeout(scanUnreadChats, 1200);" +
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
