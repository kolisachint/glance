package io.glance.tv;

/**
 * The home screen when opened as an app on Fire TV (where Amazon keeps the Home button). Unlike {@link HomeActivity},
 * its manifest entry omits {@code resumeWhilePausing}: on Fire OS that attribute on a non-HOME activity leaves window
 * focus on the pausing launcher and drops remote key events.
 */
public class FireHomeActivity extends HomeActivity {
    /**
     * In the app's own process, not :home: FireHomeService keeps that one alive, while Fire OS evicts a cached :home in
     * minutes (a cold start on the Home button showed Amazon's screen for seconds). A fresh start is a new session, as
     * App does for :home.
     */
    @Override protected void onCreate(android.os.Bundle savedInstanceState) {
        if (savedInstanceState == null) Prefs.endSession();
        super.onCreate(savedInstanceState);
    }
}
