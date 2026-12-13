package kr.personalagent.app;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public final class MiniAppWebActivity extends Activity {
    public static final String EXTRA_MINI_APP_ID = "mini_app_id";

    private AgentDb db;
    private long miniAppId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new AgentDb(this);
        miniAppId = getIntent().getLongExtra(EXTRA_MINI_APP_ID, -1);
        String[] app = db.getMiniApp(miniAppId);
        if (app == null) {
            Toast.makeText(this, "미니앱을 찾을 수 없어요.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        setTitle(app[0]);

        WebView webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !("about".equals(scheme) || "data".equals(scheme));
            }
        });
        webView.addJavascriptInterface(new Bridge(), "AgentBridge");
        webView.loadDataWithBaseURL("about:blank", app[2], "text/html", "UTF-8", null);
        UiInsets.apply(webView, 0, 0, 0, 0);
        setContentView(webView);
    }

    public final class Bridge {
        @JavascriptInterface
        public void toast(String message) {
            runOnUiThread(() -> Toast.makeText(MiniAppWebActivity.this, message, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void save(String key, String value) {
            db.saveMiniAppData(miniAppId, key, value);
        }

        @JavascriptInterface
        public String load(String key) {
            String value = db.loadMiniAppData(miniAppId, key);
            return value == null ? "" : value;
        }

        @JavascriptInterface
        public void notify(String title, String body) {
            NotificationHelper.showResult(MiniAppWebActivity.this, title, body);
        }

        @JavascriptInterface
        public void requestApproval(String title, String body) {
            long approvalId = db.addApproval(title, body);
            NotificationHelper.showApproval(MiniAppWebActivity.this, approvalId, title, body);
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(MiniAppWebActivity.this::finish);
        }
    }
}
