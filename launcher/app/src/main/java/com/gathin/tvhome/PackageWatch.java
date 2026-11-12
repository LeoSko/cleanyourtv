package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;

/** Runs changed whenever an app is installed, removed or changed while Home is started. */
final class PackageWatch {
    private final Context context;
    private final IntentFilter filter = new IntentFilter();
    private final BroadcastReceiver receiver;

    PackageWatch(Context context, Runnable changed) {
        this.context = context;
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                // Updates send REMOVED followed by ADDED; keep the tile until the new APK is ready.
                if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                        && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
                changed.run();
            }
        };
    }

    void start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }

    void stop() {
        context.unregisterReceiver(receiver);
    }
}
