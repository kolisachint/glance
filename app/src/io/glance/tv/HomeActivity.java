package io.glance.tv;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

/**
 * The Glance home screen (Android's "Home" role in Glance mode). It runs in the :home process: if it crashes,
 * the safety net in the main process keeps working. On the 3rd crash within 5 min, the Watchdog gives the home screen
 * back to the TV's original one, and this shows the safe screen (SafeHomeView) until Glance can start again.
 */
public class HomeActivity extends Activity {
    private HomeView home;
    private View launchView;
    private SafeHomeView safe;   // the safe screen, while the crash guard is on
    private SafeHomeFallback fallback;   // the minimal safe screen, when the full one can't be built
    private boolean safeMode;
    private boolean resumed;
    private int prefsVersion = Prefs.version;   // settings changed while we were away: start over
    private final Runnable showHome = this::showHome;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Watchdog.install(this);
        if (Watchdog.safeMode(this)) {
            // Don't draw the home screen again: ask the main process for the TV's own one, and show the safe screen.
            safeMode = true;
            HomeMode.requestRevertHome(this);
            showSafe();
            return;
        }
        // Let the themed window paint one background-only frame before fonts and the full home view are initialized.
        launchView = new View(this) {
            private boolean posted;
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (!posted) {
                    posted = true;
                    postDelayed(showHome, 48);
                }
            }
        };
        setContentView(launchView);
    }

    /**
     * The safe screen. If it can't be built, the minimal one (PIN and TV Settings, plain views), and if that fails too, a
     * text notice: never a screen with nothing to press. `safe` is only kept when the full screen is the one showing.
     */
    private void showSafe() {
        safe = null;
        try {
            safe = new SafeHomeView(this);
            setContentView(safe);
            safe.focusFirst();
            return;
        } catch (Throwable error) {
            AppLog.w("safe screen: " + error);
            safe = null;
        }
        try {
            fallback = new SafeHomeFallback(this);
            setContentView(fallback);
            return;
        } catch (Throwable error) {
            AppLog.w("safe screen fallback: " + error);
            fallback = null;
        }
        TextView t = new TextView(this);
        t.setText(Ui.tr("Glance's home screen ran into a problem.\nGoing back to the TV's original home screen…"));
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(Color.rgb(7, 11, 30));
        setContentView(t);
    }

    /** What the Assistant or the system searched for (android.intent.action.SEARCH, the Assistant's SEARCH_ACTION), or null. */
    private static String searchQuery(Intent intent) {
        if (intent == null || intent.getAction() == null) return null;
        String action = intent.getAction();
        if (!Intent.ACTION_SEARCH.equals(action) && !"com.google.android.gms.actions.SEARCH_ACTION".equals(action)) return null;
        String q = intent.getStringExtra(SearchManager.QUERY);
        return q == null || q.trim().isEmpty() ? null : q.trim();
    }

    private void showHome() {
        if (isFinishing() || home != null) return;
        Ui.init(this);
        home = new HomeView(this);
        setContentView(home);
        getWindow().setBackgroundDrawable(null);
        final String asked = searchQuery(getIntent());   // started by the Assistant's or the system's search
        if (asked != null) {
            setIntent(new Intent(Intent.ACTION_MAIN));   // recreate() must not search again
            home.post(() -> home.searchFor(asked));
        }
        if (resumed) home.resume();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (safeMode) {
            // The safe mode ends only by "Try Glance again" or by Glance mode applied again (both clear the flag): then the
            // home screen starts. Not on a timer: a home that crashed would just crash again.
            if (!Watchdog.safeMode(this)) {
                recreate();
                return;
            }
            if (safe != null) {
                try {
                    safe.refresh();
                } catch (Throwable e) {
                    AppLog.w("safe screen: resume " + e);
                }
            }
            if (fallback != null) fallback.relock();
            return;
        }
        if (prefsVersion != Prefs.version) {
            prefsVersion = Prefs.version;
            HomeData.get(this).settingsChanged();
            recreate();   // a new language or city: draw everything again
            return;
        }
        if (home != null) home.resume();
    }

    @Override protected void onPause() {
        resumed = false;
        if (home != null) home.pause();
        super.onPause();
    }

    /** Home button pressed on the home screen: back to the entry state (focus on the first app, sheet closed); a search from the Assistant opens our search. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (safeMode) {
            // Home on the safe screen: ask again for the TV's home screen (and start Glance only if the flag was cleared).
            HomeMode.requestRevertHome(this);
            if (!Watchdog.safeMode(this)) {
                recreate();
                return;
            }
            if (safe != null) safe.startTicker();
            if (fallback != null) fallback.relock();
            return;
        }
        if (home == null || home.isLocked()) return;   // the lock screen stays: reset would close nothing visible
        home.reset(true);
        String asked = searchQuery(intent);
        if (asked != null) home.searchFor(asked);
    }

    @Override protected void onDestroy() {
        if (launchView != null) launchView.removeCallbacks(showHome);
        if (home != null) home.destroy();
        super.onDestroy();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_COMPLETE) Recs.get(this).trim();
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            Images.trim();
            if (home != null) home.trimMemory(level);
        }
    }

    /** The speech recognizer's answer (the mic key or the search screen's mic chip). */
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != HomeView.REQ_VOICE || home == null) return;
        java.util.ArrayList<String> said = resultCode == RESULT_OK && data != null
                ? data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) : null;
        if (resultCode == RESULT_CANCELED && (said == null || said.isEmpty())) home.onVoiceCanceled();
        else home.onVoice(said == null || said.isEmpty() ? null : said.get(0));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (safe != null && safe.isLocked()) {
            // The safe screen's PIN entry is up: nothing else gets the key (volume still reaches the system).
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                    || code == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
            return safe.onKey(event);
        }
        if (fallback != null && fallback.isLocked()) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                    || code == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
            return fallback.onKey(event);
        }
        if (home != null && home.isLocked()) {
            // The PIN screen is up: no remote app buttons past us (volume still reaches the system).
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                    || code == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
            return home.onKey(event);
        }
        if (RemoteKeys.onKey(this, event, false)) return true;
        if (home != null && home.onKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

}
