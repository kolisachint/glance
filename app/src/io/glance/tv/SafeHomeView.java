package io.glance.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.util.TypedValue;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The safe screen: shown instead of the home screen after 3 crashes in 5 min (HomeActivity). Plain views only (no
 * images, no TMDB, no fonts), so it can't fail the way the home screen did. With a home PIN set, it asks for the PIN
 * first (the same entry as the home screen's, and the same session), because the key service keeps the TV locked
 * until then. After that it offers the TV's own home screen, Glance again, Glance's settings and the TV's apps.
 */
final class SafeHomeView extends LinearLayout {
    private static final int MAX_APPS = 48;
    private static final int ROW = 4;
    private static final int TICKS = 30;   // 90 s of looking: past NO_ANSWER_MS
    private static final long TICK_MS = 3_000, NO_ANSWER_MS = 60_000;

    private final Activity activity;
    private final LinearLayout main;     // the safe screen; hidden while the PIN is asked
    private final LinearLayout lock;     // the PIN entry
    private final TextView status;
    private final TextView reason;
    private final TextView footer;
    private final TextView[] dots = new TextView[4];
    private TextView pinLine;            // the hint, or the error
    private final char[] pinDigits = {' ', ' ', ' ', ' '};
    private int pinSlot;
    private String pinError = "";
    private boolean locked;
    private int ticks;
    private final long shownAt = SystemClock.elapsedRealtime();
    /** The revert runs in the background: look again every few seconds for a while, so its result shows here. */
    private final Runnable ticker = this::tick;
    private final Runnable hintLater = this::hintBack;

    SafeHomeView(Activity activity) {
        super(activity);
        this.activity = activity;
        setOrientation(VERTICAL);
        setBackgroundColor(Color.rgb(7, 11, 30));
        int pad = dp(40);
        setPadding(pad, pad, pad, dp(16));

        main = new LinearLayout(activity);
        main.setOrientation(VERTICAL);
        main.setGravity(Gravity.CENTER_HORIZONTAL);
        addView(main, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView title = text(28, Color.WHITE);
        title.setText(Ui.tr("Glance's home screen ran into a problem."));
        main.addView(title, wrap());

        status = text(20, Color.rgb(200, 206, 226));
        main.addView(status, wrap());

        reason = text(18, Color.rgb(255, 190, 120));
        main.addView(reason, wrap());

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        buttons.addView(button(Ui.tr("Open the TV's home screen"), new Runnable() {
            @Override public void run() { openOriginalHome(); }
        }));
        buttons.addView(button(Ui.tr("Try Glance again"), new Runnable() {
            @Override public void run() {
                Watchdog.clear(activity);   // the count starts over; the last crash stays for the record
                activity.recreate();
            }
        }));
        buttons.addView(button(Ui.tr("Home Settings"), new Runnable() {
            @Override public void run() {
                try {
                    activity.startActivity(new Intent(activity, SettingsActivity.class));
                } catch (RuntimeException e) {
                    toast(Ui.tr("Couldn't open the settings."));
                }
            }
        }));
        main.addView(buttons, wrap());

        TextView label = text(18, Color.rgb(200, 206, 226));
        label.setText(Ui.tr("Open an app"));
        main.addView(label, wrap());
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(apps(), new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        main.addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        footer = text(14, Color.rgb(120, 126, 150));
        main.addView(footer, wrap());

        lock = pinPanel();
        lock.setVisibility(GONE);   // refresh() shows it when the session is closed
        addView(lock, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        refresh();   // also shows the PIN entry when the session is closed
        startTicker();
    }

    /** The PIN entry: a title, four cells and the hint or the error. */
    private LinearLayout pinPanel() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(VERTICAL);
        panel.setGravity(Gravity.CENTER);
        TextView title = text(28, Color.WHITE);
        title.setText(Ui.tr("Enter PIN"));
        panel.addView(title, wrap());
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < 4; i++) {
            dots[i] = text(36, Color.WHITE);
            dots[i].setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LayoutParams(dp(80), dp(80));
            lp.setMargins(dp(8), dp(8), dp(8), dp(8));
            row.addView(dots[i], lp);
        }
        panel.addView(row, wrap());
        pinLine = text(18, Color.rgb(200, 206, 226));
        panel.addView(pinLine, wrap());
        return panel;
    }

    /** Puts the focus on the first button (the TV's remote needs one focused view). */
    void focusFirst() {
        post(() -> {
            if (locked) return;
            Button first = firstButton(main);
            if (first != null) first.requestFocus();
        });
    }

    /** Reads the current state: the revert's failure (if any), the last crash, and whether the PIN is asked. */
    void refresh() {
        String why = HomeMode.revertFailure(activity);
        if (why == null) {
            // No answer from the TV's settings yet: the buttons are the way out.
            if (SystemClock.elapsedRealtime() - shownAt > NO_ANSWER_MS) {
                status.setText(Ui.tr("The TV didn't answer. Use the buttons below."));
            } else {
                status.setText(Ui.tr("Going back to the TV's original home screen…"));
            }
            reason.setVisibility(GONE);
            reason.setText("");
        } else {
            status.setText(Ui.tr("Couldn't go back to the TV's original home screen yet."));
            reason.setText(why);
            reason.setVisibility(VISIBLE);
        }
        String summary = Watchdog.lastCrashSummary(activity);
        footer.setText(summary == null ? "" : Ui.trf("Last crash: {why}", "why", summary));
        footer.setVisibility(summary == null ? GONE : VISIBLE);
        // Locked while a PIN is set and the right one wasn't entered since the lock last showed (as the home screen).
        boolean want = Prefs.hasPin() && !Prefs.sessionOwnOpen();
        if (want != locked) showLock(want);
    }

    private void tick() {
        refresh();
        if (++ticks < TICKS) postDelayed(ticker, TICK_MS);
    }

    /** Looks again for a while (after the Home key asked for the revert again). */
    void startTicker() {
        removeCallbacks(ticker);
        ticks = 0;
        post(ticker);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(ticker);
        removeCallbacks(hintLater);
        super.onDetachedFromWindow();
    }

    /** Whether the PIN entry is up (HomeActivity sends every key to onKey while it is). */
    boolean isLocked() {
        return locked;
    }

    private void showLock(boolean on) {
        locked = on;
        clearPin();
        pinError = "";
        lock.setVisibility(on ? VISIBLE : GONE);
        main.setVisibility(on ? GONE : VISIBLE);
        if (on) pinShow();
        else focusFirst();
    }

    /** Empty PIN, cursor home. */
    private void clearPin() {
        for (int i = 0; i < 4; i++) pinDigits[i] = ' ';
        pinSlot = 0;
    }

    private int pinFilled() {
        int n = 0;
        for (char d : pinDigits) if (d != ' ') n++;
        return n;
    }

    /** The next empty cell at or after from (wrapping), or the cursor when all are full. */
    private int nextEmpty(int from) {
        for (int k = 0; k < 4; k++) {
            int i = (from + k) % 4;
            if (pinDigits[i] == ' ') return i;
        }
        return pinSlot;
    }

    /** Up/down on the cursor cell: empty starts at 0 (up) or 9 (down), then cycles. */
    private void cycleSlot(int dir) {
        char cur = pinDigits[pinSlot];
        int d = cur == ' ' ? (dir > 0 ? 0 : 9) : (cur - '0' + dir + 10) % 10;
        pinDigits[pinSlot] = (char) ('0' + d);
        pinError = "";
    }

    private void pinShow() {
        for (int i = 0; i < 4; i++) {
            dots[i].setText(pinDigits[i] == ' ' ? "-" : String.valueOf(pinDigits[i]));
            dots[i].setBackgroundColor(i == pinSlot ? Color.rgb(60, 70, 110) : Color.rgb(20, 26, 50));
        }
        pinLine.setText(pinError.isEmpty() ? Ui.tr("0-9 or arrows, Back deletes") : pinError);
    }

    /**
     * While locked, every key comes here (HomeActivity): digits or up/down fill the PIN, OK checks it, Back deletes.
     * Same keys as the home screen's PIN entry (HomeView.pinKey).
     */
    boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) return true;
        int digit = digitOf(e);
        if (digit >= 0) {
            pinDigits[pinSlot] = (char) ('0' + digit);
            pinError = "";
            pinSlot = nextEmpty(pinSlot + 1);
            if (pinFilled() == 4) checkPin();
            else pinShow();
            return true;
        }
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_UP) cycleSlot(1);
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) cycleSlot(-1);
        else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (pinSlot > 0) pinSlot--;
        } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (pinSlot < 3) pinSlot++;
        } else if (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_BACK) {
            pinDigits[pinSlot] = ' ';
            if (pinSlot > 0) pinSlot--;
            pinError = "";
        } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (pinFilled() == 4) checkPin();
        }
        pinShow();
        return true;   // locked: nothing else leaves the PIN entry
    }

    /** Four digits in: the right ones open the session (as the home screen does), wrong ones start over after a pause. */
    private void checkPin() {
        if (pinFilled() != 4) return;
        if (!Prefs.hasPin() || Prefs.checkPin(new String(pinDigits))) {
            Prefs.startSession();   // before anything can open: the key service lets apps through from now
            showLock(false);
            return;
        }
        clearPin();
        long wait = Prefs.pinWait();
        pinError = wait > 0 ? Ui.trf("Too many tries. Wait {n} s.", "n", (wait + 999) / 1000)
                : Ui.tr("Wrong PIN, try again.");
        pinShow();
        if (wait > 0) postDelayed(hintLater, wait);
    }

    /** The pause after wrong PINs is over: the hint comes back. */
    private void hintBack() {
        if (!locked || Prefs.pinWait() > 0) return;
        pinError = "";
        pinShow();
    }

    /** A remote or keyboard digit 0-9, or -1. Same as HomeView.digitOf. */
    private static int digitOf(KeyEvent e) {
        int code = e.getKeyCode();
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) return code - KeyEvent.KEYCODE_0;
        if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) return code - KeyEvent.KEYCODE_NUMPAD_0;
        int u = e.getUnicodeChar();
        if (u >= '0' && u <= '9') return u - '0';
        return -1;
    }

    /** Opens the TV's own home screen over Glance (explicit component, so it works while Glance still holds the HOME role). */
    private void openOriginalHome() {
        List<ComponentName> candidates = originalHomes();
        for (ComponentName home : candidates) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(home).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                activity.startActivity(intent);
                return;
            } catch (RuntimeException e) {
                // disabled or not exported: try the next one
            }
        }
        toast(Ui.tr("No other home screen was found on this TV."));
    }

    /** The home screen recorded when Glance mode started, then any other HOME activity that isn't ours, setup or Android's fallback. */
    private List<ComponentName> originalHomes() {
        List<ComponentName> out = new ArrayList<>();
        try {
            String recorded = HomeMode.recordedHome(activity);
            ComponentName c = recorded == null || recorded.isEmpty() ? null : ComponentName.unflattenFromString(recorded);
            if (c != null && usableHome(c.getPackageName())) out.add(c);
            PackageManager pm = activity.getPackageManager();
            for (ResolveInfo ri : pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                ActivityInfo ai = ri.activityInfo;
                if (ai == null || !usableHome(ai.packageName) || ai.name.contains("FallbackHome")) continue;
                out.add(new ComponentName(ai.packageName, ai.name));
            }
        } catch (RuntimeException ignored) {
            // whatever was found so far is still tried
        }
        return out;
    }

    private static boolean usableHome(String pkg) {
        return pkg != null && !pkg.equals(HomeMode.PKG) && !pkg.contains("setup") && !pkg.equals("com.android.provision");
    }

    /** The TV's apps with a launcher icon, as a grid of plain buttons (labels only). */
    private LinearLayout apps() {
        LinearLayout grid = new LinearLayout(activity);
        grid.setOrientation(VERTICAL);
        PackageManager pm = activity.getPackageManager();
        List<String[]> launchable;
        try {
            launchable = HomeApps.launchable(activity);
        } catch (RuntimeException e) {
            launchable = new ArrayList<>();
        }
        LinearLayout row = null;
        int count = 0;
        Set<String> seen = new HashSet<>();
        for (String[] app : launchable) {
            if (count >= MAX_APPS) break;
            final String pkg = app[0];
            if (pkg.equals(HomeMode.PKG) || !seen.add(pkg)) continue;
            if (row == null || row.getChildCount() == ROW) {
                row = new LinearLayout(activity);
                row.setOrientation(HORIZONTAL);
                grid.addView(row, wrap());
            }
            String label = app[1] == null || app[1].isEmpty() ? pkg : app[1];
            row.addView(button(label, new Runnable() {
                @Override public void run() {
                    Intent intent = HomeApps.launchIntent(pm, pkg);
                    if (intent == null) {
                        toast(Ui.tr("Couldn't open the app."));
                        return;
                    }
                    try {
                        activity.startActivity(intent);
                    } catch (RuntimeException e) {
                        toast(Ui.tr("Couldn't open the app."));
                    }
                }
            }), appParams());
            count++;
        }
        // Fill the last row, so the buttons keep their width.
        if (row != null) {
            while (row.getChildCount() < ROW) row.addView(new View(activity), new LayoutParams(0, 1, 1f));
        }
        return grid;
    }

    private Button button(String label, final Runnable action) {
        Button b = new Button(activity);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setMinHeight(dp(64));
        b.setMinWidth(dp(200));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), dp(8), dp(8), dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(activity);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, dp(8));
        return t;
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private LinearLayout.LayoutParams appParams() {
        LinearLayout.LayoutParams lp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(8), dp(8), dp(8), dp(8));
        return lp;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static Button firstButton(View root) {
        if (root instanceof Button) return (Button) root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                Button b = firstButton(g.getChildAt(i));
                if (b != null) return b;
            }
        }
        return null;
    }
}
