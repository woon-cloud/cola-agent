package kr.personalagent.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 벼리 공주 미니앱(콜라 이식본).
 * 원본 개인 자료(날짜·대화·캡처)는 APK에 넣지 않는다. 날짜·이름은 미니앱 설정에서
 * 입력받아 휴대폰 안(mini_app_data)에만 저장하고, 카톡 통합본·캡처는 내부 파일에 둔다.
 * 인사·편지 생성은 폰 두뇌만 쓴다(서버 두뇌로 보내지 않음).
 * localStorage 키(daily_*, letter_text 등)는 원본과 똑같이 유지한다.
 */
public final class ByeoriPrincess {
    public static final String NAME = "벼리 공주";
    private static final String MARKER = "byeori-cola-v1";
    private static final String[] DAILY_KEYS = {
            "daily_commute_in", "daily_commute_out", "daily_goodnight",
            "daily_sat_wakeup", "daily_sat_goodnight",
            "daily_sun_wakeup", "daily_sun_goodnight",
            "daily_hol_keep_wakeup", "daily_hol_keep_goodnight",
            "daily_hol_last_wakeup", "daily_hol_last_goodnight"
    };
    private static final String RULES =
            "말투: 다정한 반말, \"내 공주❤️\" 호칭, 물결(~)과 구어체, 이모지는 과하지 않게, "
            + "문장마다 줄바꿈, 꽉 찬 빨간 하트. 시리얼 관련 문장 금지. "
            + "크리스마스 이브 숙소 언급 금지. 건강·생리 문제는 언급하지 마라. "
            + "지시에 없는 개인 사실을 지어내지 마라.";

    private ByeoriPrincess() {}

    /** 미니앱 탭에서 바로 보이게 시드한다. 기존 데이터는 유지하고 화면만 갱신한다. */
    public static long ensureSeeded(AgentDb db) {
        long id = db.findMiniAppByName(NAME);
        String description = "오늘의 인사 11종 · 편지 쓰기 · 보관함 · 카톡 대화 기록";
        if (id < 0) {
            return db.addMiniApp(NAME, description, HTML);
        }
        String[] app = db.getMiniApp(id);
        if (app != null && (app[2] == null || !app[2].contains(MARKER))) {
            db.updateMiniApp(id, description, HTML);
        }
        return id;
    }

    /**
     * 매일 04:30 루틴: 인사 11종을 조용히 새로 채운다(알림·채팅 말풍선 없음).
     * 폰 두뇌만 쓰고, 실패하면 날짜별 기본 인사로 채운다.
     */
    public static void refreshDailyGreetings(Context context) {
        AgentDb db = new AgentDb(context);
        try {
            long id = ensureSeeded(db);
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
            if (today.equals(db.loadMiniAppData(id, "daily_greetings_date"))) {
                boolean all = true;
                for (String key : DAILY_KEYS) {
                    String value = db.loadMiniAppData(id, key);
                    if (value == null || value.trim().isEmpty()) { all = false; break; }
                }
                if (all) return;
            }
            String city = db.loadMiniAppData(id, "byeori_weather_city");
            if (city == null || city.trim().isEmpty()) city = "평택";
            String weather = fetchWeather(city.trim());
            JSONObject greetings = generateWithPhoneBrain(context, city.trim(), weather);
            if (greetings == null) greetings = fallbackGreetings();
            for (String key : DAILY_KEYS) {
                String value = greetings.optString(key, "").trim();
                if (value.isEmpty()) value = fallbackGreetings().optString(key, "");
                if (!value.isEmpty()) db.saveMiniAppData(id, key, value);
            }
            db.saveMiniAppData(id, "daily_greetings_date", today);
            db.audit("byeori_greetings_refreshed", today);
        } finally {
            db.close();
        }
    }

