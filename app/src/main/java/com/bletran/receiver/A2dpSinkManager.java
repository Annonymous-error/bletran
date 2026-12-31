package com.bletran.receiver;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Configures Android 7.1 A2DP Sink profile via the bundled OMS overlay and root properties.
 */
public final class A2dpSinkManager {

    public static final String OVERLAY_PACKAGE = "com.bletran.a2dpsink.overlay";
    private static final String OVERLAY_ASSET = "a2dp_sink_overlay.apk";
    private static final String PROP_A2DP_SINK = "persist.service.bt.a2dp.sink";
    private static final String SYS_WAKE_LOCK = "/sys/power/wake_lock";
    private static final String SYS_WAKE_UNLOCK = "/sys/power/wake_unlock";
    private static final Object WAKELOCK_FIX_LOCK = new Object();

    public interface Callback {
        void onProgress(String message);
        void onComplete(boolean success, String message);
    }

    private A2dpSinkManager() {
    }

    public static boolean isSinkPropEnabled() {
        return "true".equalsIgnoreCase(RootShell.getProp(PROP_A2DP_SINK));
    }

    public static boolean isOverlayInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(OVERLAY_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static void enableSinkMode(Context context, Callback callback) {
        if (!RootShell.hasRoot()) {
            callback.onComplete(false, "Root access (su) was denied or unavailable.");
            return;
        }

        if (!isOverlayInstalled(context)) {
            callback.onProgress("Installing Bluetooth A2DP Sink overlay...");
            File tempApk = copyOverlayAsset(context);
            if (tempApk == null) {
                callback.onComplete(false, "Failed to extract overlay APK from assets.");
                return;
            }
            String tmpTarget = "/data/local/tmp/bletran_overlay.apk";
            RootShell.Result installRes = RootShell.run(
                    "cp '" + tempApk.getAbsolutePath() + "' " + tmpTarget +
                            " && chmod 644 " + tmpTarget +
                            " && pm install -r " + tmpTarget +
                            " && rm -f " + tmpTarget
            );
            if (!isOverlayInstalled(context)) {
                callback.onComplete(false, "Overlay install failed: " + installRes.stderr + " " + installRes.stdout);
                return;
            }
        }

        callback.onProgress("Enabling A2dpSinkService & AVRCP Controller...");
        RootShell.Result res = RootShell.run(buildEnableSinkScript(context.getPackageName()));
        if (!res.isSuccess()) {
            callback.onComplete(false, "Root configuration failed: " + res.stderr);
            return;
        }

        callback.onProgress("Waiting for A2DP Sink profile to start...");
        sleepQuietly(2500);
        callback.onComplete(true, "Bluetooth A2DP Sink Receiver Mode enabled.");
    }

    public static void restoreNormalMode(Context context, Callback callback) {
        if (!RootShell.hasRoot()) {
            callback.onComplete(false, "Root access (su) was denied or unavailable.");
            return;
        }
        callback.onProgress("Restoring Normal Phone Bluetooth Mode...");
        String pkg = context.getPackageName();
        String script =
                "setprop " + PROP_A2DP_SINK + " false\n" +
                "service call overlay 4 s16 " + OVERLAY_PACKAGE + " i32 0 i32 0 i32 1\n" +
                "service call bluetooth_manager 8 s16 " + pkg + "\n" +
                "sleep 2\n" +
                "service call bluetooth_manager 6 s16 " + pkg;

        RootShell.Result res = RootShell.run(script);
        if (!res.isSuccess()) {
            callback.onComplete(false, "Failed to restore normal mode: " + res.stderr);
            return;
        }
        sleepQuietly(2000);
        callback.onComplete(true, "Restored Normal Bluetooth Source Mode.");
    }

    public static void refreshOverlayAndEnsureBoot(Context context) {
        if (!RootShell.hasRoot()) {
            return;
        }
        RootShell.run(buildEnableSinkScript(context.getPackageName()));
    }

    /**
     * Checks whether sysfs wake_lock nodes are writable by the Bluetooth stack, and if not,
     * grants access and restarts com.android.bluetooth so native 20 ms decode alarms can fire.
     */
    public static void ensureNativeWakelocksReady(Context context) {
        if (areWakelockSysfsWritable() || !isSinkPropEnabled()) {
            return;
        }
        synchronized (WAKELOCK_FIX_LOCK) {
            if (areWakelockSysfsWritable() || !RootShell.hasRoot()) {
                return;
            }
            RootShell.run(buildEnableSinkScript(context.getPackageName()));
        }
    }

    public static boolean areWakelockSysfsWritable() {
        return new File(SYS_WAKE_LOCK).canWrite() && new File(SYS_WAKE_UNLOCK).canWrite();
    }

    private static String buildEnableSinkScript(String pkg) {
        // Android 7.1 bt_osi_alarm drops <3s timers (including btif.media_decode) if
        // /sys/power/wake_lock cannot be opened by UID 1002; restart Bluetooth after chmod.
        return "chmod 0666 " + SYS_WAKE_LOCK + " " + SYS_WAKE_UNLOCK + "\n" +
                "pm enable com.android.bluetooth/.a2dpsink.A2dpSinkService\n" +
                "pm enable com.android.bluetooth/.avrcp.AvrcpControllerService\n" +
                "pm enable com.android.bluetooth/.a2dpsink.mbs.A2dpMediaBrowserService\n" +
                "service call overlay 4 s16 " + OVERLAY_PACKAGE + " i32 1 i32 0 i32 1\n" +
                "setprop " + PROP_A2DP_SINK + " true\n" +
                "service call overlay 8 i32 0\n" +
                "service call bluetooth_manager 8 s16 " + pkg + "\n" +
                "sleep 1\n" +
                "killall com.android.bluetooth >/dev/null 2>&1 || true\n" +
                "sleep 1\n" +
                "service call overlay 8 i32 0\n" +
                "service call bluetooth_manager 6 s16 " + pkg;
    }

    private static File copyOverlayAsset(Context context) {
        File outFile = new File(context.getFilesDir(), OVERLAY_ASSET);
        try (InputStream in = context.getAssets().open(OVERLAY_ASSET);
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return outFile;
        } catch (IOException e) {
            return null;
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
