package com.jarvis.ai;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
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

import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
    private boolean ttsReady = false, fullscreen = true, isSttListening = false, wakeModeActive = false;
    private float ttsPitch = 0.85f, ttsRate = 1.0f;
    private String pendingLang = "hi-IN";
    private String pendingCallTarget = null;
    private int fileSeq = 0;
    private int lastAlertedBatteryLevel = -1;
    private String lastClipboardText = "";
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;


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

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("activate_live_voice", false)) {
            mainHandler.postDelayed(() -> js("window.liveOpen&&window.liveOpen()"), 300);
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
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 180);
            mainHandler.postDelayed(tg::release, 250);
        } catch (Exception ignored) { }
    }

    private void stopTtsNow() {
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    private void destroySttNow() {
        isSttListening = false;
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

    // Fixed STT Listener (Eliminates rapid mic on/off loop)
    private void startStt(String lang, boolean isWake) {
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
        stopTtsNow();
        destroySttNow();
        wakeModeActive = isWake;

        long startDelay = isWake ? 900L : 250L;
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (isWake && !wakeModeActive) return;
            try {
                stt = SpeechRecognizer.createSpeechRecognizer(MainActivity.this);
                final String tag = "mix".equals(lang) ? "hi-IN" : lang;
                stt.setRecognitionListener(new RecognitionListener() {
                    @Override public void onResults(Bundle b) {
                        isSttListening = false;
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        String t = (r != null && !r.isEmpty()) ? r.get(0) : "";
                        if (wakeModeActive) {
                            if (containsWakeWord(t)) {
                                js("window.onNativeWakeWord&&window.onNativeWakeWord(" + JSONObject.quote(t) + ")");
                            } else {
                                mainHandler.postDelayed(() -> {
                                    if (wakeModeActive) startStt(pendingLang, true);
                                }, 800);
                            }
                        } else {
                            js("window.onNativeSpeechResult&&window.onNativeSpeechResult(" + JSONObject.quote(t) + ")");
                        }
                    }
                    @Override public void onError(int e) {
                        isSttListening = false;
                        if (e == SpeechRecognizer.ERROR_NO_MATCH
                                || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                                || e == SpeechRecognizer.ERROR_CLIENT
                                || e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                                || e == 11) {
                            if (wakeModeActive) {
                                mainHandler.postDelayed(() -> {
                                    if (wakeModeActive) startStt(pendingLang, true);
                                }, 1200);
                            } else {
                                js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                            }
                        } else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            js("window.onNativeSpeechError&&window.onNativeSpeechError('perm')");
                        } else {
                            if (wakeModeActive) {
                                mainHandler.postDelayed(() -> {
                                    if (wakeModeActive) startStt(pendingLang, true);
                                }, 1500);
                            } else {
                                js("window.onNativeSpeechError&&window.onNativeSpeechError('code" + e + "')");
                            }
                        }
                    }
                    @Override public void onReadyForSpeech(Bundle p) { isSttListening = true; }
                    @Override public void onBeginningOfSpeech() { }
                    @Override public void onRmsChanged(float v) { }
                    @Override public void onBufferReceived(byte[] b) { }
                    @Override public void onEndOfSpeech() { isSttListening = false; }
                    @Override public void onPartialResults(Bundle b) { }
                    @Override public void onEvent(int t, Bundle b) { }
                });
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag);
                i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
                i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                isSttListening = true;
                stt.startListening(i);
            } catch (Exception ex) {
                isSttListening = false;
                if (wakeModeActive) {
                    mainHandler.postDelayed(() -> {
                        if (wakeModeActive) startStt(pendingLang, true);
                    }, 1200);
                } else {
                    js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                }
            }
        }, startDelay);
    }

    // --- Full Phone Automation & Accessibility Helpers ---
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

    private void launchInstalledApp(String appName) {
        if (appName == null || appName.trim().isEmpty()) return;
        String query = resolveAliasTarget(appName, appName).toLowerCase(Locale.ROOT).trim();

        // Quick aliases for common Indian apps
        if (query.equals("youtube") || query.equals("yt")) {
            Intent yt = getPackageManager().getLaunchIntentForPackage("com.google.android.youtube");
            if (yt != null) {
                yt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(yt);
                return;
            }
        } else if (query.equals("whatsapp") || query.equals("wa")) {
            Intent wa = getPackageManager().getLaunchIntentForPackage("com.whatsapp");
            if (wa != null) {
                wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(wa);
                return;
            }
        }

        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
        for (ApplicationInfo app : apps) {
            String label = pm.getApplicationLabel(app).toString().toLowerCase(Locale.ROOT);
            if (label.contains(query) || app.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                Intent launch = pm.getLaunchIntentForPackage(app.packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    return;
                }
            }
        }
        Toast.makeText(this, "App '" + appName + "' nahi mila", Toast.LENGTH_SHORT).show();
    }

    private void adjustSystemVolume(String mode) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        String m = mode == null ? "" : mode.toLowerCase(Locale.ROOT);
        if (m.contains("up") || m.contains("badha") || m.contains("full") || m.contains("max")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
        } else if (m.contains("down") || m.contains("kam") || m.contains("ghata")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        } else if (m.contains("mute") || m.contains("silent") || m.contains("band")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
        } else if (m.contains("unmute") || m.contains("on")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
        }
    }

    private String lookupContactNumber(String nameQuery) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        try (Cursor c = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                new String[]{"%" + nameQuery + "%"},
                null)) {
            if (c != null && c.moveToFirst()) {
                return c.getString(1);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private void executeCall(String target) {
        if (target == null || target.trim().isEmpty()) return;
        String cleanTarget = resolveAliasTarget(target, target).trim();
        String phone = cleanTarget.replaceAll("[^+0-9]", "");
        if (phone.length() < 3) {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                pendingCallTarget = cleanTarget;
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE}, REQ_CONTACTS);
                return;
            }
            String found = lookupContactNumber(cleanTarget);
            if (found != null) {
                phone = found.replaceAll("[^+0-9]", "");
            } else {
                Intent dialSearch = new Intent(Intent.ACTION_DIAL);
                startActivity(dialSearch);
                Toast.makeText(this, "Contact '" + cleanTarget + "' nahi mila, dialer khol diya", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        try {
            Uri uri = Uri.parse("tel:" + phone);
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                startActivity(new Intent(Intent.ACTION_CALL, uri));
            } else {
                startActivity(new Intent(Intent.ACTION_DIAL, uri));
            }
        } catch (Exception e) {
            Toast.makeText(this, "Call start nahi ho payi", Toast.LENGTH_SHORT).show();
        }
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
            startActivity(alarm);
        } catch (Exception e) {
            Toast.makeText(this, "Alarm app open nahi ho paya", Toast.LENGTH_SHORT).show();
        }
    }

    private void executeFlashlight(boolean turnOn) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cm != null) {
                    for (String id : cm.getCameraIdList()) {
                        Boolean hasFlash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        if (Boolean.TRUE.equals(hasFlash)) {
                            cm.setTorchMode(id, turnOn);
                            Toast.makeText(this, turnOn ? "Flashlight ON" : "Flashlight OFF", Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                Toast.makeText(this, "Flashlight control failed", Toast.LENGTH_SHORT).show();
            }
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
        @JavascriptInterface public void openApp(final String appName) {
            runOnUiThread(() -> launchInstalledApp(appName));
        }
        @JavascriptInterface public void openAppByName(final String appName) {
            runOnUiThread(() -> launchInstalledApp(appName));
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
                    if (!ok) Toast.makeText(MainActivity.this, "Screen par '" + text + "' nahi mila", Toast.LENGTH_SHORT).show();
                } else {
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
                    JarvisControlService.instance.performTap(x, y);
                } else {
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void scrollScreen(final String direction) {
            runOnUiThread(() -> {
                if (JarvisControlService.instance != null) {
                    JarvisControlService.instance.performScroll(direction);
                } else {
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
                    JarvisControlService.instance.inputTextToFocusedField(text);
                } else {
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
                    JarvisControlService.instance.runGlobalCommand(actionName);
                } else {
                    openAccessibilitySettingsPage();
                }
            });
        }
        @JavascriptInterface public void performGlobalActionByName(final String actionName) {
            globalAction(actionName);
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
        @JavascriptInterface public void makeCall(final String target) {
            runOnUiThread(() -> executeCall(target));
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
            executeCall(t);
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
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && clipListener != null) cm.removePrimaryClipChangedListener(clipListener);
        } catch (Exception ignored) { }
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
