package io.glance.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The last safe screen, for when SafeHomeView can't be built: a PIN entry when a PIN is set (the same entry, SafeHomePin)
 * and a TV Settings button. Only the most basic views, nothing that could fail on its own.
 */
final class SafeHomeFallback extends LinearLayout {
    private final Activity activity;
    private final SafeHomePin pin;
    private final TextView[] dots = new TextView[4];
    private final TextView title;        // the screen's title, when the PIN entry is not up (it has its own then)
    private final TextView hint;         // the PIN hint or error
    private final TextView settingsLine; // "Couldn't open the settings.", shown after the PIN
    private final LinearLayout lockPart, unlockedPart;
    private final Button tvSettings;
    private final Runnable hintLater = this::hintBack;
    private boolean locked;

    SafeHomeFallback(Activity activity) {
        super(activity);
        this.activity = activity;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(Color.rgb(7, 11, 30));

        title = text(28, Color.WHITE);
        title.setText(Ui.tr("Glance's home screen ran into a problem."));
        addView(title, wrap());

        // The PIN entry (its title, the cells and the hint) is shown while the session is closed; the settings button after it.
        lockPart = new LinearLayout(activity);
        lockPart.setOrientation(VERTICAL);
        lockPart.setGravity(Gravity.CENTER);
        lockPart.addView(text(28, Color.WHITE, Ui.tr("Glance's home screen ran into a problem.")), wrap());
        lockPart.addView(text(18, Color.rgb(200, 206, 226), Ui.tr("Enter your PIN to open the TV's settings and your apps.")), wrap());
        TextView enterPin = text(28, Color.WHITE, Ui.tr("Enter PIN"));
        lockPart.addView(enterPin, wrap());
        LinearLayout cells = new LinearLayout(activity);
        cells.setOrientation(HORIZONTAL);
        cells.setGravity(Gravity.CENTER);
        for (int i = 0; i < 4; i++) {
            dots[i] = text(36, Color.WHITE);
            cells.addView(dots[i], wrap());
        }
        lockPart.addView(cells, wrap());
        hint = text(18, Color.rgb(200, 206, 226));
        lockPart.addView(hint, wrap());
        pin = new SafeHomePin(this::unlocked);
        addView(lockPart, wrap());

        unlockedPart = new LinearLayout(activity);
        unlockedPart.setOrientation(VERTICAL);
        unlockedPart.setGravity(Gravity.CENTER);
        TextView note = text(18, Color.rgb(200, 206, 226));
        note.setText(Ui.tr("Open the TV's settings to change the home screen."));
        unlockedPart.addView(note, wrap());
        tvSettings = button(Ui.tr("TV Settings"));
        tvSettings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openTvSettings();
            }
        });
        unlockedPart.addView(tvSettings, wrap());
        settingsLine = text(18, Color.rgb(255, 190, 120));
        unlockedPart.addView(settingsLine, wrap());
        // After TV Settings, so the focus starts there (as SafeHomeView's "Try Glance again" never gets it first).
        Button retry = button(Ui.tr("Try Glance again"));
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Watchdog.clear(activity);   // leaves the safe mode; the last crash stays for the record
                activity.recreate();
            }
        });
        unlockedPart.addView(retry, wrap());
        addView(unlockedPart, wrap());

        locked = Prefs.hasPin() && !Prefs.sessionOwnOpen();
        showLock();
        if (locked) showPin();
    }

    /** Any key on the PIN entry goes to it (HomeActivity's dispatch sends them here while the entry is up). */
    boolean onKey(KeyEvent e) {
        if (!locked) return false;
        pin.onKey(e);
        // A wrong-try pause (Prefs.checkPin) started by this key: the hint comes back when it's over.
        long wait = Prefs.pinWait();
        if (wait > 0) {
            removeCallbacks(hintLater);
            postDelayed(hintLater, wait);
        }
        if (locked) showPin();
        return true;
    }

    /** Whether the PIN entry is up (HomeActivity routes the keys here while it is). */
    boolean isLocked() {
        return locked;
    }

    /**
     * The screen came back (resume, or Home pressed on it): the PIN is asked again unless it was entered since the lock
     * last showed (as the home screen and SafeHomeView do).
     */
    void relock() {
        if (!locked && Prefs.hasPin() && !Prefs.sessionOwnOpen()) {
            locked = true;
            pin.clear();
            pin.clearError();
            settingsLine.setText("");
            showLock();
            showPin();
        }
    }

    private void unlocked() {
        locked = false;
        showLock();
        hint.setText("");
        tvSettings.requestFocus();   // the first button, never "Try Glance again"
    }

    /** Shows the PIN entry while locked, the buttons (and the title) otherwise. */
    private void showLock() {
        title.setVisibility(locked ? GONE : VISIBLE);
        lockPart.setVisibility(locked ? VISIBLE : GONE);
        unlockedPart.setVisibility(locked ? GONE : VISIBLE);
    }

    /** The pause after wrong PINs is over: the hint comes back. */
    private void hintBack() {
        if (!locked || Prefs.pinWait() > 0) return;
        pin.clearError();
        showPin();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(hintLater);
        super.onDetachedFromWindow();
    }

    private void showPin() {
        for (int i = 0; i < 4; i++) {
            char d = pin.digit(i);
            dots[i].setText(d == ' ' ? "-" : String.valueOf(d));
            dots[i].setBackgroundColor(i == pin.slot() ? Color.rgb(60, 70, 110) : Color.rgb(20, 26, 50));
        }
        hint.setText(pin.error().isEmpty() ? Ui.tr("0-9 or arrows, Back deletes") : pin.error());
    }

    private void openTvSettings() {
        try {
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            settingsLine.setText(Ui.tr("Couldn't open the settings."));
        }
    }

    private Button button(String label) {
        Button b = new Button(activity);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        return b;
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(activity);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 8, 0, 8);
        return t;
    }

    private TextView text(int sp, int color, String label) {
        TextView t = text(sp, color);
        t.setText(label);
        return t;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
