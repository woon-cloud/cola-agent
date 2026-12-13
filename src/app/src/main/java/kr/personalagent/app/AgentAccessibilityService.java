package kr.personalagent.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

public final class AgentAccessibilityService extends AccessibilityService {
    private static volatile AgentAccessibilityService instance;
    private static volatile String latestSnapshot = "아직 읽은 화면이 없어요.";
    // 패키지별 최근 스냅샷 (콜라로 돌아와도 배울 앱 화면을 잃지 않기 위해)
    private static final java.util.Map<String, String> snapshotsByPackage =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String latestOtherPackage = "";
    private long lastSavedAt = 0;

    /** 콜라 자신·런처·시스템 UI는 학습 대상이 아니다. */
    public static boolean isExcludedPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (pkg.equals("kr.personalagent.app")) return true;
        if (pkg.equals("android") || pkg.equals("com.android.systemui")) return true;
        if (pkg.contains("launcher") || pkg.equals("com.miui.home")
                || pkg.equals("com.sec.android.app.launcher")) return true;
        return false;
    }

    /** 가장 최근에 본 다른 앱 패키지 (없으면 빈 문자열). */
    public static String latestOtherAppPackage() {
        return latestOtherPackage;
    }

    /** 가장 최근에 본 다른 앱 화면 스냅샷 (없으면 null). */
    public static String latestOtherAppSnapshot() {
        String pkg = latestOtherPackage;
        if (pkg == null || pkg.isEmpty()) return null;
        return snapshotsByPackage.get(pkg);
    }

    public static boolean isRunning() {
        return instance != null;
    }

    public static String latestSnapshot() {
        return latestSnapshot;
    }

    public static boolean clickText(String target) {
        AgentAccessibilityService service = instance;
        if (service == null || target == null || target.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo node = findByText(root, target.trim());
        if (node == null) return false;

        AccessibilityNodeInfo clickable = node;
        while (clickable != null && !clickable.isClickable()) {
            clickable = clickable.getParent();
        }
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        Path path = new Path();
        path.moveTo(bounds.centerX(), bounds.centerY());
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80))
                .build();
        return service.dispatchGesture(gesture, null, null);
    }


    public static boolean clickById(String id) {
        AgentAccessibilityService service = instance;
        if (service == null || id == null || id.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo node = findById(root, id.trim());
        if (node == null) return false;
        AccessibilityNodeInfo clickable = node;
        while (clickable != null && !clickable.isClickable()) clickable = clickable.getParent();
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return tapAt(service, bounds.centerX(), bounds.centerY(), 80);
    }

    private static AccessibilityNodeInfo findById(AccessibilityNodeInfo node, String id) {
        String viewId = node.getViewIdResourceName();
        if (viewId != null && (viewId.equals(id) || viewId.endsWith("/" + id) || shortViewId(viewId).equals(id))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findById(child, id);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean tapAt(AgentAccessibilityService service, float x, float y, long durationMs) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, durationMs))
                .build();
        return service.dispatchGesture(gesture, null, null);
    }

    public static boolean clickAt(int x, int y) {
        AgentAccessibilityService service = instance;
        return service != null && tapAt(service, x, y, 80);
    }

    public static boolean longPressText(String target) {
        AgentAccessibilityService service = instance;
        if (service == null || target == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo node = findByText(root, target.trim());
        if (node == null) return false;
        if (node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return tapAt(service, bounds.centerX(), bounds.centerY(), 650);
    }

    public static boolean swipe(String direction) {
        AgentAccessibilityService service = instance;
        if (service == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        Rect bounds = new Rect();
        if (root != null) root.getBoundsInScreen(bounds);
        int width = bounds.width() > 0 ? bounds.width() : 1080;
        int height = bounds.height() > 0 ? bounds.height() : 1920;
        float cx = width / 2f, cy = height / 2f;
        Path path = new Path();
        String d = direction == null ? "" : direction.trim();
        if (d.contains("왼") || d.equalsIgnoreCase("left")) { path.moveTo(width * 0.82f, cy); path.lineTo(width * 0.18f, cy); }
        else if (d.contains("오른") || d.equalsIgnoreCase("right")) { path.moveTo(width * 0.18f, cy); path.lineTo(width * 0.82f, cy); }
        else if (d.contains("아래") || d.equalsIgnoreCase("down")) { path.moveTo(cx, height * 0.25f); path.lineTo(cx, height * 0.78f); }
        else { path.moveTo(cx, height * 0.78f); path.lineTo(cx, height * 0.25f); }
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350))
                .build();
        return service.dispatchGesture(gesture, null, null);
    }

    /** "이름=홍길동;주소=서울" 형식으로 여러 입력칸을 순서대로 채운다. */
    public static String fillFields(String spec) {
        AgentAccessibilityService service = instance;
        if (service == null) return "앱 제어가 꺼져 있어요.";
        int done = 0, total = 0;
        for (String pair : spec.split(";")) {
            String[] kv = pair.split("=", 2);
            if (kv.length < 2) continue;
            total++;
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root == null) break;
            AccessibilityNodeInfo field = findFieldByLabel(root, kv[0].trim());
            if (field == null) continue;
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, kv[1].trim());
            if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) done++;
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
        }
        return total == 0 ? "채울 입력칸 형식을 못 알아들었어요. 예: 이름=홍길동;주소=서울"
                : "입력칸 " + total + "개 중 " + done + "개를 채웠어요.";
    }

    private static AccessibilityNodeInfo findFieldByLabel(AccessibilityNodeInfo node, String label) {
        if (node.isEditable()) {
            CharSequence hint = node.getHintText();
            CharSequence desc = node.getContentDescription();
            String viewId = shortViewId(node.getViewIdResourceName());
            if ((hint != null && hint.toString().contains(label))
                    || (desc != null && desc.toString().contains(label))
                    || viewId.contains(label)) return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findFieldByLabel(child, label);
            if (found != null) return found;
        }
        return null;
    }

    /** 화면 구조에 이미지·차트 영역 위치를 덧붙여 지도/차트 화면 보조를 돕는다. */
    public static String visualHints() {
        AgentAccessibilityService service = instance;
        if (service == null) return "";
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return "";
        Rect rootBounds = new Rect();
        root.getBoundsInScreen(rootBounds);
        java.util.List<String> hints = new java.util.ArrayList<>();
        collectVisualHints(root, hints, rootBounds);
        return hints.isEmpty() ? "" : "\n[이미지·차트 영역]\n" + String.join("\n", hints);
    }

    private static void collectVisualHints(AccessibilityNodeInfo node, java.util.List<String> out, Rect rootBounds) {
        if (node == null || out.size() >= 12) return;
        CharSequence className = node.getClassName();
        String cls = className == null ? "" : className.toString().toLowerCase();
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if ((cls.contains("image") || cls.contains("surface") || cls.contains("canvas")
                || cls.contains("map") || cls.contains("chart"))
                && bounds.width() > 120 && bounds.height() > 80) {
            String label = nodeLabel(node);
            out.add("- " + positionLabel(bounds, rootBounds) + " 영역"
                    + (label.isEmpty() ? "" : " \"" + shorten(label, 40) + "\"")
                    + " 좌표 " + bounds.centerX() + "," + bounds.centerY());
        }
        for (int i = 0; i < node.getChildCount() && out.size() < 12; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectVisualHints(child, out, rootBounds);
        }
    }

    public static boolean scroll(boolean forward) {
        AgentAccessibilityService service = instance;
        if (service == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        AccessibilityNodeInfo scrollable = root == null ? null : findScrollable(root);
        if (scrollable != null) {
            return scrollable.performAction(forward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }
        Rect bounds = new Rect();
        if (root != null) root.getBoundsInScreen(bounds);
        int width = bounds.width() > 0 ? bounds.width() : 1080;
        int height = bounds.height() > 0 ? bounds.height() : 1920;
        Path path = new Path();
        path.moveTo(width / 2f, forward ? height * 0.78f : height * 0.25f);
        path.lineTo(width / 2f, forward ? height * 0.25f : height * 0.78f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350))
                .build();
        return service.dispatchGesture(gesture, null, null);
    }

    public static boolean setFocusedText(String text) {
        AgentAccessibilityService service = instance;
        if (service == null || text == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused == null) focused = findEditable(root);
        if (focused == null) return false;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    public static boolean globalAction(int action) {
        AgentAccessibilityService service = instance;
        return service != null && service.performGlobalAction(action);
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findScrollable(child);
            if (found != null) return found;
        }
        return null;
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findEditable(child);
            if (found != null) return found;
        }
        return null;
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        AgentDb db = new AgentDb(this);
        db.audit("accessibility_connected", "");
        db.close();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        // 이벤트 패키지가 아니라 실제 활성 창 패키지를 쓴다 (런처 이벤트에 콜라 화면이 섞이는 문제 방지)
        CharSequence rootPkg = root.getPackageName();
        String packageName = rootPkg != null ? rootPkg.toString() : event.getPackageName().toString();
        if (isExcludedPackage(packageName)) return;

        List<String> texts = new ArrayList<>();
        collectTexts(root, texts, 60);
        if (texts.isEmpty()) return;

        Rect rootBounds = new Rect();
        root.getBoundsInScreen(rootBounds);
        List<String> structure = new ArrayList<>();
        collectStructure(root, structure, new java.util.HashSet<>(), rootBounds, 0, "");
        latestSnapshot = packageName
                + "\n[화면 구조]\n" + String.join("\n", structure)
                + "\n[화면 글자]\n" + String.join(" · ", texts);
        snapshotsByPackage.put(packageName, latestSnapshot);
        latestOtherPackage = packageName;
        long now = System.currentTimeMillis();
        if (now - lastSavedAt > 5000) {
            lastSavedAt = now;
            AgentDb db = new AgentDb(this);
            db.addScreenEvent(packageName, latestSnapshot);
            db.close();
        }
    }

    @Override
    public void onInterrupt() {
        // No-op for v0.1.
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private static AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String target) {
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        if ((text != null && text.toString().contains(target)) ||
                (description != null && description.toString().contains(target))) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findByText(child, target);
            if (found != null) return found;
        }
        return null;
    }

    /**
     * 접근성 노드 트리를 구조 정보로 정리한다.
     * 요소 종류, 글자, 클릭/입력/스크롤 가능 여부, 화면 내 위치, 계층 깊이를 남긴다.
     */
    private static void collectStructure(AccessibilityNodeInfo node, List<String> out,
                                         java.util.Set<String> seen, Rect rootBounds,
                                         int depth, String parentPath) {
        if (node == null || out.size() >= 140 || depth > 8) return;
        String label = nodeLabel(node);
        String role = nodeRole(node, label);
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        boolean meaningful = !label.isEmpty() || node.isClickable() || node.isEditable()
                || node.isScrollable() || node.isCheckable() || node.isSelected()
                || role.equals("목록") || role.equals("입력칸") || role.equals("탭");
        String path = parentPath;
        if (meaningful && bounds.width() > 0 && bounds.height() > 0) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < Math.min(depth, 6); i++) line.append("  ");
            line.append("- ").append(role);
            if (!label.isEmpty()) line.append(" \"").append(shorten(label, 60)).append("\"");
            line.append(" [").append(positionLabel(bounds, rootBounds)).append("]");
            List<String> flags = new ArrayList<>();
            if (node.isClickable()) flags.add("클릭 가능");
            if (node.isEditable()) flags.add("입력 가능");
            if (node.isScrollable()) flags.add("스크롤 가능");
            if (node.isCheckable()) flags.add(node.isChecked() ? "선택됨" : "선택 가능");
            if (node.isSelected()) flags.add("현재 선택");
            if (node.isFocused()) flags.add("포커스");
            if (!node.isEnabled()) flags.add("비활성");
            if (!flags.isEmpty()) line.append(" (").append(String.join(", ", flags)).append(")");
            String viewId = shortViewId(node.getViewIdResourceName());
            if (!viewId.isEmpty()) line.append(" id=").append(viewId);
            if (!parentPath.isEmpty()) line.append(" 상위=").append(shorten(parentPath, 70));
            String key = role + "|" + label + "|" + bounds.flattenToString() + "|" + depth;
            if (seen.add(key)) out.add(line.toString());
            path = parentPath.isEmpty()
                    ? role + (label.isEmpty() ? "" : ":" + shorten(label, 24))
                    : parentPath + " > " + role + (label.isEmpty() ? "" : ":" + shorten(label, 24));
        }
        for (int i = 0; i < node.getChildCount() && out.size() < 140; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectStructure(child, out, seen, rootBounds, depth + 1, path);
        }
    }

    private static String nodeLabel(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        String value = text != null ? text.toString().trim() :
                description != null ? description.toString().trim() : "";
        return value.replaceAll("\\s+", " ");
    }

    private static String nodeRole(AccessibilityNodeInfo node, String label) {
        CharSequence className = node.getClassName();
        String cls = className == null ? "" : className.toString();
        String simple = cls.contains(".") ? cls.substring(cls.lastIndexOf('.') + 1) : cls;
        String low = simple.toLowerCase();
        if (node.isEditable() || low.contains("edittext")) return "입력칸";
        if (low.contains("recyclerview") || low.contains("listview") || low.contains("gridview")) return "목록";
        if (low.contains("scrollview")) return "스크롤 영역";
        if (low.contains("switch") || low.contains("toggle")) return "스위치";
        if (low.contains("checkbox")) return "체크박스";
        if (low.contains("radio")) return "라디오 버튼";
        if (low.contains("seekbar") || low.contains("slider")) return "슬라이더";
        if (low.contains("progressbar")) return "진행 표시";
        if (low.contains("image")) return node.isClickable() ? "이미지 버튼" : "이미지";
        if (low.contains("button") || (node.isClickable() && !label.isEmpty())) return "버튼";
        if (node.isCheckable() || node.isSelected()) return "탭";
        if (low.contains("textview")) return "글자";
        if (node.isScrollable()) return "스크롤 영역";
        if (node.isClickable()) return "클릭 영역";
        return simple.isEmpty() ? "요소" : simple;
    }

    private static String positionLabel(Rect bounds, Rect rootBounds) {
        int width = rootBounds.width() > 0 ? rootBounds.width() : 1080;
        int height = rootBounds.height() > 0 ? rootBounds.height() : 1920;
        double x = (bounds.centerX() - rootBounds.left) / (double) width;
        double y = (bounds.centerY() - rootBounds.top) / (double) height;
        String vertical = y < 0.14 ? "상단" : y < 0.36 ? "상중" : y < 0.64 ? "중앙" : y < 0.86 ? "하중" : "하단";
        String horizontal = x < 0.34 ? "좌" : x > 0.66 ? "우" : "중앙";
        return vertical + " " + horizontal;
    }

    private static String shortViewId(String viewId) {
        if (viewId == null || viewId.trim().isEmpty()) return "";
        String value = viewId.trim();
        int slash = value.lastIndexOf('/');
        if (slash >= 0) value = value.substring(slash + 1);
        return shorten(value, 40);
    }

    private static String shorten(String text, int max) {
        if (text == null) return "";
        String value = text.replaceAll("\\s+", " ").trim();
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }

    private static void collectTexts(AccessibilityNodeInfo node, List<String> out, int limit) {
        if (out.size() >= limit) return;
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        String value = text != null ? text.toString().trim() :
                description != null ? description.toString().trim() : "";
        if (!value.isEmpty() && !out.contains(value)) out.add(value);
        for (int i = 0; i < node.getChildCount() && out.size() < limit; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectTexts(child, out, limit);
        }
    }
}
