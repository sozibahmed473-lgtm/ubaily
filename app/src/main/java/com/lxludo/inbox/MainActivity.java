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

    private static class ArchivedMessage {
        final String sender;
        final String customerId;
        final String text;
        final long timestamp;

        ArchivedMessage(String sender, String customerId, String text, long timestamp) {
            this.sender = sender;
            this.customerId = customerId;
            this.text = text;
            this.timestamp = timestamp;
        }
    }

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
     * নিচে ডানপাশে ফ্লোটিং স্মার্ট সার্চ বাটন যুক্ত করে (কোনো XML পরিবর্তন ছাড়াই)
     */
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

        int sizePx = (int) (50 * getResources().getDisplayMetrics().density);
        int marginPx = (int) (18 * getResources().getDisplayMetrics().density);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(sizePx, sizePx);
        params.gravity = Gravity.BOTTOM | Gravity.END;
        params.setMargins(marginPx, marginPx, marginPx, marginPx);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnFloatingSearch.setElevation(10f);
        }

        btnFloatingSearch.setOnClickListener(v -> showSmartSearchDialog());
        root.addView(btnFloatingSearch, params);
    }

    /**
     * সেভ থাকা মেসেজ থেকে নাম, আইডি বা মেসেজের লেখা সার্চ করার ডায়ালগ
     */
    private void showSmartSearchDialog() {
        List<ArchivedMessage> allSaved = loadArchivedMessages();
        if (allSaved.isEmpty()) {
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
                (int) (340 * getResources().getDisplayMetrics().density)
        );
        listParams.topMargin = pad / 2;
        listView.setLayoutParams(listParams);
        container.addView(listView);

        List<ArchivedMessage> filtered = new ArrayList<>(allSaved);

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
                for (ArchivedMessage m : allSaved) {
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
                .setTitle("মেসেজ ও নাম্বার সার্চ (" + allSaved.size() + ")")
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

    /**
     * সার্চ রেজাল্টে ক্লিক করলে All ট্যাবে গিয়ে ওই কাস্টমারের চ্যাট ওপেন করবে
     */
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
                "    if (txt.includes('ID:') && cards[j].offsetHeight > 45 && cards[j].offsetHeight < 150) {" +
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
     * স্থির Unread ট্যাব স্টেট ম্যানেজমেন্ট ও চ্যাটের ভেতরে সব অপশন চালু রাখা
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

                "if (!window.__lxSelectedTab) {" +
                "  window.__lxSelectedTab = 'all';" +
                "}" +
                "window.__lxLastChatState = null;" +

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

                "window.__bindTabClicks = function() {" +
                "  document.querySelectorAll('button, a, div').forEach(function(el) {" +
                "    if (el.getAttribute('data-lx-tab-bound') === '1') return;" +
                "    var txt = (el.innerText || '').trim();" +
                "    if (txt === 'All' || /^All\\s+\\d+$/.test(txt)) {" +
                "      el.setAttribute('data-lx-tab-bound', '1');" +
                "      el.addEventListener('click', function() {" +
                "        window.__lxSelectedTab = 'all';" +
                "        setTimeout(window.__syncUnreadUiState, 30);" +
                "      }, true);" +
                "    } else if (txt === 'Unread' || /^Unread\\s+\\d+$/.test(txt)) {" +
                "      el.setAttribute('data-lx-tab-bound', '1');" +
                "      el.addEventListener('click', function() {" +
                "        window.__lxSelectedTab = 'unread';" +
                "        setTimeout(window.__syncUnreadUiState, 30);" +
                "      }, true);" +
                "    } else if (txt === 'Important' || /^Important\\s+\\d+$/.test(txt)) {" +
                "      el.setAttribute('data-lx-tab-bound', '1');" +
                "      el.addEventListener('click', function() {" +
                "        window.__lxSelectedTab = 'important';" +
                "        setTimeout(window.__syncUnreadUiState, 30);" +
                "      }, true);" +
                "    }" +
                "  });" +
                "};" +

                "window.__syncUnreadUiState = function() {" +
                "  window.__bindTabClicks();" +
                "  var insideChat = window.__isInsideChatConversation();" +
                "  if (window.__lxLastChatState !== insideChat) {" +
                "    window.__lxLastChatState = insideChat;" +
                "    AndroidInbox.onChatStateChanged(insideChat);" +
                "  }" +

                "  var shouldHide = (!insideChat && window.__lxSelectedTab === 'unread');" +
                "  document.body.classList.toggle('lx-unread-mode', shouldHide);" +

                "  if (!shouldHide) {" +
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

                "window.__syncUnreadUiState();" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    /**
     * নতুন মেসেজ নোটিফিকেশন + চ্যাট লিস্ট ও খোলা ইনবক্সের মেসেজ লোকাল মেমোরিতে সংরক্ষণ
     */
    private void injectMessageObserver() {
        String js = "javascript:(function() {" +
                "if (window.__lxObserverInstalled) return;" +
                "window.__lxObserverInstalled = true;" +

                "function scanChatsAndArchive() {" +
                "  try {" +
                "    if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +

                "    /* ১. চ্যাট লিস্ট স্ক্যান (আর্কাইভ + আনরিড নোটিফিকেশন) */" +
                "    const cards = document.querySelectorAll('div, li, a');" +
                "    for (let i = 0; i < cards.length; i++) {" +
                "      const el = cards[i];" +
                "      const text = el.innerText || '';" +
                "      if (text.includes('ID:') && el.offsetHeight > 45 && el.offsetHeight < 145) {" +
                "        const lines = text.split('\\n').map(s => s.trim()).filter(Boolean);" +
                "        if (lines.length >= 3) {" +
                "          const sender = lines[0];" +
                "          const idLine = lines.find(l => l.startsWith('ID:')) || '';" +
                "          const lastToken = lines[lines.length - 1];" +
                "          const hasUnreadBadge = /^[1-9][0-9]*$/.test(lastToken);" +
                "          const msgLine = lines.find(l => l !== sender && !l.startsWith('ID:') && l !== lastToken && !l.includes(':') && l !== 'AI Off' && l !== 'AI On' && !l.endsWith('m') && !l.endsWith('h') && !l.endsWith('d')) || '';" +

                "          if (msgLine && msgLine.length > 0) {" +
                "            AndroidInbox.archiveMessage(sender, idLine, msgLine);" +
                "          }" +

                "          if (hasUnreadBadge && msgLine && !msgLine.startsWith('You:')) {" +
                "            const sig = idLine + '|' + msgLine + '|' + lastToken;" +
                "            AndroidInbox.onNewUnreadMessage(sender, msgLine, sig);" +
                "          }" +
                "        }" +
                "      }" +
                "    }" +

                "    /* ২. খোলা চ্যাটের ভেতরের সব মেসেজ আর্কাইভ */" +
                "    if (window.__isInsideChatConversation && window.__isInsideChatConversation()) {" +
                "      let headerSender = 'Customer';" +
                "      let headerId = '';" +
                "      document.querySelectorAll('span, div, p, h1, h2, h3').forEach(h => {" +
                "        const r = h.getBoundingClientRect();" +
                "        const t = (h.innerText || '').trim();" +
                "        if (r.top >= 0 && r.top < 70 && t.length > 1 && t.length < 40) {" +
                "          if (t.startsWith('ID:')) headerId = t;" +
                "          else if (!t.includes(':') && headerSender === 'Customer') headerSender = t;" +
                "        }" +
                "      });" +
                "      document.querySelectorAll('div, p, span').forEach(b => {" +
                "        const r = b.getBoundingClientRect();" +
                "        const t = (b.innerText || '').trim();" +
                "        if (r.top > 65 && r.bottom < window.innerHeight - 60 && t.length >= 2 && t.length < 300 && !t.includes('\\n') && !t.startsWith('Today at') && !t.startsWith('Yesterday')) {" +
                "          if (b.children.length === 0) {" +
                "            AndroidInbox.archiveMessage(headerSender, headerId, t);" +
                "          }" +
                "        }" +
                "      });" +
                "    }" +
                "  } catch (e) {}" +
                "}" +

                "let debounceTimer = null;" +
                "const observer = new MutationObserver(() => {" +
                "  if (window.__syncUnreadUiState) window.__syncUnreadUiState();" +
                "  clearTimeout(debounceTimer);" +
                "  debounceTimer = setTimeout(() => {" +
                "    scanChatsAndArchive();" +
                "  }, 600);" +
                "});" +

                "observer.observe(document.body, { childList: true, subtree: true });" +
                "setInterval(scanChatsAndArchive, 4000);" +
                "setTimeout(scanChatsAndArchive, 1200);" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    private synchronized List<ArchivedMessage> loadArchivedMessages() {
        List<ArchivedMessage> list = new ArrayList<>();
        try {
            String raw = prefs.getString(KEY_SAVED_MESSAGES, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new ArchivedMessage(
                        o.optString("s", "Customer"),
                        o.optString("id", ""),
                        o.optString("m", ""),
                        o.optLong("t", 0L)
                ));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private synchronized void saveArchivedMessageInternal(String sender, String customerId, String text) {
        if (text == null || text.trim().length() < 2) return;
        String cleanText = text.trim();
        String cleanSender = (sender == null || sender.trim().isEmpty()) ? "Customer" : sender.trim();
        String cleanId = (customerId == null) ? "" : customerId.trim();

        try {
            String raw = prefs.getString(KEY_SAVED_MESSAGES, "[]");
            JSONArray arr = new JSONArray(raw);

            // একই মেসেজ ডুপ্লিকেট হলে সেভ করবে না
            int checkLimit = Math.min(arr.length(), 40);
            for (int i = 0; i < checkLimit; i++) {
                JSONObject existing = arr.getJSONObject(i);
                if (existing.optString("m").equals(cleanText)
                        && existing.optString("s").equals(cleanSender)) {
                    return;
                }
            }

            JSONArray updated = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("s", cleanSender);
            entry.put("id", cleanId);
            entry.put("m", cleanText);
            entry.put("t", System.currentTimeMillis());
            updated.put(entry);

            int maxKeep = Math.min(arr.length(), 450);
            for (int i = 0; i < maxKeep; i++) {
                updated.put(arr.getJSONObject(i));
            }

            prefs.edit().putString(KEY_SAVED_MESSAGES, updated.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public class InboxBridge {
        @JavascriptInterface
        public void onChatStateChanged(boolean insideChat) {
            runOnUiThread(() -> {
                // চ্যাটের ভেতরে ঢুকলে পুল-টু-রিফ্রেশ বন্ধ থাকবে, বাইরে আসলে চালু হবে
                swipeRefresh.setEnabled(!insideChat);
                if (btnFloatingSearch != null) {
                    btnFloatingSearch.setVisibility(insideChat ? View.GONE : View.VISIBLE);
                }
            });
        }

        @JavascriptInterface
        public void archiveMessage(String sender, String customerId, String message) {
            saveArchivedMessageInternal(sender, customerId, message);
        }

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
