package com.lohs.hotspot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;

/**
 * 前台服务：保证应用进程存活（Reservation 不因进程回收而失效），并显示常驻通知。
 */
public class HotspotService extends Service implements HotspotManager.Listener {

    public static final String ACTION_START = "com.lohs.hotspot.action.START";
    public static final String ACTION_STOP = "com.lohs.hotspot.action.STOP";
    public static final String EXTRA_PREFER_5GHZ = "prefer_5ghz";
    public static final String EXTRA_SSID = "custom_ssid";
    public static final String EXTRA_PASSWORD = "custom_password";

    private static final String CHANNEL_ID = "hotspot_status";
    private static final int NOTIFICATION_ID = 1001;

    private HotspotManager manager;
    private boolean foregroundStarted;

    @Override
    public void onCreate() {
        super.onCreate();
        manager = HotspotManager.get(this);
        manager.addListener(this);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            manager.stop();
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }

        HotspotManager.State state = manager.getState();
        if (state.phase == HotspotManager.PHASE_RUNNING) {
            ensureForeground(buildNotification("局域网热点已开启",
                    "网络：" + state.ssid + " · 点击查看密码与二维码"));
            return START_NOT_STICKY;
        }
        if (state.phase == HotspotManager.PHASE_STARTING) {
            ensureForeground(buildNotification("正在开启局域网热点…", "仅本机局域网 · 无广域网出口"));
            return START_NOT_STICKY;
        }

        ensureForeground(buildNotification("正在开启局域网热点…", "仅本机局域网 · 无广域网出口"));
        if (intent == null) {
            manager.start(false);
        } else {
            manager.start(intent.getBooleanExtra(EXTRA_PREFER_5GHZ, false),
                    intent.getStringExtra(EXTRA_SSID),
                    intent.getStringExtra(EXTRA_PASSWORD));
        }
        return START_NOT_STICKY;
    }

    private void ensureForeground(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foregroundStarted = true;
        } catch (Throwable t) {
            // 例如系统禁止启动前台服务：让热点状态回到错误提示
            foregroundStarted = false;
            manager.stop();
            manager.notifyForegroundStartFailed();
            stopSelf();
        }
    }

    private void stopForegroundCompat() {
        if (foregroundStarted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            foregroundStarted = false;
        }
    }

    @Override
    public void onHotspotStateChanged(HotspotManager.State state) {
        switch (state.phase) {
            case HotspotManager.PHASE_STARTING:
                if (foregroundStarted) {
                    updateNotification(buildNotification("正在开启局域网热点…",
                            "仅本机局域网 · 无广域网出口"));
                }
                break;
            case HotspotManager.PHASE_RUNNING:
                if (foregroundStarted) {
                    updateNotification(buildNotification("局域网热点已开启",
                            "网络：" + state.ssid + " · 点击查看密码与二维码"));
                }
                break;
            case HotspotManager.PHASE_ERROR:
            case HotspotManager.PHASE_IDLE:
            default:
                stopForegroundCompat();
                stopSelf();
                break;
        }
    }

    private void updateNotification(Notification notification) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, notification);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "热点状态", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("显示局域网热点的运行状态");
            channel.setShowBadge(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String title, String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 1, openIntent, pendingFlags);

        Intent stopIntent = new Intent(this, HotspotService.class).setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this, 2, stopIntent, pendingFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_stat_hotspot)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_hotspot),
                        "关闭热点", stopPendingIntent).build());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    @Override
    public void onDestroy() {
        if (manager != null) {
            manager.removeListener(this);
        }
        stopForegroundCompat();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}