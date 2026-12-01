package com.jarvis.ai;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class UpdateCheckReceiver extends BroadcastReceiver {

    private static final String VERSION_URL =
        "https://raw.githubusercontent.com/vishal1604422-del/JARVIS-AI-ASSISTANT/main/version.json";

    private static final String CHANNEL_ID = "jarvis_updates";
    private static final int NOTIFICATION_ID = 2201;

    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();

        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            schedule(app);
        }

        checkNow(app, goAsync());
    }

    public static void schedule(Context context) {
        AlarmManager am = (AlarmManager)
            context.getSystemService(Context.ALARM_SERVICE);

        Intent i = new Intent(context, UpdateCheckReceiver.class);

        PendingIntent pi = PendingIntent.getBroadcast(
            context, 4401, i,
            PendingIntent.FLAG_UPDATE_CURRENT |
            PendingIntent.FLAG_IMMUTABLE
        );

        if (am != null) {
            long interval = 30L * 60L * 1000L;

            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 60L * 1000L,
                interval,
                pi
            );
        }
    }

    public static void checkNow(Context context) {
        checkNow(context, null);
    }

    private static void checkNow(
        Context context,
        PendingResult pendingResult
    ) {
        new Thread(() -> {
            HttpURLConnection c = null;

            try {
                c = (HttpURLConnection)
                    new URL(VERSION_URL + "?t=" +
                    System.currentTimeMillis()).openConnection();

                c.setConnectTimeout(12000);
                c.setReadTimeout(12000);
                c.setUseCaches(false);
                c.setRequestProperty("Cache-Control", "no-cache");

                if (c.getResponseCode() != 200) return;

                StringBuilder body = new StringBuilder();

                try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(
                        c.getInputStream(), "UTF-8"
                    ))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        body.append(line);
                    }
                }

                JSONObject json =
                    new JSONObject(body.toString());

                String latest = json.optString("version", "");

                String apk = json.optString(
                    "apk",
                    "https://github.com/vishal1604422-del/JARVIS-AI-ASSISTANT/releases/download/latest/JARVIS.apk"
                );

                String notes = json.optString(
                    "notes",
                    "नया JARVIS वर्जन उपलब्ध है।"
                );

                PackageInfo pi = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);

                String installed = pi.versionName == null
                    ? "1.0.0" : pi.versionName;

                if (!latest.isEmpty() &&
                    compare(latest, installed) > 0) {

                    postNotification(context, latest, notes, apk);
                }

            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();

                if (pendingResult != null) {
                    pendingResult.finish();
                }
            }

        }, "JarvisUpdateCheck").start();
    }

    private static int compare(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");

        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parse(x[i]) : 0;
            int q = i < y.length ? parse(y[i]) : 0;

            if (p > q) return 1;
            if (p < q) return -1;
        }

        return 0;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(
                s.replaceAll("[^0-9].*$", "")
            );
        } catch (Exception e) {
            return 0;
        }
    }

    private static void postNotification(
        Context context,
        String version,
        String notes,
        String apk
    ) {
        NotificationManager nm =
            (NotificationManager) context.getSystemService(
                Context.NOTIFICATION_SERVICE
            );

        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                new NotificationChannel(
                    CHANNEL_ID,
                    "JARVIS Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            );
        }

        Intent open = new Intent(context, MainActivity.class);

        open.setFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_ACTIVITY_CLEAR_TOP
        );

        open.putExtra("jarvis_update_apk", apk);

        PendingIntent pi = PendingIntent.getActivity(
            context,
            2202,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT |
            PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder b =
            Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);

        b.setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(
                "JARVIS का नया अपडेट उपलब्ध है · v" + version
            )
            .setContentText(notes)
            .setStyle(
                new Notification.BigTextStyle().bigText(
                    notes + "\nऐप खोलकर अपडेट डाउनलोड करें।"
                )
            )
            .setContentIntent(pi)
            .setAutoCancel(true);

        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_DEFAULT);
        }

        if (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED) {

            nm.notify(NOTIFICATION_ID, b.build());
        }
    }
}
