package com.jarvis.ai;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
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
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String APP_URL = "https://vishal1604422-del.github.io/JARVIS-AI-ASSISTANT/";
    private static final int REQ_WEB_PERM = 101, REQ_CHOOSER = 102, REQ_PICK = 103;
    private static final int REQ_CAM = 201, REQ_MIC = 202, REQ_STT = 203, REQ_CALL = 204, REQ_CONTACTS = 205;
    private static final long MAX_FILE = 50L * 1024 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView web;
    private PermissionRequest pendingWeb;
    private ValueCallback<Uri[]> chooserCb;
    private SpeechRecognizer stt;
    private TextToSpeech tts;
    private boolean ttsReady = false, fullscreen = true, isSttListening = false, wakeModeActive = false;
    private float ttsPitch = 1.15f, ttsRate = 1.0f;
    private String pendingLang = "hi-IN";
    private String pendingCallTarget = null;
    private int fileSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        );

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

        web.clearCache(true);
        web.loadUrl(APP_URL + "?v=" + System.currentTimeMillis());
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

        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            try {
                stt = SpeechRecognizer.createSpeechRecognizer(MainActivity.this);
                final String tag = "mix".equals(lang) ? "hi-IN" : lang;
                stt.setRecognitionListener(new RecognitionListener() {
                    @Override public void onResults(Bundle b) {
                        isSttListening = false;
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        String t = (r != null && !r.isEmpty()) ? r.get(0) : "";
                        if (wakeModeActive) {
                            js("window.onNativeWakeWord&&window.onNativeWakeWord(" + JSONObject.quote(t) + ")");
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
                                js("window.onNativeWakeWord&&window.onNativeWakeWord('')");
                            } else {
                                js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                            }
                        } else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            js("window.onNativeSpeechError&&window.onNativeSpeechError('perm')");
                        } else {
                            js("window.onNativeSpeechError&&window.onNativeSpeechError('code" + e + "')");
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
                    js("window.onNativeWakeWord&&window.onNativeWakeWord('')");
                } else {
                    js("window.onNativeSpeechResult&&window.onNativeSpeechResult('')");
                }
            }
        }, 200);
    }

    // --- Real Phone Automation Helpers ---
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
        String cleanTarget = target.trim();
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
                // Open Contacts / Dialer search so user can pick directly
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
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
