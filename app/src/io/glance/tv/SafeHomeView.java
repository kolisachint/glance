package io.glance.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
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
 * images, no TMDB, no fonts), so it can't fail the way the home screen did. It always lets the TV be used: the TV's own
 * home screen, Glance again, Glance's settings and the TV's apps. With a home PIN set, the TV's home and the apps stay
 * hidden (the PIN keeps the TV on Glance), and only Glance again and the settings (which ask for the PIN) remain.
 */
final class SafeHomeView extends LinearLayout {
    private static final int MAX_APPS = 48;
    private static final int ROW = 4;
    private static final int TICKS = 20;
    private static final long TICK_MS = 3_000;

    private final Activity activity;
    private final TextView status;
    private final TextView reason;
    private final TextView footer;
    private int ticks;
    /** The revert runs in the background: look again every few seconds for a while, so its result shows here. */
    private final Runnable ticker = this::tick;

    SafeHomeView(Activity activity) {
        super(activity);
        this.activity = activity;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackgroundColor(Color.rgb(7, 11, 30));
        int pad = dp(40);
        setPadding(pad, pad, pad, dp(16));

        TextView title = text(28, Color.WHITE);
        title.setText(Ui.tr("Glance's home screen ran into a problem."));
        addView(title, wrap());

        status = text(20, Color.rgb(200, 206, 226));
        addView(status, wrap());

        reason = text(18, Color.rgb(255, 190, 120));
        addView(reason, wrap());

        boolean pin = Prefs.hasPin();
        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        if (!pin) buttons.addView(button(Ui.tr("Open the TV's home screen"), new Runnable() {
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
        addView(buttons, wrap());

        if (!pin) {
            TextView label = text(18, Color.rgb(200, 206, 226));
            label.setText(Ui.tr("Open an app"));
            addView(label, wrap());
            ScrollView scroll = new ScrollView(activity);
            scroll.addView(apps(), new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        footer = text(14, Color.rgb(120, 126, 150));
        addView(footer, wrap());
        refresh();
        startTicker();
    }

    /** Puts the focus on the first button (the TV's remote needs one focused view). */
    void focusFirst() {
        post(() -> {
            Button first = firstButton(this);
            if (first != null) first.requestFocus();
        });
    }

    /** Reads the current state: the revert's failure (if any) and the last crash. Cheap; the home screen's state file. */
    void refresh() {
        String why = HomeMode.revertFailure(activity);
        if (why == null) {
            status.setText(Ui.tr("Going back to the TV's original home screen…"));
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
    }

    private void tick() {
        refresh();
        if (++ticks < TICKS) postDelayed(ticker, TICK_MS);
    }

    /** Looks again for a minute (after the Home key asked for the revert again). */
    void startTicker() {
        removeCallbacks(ticker);
        ticks = 0;
        post(ticker);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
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
