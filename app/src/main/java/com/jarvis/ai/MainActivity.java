
package com.jarvis.ai;

import android.app.Activity;
import android.os.Bundle;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.PermissionRequest;
import android.widget.Toast;

public class MainActivity extends Activity {

    private WebView webView;
    private static final int MIC_PERMISSION = 101;
    private static final int FILE_CHOOSER_REQUEST = 102;

    private PermissionRequest pendingRequest;
    private android.webkit.ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        webView.setWebViewClient(new WebViewClient());

        webView.setWebChromeClient(new WebChromeClient() {

            @Override
            public boolean onShowFileChooser(
                WebView view,
                android.webkit.ValueCallback<Uri[]> callback,
                FileChooserParams params
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }

                filePathCallback = callback;

                try {
                    Intent intent = params.createIntent();

                    startActivityForResult(
                        intent,
                        FILE_CHOOSER_REQUEST
                    );

                    return true;

                } catch (Exception e) {
                    filePathCallback = null;

                    Toast.makeText(
                        MainActivity.this,
                        "File picker nahi khul saka",
                        Toast.LENGTH_SHORT
                    ).show();

                    return false;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {

                    boolean needsAudio = false;
                    boolean needsVideo = false;

                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                            needsAudio = true;
                        }
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                            needsVideo = true;
                        }
                    }

                    boolean audioGranted =
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED;

                    boolean cameraGranted =
                        checkSelfPermission(Manifest.permission.CAMERA)
                        == PackageManager.PERMISSION_GRANTED;

                    if ((!needsAudio || audioGranted) &&
                        (!needsVideo || cameraGranted)) {

                        request.grant(request.getResources());

                    } else {
                        pendingRequest = request;

                        java.util.ArrayList<String> permissions =
                            new java.util.ArrayList<>();

                        if (needsAudio && !audioGranted) {
                            permissions.add(Manifest.permission.RECORD_AUDIO);
                        }

                        if (needsVideo && !cameraGranted) {
                            permissions.add(Manifest.permission.CAMERA);
                        }

                        requestPermissions(
                            permissions.toArray(new String[0]),
                            MIC_PERMISSION
                        );
                    }
                });
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                pendingRequest = null;
            }
        });

        webView.loadUrl(
            "https://vishal1604422-del.github.io/JARVIS-AI-ASSISTANT/"
        );
    }

    @Override
    protected void onActivityResult(
        int requestCode,
        int resultCode,
        Intent data
    ) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == FILE_CHOOSER_REQUEST) {

            if (filePathCallback == null) return;

            Uri[] results = null;

            if (resultCode == Activity.RESULT_OK && data != null) {

                if (data.getClipData() != null) {
                    android.content.ClipData clip = data.getClipData();
                    results = new Uri[clip.getItemCount()];

                    for (int i = 0; i < clip.getItemCount(); i++) {
                        results[i] = clip.getItemAt(i).getUri();
                    }

                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }

            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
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

        if (requestCode == MIC_PERMISSION && pendingRequest != null) {

            boolean granted = grantResults.length > 0;

            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    granted = false;
                    break;
                }
            }

            if (granted) {
                pendingRequest.grant(pendingRequest.getResources());
            } else {
                pendingRequest.deny();

                Toast.makeText(
                    this,
                    "Microphone/Camera permission denied",
                    Toast.LENGTH_SHORT
                ).show();
            }

            pendingRequest = null;
        }
    }
}