    private static JSONObject generateWithPhoneBrain(Context context, String city, String weather) {
        if (!LocalBrain.ready(context)) return null;
        StringBuilder keys = new StringBuilder();
        for (String key : DAILY_KEYS) {
            if (keys.length() > 0) keys.append(", ");
            keys.append(key);
        }
        String prompt = "여자친구에게 보낼 오늘의 인사 11종을 새로 써라. " + RULES
                + " 출근·퇴근·기상 인사는 2~3문장, 자기전 인사는 5~7문장. "
                + "날씨 지역은 " + city + "이다. "
                + (weather.isEmpty()
                        ? "날씨를 확인하지 못했으니 날씨 수치를 지어내지 말고 운전 안전 당부만 자연스럽게 넣어라. "
                        : "오늘 날씨: " + weather + ". 운전 안전 당부를 자연스럽게 넣어라. ")
                + "어제와 같은 문장을 반복하지 마라. "
                + "결과는 설명 없이 JSON 객체 하나로만 출력하라. 키: " + keys;
        try {
            String out = LocalBrain.generatePrivate(context, prompt, 1400);
            if (out == null) return null;
            int start = out.indexOf('{');
            int end = out.lastIndexOf('}');
            if (start < 0 || end <= start) return null;
            return new JSONObject(out.substring(start, end + 1));
        } catch (Throwable e) {
            return null;
        }
    }

