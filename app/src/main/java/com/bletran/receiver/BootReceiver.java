package com.bletran.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Re-applies the A2DP Sink overlay and starts the foreground receiver service after reboot if enabled.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        boolean autoStart = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
                .getBoolean("auto_start_boot", false);
        if (!autoStart) {
            return;
        }

        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                A2dpSinkManager.refreshOverlayAndEnsureBoot(context.getApplicationContext());
                Intent svc = new Intent(context, ReceiverService.class);
                svc.setAction(ReceiverService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc);
                } else {
                    context.startService(svc);
                }
            } finally {
                pending.finish();
            }
        }).start();
    }
}
