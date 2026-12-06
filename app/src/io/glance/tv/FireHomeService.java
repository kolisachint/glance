package io.glance.tv;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

/**
 * Fire TV only. Fire OS refuses to turn off Amazon's launcher (pm disable-user) and keeps the Home button for it
 * (priority 950), so when that launcher's home screen comes to the front, this opens Glance's instead. Only that
 * activity is redirected: Amazon's settings and apps open as usual. Enabled by hand or over adb; it stops itself on
 * any other TV.
 */
public class FireHomeService extends AccessibilityService {
    private static final String AMAZON_HOME = "com.amazon.tv.launcher";
    /** Its home screen's activity: com.amazon.tv.launcher/.ui.HomeActivity_vNext. */
    private static final String AMAZON_HOME_CLASS = "HomeActivity_vNext";
    /** A launcher window this soon after a redirect is not redirected again: no loop if Glance can't come up. */
    private static final long DEBOUNCE_MS = 1_500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastRedirect = -1_000_000L;   // long ago (not MIN_VALUE: now - MIN_VALUE overflows)

    @Override protected void onServiceConnected() {
        if (!HomeMode.AMAZON) disableSelf();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
            CharSequence pkg = event.getPackageName();
            CharSequence cls = event.getClassName();
            if (pkg == null || cls == null || !AMAZON_HOME.equals(pkg.toString())) return;
            if (!cls.toString().endsWith(AMAZON_HOME_CLASS)) return;
            long now = SystemClock.elapsedRealtime();
            if (now - lastRedirect < DEBOUNCE_MS) return;
            lastRedirect = now;
            redirect();
            // The launcher can finish coming up after this and take the front again: Glance comes up again shortly
            // after (on an open Glance that only resets its home view, within the second after Home).
            handler.postDelayed(this::redirect, 350);
            handler.postDelayed(this::redirect, 900);
        } catch (RuntimeException e) {
            AppLog.w("fire home: " + e);
        }
    }

    private void redirect() {
        // No animation: Amazon's launcher is only on screen for the instant it takes to get out of the way.
        Intent glance = new Intent(this, FireHomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(glance, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
        } catch (RuntimeException e) {
            AppLog.w("fire home: " + e);
        }
    }

    @Override public void onInterrupt() {}
}
