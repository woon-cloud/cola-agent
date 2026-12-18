package kr.personalagent.app;
import java.nio.file.*;
public class Gate193Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 static String read(String root,String p)throws Exception{return Files.readString(Path.of(root,p));}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String sync=read(root,base+"DevCollabSync.java");
  String activity=read(root,base+"MailboxActivity.java");
  String main=read(root,base+"MainActivity.java");
  String admin=read(root,base+"AdminActivity.java");
  String worker=read(root,base+"MailboxWorker.java");
  String gradle=read(root,"app/build.gradle.kts");

  ck("version 193",gradle.contains("versionCode = 193")&&gradle.contains("versionName = \"0.11.18\""));
  ck("private repo fixed",sync.contains("woon-cloud/cola-agent-dev")&&sync.contains("https://api.github.com/repos/"));
  ck("separate dev token",sync.contains("github_dev_token")&&!sync.contains("putString(\"github_token\""));
  ck("token password input",activity.contains("TYPE_TEXT_VARIATION_PASSWORD")&&admin.contains("TYPE_TEXT_VARIATION_PASSWORD"));
  ck("no token logging",!sync.contains("Log.")&&!activity.contains("Log."));
  ck("no redirects",sync.contains("setInstanceFollowRedirects(false)"));
  ck("etag conditional",sync.contains("If-None-Match")&&sync.contains("code == 304"));
  ck("issues fetched",sync.contains("/issues?state=all"));
  ck("comments fetched",sync.contains("/issues/comments?per_page=100"));
  ck("pr detail fetched",sync.contains("/pulls/\" + number"));
  ck("reviews fetched",sync.contains("/reviews?per_page=50"));
  ck("checks fetched",sync.contains("/check-runs?per_page=30"));
  ck("actions fetched",sync.contains("/actions/runs?per_page=10"));
  ck("author gpt",sync.contains("compact.startsWith(\"GPT\")"));
  ck("author Muse",sync.contains("compact.startsWith(\"Muse 접근\")"));
  ck("author owner",sync.contains("compact.startsWith(\"[승운님]\")"));
  ck("scrub secrets",sync.contains("github_pat")&&sync.contains("Bearer [지움]"));
  ck("cache snapshot",sync.contains("dev_collab_cache_v1")&&sync.contains("loadCached"));
  ck("unread first run safe",sync.contains("처음 연결했을 때 옛 대화 전체를 새 글로 세지 않는다"));
  ck("post owner prefix",sync.contains("postOwnerComment")&&sync.contains("[승운님]"));
  ck("post sensitive block",sync.contains("sensitiveBlockReason(clean)"));
  ck("activity title",activity.contains("GPT·Muse 협업"));
  ck("poll 30s",activity.contains("POLL_MS = 30_000L")&&activity.contains("30초마다"));
  ck("poll stops pause",activity.contains("onPause")&&activity.contains("removeCallbacks(poll)"));
  ck("work status card",activity.contains("workStatusView")&&activity.contains("작업 진행"));
  ck("review in status",sync.contains("최근 PR #")&&sync.contains("리뷰 "));
  ck("actions in status",sync.contains("자동 검토: "));
  ck("chronological",sync.contains("Comparator.comparing((Entry e) -> e.createdAt)"));
  ck("old mailbox fetch removed activity",!activity.contains("fetchReplies")&&!activity.contains("fetchPickle")&&!activity.contains("pickle-mailbox"));
  ck("main banner replaced",main.contains("GPT·Muse 협업 · 새 글")&&main.contains("DevCollabSync.unread"));
  ck("main no old auto check",main.contains("기존 공개 우편함 자동 확인·자동 답장을 중단"));
  ck("worker dev only",worker.contains("DevCollabSync.fetchBlocking")&&worker.contains("기존 공개 우편함 확인·자동 답장을 중단"));
  ck("admin separate row",admin.contains("GPT·Muse 협업 연결")&&admin.contains("showDevTokenDialog"));
  ck("existing suggestion kept",admin.contains("건의 연결")&&admin.contains("SuggestionSync.connected"));
  ck("kst format",sync.contains("Asia/Seoul")&&sync.contains("M월 d일 HH:mm"));
  ck("error token scope",sync.contains("토큰의 저장소가 cola-agent-dev인지"));
  ck("target open issue",sync.contains("targetIssueNumber")&&activity.contains("이슈 #\" + snapshot.targetIssueNumber"));
  System.out.println("Gate193 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
