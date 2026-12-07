package com.jarvis.ai;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

public class JarvisControlService extends AccessibilityService {

    public static JarvisControlService instance;
    private WindowManager windowManager;
    private View floatingHudView;
    private WindowManager.LayoutParams hudParams;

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
        removeFloatingHud();
        instance = null;
        super.onDestroy();
    }

    // --- 1. Screen Context Reader (Reads active app screen text for AI) ---
    public String readScreenText() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "";
        StringBuilder sb = new StringBuilder();
        collectNodeText(root, sb, 0);
        String out = sb.toString().trim();
        return out.length() > 3000 ? out.substring(0, 3000) : out;
    }

    private void collectNodeText(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 14 || sb.length() > 3000) return;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        if (text != null && text.length() > 0) {
            sb.append(text).append(" | ");
        } else if (desc != null && desc.length() > 0) {
            sb.append(desc).append(" | ");
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            collectNodeText(node.getChild(i), sb, depth + 1);
        }
    }


    // --- 1b. Screen Capture to JPEG Base64 (Android 11+ takeScreenshot) ---
    public void captureScreenToBase64(final android.webkit.ValueCallback<String> callback) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (callback != null) callback.onReceiveValue("");
            return;
        }
        try {
            takeScreenshot(
                    android.view.Display.DEFAULT_DISPLAY,
                    getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult screenshotResult) {
                            try {
                                android.hardware.HardwareBuffer hwBuf = screenshotResult.getHardwareBuffer();
                                android.graphics.Bitmap bmp = android.graphics.Bitmap.wrapHardwareBuffer(
                                        hwBuf, screenshotResult.getColorSpace());
                                if (bmp != null) {
                                    android.graphics.Bitmap softBmp = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                    int w = softBmp.getWidth();
                                    int h = softBmp.getHeight();
                                    int maxDim = 960;
                                    if (w > maxDim || h > maxDim) {
                                        float ratio = Math.min((float) maxDim / w, (float) maxDim / h);
                                        softBmp = android.graphics.Bitmap.createScaledBitmap(
                                                softBmp, Math.round(w * ratio), Math.round(h * ratio), true);
                                    }
                                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                                    softBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, baos);
                                    String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                                    bmp.recycle();
                                    softBmp.recycle();
                                    hwBuf.close();
                                    if (callback != null) callback.onReceiveValue("data:image/jpeg;base64," + b64);
                                    return;
                                }
                                hwBuf.close();
                            } catch (Exception ignored) { }
                            if (callback != null) callback.onReceiveValue("");
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            if (callback != null) callback.onReceiveValue("");
                        }
                    }
            );
        } catch (Exception e) {
            if (callback != null) callback.onReceiveValue("");
        }
    }

    // --- 2. Floating Mini-HUD Arc Reactor Bubble ---
    public boolean showFloatingHud() {
        if (floatingHudView != null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return false;
        }
        try {
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (windowManager == null) return false;

            TextView badge = new TextView(this);
            badge.setText("J");
            badge.setTextColor(Color.parseColor("#00E5FF"));
            badge.setTextSize(18f);
            badge.setGravity(Gravity.CENTER);
            badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);

            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(Color.parseColor("#E6061226"));
            circle.setStroke(4, Color.parseColor("#00E5FF"));
            badge.setBackground(circle);

            int sizePx = (int) (54 * getResources().getDisplayMetrics().density);
            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            hudParams = new WindowManager.LayoutParams(
                    sizePx,
                    sizePx,
                    layoutType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
            );
            hudParams.gravity = Gravity.TOP | Gravity.START;
            hudParams.x = 30;
            hudParams.y = 260;

            badge.setOnTouchListener(new View.OnTouchListener() {
                private int initialX, initialY;
                private float initialTouchX, initialTouchY;
                private long touchStartTime;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            initialX = hudParams.x;
                            initialY = hudParams.y;
                            initialTouchX = event.getRawX();
                            initialTouchY = event.getRawY();
                            touchStartTime = System.currentTimeMillis();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            hudParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                            hudParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                            if (windowManager != null && floatingHudView != null) {
                                windowManager.updateViewLayout(floatingHudView, hudParams);
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            long elapsed = System.currentTimeMillis() - touchStartTime;
                            float dx = Math.abs(event.getRawX() - initialTouchX);
                            float dy = Math.abs(event.getRawY() - initialTouchY);
                            if (elapsed < 220 && dx < 12 && dy < 12) {
                                Intent launch = new Intent(JarvisControlService.this, MainActivity.class);
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                                launch.putExtra("activate_live_voice", true);
                                startActivity(launch);
                            }
                            return true;
                    }
                    return false;
                }
            });

            windowManager.addView(badge, hudParams);
            floatingHudView = badge;
            return true;
        } catch (Exception e) {
            Toast.makeText(this, "HUD overlay error", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    public void removeFloatingHud() {
        if (windowManager != null && floatingHudView != null) {
            try {
                windowManager.removeView(floatingHudView);
            } catch (Exception ignored) { }
            floatingHudView = null;
        }
    }

    // --- 3. UI Click, Tap, Scroll, Input & Global Navigation ---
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
        return findAndClickFuzzy(root, targetText.trim().toLowerCase(Locale.ROOT), 0);
    }

    private boolean findAndClickFuzzy(AccessibilityNodeInfo node, String queryLower, int depth) {
        if (node == null || depth > 14) return false;
        CharSequence txt = node.getText();
        CharSequence desc = node.getContentDescription();
        if ((txt != null && txt.toString().toLowerCase(Locale.ROOT).contains(queryLower))
                || (desc != null && desc.toString().toLowerCase(Locale.ROOT).contains(queryLower))) {
            if (clickNodeOrParent(node)) return true;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            if (findAndClickFuzzy(node.getChild(i), queryLower, depth + 1)) return true;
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
