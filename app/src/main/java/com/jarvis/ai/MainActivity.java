package com.jarvis.ai;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {

    private WebView webView;
    private TextToSpeech tts;

    private boolean ttsReady = false;
    private boolean muted = true;
    private boolean fullscreen = false;

    private SpeechRecognizer speechRecognizer;
    private boolean wakeEnabled = false;
    private boolean voiceListening = false;

    private String speechLanguage = "hi-IN";
    private String pendingPermissionAction = null;

    private PermissionRequest pendingWebPermission;
    private String[] pendingWebResources;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final int PERMISSION_REQUEST = 700;
    private static final int CONTACT_PICKER = 701;
    private static final int FILE_CHOOSER_REQUEST = 702;
    private ValueCallback<Uri[]> filePathCallback;

    private static final String APK_URL =
        "https://github.com/vishal1604422-del/JARVIS-AI-ASSISTANT/releases/download/latest/JARVIS.apk";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        );

        webView = new WebView(this);
        setContentView(webView);

        WebView.setWebContentsDebuggingEnabled(false);

        WebSettings settings = webView.getSettings();

        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);

        webView.addJavascriptInterface(
            new JarvisBridge(),
            "Android"
        );

        webView.setWebViewClient(new WebViewClient() {

            @Override
            public boolean shouldOverrideUrlLoading(
                WebView view,
                WebResourceRequest request
            ) {
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                runJS("if(window.onNativePermission){}");
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {

            @Override
            public boolean onShowFileChooser(
                WebView view,
                ValueCallback<Uri[]> filePath,
                FileChooserParams fileChooserParams
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                }

                filePathCallback = filePath;

                try {
                    Intent intent = fileChooserParams.createIntent();
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                    return true;
                } catch (Exception error) {
                    android.util.Log.e("JARVIS", "File chooser error", error);
                    filePathCallback = null;
                    filePath.onReceiveValue(null);
                    showToast("Gallery या Files नहीं खुल पाए।");
                    return true;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermission(request));
            }

            @Override
            public void onPermissionRequestCanceled(
                PermissionRequest request
            ) {
                if (pendingWebPermission == request) {
                    pendingWebPermission = null;
                    pendingWebResources = null;
                }
            }
        });

        webView.setDownloadListener(
            (url, userAgent, contentDisposition, mimeType, contentLength) -> {
                if (url != null &&
                    (url.endsWith(".apk") || url.contains("/releases/"))) {
                    downloadFile(url);
                }
            }
        );

        initializeTextToSpeech();

        webView.loadUrl(
            "https://vishal1604422-del.github.io/JARVIS-AI-ASSISTANT/"
        );
    }

    /* JAVASCRIPT COMMUNICATION */

    private class JarvisBridge {

        @JavascriptInterface
        public void requestCameraPermission() {
            runOnUiThread(() ->
                requestNativePermission("camera")
            );
        }

        @JavascriptInterface
        public void requestMicrophonePermission() {
            runOnUiThread(() ->
                requestNativePermission("microphone")
            );
        }

        @JavascriptInterface
        public void chooseContacts() {
            runOnUiThread(() ->
                requestNativePermission("contacts")
            );
        }

        @JavascriptInterface
        public void startVoiceInput(String language) {
            runOnUiThread(() -> {
                if (language != null) {
                    speechLanguage = language;
                }
                requestNativePermission("voice");
            });
        }

        @JavascriptInterface
        public void startWakeWord() {
            runOnUiThread(() ->
                requestNativePermission("wake")
            );
        }

        @JavascriptInterface
        public void stopWakeWord() {
            runOnUiThread(() -> {
                wakeEnabled = false;
                stopSpeechRecognizer();

                notifyWakeStatus(
                    false,
                    "Hey Jarvis बंद है।"
                );
            });
        }

        @JavascriptInterface
        public void toggleFullscreen() {
            runOnUiThread(() ->
                setFullscreen(!fullscreen)
            );
        }

        @JavascriptInterface
        public void openAppSettings() {
            runOnUiThread(() -> {
                Intent intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())
                );
                startActivity(intent);
            });
        }

        @JavascriptInterface
        public void downloadApk() {
            runOnUiThread(() ->
                downloadFile(APK_URL)
            );
        }

        @JavascriptInterface
        public void setMuted(boolean value) {
            runOnUiThread(() -> {
                muted = value;

                if (muted && tts != null) {
                    tts.stop();
                }
            });
        }

        @JavascriptInterface
        public void speak(String message, String language) {
            runOnUiThread(() ->
                speakText(message, language)
            );
        }

        @JavascriptInterface
        public void stopSpeaking() {
            runOnUiThread(() -> {
                if (tts != null) {
                    tts.stop();
                }
            });
        }
    }

    /* JAVASCRIPT CALLBACK */

    private void runJS(String javascript) {
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(
                    javascript,
                    null
                );
            }
        });
    }

    private void notifyPermission(
        String name,
        boolean granted,
        String message
    ) {
        try {
            runJS(
                "window.onNativePermission && " +
                "window.onNativePermission(" +
                JSONObject.quote(name) + "," +
                granted + "," +
                JSONObject.quote(message) +
                ");"
            );
        } catch (Exception error) {
            android.util.Log.e("JARVIS", "Permission callback", error);
        }
    }

    private void notifyWakeStatus(
        boolean enabled,
        String message
    ) {
        runJS(
            "window.onNativeWakeStatus && " +
            "window.onNativeWakeStatus(" +
            enabled + "," +
            JSONObject.quote(message) +
            ");"
        );
    }

    private boolean hasPermission(String permission) {
        return checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED;
    }

    /* ANDROID RUNTIME PERMISSIONS */

    private void requestNativePermission(String action) {

        if (pendingPermissionAction != null) {
            showToast("पहली permission request पूरी होने दें।");
            return;
        }

        String[] permissions;

        switch (action) {

            case "camera":
                permissions = new String[]{
                    Manifest.permission.CAMERA
                };
                break;

            case "microphone":
            case "voice":
            case "wake":
                permissions = new String[]{
                    Manifest.permission.RECORD_AUDIO
                };
                break;

            case "contacts":
                permissions = new String[]{
                    Manifest.permission.READ_CONTACTS
                };
                break;

            default:
                return;
        }

        ArrayList<String> missing = new ArrayList<>();

        for (String permission : permissions) {
            if (!hasPermission(permission)) {
                missing.add(permission);
            }
        }

        if (missing.isEmpty()) {
            handlePermissionResult(action, true);
            return;
        }

        pendingPermissionAction = action;

        requestPermissions(
            missing.toArray(new String[0]),
            PERMISSION_REQUEST
        );
    }

    @Override
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] grantResults
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        );

        if (requestCode != PERMISSION_REQUEST) {
            return;
        }

        String action = pendingPermissionAction;
        pendingPermissionAction = null;

        if (action == null) return;

        boolean granted = true;

        for (String permission : permissions) {
            if (!hasPermission(permission)) {
                granted = false;
                break;
            }
        }

        handlePermissionResult(action, granted);

        if ("web".equals(action)) {
            finishWebPermission(granted);
        }
    }

    private void handlePermissionResult(
        String action,
        boolean granted
    ) {

        if ("camera".equals(action)) {
            notifyPermission(
                "camera",
                granted,
                granted
                    ? "कैमरा अनुमति मिल गई।"
                    : "कैमरा अनुमति अस्वीकार हुई।"
            );
        }

        else if ("microphone".equals(action)) {
            notifyPermission(
                "microphone",
                granted,
                granted
                    ? "माइक्रोफोन अनुमति मिल गई।"
                    : "माइक्रोफोन अनुमति अस्वीकार हुई।"
            );
        }

        else if ("contacts".equals(action)) {
            if (granted) {
                openContactPicker();
            } else {
                showToast("Contacts permission नहीं मिली।");
            }
        }

        else if ("voice".equals(action)) {
            if (granted) {
                startSpeechRecognizer(false);
            } else {
                showToast("Microphone permission जरूरी है।");
                sendEmptySpeechResult();
            }
        }

        else if ("wake".equals(action)) {
            if (granted) {
                wakeEnabled = true;
                notifyWakeStatus(
                    true,
                    "Hey Jarvis सुन रहा हूँ..."
                );
                startSpeechRecognizer(true);
            } else {
                wakeEnabled = false;
                notifyWakeStatus(
                    false,
                    "Microphone permission नहीं मिली।"
                );
            }
        }
    }

    /* WEBVIEW CAMERA AND MICROPHONE */

    private void handleWebPermission(PermissionRequest request) {

        Uri origin = Uri.parse(request.getOrigin().toString());

        if (!"https".equalsIgnoreCase(origin.getScheme()) ||
            !"vishal1604422-del.github.io".equalsIgnoreCase(origin.getHost())) {

            request.deny();
            return;
        }

        ArrayList<String> required = new ArrayList<>();

        for (String resource : request.getResources()) {

            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                required.add(Manifest.permission.CAMERA);
            }

            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                required.add(Manifest.permission.RECORD_AUDIO);
            }
        }

        if (required.isEmpty()) {
            request.deny();
            return;
        }

        pendingWebPermission = request;
        pendingWebResources = request.getResources();

        ArrayList<String> missing = new ArrayList<>();

        for (String permission : required) {
            if (!hasPermission(permission)) {
                missing.add(permission);
            }
        }

        if (missing.isEmpty()) {
            finishWebPermission(true);
        } else if (pendingPermissionAction == null) {

            pendingPermissionAction = "web";

            requestPermissions(
                missing.toArray(new String[0]),
                PERMISSION_REQUEST
            );

        } else {
            pendingWebPermission = null;
            pendingWebResources = null;
            request.deny();
        }
    }

    private void finishWebPermission(boolean granted) {

        if (pendingWebPermission == null) return;

        PermissionRequest request = pendingWebPermission;
        String[] resources = pendingWebResources;

        pendingWebPermission = null;
        pendingWebResources = null;

        if (granted && resources != null) {
            request.grant(resources);
        } else {
            request.deny();
        }
    }

    /* CONTACT PICKER */

    private void openContactPicker() {

        try {
            Intent intent = new Intent(
                Intent.ACTION_PICK,
                ContactsContract.Contacts.CONTENT_URI
            );

            startActivityForResult(
                intent,
                CONTACT_PICKER
            );

        } catch (Exception error) {
            showToast("Contact Picker नहीं खुला: " + error.getMessage());
        }
    }

    @Override
    protected void onActivityResult(
        int requestCode,
        int resultCode,
        Intent data
    ) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (filePathCallback != null) {
                Uri[] results = null;
                if (resultCode == RESULT_OK && data != null) {
                    results = WebChromeClient.FileChooserParams.parseResult(
                        resultCode,
                        data
                    );
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }

        if (requestCode == CONTACT_PICKER) {

            if (resultCode == RESULT_OK &&
                data != null &&
                data.getData() != null) {

                readSelectedContact(data.getData());

            } else {
                runJS(
                    "window.onNativeContacts && " +
                    "window.onNativeContacts([]);"
                );
            }
        }
    }

    private void readSelectedContact(Uri contactUri) {

        JSONObject contact = new JSONObject();
        JSONArray names = new JSONArray();
        JSONArray phones = new JSONArray();
        JSONArray emails = new JSONArray();

        Cursor cursor = null;

        try {
            cursor = getContentResolver().query(
                contactUri,
                new String[]{
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.DISPLAY_NAME
                },
                null,
                null,
                null
            );

            if (cursor != null && cursor.moveToFirst()) {

                String id = cursor.getString(0);
                String name = cursor.getString(1);

                if (name != null) names.put(name);

                readContactDetails(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    id,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    phones
                );

                readContactDetails(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                    id,
                    ContactsContract.CommonDataKinds.Email.ADDRESS,
                    emails
                );
            }

            contact.put("name", names);
            contact.put("tel", phones);
            contact.put("email", emails);

            JSONArray results = new JSONArray();
            results.put(contact);

            runJS(
                "window.onNativeContacts && " +
                "window.onNativeContacts(" +
                results.toString() +
                ");"
            );

        } catch (Exception error) {
            android.util.Log.e("JARVIS", "Contact error", error);
            showToast("Contact पढ़ने में समस्या हुई।");

        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void readContactDetails(
        Uri uri,
        String selectionColumn,
        String contactId,
        String valueColumn,
        JSONArray output
    ) {
        Cursor cursor = null;

        try {
            cursor = getContentResolver().query(
                uri,
                new String[]{valueColumn},
                selectionColumn + "=?",
                new String[]{contactId},
                null
            );

            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String value = cursor.getString(0);
                    if (value != null) output.put(value);
                }
            }

        } catch (Exception error) {
            android.util.Log.e("JARVIS", "Contact detail error", error);

        } finally {
            if (cursor != null) cursor.close();
        }
    }

    /* SPEECH RECOGNITION AND WAKE WORD */

    private void startSpeechRecognizer(boolean wakeMode) {

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showToast("इस फोन में Speech Recognition उपलब्ध नहीं है।");

            if (wakeMode) {
                wakeEnabled = false;
                notifyWakeStatus(false, "Speech Recognition उपलब्ध नहीं है।");
            } else {
                sendEmptySpeechResult();
            }

            return;
        }

        stopSpeechRecognizer();

        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

            speechRecognizer.setRecognitionListener(
                new RecognitionListener() {

                    @Override
                    public void onReadyForSpeech(Bundle params) {
                        voiceListening = true;
                    }

                    @Override
                    public void onBeginningOfSpeech() {}

                    @Override
                    public void onRmsChanged(float rmsdB) {}

                    @Override
                    public void onBufferReceived(byte[] buffer) {}

                    @Override
                    public void onEndOfSpeech() {}

                    @Override
                    public void onError(int error) {

                        voiceListening = false;

                        SpeechRecognizer old = speechRecognizer;
                        speechRecognizer = null;

                        if (old != null) old.destroy();

                        if (wakeMode && wakeEnabled) {

                            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                wakeEnabled = false;
                                notifyWakeStatus(
                                    false,
                                    "Microphone permission नहीं मिली।"
                                );
                            } else {
                                scheduleWakeRecognition();
                            }

                        } else if (!wakeMode) {
                            sendEmptySpeechResult();
                        }
                    }

                    @Override
                    public void onResults(Bundle results) {

                        voiceListening = false;

                        ArrayList<String> matches =
                            results.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                            );

                        SpeechRecognizer old = speechRecognizer;
                        speechRecognizer = null;

                        if (old != null) old.destroy();

                        String text = "";

                        if (matches != null && !matches.isEmpty()) {
                            text = matches.get(0);
                        }

                        if (wakeMode) {

                            if (wakeEnabled &&
                                text.toLowerCase(Locale.ROOT).contains("hey jarvis")) {

                                showToast("Hey Jarvis सुन लिया।");

                                runJS(
                                    "window.onNativeWakeWord && " +
                                    "window.onNativeWakeWord();"
                                );

                            } else {
                                scheduleWakeRecognition();
                            }

                        } else {
                            sendSpeechResult(text);
                        }
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {}

                    @Override
                    public void onEvent(int eventType, Bundle params) {}
                }
            );

            Intent intent = new Intent(
                RecognizerIntent.ACTION_RECOGNIZE_SPEECH
            );

            intent.putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            );

            intent.putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                wakeMode ? "en-US" : speechLanguage
            );

            intent.putExtra(
                RecognizerIntent.EXTRA_PARTIAL_RESULTS,
                false
            );

            speechRecognizer.startListening(intent);

        } catch (Exception error) {

            android.util.Log.e("JARVIS", "Speech error", error);

            stopSpeechRecognizer();

            if (wakeMode) {
                scheduleWakeRecognition();
            } else {
                sendEmptySpeechResult();
            }
        }
    }

    private void scheduleWakeRecognition() {

        handler.postDelayed(() -> {

            if (wakeEnabled && !isFinishing()) {
                startSpeechRecognizer(true);
            }

        }, 1200);
    }

    private void stopSpeechRecognizer() {

        handler.removeCallbacksAndMessages(null);
        voiceListening = false;

        if (speechRecognizer != null) {

            try {
                speechRecognizer.stopListening();
                speechRecognizer.cancel();
                speechRecognizer.destroy();

            } catch (Exception error) {
                android.util.Log.w("JARVIS", "Speech stop", error);
            }

            speechRecognizer = null;
        }
    }

    private void sendSpeechResult(String text) {

        runJS(
            "window.onNativeSpeechResult && " +
            "window.onNativeSpeechResult(" +
            JSONObject.quote(text == null ? "" : text) +
            ");"
        );
    }

    private void sendEmptySpeechResult() {
        sendSpeechResult("");
    }

    /* TEXT TO SPEECH */

    private void initializeTextToSpeech() {

        tts = new TextToSpeech(this, status -> {

            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                tts.setLanguage(new Locale("hi", "IN"));
            }
        });
    }

    private void speakText(String message, String language) {

        if (muted) return;

        if (!ttsReady || tts == null) {
            showToast("Voice engine अभी तैयार नहीं है।");
            return;
        }

        Locale locale;

        if ("en-IN".equalsIgnoreCase(language)) {
            locale = new Locale("en", "IN");
        } else {
            locale = new Locale("hi", "IN");
        }

        int result = tts.setLanguage(locale);

        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED) {

            showToast("इस भाषा का Voice Data उपलब्ध नहीं है।");
            return;
        }

        tts.speak(
            message,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "jarvis-voice"
        );
    }

    /* IMMERSIVE FULLSCREEN */

    private void setFullscreen(boolean enabled) {

        fullscreen = enabled;

        if (enabled) {

            int flags =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_FULLSCREEN;

            getWindow().getDecorView().setSystemUiVisibility(flags);

        } else {

            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            );
        }
    }

    /* APK DOWNLOAD */

    private void downloadFile(String url) {

        try {
            if (url == null || !url.startsWith("https://")) {
                throw new Exception("Invalid download URL");
            }

            DownloadManager manager =
                (DownloadManager) getSystemService(
                    Context.DOWNLOAD_SERVICE
                );

            if (manager == null) {
                throw new Exception("Download Manager उपलब्ध नहीं है।");
            }

            DownloadManager.Request request =
                new DownloadManager.Request(Uri.parse(url));

            request.setTitle("JARVIS AI");
            request.setDescription("JARVIS APK डाउनलोड हो रहा है।");

            request.setMimeType(
                "application/vnd.android.package-archive"
            );

            request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            );

            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);

            request.setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                "JARVIS.apk"
            );

            long downloadId = manager.enqueue(request);

            showToast("JARVIS APK डाउनलोड शुरू हो गया।");

            runJS(
                "window.onNativeDownloadResult && " +
                "window.onNativeDownloadResult(true," +
                JSONObject.quote("APK डाउनलोड शुरू हो गया।") +
                ");"
            );

        } catch (Exception error) {

            android.util.Log.e("JARVIS", "Download error", error);

            showToast("डाउनलोड शुरू नहीं हुआ: " + error.getMessage());

            runJS(
                "window.onNativeDownloadResult && " +
                "window.onNativeDownloadResult(false," +
                JSONObject.quote(error.getMessage()) +
                ");"
            );
        }
    }

    /* TOAST */

    private void showToast(String message) {
        runOnUiThread(() ->
            Toast.makeText(
                MainActivity.this,
                message,
                Toast.LENGTH_SHORT
            ).show()
        );
    }

    /* BACK BUTTON */

    @Override
    public void onBackPressed() {

        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    /* CLEANUP */

    @Override
    protected void onDestroy() {

        wakeEnabled = false;
        stopSpeechRecognizer();

        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }

        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }

        if (webView != null) {
            webView.removeJavascriptInterface("Android");
            webView.destroy();
            webView = null;
        }

        super.onDestroy();
    }
}
