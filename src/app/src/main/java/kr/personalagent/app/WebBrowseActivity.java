package kr.personalagent.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * 로그인 세션을 유지하는 WebView 열람 경로.
 * 비밀번호·인증번호·캡차는 사용자가 직접 처리하고, 콜라는 페이지 글자 가져오기와
 * 에디터(contenteditable/input/textarea)에 글 넣기만 돕는다.
 */
public final class WebBrowseActivity extends Activity {
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_FILL_TEXT = "fill_text";

    private WebView webView;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        String fillText = getIntent().getStringExtra(EXTRA_FILL_TEXT);
        if (url == null || url.isEmpty()) url = "about:blank";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E0F12"));

        TextView title = new TextView(this);
        title.setText("콜라 웹 열람");
        title.setTextColor(Color.parseColor("#F3EFE8"));
        title.setTextSize(17f);
        title.setPadding(36, 28, 36, 4);
        root.addView(title);

        status = new TextView(this);
        status.setText("로그인·캡차·인증번호는 직접 입력해 주세요. 콜라는 대신 풀지 않아요.");
        status.setTextColor(Color.parseColor("#A8A29A"));
        status.setTextSize(12.5f);
        status.setPadding(36, 0, 36, 10);
        root.addView(status);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(24, 0, 24, 12);
        Button extract = makeButton("페이지 글자 가져오기");
        extract.setOnClickListener(v -> extractText());
        buttons.addView(extract);
        if (fillText != null && !fillText.isEmpty()) {
            Button fill = makeButton("에디터에 글 넣기");
            fill.setOnClickListener(v -> fillEditor(fillText));
            buttons.addView(fill);
        }
        Button close = makeButton("닫기");
        close.setOnClickListener(v -> finish());
        buttons.addView(close);
        root.addView(buttons);

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String pageUrl) {
                status.setText(pageUrl == null ? "" : pageUrl);
                CookieManager.getInstance().flush();
            }
        });
        root.addView(webView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        webView.loadUrl(url);
    }

    private Button makeButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13f);
        button.setAllCaps(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(6, 0, 6, 0);
        button.setLayoutParams(params);
        return button;
    }

    private void extractText() {
        String js = "(function(){var t=(document.body?document.body.innerText:'')||'';"
                + "return JSON.stringify({title:document.title||'',url:location.href,text:t.slice(0,6000)});})()";
        webView.evaluateJavascript(js, value -> {
            try {
                String json = value == null ? "" : new org.json.JSONTokener(value).nextValue().toString();
                JSONObject obj = new JSONObject(json);
                String text = obj.optString("text");
                String pageTitle = obj.optString("title");
                String pageUrl = obj.optString("url");
                getSharedPreferences("agent", MODE_PRIVATE).edit()
                        .putString("web_last_text", text)
                        .putString("web_last_title", pageTitle)
                        .putString("web_last_url", pageUrl)
                        .apply();
                AgentDb db = new AgentDb(this);
                db.addKnowledge("웹 열람: " + (pageTitle.isEmpty() ? pageUrl : pageTitle),
                        "webview", pageUrl + "\n" + text.substring(0, Math.min(3000, text.length())));
                db.addMessage("agent", "페이지 글자를 가져왔어요. 채팅에서 \"방금 페이지 요약해줘\"라고 하면 읽어드릴게요.");
                db.close();
                Toast.makeText(this, "페이지 글자를 가져왔어요.", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "글자를 가져오지 못했어요.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void fillEditor(String fillText) {
        String quoted = JSONObject.quote(fillText);
        String js = "(function(){var text=" + quoted + ";"
                + "var el=document.querySelector('[contenteditable=\"true\"], [contenteditable=\"\"], textarea, input[type=\"text\"]');"
                + "if(!el)return 'none'; el.focus();"
                + "if(el.isContentEditable){document.execCommand('selectAll',false,null);"
                + "var ok=document.execCommand('insertText',false,text);"
                + "if(!ok){el.innerText=text;}}"
                + "else{el.value=text;}"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));"
                + "el.dispatchEvent(new Event('change',{bubbles:true}));"
                + "return 'ok';})()";
        webView.evaluateJavascript(js, value -> {
            boolean ok = value != null && value.contains("ok");
            Toast.makeText(this, ok ? "에디터에 글을 넣었어요. 발행은 직접 확인해 주세요."
                    : "글 넣을 에디터를 못 찾았어요. 에디터를 먼저 눌러주세요.", Toast.LENGTH_LONG).show();
        });
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
