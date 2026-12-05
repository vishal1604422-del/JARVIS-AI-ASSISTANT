package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;
import java.util.Locale;

public class JarvisControlService extends AccessibilityService {

    public static JarvisControlService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    public boolean clickNodeByText(String targetText) {
        if (targetText == null || targetText.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;

        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(targetText.trim());
        if (nodes != null) {
            for (AccessibilityNodeInfo node : nodes) {
                if (clickNodeOrParent(node)) return true;
            }
        }
        return false;
    }

    private boolean clickNodeOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        while (current != null) {
            if (current.isClickable()) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            current = current.getParent();
        }
        if (node != null) {
            Rect rect = new Rect();
            node.getBoundsInScreen(rect);
            if (!rect.isEmpty()) {
                return performTap(rect.centerX(), rect.centerY());
            }
        }
        return false;
    }

    public boolean performTap(float x, float y) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, 80);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gesture, null, null);
    }

    public boolean performScroll(String direction) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        float startX = w / 2f, startY = h / 2f, endX = w / 2f, endY = h / 2f;

        String dir = direction == null ? "down" : direction.toLowerCase(Locale.ROOT);
        if (dir.contains("down") || dir.contains("niche")) {
            startY = h * 0.75f;
            endY = h * 0.25f;
        } else if (dir.contains("up") || dir.contains("upar")) {
            startY = h * 0.25f;
            endY = h * 0.75f;
        } else if (dir.contains("left") || dir.contains("baye")) {
            startX = w * 0.80f;
            endX = w * 0.20f;
        } else if (dir.contains("right") || dir.contains("daye")) {
            startX = w * 0.20f;
            endX = w * 0.80f;
        }

        Path path = new Path();
        path.moveTo(startX, startY);
        path.lineTo(endX, endY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, 300);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gesture, null, null);
    }

    public boolean inputTextToFocusedField(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused != null) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        }
        return false;
    }

    public boolean runGlobalCommand(String cmd) {
        if (cmd == null) return false;
        String c = cmd.toLowerCase(Locale.ROOT).trim();
        if (c.contains("back") || c.contains("piche")) {
            return performGlobalAction(GLOBAL_ACTION_BACK);
        } else if (c.contains("home")) {
            return performGlobalAction(GLOBAL_ACTION_HOME);
        } else if (c.contains("recent")) {
            return performGlobalAction(GLOBAL_ACTION_RECENTS);
        } else if (c.contains("notif")) {
            return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
        } else if (c.contains("quick") || c.contains("setting")) {
            return performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
        } else if (c.contains("lock") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        } else if (c.contains("screenshot") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
        }
        return false;
    }
}
