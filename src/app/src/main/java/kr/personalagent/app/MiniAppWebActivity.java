package kr.personalagent.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.util.List;

public final class MiniAppWebActivity extends Activity {
    public static final String EXTRA_MINI_APP_ID = "mini_app_id";

    private AgentDb db;
    private long miniAppId;

    /**
     * localStorage shim: 미니앱의 localStorage 키를 콜라 DB(mini_app_data)에 저장한다.
     * 벼리 공주 미니앱의 daily_*, letter_text 같은 키 구조를 그대로 유지하기 위한 것이다.
     * prompt: 링크는 콜라 채팅 지시로 연결한다.
     */
    private static final String SHIM = "<script>(function(){"
            + "var store={};"
            + "try{var keys=JSON.parse(AgentBridge.keys()||'[]');"
            + "keys.forEach(function(k){store[k]=AgentBridge.load(k);});}catch(e){}"
            + "var ls={"
            + "getItem:function(k){return Object.prototype.hasOwnProperty.call(store,k)?store[k]:null;},"
            + "setItem:function(k,v){store[k]=String(v);AgentBridge.save(k,String(v));},"
            + "removeItem:function(k){delete store[k];AgentBridge.remove(k);},"
            + "clear:function(){Object.keys(store).forEach(function(k){AgentBridge.remove(k);});store={};},"
            + "key:function(i){return Object.keys(store)[i]||null;}"
            + "};"
            + "Object.defineProperty(ls,'length',{get:function(){return Object.keys(store).length;}});"
            + "try{Object.defineProperty(window,'localStorage',{value:ls,configurable:true});}"
            + "catch(e){window.localStorage=ls;}"
            + "document.addEventListener('click',function(ev){"
            + "var a=ev.target&&ev.target.closest?ev.target.closest('a'):null;"
            + "if(!a)return;var href=a.getAttribute('href')||'';"
            + "if(href.indexOf('prompt:')===0){ev.preventDefault();"
            + "var text=decodeURIComponent(href.substring(7));"
            + "var ctx='';try{ctx=JSON.stringify(store).substring(0,3000);}catch(e){}"
            + "AgentBridge.ask(text,ctx);}},true);"
            + "})();</script>";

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

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(UiTheme.BG);

        WebView webView = new WebView(this);
        webView.setBackgroundColor(UiTheme.BG);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER);
        loading.setBackgroundColor(UiTheme.BG);
        ImageView avatar = new ImageView(this);
        avatar.setImageResource(R.drawable.ic_launcher);
        int size = Math.round(84 * getResources().getDisplayMetrics().density);
        loading.addView(avatar, new LinearLayout.LayoutParams(size, size));
        TextView loadingText = new TextView(this);
        loadingText.setText(app[0] + " 여는 중이에요");
        loadingText.setTextColor(UiTheme.MUTED);
        loadingText.setGravity(Gravity.CENTER);
        loadingText.setPadding(0, 16, 0, 12);
        loading.addView(loadingText);
        loading.addView(new ProgressBar(this));

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("prompt:")) {
                    askCola(android.net.Uri.decode(url.substring("prompt:".length())), "");
                    return true;
                }
                String scheme = request.getUrl().getScheme();
                return !("about".equals(scheme) || "data".equals(scheme));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                frame.removeView(loading);
            }
        });
        webView.addJavascriptInterface(new Bridge(), "AgentBridge");
        webView.loadDataWithBaseURL("about:blank", SHIM + app[2], "text/html", "UTF-8", null);
        frame.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        UiInsets.apply(frame, 0, 0, 0, 0);
        setContentView(frame);
    }

    private void askCola(String prompt, String context) {
        runOnUiThread(() -> {
            Intent intent = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("miniapp_prompt", prompt)
                    .putExtra("miniapp_context", context == null ? "" : context);
            startActivity(intent);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        });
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
        public void remove(String key) {
            db.deleteMiniAppData(miniAppId, key);
        }

        @JavascriptInterface
        public String keys() {
            List<String> keys = db.miniAppDataKeys(miniAppId);
            return new JSONArray(keys).toString();
        }

        @JavascriptInterface
        public void ask(String prompt, String context) {
            askCola(prompt, context);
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
