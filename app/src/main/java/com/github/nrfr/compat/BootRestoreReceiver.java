package com.github.nrfr.compat;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.Map;

import rikka.shizuku.Shizuku;

/**
 * Re-applies the last saved SIM country override after reboot.
 *
 * The CarrierConfig override written by {@link CountryOverrideCoordinator} is
 * non-persistent, so it disappears on reboot. This receiver runs in the
 * {@code :ui} process (same process as the Shizuku provider, so the Shizuku
 * binder is available), waits briefly for Shizuku to come up, and re-applies
 * every saved target. If Shizuku is not running or permission was revoked it
 * does nothing; opening the app and tapping 保存生效 re-applies manually.
 */
public final class BootRestoreReceiver extends BroadcastReceiver {
    private static final String TAG = "NrfrBootRestore";
    private static final String AUTO_PREFS = "auto_restore_v1";
    private static final long SHIZUKU_WAIT_MS = 90_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        SharedPreferences prefs =
                context.getSharedPreferences(AUTO_PREFS, Context.MODE_PRIVATE);
        Map<String, ?> saved = prefs.getAll();
        if (saved.isEmpty()) return;
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "READ_PHONE_STATE not granted; skipping auto-restore");
            return;
        }
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                long deadline = System.currentTimeMillis() + SHIZUKU_WAIT_MS;
                while (System.currentTimeMillis() < deadline) {
                    if (Shizuku.pingBinder()
                            && Shizuku.checkSelfPermission()
                                    == PackageManager.PERMISSION_GRANTED) {
                        break;
                    }
                    Thread.sleep(2_000L);
                }
                if (!Shizuku.pingBinder()
                        || Shizuku.checkSelfPermission()
                                != PackageManager.PERMISSION_GRANTED) {
                    Log.w(TAG, "Shizuku not running/granted; skipping auto-restore");
                    return;
                }
                for (Map.Entry<String, ?> entry : saved.entrySet()) {
                    if (!entry.getKey().startsWith("target_")
                            || !(entry.getValue() instanceof String)) {
                        continue;
                    }
                    try {
                        int subId = Integer.parseInt(
                                entry.getKey().substring("target_".length()));
                        String iso = (String) entry.getValue();
                        CountryOverrideCoordinator.apply(app, subId, iso);
                        Log.i(TAG, "Restored SIM country " + iso + " for sub " + subId);
                    } catch (Exception e) {
                        Log.w(TAG, "Auto-restore failed for " + entry.getKey(), e);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pending.finish();
            }
        }, "nrfr-boot-restore").start();
    }
}
