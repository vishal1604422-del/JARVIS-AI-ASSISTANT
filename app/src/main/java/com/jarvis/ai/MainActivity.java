package com.jarvis.ai;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.TextUtils;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String APP_URL = "https://vishal1604422-del.github.io/JARVIS-AI-ASSISTANT/";
    private static final int REQ_WEB_PERM = 101, REQ_CHOOSER = 102, REQ_PICK = 103;
    private static final int REQ_CAM = 201, REQ_MIC = 202, REQ_STT = 203, REQ_CALL = 204, REQ_CONTACTS = 205, REQ_OVERLAY = 206;
    private static final long MAX_FILE = 50L * 1024 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView web;
    private PermissionRequest pendingWeb;
    private ValueCallback<Uri[]> chooserCb;
    private SpeechRecognizer stt;
    private TextToSpeech tts;
    private boolean ttsReady = false, fullscreen = true;
    private volatile boolean isSttBusy = false;
    private volatile boolean wakeModeActive = false;
    private int sttSessionToken = 0;
    private float ttsPitch = 0.85f, ttsRate = 1.0f;
    private String pendingLang = "hi-IN";
    private String pendingCallTarget = null;
    private int fileSeq = 0;
    private int lastAlertedBatteryLevel = -1;
    private String lastClipboardText = "";
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;

    private String torchCameraId = null;
    private boolean isTorchOn = false;
    private CameraManager.TorchCallback torchCallback;

    private static class ContactMatch {
        final String name;
        final String number;
        final int score;

        ContactMatch(String name, String number, int score) {
            this.name = name;
            this.number = number;
            this.score = score;
        }
    }

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (level >= 0 && scale > 0) {
                int pct = (int) ((level * 100f) / scale);
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
                if (!charging && pct <= 15 && pct != lastAlertedBatteryLevel) {
                    lastAlertedBatteryLevel = pct;
                    js("window.onNativeBatteryAlert&&window.onNativeBatteryAlert(" + pct + ",'low')");
                } else if (charging && pct == 100 && lastAlertedBatteryLevel != 100) {
                    lastAlertedBatteryLevel = 100;
                    js("window.onNativeBatteryAlert&&window.onNativeBatteryAlert(100,'full')");
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        );
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        initTorchHardware();

        web = new WebView(this);
        setContentView(web);
        applyFullscreen();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl().toString());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (chooserCb != null) chooserCb.onReceiveValue(null);
                chooserCb = cb;
                try {
                    Intent intent = params.createIntent();
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(intent, REQ_CHOOSER);
                    return true;
                } catch (Exception e) {
                    try {
                        Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                        fallback.addCategory(Intent.CATEGORY_OPENABLE);
                        fallback.setType("*/*");
                        startActivityForResult(Intent.createChooser(fallback, "Select File"), REQ_CHOOSER);
                        return true;
                    } catch (Exception ex) {
                        chooserCb = null;
                        Toast.makeText(MainActivity.this, "File picker could not open", Toast.LENGTH_SHORT).show();
                        return false;
                    }
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean needAudio = false, needVideo = false;
                    for (String r : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) needAudio = true;
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) needVideo = true;
                    }
                    boolean audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                    boolean camOk = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
                    if ((!needAudio || audioOk) && (!needVideo || camOk)) {
                        request.grant(request.getResources());
                    } else {
                        pendingWeb = request;
                        ArrayList<String> p = new ArrayList<>();
                        if (needAudio && !audioOk) p.add(Manifest.permission.RECORD_AUDIO);
                        if (needVideo && !camOk) p.add(Manifest.permission.CAMERA);
                        requestPermissions(p.toArray(new String[0]), REQ_WEB_PERM);
                    }
                });
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                pendingWeb = null;
            }
        });

        web.addJavascriptInterface(new Bridge(), "Android");

        tts = new TextToSpeech(this, status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) {
                tts.setPitch(ttsPitch);
                tts.setSpeechRate(ttsRate);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { js("window.onNativeSpeechFinished&&window.onNativeSpeechFinished()"); }
                    @Override public void onError(String id) { js("window.onNativeSpeechFinished&&window.onNativeSpeechFinished()"); }
                });
            }
        });

        try {
            registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Exception ignored) { }

        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                clipListener = () -> {
                    try {
                        ClipData clip = cm.getPrimaryClip();
                        if (clip != null && clip.getItemCount() > 0) {
                            CharSequence cs = clip.getItemAt(0).coerceToText(MainActivity.this);
                            String copied = cs == null ? "" : cs.toString().trim();
                            if (!copied.isEmpty() && !copied.equals(lastClipboardText) && copied.length() <= 2000) {
                                lastClipboardText = copied;
                                js("window.onNativeClipboardCopied&&window.onNativeClipboardCopied(" + JSONObject.quote(copied) + ")");
                            }
                        }
                    } catch (Exception ignored) { }
                };
                cm.addPrimaryClipChangedListener(clipListener);
            }
        } catch (Exception ignored) { }

        web.clearCache(true);
        web.loadUrl(APP_URL + "?v=" + System.currentTimeMillis());
    }

    private void reportActionResult(String actionType, boolean ok, String target, String detail) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("action", actionType == null ? "" : actionType);
            payload.put("ok", ok);
            payload.put("target", target == null ? "" : target);
            payload.put("detail", detail == null ? "" : detail);
            js("window.onNativeActionReport&&window.onNativeActionReport(" + JSONObject.quote(payload.toString()) + ")");
        } catch (Exception ignored) { }
    }

    private void initTorchHardware() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cm != null) {
                    for (String id : cm.getCameraIdList()) {
                        CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                        Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        Integer lens = cc.get(CameraCharacteristics.LENS_FACING);
                        if (Boolean.TRUE.equals(hasFlash)) {
                            torchCameraId = id;
                            if (lens != null && lens == CameraCharacteristics.LENS_FACING_BACK) {
                                break;
                            }
                        }
                    }
                    torchCallback = new CameraManager.TorchCallback() {
                        @Override
                        public void onTorchModeChanged(String cameraId, boolean enabled) {
                            if (torchCameraId != null && torchCameraId.equals(cameraId)) {
                                isTorchOn = enabled;
                            }
                        }
                    };
                    cm.registerTorchCallback(torchCallback, mainHandler);
                }
            } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("activate_live_voice", false)) {
            mainHandler.postDelayed(() -> js("window.liveOpen&&window.liveOpen()"), 300);
        }
        if (intent != null && intent.hasExtra("reminder_alert")) {
            final String rMsg = intent.getStringExtra("reminder_alert");
            mainHandler.postDelayed(() -> js("window.onNativeReminderTriggered&&window.onNativeReminderTriggered(" + JSONObject.quote(rMsg == null ? "Reminder" : rMsg) + ")"), 400);
        }
    }

    private void applyFullscreen() {
        if (fullscreen) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            );
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && fullscreen) {
            applyFullscreen();
        }
    }

    private boolean handleUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith(APP_URL)) {
            return false;
        }
        try {
            Intent intent;
            if (url.startsWith("intent://")) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                if (intent.getPackage() != null && getPackageManager().resolveActivity(intent, 0) == null) {
                    String fallbackUrl = intent.getStringExtra("browser_fallback_url");
                    if (fallbackUrl != null) {
                        intent = new Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl));
                    }
                }
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            Toast.makeText(this, "Link kholne ke liye app available nahi hai", Toast.LENGTH_SHORT).show();
            return true;
        }
    }

    private void js(final String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    private void permResult(String name, boolean ok) {
        js("window.onNativePermission&&window.onNativePermission(" + JSONObject.quote(name) + "," + ok + "," + JSONObject.quote("") + ")");
    }

    private void playWakeBeep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 150);
            mainHandler.postDelayed(tg::release, 220);
        } catch (Exception ignored) { }
    }

    private void stopTtsNow() {
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    private void destroySttNow() {
        sttSessionToken++;
        isSttBusy = false;
        mainHandler.removeCallbacksAndMessages("STT_RETRY");
        if (stt != null) {
            try { stt.cancel(); } catch (Exception ignored) { }
            try { stt.destroy(); } catch (Exception ignored) { }
            stt = null;
        }
    }

    private boolean containsWakeWord(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase(Locale.ROOT).trim();
        return lower.contains("jarvis")
                || lower.contains("जार्विस")
                || lower.contains("जारविस")
                || lower.contains("जाविस");
    }

    private void startStt(final String lang, final boolean isWake) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingLang = lang;
            wakeModeActive = isWake;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_STT);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("window.onNativeSpeechError&&window.onNativeSpeechError('unavailable')");
            return;
        }
        if (isSttBusy && stt != null) {
            return;
        }

        stopTtsNow();
        destroySttNow();
        wakeModeActive = isWake;
        final int currentToken = ++sttSessionToken;

        long delayMs = isWake ? 1100L : 220L;
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || currentToken != sttSessionToken) return;
            if (isWake && !wakeModeActive) return;
            try {
                stt = SpeechRecognizer.createSpeechRecognizer(MainActivity.this);
                final String tag = "mix".equals(lang) ? "hi-IN" : lang;
                stt.setRecognitionListener(new RecognitionListener() {
                    @Override public void onResults(Bundle b) {
                        if (currentToken != sttSessionToken) return;
                        isSttBusy = false;
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        String t = (r != null && !r.isEmpty()) ? r.get(0) : "";
                        if (wakeModeActive) {
                            if (containsWakeWord(t)) {
                                wakeModeActive = false;
                                js("window.onNativeWakeWord&&window.onNativeWakeWord(" + JSONObject.quote(t) + ")");
                            } else {
                                scheduleNextWakeAttempt(currentToken, 1400L);
                            }
                        } else {
                            js("window.onNativeSpeechResult&&window.onNativeSpeechResult(" + JSONObject.quote(t) + ")");
                        }
                    }

                    @Override public void onError(int e) {
                        if (currentToken != sttSessionToken) return;
                        isSttBusy = false;
                        if (wakeModeActive) {
                            long backoff = (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_CLIENT) ? 2200L : 1500L;
                            scheduleNextWakeAttempt(currentToken, backoff);
                        } else {
                            if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                js("window.onNativeSpeechError&&window.onNativeSpeechError('perm')");
                            } else {
                                js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                            }
                        }
                    }

                    @Override public void onReadyForSpeech(Bundle p) {
                        if (currentToken == sttSessionToken) isSttBusy = true;
                    }
                    @Override public void onBeginningOfSpeech() { }
                    @Override public void onRmsChanged(float v) { }
                    @Override public void onBufferReceived(byte[] b) { }
                    @Override public void onEndOfSpeech() {
                        if (currentToken == sttSessionToken) isSttBusy = false;
                    }
                    @Override public void onPartialResults(Bundle b) { }
                    @Override public void onEvent(int t, Bundle b) { }
                });

                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag);
                i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
                i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                isSttBusy = true;
                stt.startListening(i);
            } catch (Exception ex) {
                isSttBusy = false;
                if (wakeModeActive) {
                    scheduleNextWakeAttempt(currentToken, 1800L);
                } else {
                    js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                }
            }
        }, delayMs);
    }

    private void scheduleNextWakeAttempt(final int token, long delayMs) {
        mainHandler.postDelayed(() -> {
            if (token == sttSessionToken && wakeModeActive && !isSttBusy && !isFinishing()) {
                startStt(pendingLang, true);
            }
        }, delayMs);
    }

    private boolean isAccessibilityEnabled() {
        int accessibilityEnabled = 0;
        final String service = getPackageName() + "/" + JarvisControlService.class.getCanonicalName();
        try {
            accessibilityEnabled = Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED);
        } catch (Settings.SettingNotFoundException ignored) { }
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        if (accessibilityEnabled == 1) {
            String settingValue = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (settingValue != null) {
                splitter.setString(settingValue);
                while (splitter.hasNext()) {
                    String s = splitter.next();
                    if (s.equalsIgnoreCase(service)) return true;
                }
            }
        }
        return false;
    }

    private void openAccessibilitySettingsPage() {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            Toast.makeText(this, "JARVIS AI Full Control ko ON karein", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Accessibility settings nahi khul payi", Toast.LENGTH_SHORT).show();
        }
    }

    private void enableFloatingHudWithPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQ_OVERLAY);
                Toast.makeText(this, "Display over other apps allow karein", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Overlay permission settings nahi khul payi", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (JarvisControlService.instance != null) {
            JarvisControlService.instance.showFloatingHud();
            Toast.makeText(this, "Floating Mini-HUD Active", Toast.LENGTH_SHORT).show();
        } else {
            openAccessibilitySettingsPage();
        }
    }

    private String resolveAliasTarget(String key, String defaultVal) {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("jarvis_aliases_v1", MODE_PRIVATE);
            String val = sp.getString("alias_" + key.toLowerCase(Locale.ROOT).trim(), null);
            return (val != null && !val.trim().isEmpty()) ? val.trim() : defaultVal;
        } catch (Exception e) {
            return defaultVal;
        }
    }

    private void saveCustomAlias(String aliasName, String targetVal) {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("jarvis_aliases_v1", MODE_PRIVATE);
            sp.edit().putString("alias_" + aliasName.toLowerCase(Locale.ROOT).trim(), targetVal.trim()).apply();
        } catch (Exception ignored) { }
    }

    private void startBackgroundWakeService() {
        try {
            Intent svc = new Intent(this, JarvisWakeForegroundService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) { }
    }

    private void stopBackgroundWakeService() {
        try {
            Intent svc = new Intent(this, JarvisWakeForegroundService.class);
            svc.setAction("STOP");
            startService(svc);
        } catch (Exception ignored) { }
    }

    private String normalizeForSearch(String s) {
        if (s == null) return "";
        String norm = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return norm.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\u0900-\u097F\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    // Honest & Accurate App Launcher
    private boolean launchInstalledApp(String appName) {
        if (appName == null || appName.trim().isEmpty()) {
            reportActionResult("open_app", false, appName, "Empty app name");
            return false;
        }
        String resolved = resolveAliasTarget(appName, appName).trim();
        String query = normalizeForSearch(resolved);

        Map<String, String> commonMap = new HashMap<>();
        commonMap.put("youtube", "com.google.android.youtube");
        commonMap.put("yt", "com.google.android.youtube");
        commonMap.put("whatsapp", "com.whatsapp");
        commonMap.put("wa", "com.whatsapp");
        commonMap.put("instagram", "com.instagram.android");
        commonMap.put("insta", "com.instagram.android");
        commonMap.put("chrome", "com.android.chrome");
        commonMap.put("google", "com.google.android.googlequicksearchbox");
        commonMap.put("maps", "com.google.android.apps.maps");
        commonMap.put("google maps", "com.google.android.apps.maps");
        commonMap.put("gmail", "com.google.android.gm");
        commonMap.put("telegram", "org.telegram.messenger");
        commonMap.put("spotify", "com.spotify.music");
        commonMap.put("play store", "com.android.vending");
        commonMap.put("playstore", "com.android.vending");
        commonMap.put("calculator", "com.google.android.calculator");
        commonMap.put("clock", "com.google.android.deskclock");
        commonMap.put("alarm", "com.google.android.deskclock");
        commonMap.put("files", "com.google.android.documentsui");
        commonMap.put("file manager", "com.google.android.documentsui");
        commonMap.put("camera", "com.android.camera2");

        PackageManager pm = getPackageManager();
        if (commonMap.containsKey(query)) {
            String mappedPkg = commonMap.get(query);
            Intent direct = pm.getLaunchIntentForPackage(mappedPkg);
            if (direct != null) {
                try {
                    direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(direct);
                    reportActionResult("open_app", true, resolved, "Opened " + resolved);
                    return true;
                } catch (Exception e) {
                    reportActionResult("open_app", false, resolved, "Launch error: " + e.getMessage());
                    return false;
                }
            }
        }

        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> pkgAppsList = pm.queryIntentActivities(mainIntent, 0);

        String bestPkg = null;
        String bestLabel = null;
        int bestScore = 0;
        String[] qTokens = query.split("\\s+");

        for (ResolveInfo ri : pkgAppsList) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            CharSequence cs = ri.loadLabel(pm);
            String label = (cs != null ? cs.toString() : pkg).trim();
            String labelNorm = normalizeForSearch(label);
            String pkgLower = pkg.toLowerCase(Locale.ROOT);

            int score = 0;
            if (labelNorm.equals(query)) score = 100;
            else if (labelNorm.startsWith(query + " ") || labelNorm.startsWith(query)) score = 85;
            else if (labelNorm.contains(query)) score = 72;
            else if (query.contains(labelNorm) && labelNorm.length() >= 3) score = 62;
            else {
                int matchedTokens = 0;
                for (String tok : qTokens) {
                    if (tok.length() >= 2 && (labelNorm.contains(tok) || pkgLower.contains(tok))) {
                        matchedTokens++;
                    }
                }
                if (matchedTokens > 0 && matchedTokens == qTokens.length) {
                    score = 68;
                } else if (pkgLower.contains(query.replace(" ", ""))) {
                    score = 52;
                }
            }

            if (score > bestScore) {
                bestScore = score;
                bestPkg = pkg;
                bestLabel = label;
            }
        }

        if (bestPkg != null && bestScore >= 52) {
            Intent launch = pm.getLaunchIntentForPackage(bestPkg);
            if (launch != null) {
                try {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    reportActionResult("open_app", true, bestLabel, "Opened " + bestLabel);
                    return true;
                } catch (Exception e) {
                    reportActionResult("open_app", false, bestLabel, "Launch error: " + e.getMessage());
                    return false;
                }
            }
        }

        if (query.contains("setting")) {
            try {
                Intent st = new Intent(Settings.ACTION_SETTINGS);
                st.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(st);
                reportActionResult("open_app", true, "Settings", "Opened Settings");
                return true;
            } catch (Exception ignored) { }
        }

        reportActionResult("open_app", false, resolved, "App '" + resolved + "' phone mein install nahi mila");
        return false;
    }

    private String getInstalledAppsJson() {
        JSONArray arr = new JSONArray();
        try {
            PackageManager pm = getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(mainIntent, 0);
            for (ResolveInfo ri : list) {
                CharSequence cs = ri.loadLabel(pm);
                if (cs != null) arr.put(cs.toString());
            }
        } catch (Exception ignored) { }
        return arr.toString();
    }

    private String getDeviceTelemetryJson() {
        JSONObject obj = new JSONObject();
        try {
            Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scl = bat.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int pct = (lvl >= 0 && scl > 0) ? (int) ((lvl * 100f) / scl) : -1;
                boolean chg = (st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL);
                obj.put("batteryPercent", pct);
                obj.put("isCharging", chg);
            }
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo ni = cm.getActiveNetworkInfo();
                obj.put("networkConnected", ni != null && ni.isConnected());
                obj.put("networkType", ni != null ? ni.getTypeName() : "NONE");
            }
            obj.put("torchOn", isTorchOn);
            obj.put("accessibilityActive", isAccessibilityEnabled());
            obj.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
        } catch (Exception ignored) { }
        return obj.toString();
    }

    private void setExactVolumePercent(int percent) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            reportActionResult("volume", false, percent + "%", "Audio service unavailable");
            return;
        }
        int clamped = Math.max(0, Math.min(100, percent));
        int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int targetVol = Math.round((clamped / 100f) * maxVol);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, AudioManager.FLAG_SHOW_UI);
        reportActionResult("volume", true, clamped + "%", "Volume " + clamped + "% set kar diya hai");
    }

    private String getFullDiagnosticsJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("micGranted", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
            obj.put("contactsGranted", checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED);
            obj.put("callGranted", checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED);
            obj.put("cameraGranted", checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED);
            obj.put("overlayGranted", Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this));
            obj.put("accessibilityActive", isAccessibilityEnabled());
            obj.put("ttsReady", ttsReady);
            obj.put("torchAvailable", torchCameraId != null);
            obj.put("torchOn", isTorchOn);
            obj.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
            obj.put("androidVersion", Build.VERSION.RELEASE);
        } catch (Exception ignored) { }
        return obj.toString();
    }

    private void adjustSystemVolume(String mode) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            reportActionResult("volume", false, mode, "Audio service unavailable");
            return;
        }
        String m = mode == null ? "" : mode.toLowerCase(Locale.ROOT);
        if (m.contains("up") || m.contains("badha") || m.contains("full") || m.contains("max")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
            reportActionResult("volume", true, mode, "Volume badha diya");
        } else if (m.contains("down") || m.contains("kam") || m.contains("ghata")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
            reportActionResult("volume", true, mode, "Volume kam kar diya");
        } else if (m.contains("mute") || m.contains("silent") || m.contains("band")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
            reportActionResult("volume", true, mode, "Volume mute kar diya");
        } else if (m.contains("unmute") || m.contains("on")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
            reportActionResult("volume", true, mode, "Volume unmute kar diya");
        }
    }

    // Accurate Contact Lookup with Scoring
    private ContactMatch findBestContact(String nameQuery) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        String qNorm = normalizeForSearch(nameQuery);
        if (qNorm.isEmpty()) return null;
        String[] qTokens = qNorm.split("\\s+");

        ContactMatch best = null;
        try (Cursor c = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                null,
                null,
                null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String dispName = c.getString(0);
                    String rawNum = c.getString(1);
                    if (dispName == null || rawNum == null) continue;
                    String cleanNum = rawNum.replaceAll("[^+0-9]", "");
                    if (cleanNum.length() < 3) continue;

                    String nNorm = normalizeForSearch(dispName);
                    int score = 0;
                    if (nNorm.equals(qNorm)) {
                        score = 100;
                    } else if (nNorm.startsWith(qNorm + " ")) {
                        score = 90;
                    } else if (nNorm.startsWith(qNorm)) {
                        score = 82;
                    } else if (nNorm.contains(qNorm)) {
                        score = 72;
                    } else {
                        int hit = 0;
                        for (String tok : qTokens) {
                            if (tok.length() >= 2 && nNorm.contains(tok)) hit++;
                        }
                        if (hit > 0 && hit == qTokens.length) {
                            score = 76;
                        } else if (hit > 0 && qTokens.length == 1 && tokMatchesFirstName(nNorm, qTokens[0])) {
                            score = 78;
                        }
                    }

                    if (score >= 70 && (best == null || score > best.score)) {
                        best = new ContactMatch(dispName.trim(), cleanNum, score);
                    }
                }
            }
        } catch (Exception ignored) { }
        return best;
    }

    private boolean tokMatchesFirstName(String fullNameNorm, String token) {
        String[] parts = fullNameNorm.split("\\s+");
        return parts.length > 0 && parts[0].equals(token);
    }

    // Honest Call Execution: NEVER opens empty dialpad blindly when contact is not found
    private void executeCall(String target) {
        if (target == null || target.trim().isEmpty()) {
            reportActionResult("call", false, target, "Kiska number ya naam hai yeh clear nahi hua");
            return;
        }
        String cleanTarget = resolveAliasTarget(target, target).trim();
        String digitsOnly = cleanTarget.replaceAll("[^+0-9]", "");

        String finalNumber = null;
        String resolvedLabel = cleanTarget;

        if (digitsOnly.length() >= 5) {
            finalNumber = digitsOnly;
        } else {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                pendingCallTarget = cleanTarget;
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE}, REQ_CONTACTS);
                return;
            }
            ContactMatch match = findBestContact(cleanTarget);
            if (match != null) {
                finalNumber = match.number;
                resolvedLabel = match.name;
            } else {
                reportActionResult("call", false, cleanTarget, "Contacts mein '" + cleanTarget + "' nahi mila");
                return;
            }
        }

        try {
            Uri uri = Uri.parse("tel:" + finalNumber);
            Intent callIntent;
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                callIntent = new Intent(Intent.ACTION_CALL, uri);
            } else {
                callIntent = new Intent(Intent.ACTION_DIAL, uri);
            }
            callIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(callIntent);
            reportActionResult("call", true, resolvedLabel, resolvedLabel + " (" + finalNumber + ") ko call laga diya hai");
        } catch (Exception e) {
            reportActionResult("call", false, resolvedLabel, "Call start nahi ho payi: " + e.getMessage());
        }
    }

    private void executeWhatsAppSend(String recipient, String messageText) {
        String cleanRec = resolveAliasTarget(recipient == null ? "" : recipient, recipient == null ? "" : recipient).trim();
        String msg = messageText == null ? "" : messageText.trim();
        String digits = cleanRec.replaceAll("[^0-9]", "");

        // If recipient is a phone number, open wa.me directly with prefilled text
        if (digits.length() >= 8) {
            String waUrl = "https://wa.me/" + digits + (msg.isEmpty() ? "" : ("?text=" + Uri.encode(msg)));
            boolean opened = handleUrl(waUrl);
            reportActionResult("whatsapp_msg", opened, cleanRec, opened ? "WhatsApp chat khol diya hai (" + cleanRec + ")" : "WhatsApp link open nahi ho paya");
            return;
        }

        // If recipient is a contact name, look up number in Contacts first
        String foundNumber = null;
        String foundName = cleanRec;
        if (!cleanRec.isEmpty() && checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            ContactMatch cm = findBestContact(cleanRec);
            if (cm != null) {
                foundNumber = cm.number.replaceAll("[^0-9]", "");
                foundName = cm.name;
            }
        }

        if (foundNumber != null && foundNumber.length() >= 8) {
            String waUrl = "https://wa.me/" + foundNumber + (msg.isEmpty() ? "" : ("?text=" + Uri.encode(msg)));
            boolean opened = handleUrl(waUrl);
            reportActionResult("whatsapp_msg", opened, foundName, opened ? foundName + " ke WhatsApp par message compose screen khol di hai" : "WhatsApp open nahi ho paya");
            return;
        }

        // Fallback: open WhatsApp app honestly and tell user exact status (do NOT claim message was sent)
        boolean appOpened = launchInstalledApp("WhatsApp");
        if (appOpened) {
            if (!msg.isEmpty()) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("JARVIS_WA", msg));
                } catch (Exception ignored) { }
                reportActionResult("whatsapp_msg", true, cleanRec, "WhatsApp khol diya hai; message clipboard mein copy kar diya hai kyunki '" + cleanRec + "' ka direct number match nahi hua");
            } else {
                reportActionResult("whatsapp_msg", true, cleanRec, "WhatsApp khol diya hai");
            }
        } else {
            reportActionResult("whatsapp_msg", false, cleanRec, "WhatsApp ya contact '" + cleanRec + "' nahi mila");
        }
    }

    private void scheduleSmartReminder(String label, int minutes) {
        int mins = Math.max(1, Math.min(1440, minutes));
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra("reminder_alert", label == null || label.trim().isEmpty() ? "JARVIS Reminder" : label.trim());
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                        this,
                        (int) (System.currentTimeMillis() % 100000),
                        intent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? android.app.PendingIntent.FLAG_IMMUTABLE : 0)
                );
                long triggerAt = System.currentTimeMillis() + (mins * 60000L);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi);
                } else {
                    am.set(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi);
                }
                reportActionResult("reminder", true, mins + "m", "Reminder set kar diya hai (" + mins + " min baad): " + label);
                return;
            }
        } catch (Exception ignored) { }
        executeAlarm("");
    }

    private void executeAlarm(String timeStr) {
        int hour = 7, minute = 0;
        boolean hasTime = false;
        if (timeStr != null && !timeStr.trim().isEmpty()) {
            String lower = timeStr.toLowerCase(Locale.ROOT).trim();
            boolean isPm = lower.contains("pm") || lower.contains("sham") || lower.contains("raat");
            boolean isAm = lower.contains("am") || lower.contains("subah");
            String digits = lower.replaceAll("[^0-9:]", "");
            if (!digits.isEmpty()) {
                String[] parts = digits.split(":");
                try {
                    hour = Integer.parseInt(parts[0]);
                    if (parts.length > 1) minute = Integer.parseInt(parts[1]);
                    if (isPm && hour < 12) hour += 12;
                    if (isAm && hour == 12) hour = 0;
                    if (hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59) {
                        hasTime = true;
                    }
                } catch (Exception ignored) { }
            }
        }
        try {
            Intent alarm = new Intent(AlarmClock.ACTION_SET_ALARM);
            alarm.putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS Alarm");
            if (hasTime) {
                alarm.putExtra(AlarmClock.EXTRA_HOUR, hour);
                alarm.putExtra(AlarmClock.EXTRA_MINUTES, minute);
                alarm.putExtra(AlarmClock.EXTRA_SKIP_UI, false);
            }
            alarm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(alarm);
            reportActionResult("alarm", true, timeStr, "Alarm set karne ke liye clock open kiya");
        } catch (Exception e) {
            reportActionResult("alarm", false, timeStr, "Alarm app available nahi hai");
        }
    }

    private void executeFlashlight(boolean turnOn) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cm != null) {
                    if (torchCameraId == null) {
                        initTorchHardware();
                    }
                    if (torchCameraId != null) {
                        cm.setTorchMode(torchCameraId, turnOn);
                        isTorchOn = turnOn;
                        reportActionResult("flashlight", true, turnOn ? "on" : "off", turnOn ? "Torch ON kar di" : "Torch OFF kar di");
                        return;
                    }
                    for (String id : cm.getCameraIdList()) {
                        Boolean hasFlash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        if (Boolean.TRUE.equals(hasFlash)) {
                            torchCameraId = id;
                            cm.setTorchMode(id, turnOn);
                            isTorchOn = turnOn;
                            reportActionResult("flashlight", true, turnOn ? "on" : "off", turnOn ? "Torch ON kar di" : "Torch OFF kar di");
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                reportActionResult("flashlight", false, turnOn ? "on" : "off", "Torch error: " + e.getMessage());
            }
        } else {
            reportActionResult("flashlight", false, turnOn ? "on" : "off", "Android version torch API support nahi karta");
        }
    }

    private void sendFile(Uri u) {
        String name = "file";
        String mime = getContentResolver().getType(u);
        long size = -1;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (n >= 0 && !c.isNull(n)) name = c.getString(n);
                int sz = c.getColumnIndex(OpenableColumns.SIZE);
                if (sz >= 0 && !c.isNull(sz)) size = c.getLong(sz);
            }
        } catch (Exception ignored) { }
        if (size > MAX_FILE) {
            js("window.onNativeFileError&&window.onNativeFileError('big')");
            return;
        }
        final String id = "f" + (++fileSeq);
        js("window.onNativeFileStart&&window.onNativeFileStart(" + JSONObject.quote(id) + ","
                + JSONObject.quote(name) + "," + JSONObject.quote(mime == null ? "application/octet-stream" : mime) + "," + size + ")");
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new Exception("null stream");
            byte[] buf = new byte[150000];
            long total = 0;
            while (true) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
                if (off == 0) break;
                total += off;
                if (total > MAX_FILE) { js("window.onNativeFileError&&window.onNativeFileError('big')"); return; }
                String b64 = Base64.encodeToString(buf, 0, off, Base64.NO_WRAP);
                js("window.onNativeFileChunk&&window.onNativeFileChunk(" + JSONObject.quote(id) + "," + JSONObject.quote(b64) + ")");
                if (off < buf.length) break;
            }
            js("window.onNativeFileEnd&&window.onNativeFileEnd(" + JSONObject.quote(id) + ")");
        } catch (Exception e) {
            js("window.onNativeFileError&&window.onNativeFileError('read')");
        }
    }

    public class Bridge {
        @JavascriptInterface public void openExternalUrl(final String url) {
            runOnUiThread(() -> handleUrl(url));
        }
        @JavascriptInterface public boolean openApp(final String appName) {
            return launchInstalledApp(appName);
        }
        @JavascriptInterface public boolean openAppByName(final String appName) {
            return launchInstalledApp(appName);
        }
        @JavascriptInterface public String getInstalledAppsList() {
            return getInstalledAppsJson();
        }
        @JavascriptInterface public String getDeviceTelemetry() {
            return getDeviceTelemetryJson();
        }
        @JavascriptInterface public boolean hasFullControlPermission() {
            return isAccessibilityEnabled();
        }
        @JavascriptInterface public void requestFullControlPermission() {
            runOnUiThread(() -> openAccessibilitySettingsPage());
        }
        @JavascriptInterface public String readCurrentScreenText() {
            if (JarvisControlService.instance != null) {
                return JarvisControlService.instance.readScreenText();
            }
            return "";
        }
        @JavascriptInterface public void startFloatingHud() {
            runOnUiThread(() -> enableFloatingHudWithPermission());
        }
        @JavascriptInterface public void stopFloatingHud() {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    JarvisControlService.instance.removeFloatingHud();
                }
            });
        }
        @JavascriptInterface public void clickByText(final String text) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    boolean ok = JarvisControlService.instance.clickNodeByText(text);
                    reportActionResult("click_text", ok, text, ok ? "Clicked '" + text + "'" : "Screen par '" + text + "' nahi mila");
                } else {
                    reportActionResult("click_text", false, text, "Accessibility service ON nahi hai");
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void clickOnText(final String text) {
            clickByText(text);
        }
        @JavascriptInterface public void clickAt(final float x, final float y) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    boolean ok = JarvisControlService.instance.performTap(x, y);
                    reportActionResult("tap", ok, x + "," + y, ok ? "Tap executed" : "Tap failed");
                } else {
                    reportActionResult("tap", false, x + "," + y, "Accessibility service ON nahi hai");
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void scrollScreen(final String direction) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    boolean ok = JarvisControlService.instance.performScroll(direction);
                    reportActionResult("scroll", ok, direction, ok ? "Scrolled " + direction : "Scroll failed");
                } else {
                    reportActionResult("scroll", false, direction, "Accessibility service ON nahi hai");
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void performScroll(final String direction) {
            scrollScreen(direction);
        }
        @JavascriptInterface public void typeText(final String text) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    boolean ok = JarvisControlService.instance.inputTextToFocusedField(text);
                    reportActionResult("type_text", ok, text, ok ? "Text typed" : "Focused input field nahi mila");
                } else {
                    reportActionResult("type_text", false, text, "Accessibility service ON nahi hai");
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void typeTextInFocused(final String text) {
            typeText(text);
        }
        @JavascriptInterface public void globalAction(final String actionName) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    boolean ok = JarvisControlService.instance.runGlobalCommand(actionName);
                    reportActionResult("global_action", ok, actionName, ok ? "Executed " + actionName : "Global action unsupported/failed");
                } else {
                    reportActionResult("global_action", false, actionName, "Accessibility service ON nahi hai");
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void performGlobalActionByName(final String actionName) {
            globalAction(actionName);
        }
        @JavascriptInterface public void setVolumePercent(final int percent) {
            runOnUiThread(() -> setExactVolumePercent(percent));
        }
        @JavascriptInterface public String getFullDiagnostics() {
            return getFullDiagnosticsJson();
        }
        @JavascriptInterface public String getLastClipboardText() {
            return lastClipboardText == null ? "" : lastClipboardText;
        }
        @JavascriptInterface public void copySummaryToClipboard(final String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("JARVIS_SUMMARY", text));
                        reportActionResult("copy_clipboard", true, "Clipboard", "Summary clipboard mein copy kar di hai");
                    }
                } catch (Exception e) {
                    reportActionResult("copy_clipboard", false, "Clipboard", "Copy failed");
                }
            });
        }
        @JavascriptInterface public void setVolume(final String mode) {
            runOnUiThread(() -> adjustSystemVolume(mode));
        }
        @JavascriptInterface public void setVolumeMode(final String mode) {
            setVolume(mode);
        }
        @JavascriptInterface public void copyText(final String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("JARVIS", text));
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void playBeep() {
            runOnUiThread(() -> playWakeBeep());
        }
        @JavascriptInterface public void sendWhatsApp(final String recipient, final String text) {
            runOnUiThread(() -> executeWhatsAppSend(recipient, text));
        }
                @JavascriptInterface public void makeCall(final String target) {
            runOnUiThread(() -> executeCall(target));
        }
        @JavascriptInterface public void setReminder(final String label, final int minutes) {
            runOnUiThread(() -> scheduleSmartReminder(label, minutes));
        }
                @JavascriptInterface public void setAlarm(final String timeStr) {
            runOnUiThread(() -> executeAlarm(timeStr));
        }
        @JavascriptInterface public void toggleFlashlight(final boolean turnOn) {
            runOnUiThread(() -> executeFlashlight(turnOn));
        }
        @JavascriptInterface public void requestCameraPermission() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) permResult("camera", true);
                else requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
            });
        }
        @JavascriptInterface public void requestMicrophonePermission() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) permResult("microphone", true);
                else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            });
        }
        @JavascriptInterface public void startVoiceInput(final String lang) {
            runOnUiThread(() -> startStt(lang, false));
        }
        @JavascriptInterface public void startWakeWord() {
            runOnUiThread(() -> startStt(pendingLang, true));
        }
        @JavascriptInterface public void stopWakeWord() {
            runOnUiThread(() -> { wakeModeActive = false; destroySttNow(); });
        }
        @JavascriptInterface public void stopVoiceInput() {
            runOnUiThread(() -> { wakeModeActive = false; destroySttNow(); });
        }
        @JavascriptInterface public void stopSpeaking() {
            runOnUiThread(() -> stopTtsNow());
        }
        @JavascriptInterface public void setVoiceProfile(final String preset, final float pitch, final float rate) {
            runOnUiThread(() -> {
                ttsPitch = Math.max(0.5f, Math.min(2.0f, pitch));
                ttsRate = Math.max(0.5f, Math.min(2.0f, rate));
                if (tts != null) {
                    tts.setPitch(ttsPitch);
                    tts.setSpeechRate(ttsRate);
                }
            });
        }
        @JavascriptInterface public void setPitch(final float pitch) {
            runOnUiThread(() -> {
                ttsPitch = Math.max(0.5f, Math.min(2.0f, pitch));
                if (tts != null) tts.setPitch(ttsPitch);
            });
        }
        @JavascriptInterface public void setSpeechRate(final float rate) {
            runOnUiThread(() -> {
                ttsRate = Math.max(0.5f, Math.min(2.0f, rate));
                if (tts != null) tts.setSpeechRate(ttsRate);
            });
        }
        @JavascriptInterface public void speak(final String text, final String lang) {
            runOnUiThread(() -> {
                if (!ttsReady) { js("window.onNativeSpeechFinished&&window.onNativeSpeechFinished()"); return; }
                wakeModeActive = false;
                destroySttNow();
                int r = tts.setLanguage("en-IN".equals(lang) ? new Locale("en", "IN") : new Locale("hi", "IN"));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.getDefault());
                tts.setPitch(ttsPitch);
                tts.setSpeechRate(ttsRate);
                String t = text == null ? "" : text;
                if (t.length() > 3900) t = t.substring(0, 3900);
                tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime());
            });
        }
        @JavascriptInterface public void setMuted(final boolean muted) {
            runOnUiThread(() -> { if (muted) stopTtsNow(); });
        }
        @JavascriptInterface public void pickFile(final String kind) {
            runOnUiThread(() -> {
                wakeModeActive = false;
                destroySttNow();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                if ("gallery".equals(kind)) {
                    i.setType("image/*");
                } else {
                    i.setType("*/*");
                }
                try {
                    startActivityForResult(i, REQ_PICK);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    js("window.onNativeFileError&&window.onNativeFileError('open')");
                }
            });
        }
        @JavascriptInterface public void openAppSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))));
        }
        @JavascriptInterface public void downloadApk() {
            runOnUiThread(() -> handleUrl("https://github.com/vishal1604422-del/JARVIS-AI-ASSISTANT/releases/download/latest/JARVIS.apk"));
        }
        @JavascriptInterface public void openCamera() {
            runOnUiThread(() -> {
                try {
                    Intent camIntent = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
                    startActivity(camIntent);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Camera open nahi ho paya", Toast.LENGTH_SHORT).show();
                }
            });
        }
        @JavascriptInterface public void setCustomAlias(final String aliasKey, final String targetValue) {
            runOnUiThread(() -> {
                saveCustomAlias(aliasKey, targetValue);
                Toast.makeText(MainActivity.this, "Alias saved: " + aliasKey + " -> " + targetValue, Toast.LENGTH_SHORT).show();
            });
        }
        @JavascriptInterface public String getCustomAlias(final String aliasKey) {
            return resolveAliasTarget(aliasKey, "");
        }
        @JavascriptInterface public void startBackgroundWake() {
            runOnUiThread(() -> startBackgroundWakeService());
        }
        @JavascriptInterface public void stopBackgroundWake() {
            runOnUiThread(() -> stopBackgroundWakeService());
        }
        @JavascriptInterface public void captureScreenForVision() {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    JarvisControlService.instance.captureScreenToBase64(dataUrl ->
                        js("window.onNativeScreenCaptured&&window.onNativeScreenCaptured(" + JSONObject.quote(dataUrl == null ? "" : dataUrl) + ")")
                    );
                } else {
                    js("window.onNativeScreenCaptured&&window.onNativeScreenCaptured('')");
                }
            });
        }
        @JavascriptInterface public void toggleFullscreen() {
            runOnUiThread(() -> {
                fullscreen = !fullscreen;
                applyFullscreen();
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CHOOSER) {
            if (chooserCb == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    ClipData clip = data.getClipData();
                    results = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) results[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            chooserCb.onReceiveValue(results);
            chooserCb = null;
        } else if (requestCode == REQ_PICK && resultCode == Activity.RESULT_OK && data != null) {
            final ArrayList<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                ClipData clip = data.getClipData();
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            new Thread(() -> { for (Uri u : uris) sendFile(u); }).start();
        } else if (requestCode == REQ_OVERLAY) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                if (JarvisControlService.instance != null) {
                    JarvisControlService.instance.showFloatingHud();
                    Toast.makeText(this, "Floating Mini-HUD Active", Toast.LENGTH_SHORT).show();
                }
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0;
        for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) { granted = false; break; }
        if (requestCode == REQ_WEB_PERM && pendingWeb != null) {
            if (granted) pendingWeb.grant(pendingWeb.getResources()); else pendingWeb.deny();
            pendingWeb = null;
        } else if (requestCode == REQ_CAM) {
            permResult("camera", granted);
        } else if (requestCode == REQ_MIC) {
            permResult("microphone", granted);
        } else if (requestCode == REQ_STT) {
            if (granted) startStt(pendingLang, wakeModeActive);
            else js("window.onNativeSpeechError&&window.onNativeSpeechError('perm')");
        } else if (requestCode == REQ_CONTACTS && pendingCallTarget != null) {
            String t = pendingCallTarget;
            pendingCallTarget = null;
            if (granted) {
                executeCall(t);
            } else {
                reportActionResult("call", false, t, "Contacts permission nahi mili");
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        wakeModeActive = false;
        destroySttNow();
        stopTtsNow();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        wakeModeActive = false;
        destroySttNow();
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) { }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && torchCallback != null) {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cm != null) cm.unregisterTorchCallback(torchCallback);
            }
        } catch (Exception ignored) { }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && clipListener != null) cm.removePrimaryClipChangedListener(clipListener);
        } catch (Exception ignored) { }
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