    private static JSONObject fallbackGreetings() {
        JSONObject out = new JSONObject();
        int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
        String[] opens = {"내 공주❤️", "내 공주❤️ 오늘도", "내 공주❤️ 아침부터"};
        String open = opens[day % opens.length];
        try {
            for (String key : DAILY_KEYS) {
                String value;
                if (key.contains("goodnight")) {
                    value = open + " 오늘 하루도 고생 많았어~\n푹 자고 좋은 꿈 꿔~\n"
                            + "내일도 내가 옆에 있을게~\n사랑해❤️";
                } else if (key.equals("daily_commute_out")) {
                    value = "내 공주❤️ 퇴근길 조심히 와~\n오늘도 수고했어, 사랑해❤️";
                } else {
                    value = open + " 좋은 아침이야~\n오늘도 운전 조심히 하고 따뜻하게 입어~\n사랑해❤️";
                }
                out.put(key, value);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 날씨 한 줄 요약. 실패하면 빈 문자열(수치를 지어내지 않는다). */
    private static String fetchWeather(String city) {
        try {
            String query = "평택".equals(city) ? "Pyeongtaek" : city;
            URL url = new URL("https://wttr.in/"
                    + URLEncoder.encode(query, "UTF-8") + "?format=j1&lang=ko");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "cola-agent");
            if (conn.getResponseCode() != 200) return "";
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject json = new JSONObject(body.toString());
            JSONObject current = json.getJSONArray("current_condition").getJSONObject(0);
            JSONObject today = json.getJSONArray("weather").getJSONObject(0);
            String desc = "";
            try {
                desc = current.getJSONArray("lang_ko").getJSONObject(0).optString("value", "");
            } catch (Exception ignored) {}
            if (desc.isEmpty()) {
                desc = current.getJSONArray("weatherDesc").getJSONObject(0).optString("value", "");
            }
            return city + " " + desc + ", 현재 " + current.optString("temp_C", "?") + "도, "
                    + "최고 " + today.optString("maxtempC", "?") + "도 최저 "
                    + today.optString("mintempC", "?") + "도";
        } catch (Exception e) {
            return "";
        }
    }

    private static final String HTML = """
<!-- byeori-cola-v1 -->
<!DOCTYPE html><html lang="ko"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>벼리 공주</title>
<style>
*{box-sizing:border-box}body{font-family:sans-serif;margin:0;background:#17121a;color:#f5eef2;padding:16px 14px 90px}
h1{font-size:24px;margin:4px 0}.sub{color:#c9b8c4;font-size:13px;margin-bottom:12px}
.card{background:#241a29;border:1px solid #3d2c44;border-radius:18px;padding:16px;margin-bottom:14px}
.tabs{display:flex;gap:6px;flex-wrap:wrap;margin-bottom:12px}
.tab,.chip{background:#2e2136;color:#f5eef2;border:1px solid #4a3656;border-radius:999px;padding:8px 13px;font-size:14px}
.tab.on,.chip.on{background:#e5486c;border-color:#e5486c;color:#fff;font-weight:700}
textarea,input,select{width:100%;background:#1b1320;color:#f5eef2;border:1px solid #4a3656;border-radius:12px;padding:11px;font-size:15px;margin:6px 0}
textarea{min-height:150px;line-height:1.55}
.btn{width:100%;background:#e5486c;color:#fff;border:0;border-radius:13px;padding:14px;font-size:16px;font-weight:700;margin-top:8px}
.btn2{width:100%;background:#34253f;color:#f5eef2;border:1px solid #4a3656;border-radius:13px;padding:12px;font-size:15px;margin-top:8px}
.row{display:flex;gap:8px}.row>*{flex:1}.label{font-size:13px;color:#c9b8c4;margin-top:10px}
.chips{display:flex;gap:6px;flex-wrap:wrap;margin:6px 0}.hide{display:none}
img.cap{max-width:100%;border-radius:12px;margin-top:8px}.small{font-size:12px;color:#c9b8c4;line-height:1.5}
.item{border-top:1px solid #3d2c44;padding:10px 0}.item b{font-size:14px}
</style></head><body>
<h1>👑 벼리 공주</h1><div class="sub" id="dday">함께한 날을 설정에서 입력해 주세요</div>
<div class="tabs">
<button class="tab on" data-t="daily">오늘의 인사</button>
<button class="tab" data-t="letter">편지 쓰기</button>
<button class="tab" data-t="archive">보관함</button>
<button class="tab" data-t="chatlog">대화 기록</button>
<button class="tab" data-t="settings">설정</button>
</div>

<section id="tab-daily" class="card">
<div class="label">인사 종류</div><div class="chips" id="dailyChips"></div>
<textarea id="dailyText" placeholder="매일 새벽 4시 30분에 조용히 새로 채워져요"></textarea>
<button class="btn" id="copyDaily">복사하기</button>
<button class="btn2" id="refreshDaily">✨ 새로 받기 (폰 두뇌)</button>
<div class="small">인사·편지는 폰 두뇌만으로 만들어요. 서버로 보내지 않아요.</div>
</section>

<section id="tab-letter" class="card hide">
<div class="row"><input id="gfName" placeholder="여자친구 호칭"><input id="myName" placeholder="내 이름"></div>
<div class="label">상황</div><div class="chips" id="occChips"></div>
<div class="label">기념일 종류</div><div class="chips" id="annivChips"></div>
<div class="label">분량</div><div class="chips" id="lenChips"></div>
<textarea id="talking" placeholder="하고 싶은 말" style="min-height:80px"></textarea>
<textarea id="context" placeholder="대화 텍스트 붙여넣기 (선택)" style="min-height:80px"></textarea>
<div class="label">대화 캡처 (선택, 휴대폰 안에만 저장)</div>
<input type="file" id="capFile" accept="image/*"><img class="cap hide" id="capImg">
<button class="btn2" id="clearCap">캡처 지우기</button>
<button class="btn" id="genLetter">💌 편지 새로 쓰기 (폰 두뇌)</button>
<textarea id="letterText" placeholder="여기에 편지가 나와요"></textarea>
<div class="row"><button class="btn2" id="copyLetter">복사</button><button class="btn2" id="saveLetter">보관함에 저장</button></div>
</section>

<section id="tab-archive" class="card hide"><div id="archiveList"></div></section>

<section id="tab-chatlog" class="card hide">
<div class="small">카톡 대화 내보내기 .txt 파일을 여러 개 올리면 병합·중복 제거해서 휴대폰 안에만 저장해요.</div>
<input type="file" id="logFiles" accept=".txt,text/plain" multiple>
<button class="btn" id="mergeLog">통합본 만들기</button>
<div class="small" id="logMeta">아직 통합본이 없어요</div>
<div class="small" id="logHighlights"></div>
<button class="btn2" id="downloadLog">통합본 내보내기</button>
<button class="btn2" id="clearLog">통합본 지우기</button>
</section>

<section id="tab-settings" class="card hide">
<div class="label">여자친구 생일</div><input type="date" id="setBirthday">
<div class="label">커플 기념일 (처음 만난 날)</div><input type="date" id="setCouple">
<div class="label">결혼기념일 (선택)</div><input type="date" id="setWedding">
<div class="label">날씨 지역</div><input id="setCity" placeholder="예: 평택">
<button class="btn" id="saveSettings">설정 저장</button>
<div class="small">날짜와 이름은 이 휴대폰 안에만 저장돼요. 앱 파일에는 들어가지 않아요.</div>
</section>

<script>
var $=function(id){return document.getElementById(id)};
var KEYS={dailyDate:'daily_greetings_date',gfName:'letter_gf_name',myName:'letter_my_name',
occasion:'letter_occasion',anniversaryType:'letter_anniversary_type',length:'letter_length',
talkingPoints:'letter_talking_points',contextText:'letter_context_text',letterText:'letter_text',
variant:'letter_variant',archiveIds:'letter_archive_ids'};
var DAILY=[['daily_commute_in','출근'],['daily_commute_out','퇴근'],['daily_goodnight','평일 자기전'],
['daily_sat_wakeup','토요일 기상'],['daily_sat_goodnight','토요일 자기전'],
['daily_sun_wakeup','일요일 기상'],['daily_sun_goodnight','일요일 자기전'],
['daily_hol_keep_wakeup','공휴일·내일 휴일 기상'],['daily_hol_keep_goodnight','공휴일·내일 휴일 자기전'],
['daily_hol_last_wakeup','공휴일·내일 평일 기상'],['daily_hol_last_goodnight','공휴일·내일 평일 자기전']];
var state={daily:DAILY[0][0],occasion:localStorage.getItem(KEYS.occasion)||'daily_long',
anniv:localStorage.getItem(KEYS.anniversaryType)||'couple_anniv',
len:localStorage.getItem(KEYS.length)||'medium'};
var callbacks={},cbSeq=0;
window.__colaCallback=function(id,text){var f=callbacks[id];delete callbacks[id];if(f)f(text)};
function askPhone(prompt,cb){var id='cb'+(++cbSeq);callbacks[id]=cb;
 if(window.AgentBridge&&AgentBridge.askPhone){AgentBridge.askPhone(prompt,id)}
 else cb('__ERROR__폰 두뇌 연결이 없어요')}
function toast(m){if(window.AgentBridge)AgentBridge.toast(m)}
function copyText(t){if(!t){toast('복사할 내용이 없어요');return}
 if(navigator.clipboard)navigator.clipboard.writeText(t);toast('복사했어요')}
document.querySelectorAll('.tab').forEach(function(b){b.onclick=function(){
 document.querySelectorAll('.tab').forEach(function(x){x.classList.remove('on')});b.classList.add('on');
 ['daily','letter','archive','chatlog','settings'].forEach(function(t){
  $('tab-'+t).classList.toggle('hide',t!==b.dataset.t)});
 if(b.dataset.t==='archive')renderArchive()}});
function chips(el,items,cur,fn){el.innerHTML='';items.forEach(function(it){
 var b=document.createElement('button');b.className='chip'+(it[0]===cur?' on':'');b.textContent=it[1];
 b.onclick=function(){fn(it[0]);chips(el,items,it[0],fn)};el.appendChild(b)})}
function showDaily(){$('dailyText').value=localStorage.getItem(state.daily)||''}
chips($('dailyChips'),DAILY,state.daily,function(v){state.daily=v;showDaily()});
$('dailyText').addEventListener('input',function(){localStorage.setItem(state.daily,$('dailyText').value)});
$('copyDaily').onclick=function(){copyText($('dailyText').value)};
var RULES='말투: 다정한 반말, "내 공주❤️" 호칭, 물결(~)과 구어체, 이모지는 과하지 않게, '
 +'문장마다 줄바꿈, 꽉 찬 빨간 하트. 시리얼 관련 문장 금지. 크리스마스 이브 숙소 언급 금지. '
 +'건강·생리 문제는 언급하지 마라. 지시에 없는 개인 사실을 지어내지 마라.';
function fallbackGreetings(){var d=new Date().getDate();
 var open=['내 공주❤️','내 공주❤️ 오늘도','내 공주❤️ 아침부터'];
 var o=open[d%open.length];var out={};
 DAILY.forEach(function(it){var k=it[0];
  if(k.indexOf('goodnight')>=0)out[k]=o+' 오늘 하루도 고생 많았어~\\n푹 자고 좋은 꿈 꿔~\\n내일도 내가 옆에 있을게~\\n사랑해❤️';
  else if(k==='daily_commute_out')out[k]='내 공주❤️ 퇴근길 조심히 와~\\n오늘도 수고했어, 사랑해❤️';
  else out[k]=o+' 좋은 아침이야~\\n오늘도 운전 조심히 하고 따뜻하게 입어~\\n사랑해❤️'});
 return out}
function applyGreetings(map){DAILY.forEach(function(it){
 if(map[it[0]])localStorage.setItem(it[0],map[it[0]])});
 localStorage.setItem(KEYS.dailyDate,new Date().toISOString().slice(0,10));showDaily()}
$('refreshDaily').onclick=function(){toast('폰 두뇌로 인사 쓰는 중이에요…');
 var keys=DAILY.map(function(i){return i[0]}).join(', ');
 var prompt='여자친구에게 보낼 오늘의 인사 11종을 새로 써라. '+RULES
  +' 출근·퇴근·기상 인사는 2~3문장, 자기전 인사는 5~7문장. '
  +'날씨 지역은 '+(localStorage.getItem('byeori_weather_city')||'평택')
  +'이다. 날씨를 모르면 지어내지 말고 운전 안전 당부만 자연스럽게 넣어라. '
  +'결과는 설명 없이 JSON 객체 하나로만 출력하라. 키: '+keys;
 askPhone(prompt,function(text){var map=null;
  try{var a=text.indexOf('{'),b=text.lastIndexOf('}');map=JSON.parse(text.slice(a,b+1))}catch(e){}
  if(!map||text.indexOf('__ERROR__')===0){applyGreetings(fallbackGreetings());
   toast('폰 두뇌가 어려워 기본 인사로 채웠어요')}
  else{applyGreetings(map);toast('새 인사를 채웠어요')}})};
chips($('occChips'),[['daily_long','일상 장문'],['anniversary','기념일'],['apology','사과'],['thanks','고마움'],['cheer','응원']],
 state.occasion,function(v){state.occasion=v;localStorage.setItem(KEYS.occasion,v)});
chips($('annivChips'),[['birthday','🎂 생일'],['couple_anniv','💑 커플 기념일'],['wedding_anniv','💍 결혼기념일']],
 state.anniv,function(v){state.anniv=v;localStorage.setItem(KEYS.anniversaryType,v)});
chips($('lenChips'),[['short','짧게'],['medium','보통'],['long','길게']],
 state.len,function(v){state.len=v;localStorage.setItem(KEYS.length,v)});
$('gfName').value=localStorage.getItem(KEYS.gfName)||'';
$('myName').value=localStorage.getItem(KEYS.myName)||'';
$('talking').value=localStorage.getItem(KEYS.talkingPoints)||'';
$('context').value=localStorage.getItem(KEYS.contextText)||'';
$('letterText').value=localStorage.getItem(KEYS.letterText)||'';
[['gfName',KEYS.gfName],['myName',KEYS.myName],['talking',KEYS.talkingPoints],
 ['context',KEYS.contextText],['letterText',KEYS.letterText]].forEach(function(p){
 $(p[0]).addEventListener('input',function(){localStorage.setItem(p[1],$(p[0]).value)})});
function loadCap(){var d=window.AgentBridge?AgentBridge.loadBig('__big_screenshot'):'';
 if(d){$('capImg').src=d;$('capImg').classList.remove('hide')}}
$('capFile').onchange=function(){var f=$('capFile').files[0];if(!f)return;
 var r=new FileReader();r.onload=function(){AgentBridge.saveBig('__big_screenshot',r.result);
  $('capImg').src=r.result;$('capImg').classList.remove('hide');toast('캡처를 휴대폰 안에 저장했어요')};
 r.readAsDataURL(f)};
$('clearCap').onclick=function(){AgentBridge.removeBig('__big_screenshot');
 $('capImg').classList.add('hide');toast('캡처를 지웠어요')};
function highlightsText(){return localStorage.getItem('byeori_highlights')||''}
$('genLetter').onclick=function(){toast('폰 두뇌로 편지 쓰는 중이에요…');
 var lenText=state.len==='short'?'짧게 5문장 안팎':state.len==='long'?'길게 15문장 안팎':'보통 10문장 안팎';
 var prompt='여자친구에게 보낼 편지를 써라. '+RULES+' 분량: '+lenText+'. '
  +'상황: '+state.occasion+', 기념일 종류: '+state.anniv+'. '
  +'호칭: '+($('gfName').value||'내 공주')+', 내 이름: '+($('myName').value||'')+'. '
  +'하고 싶은 말: '+$('talking').value+' '
  +'대화 텍스트 참고: '+$('context').value.slice(0,1200)+' '
  +'대화 기록 하이라이트 참고: '+highlightsText().slice(0,800)+' '
  +'편지 본문만 출력하라.';
 askPhone(prompt,function(text){
  if(text.indexOf('__ERROR__')===0){toast(text.replace('__ERROR__',''));return}
  $('letterText').value=text.trim();localStorage.setItem(KEYS.letterText,text.trim());
  toast('편지를 썼어요')})};
$('copyLetter').onclick=function(){copyText($('letterText').value)};
$('saveLetter').onclick=function(){var t=$('letterText').value.trim();if(!t){toast('저장할 편지가 없어요');return}
 var ids=[];try{ids=JSON.parse(localStorage.getItem(KEYS.archiveIds)||'[]')}catch(e){}
 var id=String(Date.now());ids.unshift(id);
 localStorage.setItem(KEYS.archiveIds,JSON.stringify(ids));
 localStorage.setItem('letter_item_'+id,JSON.stringify({text:t,at:new Date().toISOString()}));
 toast('보관함에 저장했어요')};
function renderArchive(){var ids=[];try{ids=JSON.parse(localStorage.getItem(KEYS.archiveIds)||'[]')}catch(e){}
 var box=$('archiveList');box.innerHTML=ids.length?'':'<div class="small">아직 저장한 편지가 없어요</div>';
 ids.forEach(function(id){var item=null;try{item=JSON.parse(localStorage.getItem('letter_item_'+id)||'null')}catch(e){}
  if(!item)return;var div=document.createElement('div');div.className='item';
  div.innerHTML='<b>'+(item.at||'').slice(0,10)+'</b><div class="small"></div>';
  div.querySelector('.small').textContent=item.text.slice(0,120)+'…';
  var row=document.createElement('div');row.className='row';
  var open=document.createElement('button');open.className='btn2';open.textContent='불러오기';
  open.onclick=function(){$('letterText').value=item.text;
   localStorage.setItem(KEYS.letterText,item.text);toast('불러왔어요')};
  var del=document.createElement('button');del.className='btn2';del.textContent='삭제';
  del.onclick=function(){localStorage.removeItem('letter_item_'+id);
   localStorage.setItem(KEYS.archiveIds,JSON.stringify(ids.filter(function(x){return x!==id})));
   renderArchive()};
  row.appendChild(open);row.appendChild(del);div.appendChild(row);box.appendChild(div)})}
function mergeLogs(texts){var seen={},lines=[];
 texts.forEach(function(t){t.split(/\\r?\\n/).forEach(function(line){
  var s=line.trim();if(!s||seen[s])return;
  if(/^-{3,}/.test(s)||/^카카오톡 대화/.test(s)||/^저장한 날짜/.test(s))return;
  seen[s]=1;lines.push(line)})});
 return lines.join('\\n')}
function computeHighlights(text){var dates=text.match(/\\d{4}년 \\d{1,2}월 \\d{1,2}일|\\d{4}-\\d{2}-\\d{2}/g)||[];
 var love=(text.match(/사랑해/g)||[]).length,thanks=(text.match(/고마워/g)||[]).length;
 var warm=text.split(/\\n/).filter(function(l){return /사랑해|고마워|보고 싶/.test(l)}).slice(-3);
 return '첫 날짜 '+(dates[0]||'모름')+' · 마지막 날짜 '+(dates[dates.length-1]||'모름')
  +' · 사랑해 '+love+'번 · 고마워 '+thanks+'번'
  +(warm.length?'\\n최근 따뜻한 문장: '+warm.join(' / '):'')}
function showLogMeta(){var meta=localStorage.getItem('byeori_chatlog_meta');
 $('logMeta').textContent=meta||'아직 통합본이 없어요';
 $('logHighlights').textContent=highlightsText()}
$('mergeLog').onclick=function(){var files=$('logFiles').files;
 if(!files.length){toast('txt 파일을 골라주세요');return}
 var texts=[],left=files.length;
 Array.prototype.forEach.call(files,function(f){var r=new FileReader();
  r.onload=function(){texts.push(r.result);if(--left===0){
   var old=AgentBridge.loadBig('__big_chatlog');
   var merged=mergeLogs(old?[old].concat(texts):texts);
   AgentBridge.saveBig('__big_chatlog',merged);
   var meta='통합본 '+(merged.length/1024).toFixed(0)+'KB · '+merged.split('\\n').length+'줄';
   localStorage.setItem('byeori_chatlog_meta',meta);
   localStorage.setItem('byeori_highlights',computeHighlights(merged));
   showLogMeta();toast('통합본을 만들었어요')}};
  r.readAsText(f)})};
$('downloadLog').onclick=function(){var t=AgentBridge.loadBig('__big_chatlog');
 if(!t){toast('통합본이 없어요');return}AgentBridge.exportText('chatlog.txt',t)};
$('clearLog').onclick=function(){AgentBridge.removeBig('__big_chatlog');
 localStorage.removeItem('byeori_chatlog_meta');localStorage.removeItem('byeori_highlights');
 showLogMeta();toast('통합본을 지웠어요')};
function ddayText(){var couple=localStorage.getItem('byeori_couple_date');
 var bday=localStorage.getItem('byeori_birthday');var parts=[];
 if(couple){var days=Math.floor((Date.now()-new Date(couple+'T00:00:00'))/86400000)+1;
  parts.push('함께한 지 '+days.toLocaleString()+'일')}
 if(bday){var now=new Date(),b=new Date(bday+'T00:00:00');
  var next=new Date(now.getFullYear(),b.getMonth(),b.getDate());
  if(next<new Date(now.getFullYear(),now.getMonth(),now.getDate()))next.setFullYear(now.getFullYear()+1);
  var d=Math.round((next-new Date(now.getFullYear(),now.getMonth(),now.getDate()))/86400000);
  parts.push('생일 '+(d===0?'D-DAY!':'D-'+d))}
 $('dday').textContent=parts.length?parts.join(' · '):'함께한 날을 설정에서 입력해 주세요'}
$('setBirthday').value=localStorage.getItem('byeori_birthday')||'';
$('setCouple').value=localStorage.getItem('byeori_couple_date')||'';
$('setWedding').value=localStorage.getItem('byeori_wedding_date')||'';
$('setCity').value=localStorage.getItem('byeori_weather_city')||'평택';
$('saveSettings').onclick=function(){
 localStorage.setItem('byeori_birthday',$('setBirthday').value);
 localStorage.setItem('byeori_couple_date',$('setCouple').value);
 localStorage.setItem('byeori_wedding_date',$('setWedding').value);
 localStorage.setItem('byeori_weather_city',$('setCity').value||'평택');
 ddayText();toast('설정을 휴대폰 안에 저장했어요')};
showDaily();loadCap();showLogMeta();ddayText();
if(!localStorage.getItem(KEYS.dailyDate))applyGreetings(fallbackGreetings());
</script></body></html>
""";
}
