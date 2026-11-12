package com.gathin.tvhome;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import com.gathin.sky.Net;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Installs a newer APK of this launcher with no prompt (FLEET-330). Android 12 and newer let an app
 * update itself through PackageInstaller with USER_ACTION_NOT_REQUIRED: the manifest holds
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION, and the app may install packages after
 * {@code appops set com.gathin.tvhome REQUEST_INSTALL_PACKAGES allow} over ADB, one time. The system then
 * stops this process to replace it, and Home starts the new MainActivity.
 */
final class SelfUpdate {
    private static final String TAG = "SelfUpdate";
    private static final String ACTION = "com.gathin.tvhome.SELF_UPDATE";
    /** The bridge offers the update on every poll: try one APK at most once an hour. */
    private static final long RETRY_MS = 3_600_000;
    /** The last versionCode that announce() saw start. */
    private static final String SHOWN = "shown_version";
    private static String tried = "";
    private static long triedAt;

    private SelfUpdate() {
    }

    /**
     * Shows "Launcher updated to vN" on the first start of a version that this app installed itself.
     * An ADB install has another installer of record, so it shows nothing. Call on the main thread.
     */
    static void announce(Context app, PackageInfo info) {
        SharedPreferences prefs = app.getSharedPreferences(TAG, Context.MODE_PRIVATE);
        long version = info.getLongVersionCode();
        if (prefs.getLong(SHOWN, 0) == version) return;
        prefs.edit().putLong(SHOWN, version).apply();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        try {
            String by = app.getPackageManager().getInstallSourceInfo(app.getPackageName()).getInstallingPackageName();
            if (!app.getPackageName().equals(by)) return;
        } catch (PackageManager.NameNotFoundException e) {
            throw new AssertionError(e);
        }
        Toast.makeText(app, app.getString(R.string.launcher_updated, version), Toast.LENGTH_LONG).show();
    }

    /** Downloads, checks the hash and commits the install session. Blocks: call off the main thread. */
    static void install(Context app, String url, String sha256) throws IOException {
        long now = System.currentTimeMillis();
        if (sha256.equals(tried) && now - triedAt < RETRY_MS) return;
        tried = sha256;
        triedAt = now;
        File apk = new File(app.getCacheDir(), "update.apk");
        Net.download(url, apk);
        try {
            if (!sha256.equalsIgnoreCase(sha256(apk))) throw new IOException("sha256 mismatch");
            commit(app, apk);
        } finally {
            if (!apk.delete()) Log.w(TAG, "could not delete " + apk);
        }
    }

    private static void commit(Context app, File apk) throws IOException {
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.getPackageName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("launcher.apk", 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                session.fsync(out);
            }
            listen(app);
            Intent status = new Intent(ACTION).setPackage(app.getPackageName());
            PendingIntent sender = PendingIntent.getBroadcast(app, id, status,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            session.commit(sender.getIntentSender());
        }
    }

    /** Logs why an install did not go through; a success never arrives, the process is replaced first. */
    private static void listen(Context app) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                // PENDING_USER_ACTION: the appops grant or UPDATE_PACKAGES_WITHOUT_USER_ACTION is missing.
                Log.w(TAG, "install status " + status + ": " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                app.unregisterReceiver(this);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }
    }

    private static String sha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) digest.update(buf, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
