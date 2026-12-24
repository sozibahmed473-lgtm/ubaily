package com.lxludo.inbox;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    private static final String TARGET_URL = "https://inbox.ubaily.com/store/lx-ludo";
    private static final String MSG_CHANNEL_ID = "new_chat_messages";
    private static final String PREFS_NAME = "InboxNotifyPrefs";
    private static final String KEY_NOTIFIED_SET = "notified_signatures";
    private static final String KEY_SAVED_MESSAGES = "archived_messages_json";

    private BackgroundWebView webView;
    private SwipeRefreshLayout swipeRefresh;
    private ProgressBar progressBar;
    private ImageButton btnFloatingSearch;
    private boolean isAppInForeground = true;
    private SharedPreferences prefs;

    // হ্যাং কমানোর জন্য RAM ক্যাশ এবং ডিবাউন্সড ডিস্ক সেভার
    private final List<ArchivedMessage> memoryArchive = new ArrayList<>();
    private final Set<String> memoryArchiveKeys = new HashSet<>();
    private final Set<String> notifiedCache = new HashSet<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable diskSaveRunnable = this::flushArchiveToDisk;

    private static class ArchivedMessage {
        final String sender;
        final String customerId;
        final String text;

        ArchivedMessage(String sender, String customerId, String text) {
            this.sender = sender;
            this.customerId = customerId;
            this.text = text;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        loadArchiveIntoMemoryOnce();
        notifiedCache.addAll(prefs.getStringSet(KEY_NOTIFIED_SET, new HashSet<>()));

        createMessageNotificationChannel();
        requestRequiredPermissions();
        startMonitorService();

        webView = findViewById(R.id.webView);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        progressBar = findViewById(R.id.progressBar);

        setupFloatingSearchButton();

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

    private void setupFloatingSearchButton() {
        FrameLayout root = (FrameLayout) swipeRefresh.getParent();
        btnFloatingSearch = new ImageButton(this);
        btnFloatingSearch.setImageResource(android.R.drawable.ic_menu_search);
        btnFloatingSearch.setColorFilter(Color.WHITE);
        btnFloatingSearch.setContentDescription("Search Messages");

        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(0xFF10B981);
        btnFloatingSearch.setBackground(circleBg);

        int sizePx = (int) (48 * getResources().getDisplayMetrics().density);
        int marginPx = (int) (16 * getResources().getDisplayMetrics().density);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(sizePx, sizePx);
        params.gravity = Gravity.BOTTOM | Gravity.END;
        params.setMargins(marginPx, marginPx, marginPx, marginPx);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnFloatingSearch.setElevation(8f);
        }

        btnFloatingSearch.setOnClickListener(v -> showSmartSearchDialog());
        root.addView(btnFloatingSearch, params);
    }

    private void showSmartSearchDialog() {
        List<ArchivedMessage> snapshot;
        synchronized (memoryArchive) {
            snapshot = new ArrayList<>(memoryArchive);
        }

        if (snapshot.isEmpty()) {
            Toast.makeText(this, "এখনো কোনো মেসেজ সেভ হয়নি। চ্যাট লোড হলে অটো সেভ হবে।", Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad, pad, pad);

        EditText searchInput = new EditText(this);
        searchInput.setHint("নাম, ID বা মেসেজের শব্দ লিখুন...");
        searchInput.setSingleLine(true);
        container.addView(searchInput);

        ListView listView = new ListView(this);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (320 * getResources().getDisplayMetrics().density)
        );
        listParams.topMargin = pad / 2;
        listView.setLayoutParams(listParams);
        container.addView(listView);

        List<ArchivedMessage> filtered = new ArrayList<>(snapshot);

        ArrayAdapter<ArchivedMessage> adapter = new ArrayAdapter<ArchivedMessage>(
                this, android.R.layout.simple_list_item_2, android.R.id.text1, filtered) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                TextView t1 = row.findViewById(android.R.id.text1);
                TextView t2 = row.findViewById(android.R.id.text2);
                ArchivedMessage item = filtered.get(position);
                String title = item.sender + (item.customerId.isEmpty() ? "" : " (" + item.customerId + ")");
                t1.setText(title);
                t1.setTextColor(0xFF0F172A);
                t2.setText(item.text);
                t2.setTextColor(0xFF475569);
                t2.setMaxLines(2);
                return row;
            }
        };
        listView.setAdapter(adapter);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for (ArchivedMessage m : snapshot) {
                    if (q.isEmpty()
                            || m.sender.toLowerCase(Locale.ROOT).contains(q)
                            || m.customerId.toLowerCase(Locale.ROOT).contains(q)
                            || m.text.toLowerCase(Locale.ROOT).contains(q)) {
                        filtered.add(m);
                    }
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("মেসেজ ও নাম্বার সার্চ (" + snapshot.size() + ")")
                .setView(container)
                .setNegativeButton("বন্ধ করুন", null)
                .create();

        listView.setOnItemClickListener((parent, view, position, id) -> {
            ArchivedMessage selected = filtered.get(position);
            dialog.dismiss();
            openChatByCustomer(selected.sender, selected.customerId);
        });

        dialog.show();
    }

    private void openChatByCustomer(String sender, String customerId) {
        String targetQuery = customerId.replace("ID:", "").trim();
        if (targetQuery.isEmpty()) {
            targetQuery = sender;
        }
        String safeQuery = targetQuery.replace("'", "\\'");
        String safeSender = sender.replace("'", "\\'");

        String js = "javascript:(function() {" +
                "window.__lxSelectedTab = 'all';" +
                "if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +
                "var btns = document.querySelectorAll('button, a');" +
                "for (var i = 0; i < btns.length; i++) {" +
                "  var t = (btns[i].innerText || '').trim();" +
                "  if (t === 'All' || t.startsWith('All ')) { btns[i].click(); break; }" +
                "}" +
                "setTimeout(function() {" +
                "  var cards = document.querySelectorAll('div, li, a');" +
                "  for (var j = 0; j < cards.length; j++) {" +
                "    var txt = cards[j].innerText || '';" +
                "    if (txt.includes('ID:') && txt.length < 300) {" +
                "      if (txt.includes('" + safeQuery + "') || txt.includes('" + safeSender + "')) {" +
                "        cards[j].click();" +
                "        return;" +
                "      }" +
                "    }" +
                "  }" +
                "  var inp = document.querySelector('input[placeholder*=\"Name, number\"]');" +
                "  if (inp) {" +
                "    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;" +
                "    setter.call(inp, '" + safeQuery + "');" +
                "    inp.dispatchEvent(new Event('input', { bubbles: true }));" +
                "  }" +
                "}, 350);" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    /**
     * কোনো getBoundingClientRect() বা ভারী লুপ ছাড়াই দ্রুত UI নিয়ন্ত্রণ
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
                "  var tabs = document.querySelectorAll('button, a');" +
                "  for (var i = 0; i < tabs.length; i++) {" +
                "    var el = tabs[i];" +
                "    if (el.__lxBound) continue;" +
                "    var txt = (el.innerText || '').trim();" +
                "    if (txt === 'All' || /^All\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'all'; setTimeout(window.__syncUnreadUiState, 50); }, true);" +
                "    } else if (txt === 'Unread' || /^Unread\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'unread'; setTimeout(window.__syncUnreadUiState, 50); }, true);" +
                "    } else if (txt === 'Important' || /^Important\\s+\\d+$/.test(txt)) {" +
                "      el.__lxBound = true;" +
                "      el.addEventListener('click', function() { window.__lxSelectedTab = 'important'; setTimeout(window.__syncUnreadUiState, 50); }, true);" +
                "    }" +
                "  }" +
                "};" +

                "window.__tagClutterOnce = function() {" +
                "  const hideTexts = ['All messages', 'All message', 'Messenger', 'Instagram', 'Orders', 'Customers', 'Dashboard', 'Broadcast', 'Audience', 'Templates', 'AI Agent'];" +
                "  var nodes = document.querySelectorAll('button, a, h1, h2, span');" +
                "  for (var i = 0; i < nodes.length; i++) {" +
                "    var el = nodes[i];" +
                "    if (el.__lxTagged) continue;" +
                "    el.__lxTagged = true;" +
                "    var txt = (el.innerText || '').trim();" +
                "    if (txt === 'Chats' && (el.tagName === 'H1' || el.tagName === 'H2')) {" +
                "      if (el.parentElement) el.parentElement.setAttribute('data-lx-hide', '1');" +
                "      el.setAttribute('data-lx-hide', '1');" +
                "    }" +
                "    if (hideTexts.indexOf(txt) !== -1 || txt.startsWith('Ubaily AI:')) {" +
                "      var p = el.parentElement;" +
                "      if (p && !p.innerText.includes('Important') && !p.innerText.includes('ID:')) {" +
                "        p.setAttribute('data-lx-hide', '1');" +
                "      } else if (!el.innerText.includes('Important') && !el.innerText.includes('ID:')) {" +
                "        el.setAttribute('data-lx-hide', '1');" +
                "      }" +
                "    }" +
                "    if (txt === 'Clear') {" +
                "      var row = el.parentElement;" +
                "      if (row && !row.innerText.includes('Important')) row.setAttribute('data-lx-hide', '1');" +
                "    }" +
                "  }" +
                "  var inp = document.querySelector('input[placeholder*=\"Name, number\"]');" +
                "  if (inp && inp.parentElement) inp.parentElement.setAttribute('data-lx-hide', '1');" +
                "  var header = document.querySelector('header');" +
                "  if (header && !header.innerText.includes('Important')) header.setAttribute('data-lx-hide', '1');" +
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
                "    window.__tagClutterOnce();" +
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
     * আল্ট্রা-লাইটওয়েট অবজারভার: WeakSet দিয়ে ডুপ্লিকেট স্ক্যান বন্ধ করে হ্যাং শূন্যে নামিয়ে আনে
     */
    private void injectLightweightObserver() {
        String js = "javascript:(function() {" +
                "if (window.__lxObserverInstalled) return;" +
                "window.__lxObserverInstalled = true;" +
                "window.__scannedCardTexts = new WeakMap();" +
                "window.__scannedBubbles = new WeakSet();" +
                "var isScanning = false;" +

                "function scanChatsLightweight() {" +
                "  if (isScanning) return;" +
                "  isScanning = true;" +
                "  try {" +
                "    if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +

                "    /* ১. চ্যাট লিস্ট স্ক্যান (শুধুমাত্র টেক্সট বদলালেই প্রসেস করবে) */" +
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
                "        var sender = cleanLines[0];" +
                "        var idLine = '';" +
                "        var msgLine = '';" +
                "        var lastToken = cleanLines[cleanLines.length - 1];" +
                "        var hasUnreadBadge = /^[1-9][0-9]*$/.test(lastToken);" +

                "        for (var m = 1; m < cleanLines.length; m++) {" +
                "          var ln = cleanLines[m];" +
                "          if (ln.startsWith('ID:')) idLine = ln;" +
                "          else if (!msgLine && ln !== lastToken && ln.indexOf(':') === -1 && ln !== 'AI Off' && ln !== 'AI On') {" +
                "            msgLine = ln;" +
                "          }" +
                "        }" +

                "        if (idLine && msgLine) {" +
                "          AndroidInbox.archiveMessage(sender, idLine, msgLine);" +
                "          if (hasUnreadBadge && !msgLine.startsWith('You:')) {" +
                "            var sig = idLine + '|' + msgLine + '|' + lastToken;" +
                "            AndroidInbox.onNewUnreadMessage(sender, msgLine, sig);" +
                "          }" +
                "        }" +
                "      }" +
                "    }" +

                "    /* ২. খোলা চ্যাটের ভেতরের মেসেজ বাবল (WeakSet থাকায় প্রতিটি বাবল মাত্র ১ বার স্ক্যান হবে) */" +
                "    if (window.__isInsideChatConversation && window.__isInsideChatConversation()) {" +
                "      var bubbles = document.querySelectorAll('p, span');" +
                "      for (var b = 0; b < bubbles.length; b++) {" +
                "        var node = bubbles[b];" +
                "        if (window.__scannedBubbles.has(node)) continue;" +
                "        window.__scannedBubbles.add(node);" +
                "        if (node.children.length > 0) continue;" +
                "        var t = (node.innerText || '').trim();" +
                "        if (t.length >= 2 && t.length < 250 && t.indexOf('\\n') === -1 && !t.startsWith('Today') && !t.startsWith('Yesterday')) {" +
                "          AndroidInbox.archiveMessage('Chat Message', '', t);" +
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
                "    scanChatsLightweight();" +
                "  }, 1200);" +
                "});" +

                "observer.observe(document.body, { childList: true, subtree: true });" +
                "setInterval(scanChatsLightweight, 5000);" +
                "setTimeout(scanChatsLightweight, 1500);" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    private void loadArchiveIntoMemoryOnce() {
        synchronized (memoryArchive) {
            memoryArchive.clear();
            memoryArchiveKeys.clear();
            try {
                String raw = prefs.getString(KEY_SAVED_MESSAGES, "[]");
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String s = o.optString("s", "Customer");
                    String id = o.optString("id", "");
                    String m = o.optString("m", "");
                    if (!m.isEmpty()) {
                        memoryArchive.add(new ArchivedMessage(s, id, m));
                        memoryArchiveKeys.add(s + "|" + m);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void flushArchiveToDisk() {
        try {
            JSONArray arr = new JSONArray();
            synchronized (memoryArchive) {
                int limit = Math.min(memoryArchive.size(), 400);
                for (int i = 0; i < limit; i++) {
                    ArchivedMessage item = memoryArchive.get(i);
                    JSONObject o = new JSONObject();
                    o.put("s", item.sender);
                    o.put("id", item.customerId);
                    o.put("m", item.text);
                    arr.put(o);
                }
            }
            prefs.edit().putString(KEY_SAVED_MESSAGES, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public class InboxBridge {
        @JavascriptInterface
        public void onChatStateChanged(boolean insideChat) {
            runOnUiThread(() -> {
                swipeRefresh.setEnabled(!insideChat);
                if (btnFloatingSearch != null) {
                    btnFloatingSearch.setVisibility(insideChat ? View.GONE : View.VISIBLE);
                }
            });
        }

        @JavascriptInterface
        public void archiveMessage(String sender, String customerId, String message) {
            if (message == null || message.trim().length() < 2) return;
            String cleanText = message.trim();
            String cleanSender = (sender == null || sender.trim().isEmpty()) ? "Customer" : sender.trim();
            String cleanId = (customerId == null) ? "" : customerId.trim();
            String key = cleanSender + "|" + cleanText;

            boolean added = false;
            synchronized (memoryArchive) {
                if (!memoryArchiveKeys.contains(key)) {
                    memoryArchiveKeys.add(key);
                    memoryArchive.add(0, new ArchivedMessage(cleanSender, cleanId, cleanText));
                    if (memoryArchive.size() > 400) {
                        ArchivedMessage removed = memoryArchive.remove(memoryArchive.size() - 1);
                        memoryArchiveKeys.remove(removed.sender + "|" + removed.text);
                    }
                    added = true;
                }
            }

            if (added) {
                mainHandler.removeCallbacks(diskSaveRunnable);
                mainHandler.postDelayed(diskSaveRunnable, 3000);
            }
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
        flushArchiveToDisk();
        CookieManager.getInstance().flush();
        webView.onResume();
        webView.resumeTimers();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(diskSaveRunnable);
        flushArchiveToDisk();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
