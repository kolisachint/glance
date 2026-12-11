package io.glance.tv;

import android.view.KeyEvent;

/**
 * The 4-cell PIN entry of the safe screen, as HomeView's: digits or up/down fill a cell, left/right move, OK checks,
 * Back deletes. Only state here: the screen draws it and times the wrong-try pause (Prefs.pinWait). A right PIN starts
 * the session the home screen uses (Prefs.startSession), so the key service stops locking the TV.
 */
final class SafeHomePin {
    /** Called when the right PIN was entered (the session is open now) or when no PIN is set. */
    interface Unlocked { void unlocked(); }

    private final char[] digits = {' ', ' ', ' ', ' '};
    private int slot;
    private String error = "";
    private final Unlocked unlocked;

    SafeHomePin(Unlocked unlocked) {
        this.unlocked = unlocked;
    }

    char digit(int i) { return digits[i]; }
    int slot() { return slot; }
    String error() { return error; }

    /** Empty entry, cursor home. */
    void clear() {
        for (int i = 0; i < 4; i++) digits[i] = ' ';
        slot = 0;
    }

    /** Clears the wrong-try hint (the screen calls this when the pause is over). */
    void clearError() {
        error = "";
    }

    /** Handles a key-down; returns true (the key is always consumed while the entry is up). */
    boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) return true;
        int digit = digitOf(e);
        if (digit >= 0) {
            digits[slot] = (char) ('0' + digit);
            error = "";
            slot = nextEmpty(slot + 1);
            if (filled() == 4) check();
            return true;
        }
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_UP) cycle(1);
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) cycle(-1);
        else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (slot > 0) slot--;
        } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (slot < 3) slot++;
        } else if (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_BACK) {
            digits[slot] = ' ';
            if (slot > 0) slot--;
            error = "";
        } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (filled() == 4) check();
        }
        return true;
    }

    /** Four digits in: the right ones open the session; wrong ones start over (Prefs.checkPin pauses after a few). */
    private void check() {
        if (filled() != 4) return;
        if (!Prefs.hasPin() || Prefs.checkPin(new String(digits))) {
            Prefs.startSession();   // before anything can open: the key service lets apps through from now
            clear();
            error = "";
            unlocked.unlocked();
            return;
        }
        clear();
        long wait = Prefs.pinWait();
        error = wait > 0 ? Ui.trf("Too many tries. Wait {n} s.", "n", (wait + 999) / 1000)
                : Ui.tr("Wrong PIN, try again.");
    }

    private void cycle(int dir) {
        char cur = digits[slot];
        int d = cur == ' ' ? (dir > 0 ? 0 : 9) : (cur - '0' + dir + 10) % 10;
        digits[slot] = (char) ('0' + d);
        error = "";
    }

    private int filled() {
        int n = 0;
        for (char d : digits) if (d != ' ') n++;
        return n;
    }

    /** The next empty cell at or after from (wrapping), or the cursor when all are full. */
    private int nextEmpty(int from) {
        for (int k = 0; k < 4; k++) {
            int i = (from + k) % 4;
            if (digits[i] == ' ') return i;
        }
        return slot;
    }

    /** A remote or keyboard digit 0-9, or -1. Same as HomeView.digitOf. */
    static int digitOf(KeyEvent e) {
        int code = e.getKeyCode();
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) return code - KeyEvent.KEYCODE_0;
        if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) return code - KeyEvent.KEYCODE_NUMPAD_0;
        int u = e.getUnicodeChar();
        if (u >= '0' && u <= '9') return u - '0';
        return -1;
    }
}
