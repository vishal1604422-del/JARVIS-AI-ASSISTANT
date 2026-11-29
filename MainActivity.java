
package com.jarvis.ai;

import android.app.Activity;
import android.os.Bundle;
import android.Manifest;
import android.content.pm.PackageManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.PermissionRequest;
import android.webkit.WebResourceRequest;
import android.webkit.GeolocationPermissions;
import android.widget.Toast;

import android.content.Context;

public class MainActivity extends Activity {

    private WebView webView;
    private static final int MIC_PERMISSION = 101;
    private PermissionRequest pendingRequest;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        webView.setWebViewClient(new WebViewClient());

        webView.setWebChromeClient(new WebChromeClient() {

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
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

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
