package android.app;

import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import fake.Phone;

/** An activity on the fake phone: its window, its content, whether it shows over the lock screen. */
public class Activity extends ContextWrapper {
    public static final int RESULT_OK = -1, RESULT_CANCELED = 0;
    private final Window window = new Window(this);
    private Intent intent = new Intent(Intent.ACTION_MAIN);
    public View content; public boolean finished, destroyed, showWhenLocked, turnScreenOn;
    public void onCreate(Bundle saved) {}
    public void onNewIntent(Intent i) {}
    public void onStart() {}
    public void onStop() {}
    public void onResume() {}
    public void onPause() {}
    public void onDestroy() { destroyed = true; }
    public void onSaveInstanceState(Bundle out) {}
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {}
    public Window getWindow() { return window; }
    public Intent getIntent() { return intent; }
    public void setIntent(Intent i) { intent = i; }
    public void setContentView(View v) { content = v; }
    public void finish() { finished = true; }
    public boolean isFinishing() { return finished; }
    public boolean isDestroyed() { return destroyed; }
    public void setShowWhenLocked(boolean b) { showWhenLocked = b; }
    public void setTurnScreenOn(boolean b) { turnScreenOn = b; }
    public void runOnUiThread(Runnable r) { new android.os.Handler().post(r); }
    public void requestPermissions(String[] permissions, int code) { Phone.now.logs.add("ask " + String.join(",", permissions)); }
    public SharedPreferences getPreferences(int mode) { return getSharedPreferences(getClass().getSimpleName(), mode); }
    public void moveTaskToBack(boolean b) {}
}
