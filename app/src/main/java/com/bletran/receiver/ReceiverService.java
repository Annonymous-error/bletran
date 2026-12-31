package com.bletran.receiver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.List;

/**
 * Foreground service that keeps the Galaxy On7 awake and discoverable while acting as a Bluetooth receiver.
 */
public class ReceiverService extends Service {

    public static final String ACTION_START = "com.bletran.receiver.action.START";
    public static final String ACTION_STOP = "com.bletran.receiver.action.STOP";
    public static final String ACTION_DISCOVERABLE = "com.bletran.receiver.action.DISCOVERABLE";

    private static final String CHANNEL_ID = "woofer_receiver_channel";
    private static final int NOTIFICATION_ID = 1001;

    private PowerManager.WakeLock wakeLock;
    private BluetoothSinkHelper sinkHelper;

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_ON) {
                    sinkHelper.bind(ReceiverService.this, (s, a) -> updateNotification());
                    ensureDiscoverableIfNeeded();
                }
            }
            updateNotification();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        sinkHelper = new BluetoothSinkHelper();

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED);
        filter.addAction(BluetoothSinkHelper.ACTION_SINK_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothSinkHelper.ACTION_SINK_PLAYING_STATE_CHANGED);
        registerReceiver(btReceiver, filter);

        sinkHelper.bind(this, (s, a) -> updateNotification());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            releaseWakeLock();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_DISCOVERABLE.equals(action)) {
            sinkHelper.setAlwaysDiscoverable(true);
        }

        boolean keepAwake = getSharedPreferences("prefs", MODE_PRIVATE).getBoolean("keep_awake", true);
        if (keepAwake) {
            acquireWakeLock();
        } else {
            releaseWakeLock();
        }

        startForeground(NOTIFICATION_ID, buildNotification("Ready for Bluetooth audio"));
        if (ACTION_START.equals(action) && !A2dpSinkManager.areWakelockSysfsWritable()) {
            new Thread(() -> A2dpSinkManager.ensureNativeWakelocksReady(getApplicationContext())).start();
        }
        if (ACTION_DISCOVERABLE.equals(action) || ACTION_START.equals(action)) {
            ensureDiscoverableIfNeeded();
        }
        updateNotification();
        return START_STICKY;
    }

    private void ensureDiscoverableIfNeeded() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && adapter.isEnabled()
                && adapter.getScanMode() != BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
            sinkHelper.setAlwaysDiscoverable(true);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(btReceiver);
        } catch (Exception ignored) {
        }
        sinkHelper.unbind();
        releaseWakeLock();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BleTran:WooferWakeLock");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire();
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void updateNotification() {
        String status = computeStatusText();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(status));
        }
    }

    private String computeStatusText() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            return "Bluetooth is OFF";
        }
        List<BluetoothDevice> connected = sinkHelper.getConnectedDevices();
        if (!connected.isEmpty()) {
            BluetoothDevice dev = connected.get(0);
            String name = dev.getName() != null ? dev.getName() : dev.getAddress();
            boolean playing = sinkHelper.isPlaying(dev);
            return (playing ? "Streaming from " : "Connected: ") + name;
        }
        if (adapter.getScanMode() == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
            return "Discoverable as \"" + adapter.getName() + "\"";
        }
        return "Waiting for device (" + adapter.getName() + ")";
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stopIntent = new Intent(this, ReceiverService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        Intent discIntent = new Intent(this, ReceiverService.class);
        discIntent.setAction(ACTION_DISCOVERABLE);
        PendingIntent discPending = PendingIntent.getService(
                this, 2, discIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Woofer BT Receiver")
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_menu_search, "Discoverable", discPending)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Woofer Bluetooth Receiver", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        }
    }
}
