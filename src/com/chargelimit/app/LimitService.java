package com.chargelimit.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/** Keeps the limit running in the background and warns when charging cannot be stopped. */
public final class LimitService extends Service {
    private static final String CHANNEL_STATUS = "status";
    private static final String CHANNEL_ALERT = "alert";
    private static final int ID_STATUS = 1;
    private static final int ID_ALERT = 2;
    private static final long WAKE_TIMEOUT_MS = 20 * 60_000;
    /** Connecting to Shizuku takes a moment, so a short problem is not worth an alert. */
    private static final long ALERT_DELAY_MS = 20_000;

    private final Runnable listener = this::update;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private ControlLink link;
    private NotificationManager notifications;
    private PowerManager.WakeLock wakeLock;
    private int level = -1;
    private boolean plugged;
    private boolean alerted;
    private long problemSince;
    private String shownText;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            link.refresh();
        }
    };

    static void start(Context context) {
        context.startForegroundService(new Intent(context, LimitService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, LimitService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        link = ControlLink.get(this);
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL_STATUS, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL_ALERT, getString(R.string.channel_alert), NotificationManager.IMPORTANCE_HIGH));
        wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chargelimit:charging");
        wakeLock.setReferenceCounted(false);
        showForeground();
        link.addListener(listener);
        link.start();
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        showForeground();
        if (!prefs.enabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        unregisterReceiver(batteryReceiver);
        link.removeListener(listener);
        handler.removeCallbacksAndMessages(null);
        wakeLock.release();
        notifications.cancel(ID_ALERT);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private void showForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(ID_STATUS, statusNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(ID_STATUS, statusNotification());
        }
    }

    private void update() {
        Bundle status = link.status();
        boolean ready = link.state() == ControlLink.State.READY;
        boolean holding = status.getBoolean(ControlService.KEY_HOLDING);
        boolean fullOnce = status.getBoolean(ControlService.KEY_FULL_ONCE);

        int limit = prefs.limit();
        // The phone may sleep while charging, and a sleeping phone would overshoot the limit.
        if (plugged && !holding && !fullOnce && level < limit) wakeLock.acquire(WAKE_TIMEOUT_MS);
        else wakeLock.release();

        boolean cannotStop = !ready || status.getBoolean(ControlService.KEY_INEFFECTIVE)
                || status.getBoolean(ControlService.KEY_WRITE_FAILED);
        // At exactly the limit the system's own protection may still be holding the level.
        boolean problem = plugged && !fullOnce && limit < ChargePolicy.MAX_LIMIT && level > limit && cannotStop;
        long now = SystemClock.elapsedRealtime();
        if (!problem) {
            problemSince = 0;
            if (alerted) notifications.cancel(ID_ALERT);
            alerted = false;
        } else if (problemSince == 0) {
            problemSince = now;
            handler.postDelayed(listener, ALERT_DELAY_MS);
        } else if (!alerted && now - problemSince >= ALERT_DELAY_MS) {
            alerted = true;
            notifications.notify(ID_ALERT, alertNotification(ready));
        }
        String text = limit + statusText();
        if (!text.equals(shownText)) {
            shownText = text;
            notifications.notify(ID_STATUS, statusNotification());
        }
    }

    private String statusText() {
        if (link.state() != ControlLink.State.READY) return getString(R.string.notify_no_shizuku);
        if (link.status().getBoolean(ControlService.KEY_FULL_ONCE)) return getString(R.string.notify_full_once);
        if (link.status().getBoolean(ControlService.KEY_HOLDING)) return getString(R.string.state_holding, prefs.limit());
        return prefs.limit() >= ChargePolicy.MAX_LIMIT ? getString(R.string.limit_off)
                : getString(R.string.notify_waiting, prefs.limit());
    }

    private Notification statusNotification() {
        return builder(CHANNEL_STATUS)
                .setContentTitle(getString(R.string.notify_title, prefs.limit()))
                .setContentText(statusText())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private Notification alertNotification(boolean ready) {
        return builder(CHANNEL_ALERT)
                .setContentTitle(getString(R.string.alert_title, level))
                .setContentText(getString(ready ? R.string.alert_ineffective : R.string.alert_no_shizuku))
                .setAutoCancel(true)
                .build();
    }

    private Notification.Builder builder(String channel) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(getColor(R.color.accent))
                .setContentIntent(open);
    }
}
