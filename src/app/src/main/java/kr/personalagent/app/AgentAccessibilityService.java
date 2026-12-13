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
    private long lastSavedAt = 0;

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
        String packageName = event.getPackageName().toString();
        if (packageName.equals(getPackageName())) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        List<String> texts = new ArrayList<>();
        collectTexts(root, texts, 40);
        if (texts.isEmpty()) return;

        latestSnapshot = packageName + "\n" + String.join(" · ", texts);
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
