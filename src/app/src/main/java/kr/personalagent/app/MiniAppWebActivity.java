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
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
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
    private WebView webView;
    private ValueCallback<android.net.Uri[]> fileCallback;

    /**
     * localStorage shim: 미니앱의 localStorage 키를 콜라 DB(mini_app_data)에 저장한다.
     * 벼리 공주 미니앱의 daily_*, letter_text 같은 키 구조를 그대로 유지하기 위한 것이다.
     * prompt: 링크는 콜라 채팅 지시로 연결한다.
     */
    private static final String SHIM = "<script>(function(){"
            + "var store={};"
            + "try{var keys=JSON.parse(AgentBridge.keys()||'[]');"
            + "keys.forEach(function(k){if(k.indexOf('__big_')!==0)store[k]=AgentBridge.load(k);});}catch(e){}"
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

        webView = new WebView(this);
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
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
                if (message != null && message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                    String error = message.message();
                    runOnUiThread(() -> android.widget.Toast.makeText(MiniAppWebActivity.this,
                            "미니앱 오류가 있어요. 자동으로 고치는 기능은 준비 중이에요: "
                                    + (error == null ? "" : error.substring(0, Math.min(80, error.length()))),
                            android.widget.Toast.LENGTH_LONG).show());
                }
                return true;
            }
            @Override
            public boolean onShowFileChooser(WebView view,
                    ValueCallback<android.net.Uri[]> callback,
                    FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(intent, 77);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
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

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.clearHistory();
            webView.removeAllViews();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != 77 || fileCallback == null) return;
        android.net.Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                result = new android.net.Uri[count];
                for (int i = 0; i < count; i++) {
                    result[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                result = new android.net.Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    private java.io.File bigFile(String key) {
        String safe = key.replaceAll("[^A-Za-z0-9_.-]", "_");
        java.io.File dir = new java.io.File(getFilesDir(), "miniapp_files/" + miniAppId);
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, safe);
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

        /** 큰 데이터(카톡 통합본·캡처)는 DB가 아니라 휴대폰 내부 파일에 저장한다. */
        @JavascriptInterface
        public void saveBig(String key, String value) {
            try {
                java.nio.file.Files.write(bigFile(key).toPath(),
                        (value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public String loadBig(String key) {
            try {
                java.io.File file = bigFile(key);
                if (!file.exists()) return "";
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void removeBig(String key) {
            try { java.nio.file.Files.deleteIfExists(bigFile(key).toPath()); }
            catch (Exception ignored) {}
        }

        /**
         * 큰 데이터(카톡 통합본)를 조각으로 이어 쓴다. reset=true면 기존 파일을 지우고 새로 시작.
         * 35MB 통합본을 한 번에 넘기면 JNI 문자열 한계에 걸리므로 JS가 나눠서 보낸다.
         */
        @JavascriptInterface
        public void appendBig(String key, String value, boolean reset) {
            java.io.File file = bigFile(key);
            try {
                if (reset) {
                    java.nio.file.Files.write(file.toPath(), new byte[0]);
                }
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(file, true)) {
                    out.write((value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {}
        }

        /**
         * 벼리 공주 '오늘의 인사 새로 받기' — 폰 두뇌로 인사 11종을 다시 쓴 뒤 콜백한다.
         * 결과는 window.__colaCallback(id, text)로 돌려준다.
         */
        @JavascriptInterface
        public void refreshGreetings(String callbackId) {
            new Thread(() -> {
                String result;
                try {
                    ByeoriPrincess.refreshDailyGreetings(MiniAppWebActivity.this, true);
                    result = "ok";
                } catch (Throwable e) {
                    result = "__ERROR__인사를 새로 쓰지 못했어요";
                }
                final String out = result;
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript("window.__colaCallback && window.__colaCallback("
                                + org.json.JSONObject.quote(callbackId) + ","
                                + org.json.JSONObject.quote(out) + ")", null);
                    }
                });
            }).start();
        }

        /**
         * 민감한 개인 글쓰기(벼리 공주 인사·편지)는 폰 두뇌만으로 생성한다.
         * 서버 두뇌로 보내지 않으며, 결과는 window.__colaCallback(id, text)로 돌려준다.
         */
        @JavascriptInterface
        public void askPhone(String prompt, String callbackId) {
            new Thread(() -> {
                String result;
                try {
                    if (!LocalBrain.ready(MiniAppWebActivity.this)) {
                        result = "__ERROR__폰 두뇌가 아직 준비되지 않았어요. 설정에서 두뇌를 받아주세요.";
                    } else {
                        result = LocalBrain.generatePrivate(
                                MiniAppWebActivity.this, prompt, 1400);
                        if (result == null || result.trim().isEmpty()) {
                            result = "__ERROR__폰 두뇌가 답을 만들지 못했어요. 다시 시도해 주세요.";
                        }
                    }
                } catch (Throwable e) {
                    result = "__ERROR__폰 두뇌 생성에 실패했어요. 다시 시도해 주세요.";
                }
                final String out = result;
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript("window.__colaCallback && window.__colaCallback("
                                + org.json.JSONObject.quote(callbackId) + ","
                                + org.json.JSONObject.quote(out) + ")", null);
                    }
                });
            }).start();
        }

        /** 통합본 같은 텍스트를 파일로 내보낸다(공유 시트). */
        @JavascriptInterface
        public void exportText(String fileName, String content) {
            runOnUiThread(() -> {
                try {
                    java.io.File dir = new java.io.File(getCacheDir(), "exports");
                    if (!dir.exists()) dir.mkdirs();
                    String safe = fileName.replaceAll("[^A-Za-z0-9_.-]", "_");
                    java.io.File file = new java.io.File(dir, safe);
                    java.nio.file.Files.write(file.toPath(),
                            (content == null ? "" : content)
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                            MiniAppWebActivity.this,
                            getPackageName() + ".fileprovider", file);
                    Intent share = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, "파일 내보내기"));
                } catch (Exception e) {
                    Toast.makeText(MiniAppWebActivity.this,
                            "파일을 내보내지 못했어요.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(MiniAppWebActivity.this::finish);
        }
    }
}
