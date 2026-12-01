package com.jarvis.ai;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

public class ApkDownloadReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {

        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(
                intent.getAction())) return;

        long id = intent.getLongExtra(
            DownloadManager.EXTRA_DOWNLOAD_ID, -1L
        );

        if (id < 0) return;

        DownloadManager dm = (DownloadManager)
            context.getSystemService(Context.DOWNLOAD_SERVICE);

        if (dm == null) return;

        Uri uri = dm.getUriForDownloadedFile(id);

        if (uri == null) return;

        SharedPreferences prefs =
            context.getSharedPreferences(
                "jarvis_updates", Context.MODE_PRIVATE
            );

        prefs.edit()
            .putLong("pending_apk_download", id)
            .apply();

        if (Build.VERSION.SDK_INT >= 26 &&
            !context.getPackageManager().canRequestPackageInstalls()) {

            Intent settings = new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.getPackageName())
            );

            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(settings);

        } else {

            launchInstaller(context, uri);

            prefs.edit()
                .remove("pending_apk_download")
                .apply();
        }
    }

    static void launchInstaller(Context context, Uri uri) {

        Intent install = new Intent(Intent.ACTION_VIEW);

        install.setDataAndType(
            uri,
            "application/vnd.android.package-archive"
        );

        install.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        );

        context.startActivity(install);
    }
}
