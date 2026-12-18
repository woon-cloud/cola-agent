package kr.personalagent.app;
import java.nio.file.*;
import java.util.regex.*;
public class Gate199Harness {
 static int total=0,fail=0;
 static void ck(String n,boolean c){total++;if(!c){fail++;System.out.println("FAIL "+n);}}
 public static void main(String[] a)throws Exception{
  String root=a.length>0?a[0]:".";
  String base="app/src/main/java/kr/personalagent/app/";
  String um=Files.readString(Path.of(root,base+"UpdateManager.java"));
  String ad=Files.readString(Path.of(root,base+"AdminActivity.java"));
  String gradle=Files.readString(Path.of(root,"app/build.gradle.kts"));
  ck("version 199",gradle.contains("versionCode = 199")&&gradle.contains("versionName = \"0.11.24\""));
  ck("no-cache headers",um.contains("\"Cache-Control\", \"no-cache\"")&&um.contains("\"Pragma\", \"no-cache\""));
  ck("cache bust kept",um.contains("\"t=\" + System.currentTimeMillis()")&&um.contains("setUseCaches(false)"));
  ck("api fallback wired",um.contains("apiContentsUrl(manifestUrl)")&&um.contains("application/vnd.github.raw+json"));
  ck("fallback only when latest",um.contains("if (info.versionCode <= currentVersionCode())"));
  ck("invalid manifest not latest",um.contains("result.versionCode <= 0")&&um.contains("새 버전 정보가 올바르지 않아요"));
  ck("remote+time shown",um.contains("원격 \" + result.versionName")&&um.contains("확인\""));
  // apiContentsUrl 정규식 자체 검증 (소스와 같은 패턴)
  Pattern p=Pattern.compile("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+?)(\\?.*)?$");
  Matcher m=p.matcher("https://raw.githubusercontent.com/woon-cloud/cola-agent/main/update.json");
  ck("raw url matches",m.matches()&&m.group(1).equals("woon-cloud")&&m.group(3).equals("main")&&m.group(4).equals("update.json"));
  ck("non-raw no fallback",!p.matcher("https://example.com/update.json").matches());
  ck("row state field",ad.contains("private int updateRowState;"));
  ck("tap forces recheck unless update",ad.contains("if (updateRowState != 1)")&&ad.contains("checkUpdateButton(true);"));
  ck("noupdate row enabled",ad.contains("setUpdateButtonState(true, message);"));
  ck("empty url not latest",!ad.contains("url.isEmpty()) {\n            setUpdateButtonState(false"));
  System.out.println("Gate199 total="+total+" fail="+fail);
  if(fail>0)System.exit(1);
 }
}
