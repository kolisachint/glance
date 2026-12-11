package io.glance.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** System notices for the main process: the TV booted, or this app was updated. Not exported. */
public class HomeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        // Fire TV: Fire OS clears the Home-button service at boot and after an update; put it back, then open Glance.
        if (HomeMode.AMAZON && (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))) {
            FireHomeService.enableSelf(context);
            if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) context.startActivity(new Intent(context, FireHomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            Prefs.endSession();   // a PIN session from before the restart is over
            HomeMode.bootCheck(context);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            try {
                Watchdog.clear(context);   // a new version starts with no safe mode; HomeActivity starts the home screen on resume
            } catch (Throwable ignored) {
            }
            HomeMode.verify(context);   // app updated: complete Glance mode if something is missing
            HomeMode.ensureRemoteService(context, 3_000);
        }
    }
}
