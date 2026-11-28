
package com.jarvis.ai;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.webkit.JavascriptInterface;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;
import java.util.Locale;

public class MainActivity extends Activity {

    private WebView webView;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                tts.setLanguage(new Locale("hi", "IN"));
            }
        });

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        webView.addJavascriptInterface(new JarvisBridge(), "Android");

        webView.setWebViewClient(new WebViewClient());

        webView.loadUrl(
            "https://vishal1604422-del.github.io/JARVIS-AI-ASSISTANT/"
        );
    }

    public class JarvisBridge {

        @JavascriptInterface
        public void speak(String message, String language) {
            runOnUiThread(() -> {
                if (!ttsReady) {
                    Toast.makeText(
                        MainActivity.this,
                        "Voice engine is starting",
                        Toast.LENGTH_SHORT
                    ).show();
                    return;
                }

                Locale locale;

                if ("hindi".equalsIgnoreCase(language)) {
                    locale = new Locale("hi", "IN");
                } else {
                    locale = new Locale("en", "IN");
                }

                int result = tts.setLanguage(locale);

                if (result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED) {

                    tts.speak(
                        message,
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "jarvis-voice"
                    );
                }
            });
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

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }

        if (webView != null) {
            webView.destroy();
        }

        super.onDestroy();
    }
}
